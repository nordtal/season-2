package eu.nordtal.season.steward.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Tests shared update preview caching, check attempts and retention of prior usable data on failure. */
class UpdateChecksTest {

    private static AgentWire.UpdatePreview preview(
            final Instant resolvedAt, final UpdatePreviewWire.Coverage coverage, final String precondition) {
        return new AgentWire.UpdatePreview(
                List.of(),
                resolvedAt,
                resolvedAt,
                "res-" + resolvedAt.getEpochSecond(),
                null,
                "v0.18.0",
                false,
                coverage,
                false,
                coverage == UpdatePreviewWire.Coverage.INCOMPLETE,
                precondition,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    @Test
    void failedManualCheckRetainsPriorPreviewAndLastUsableResolvedAt() {
        final Instant firstTime = Instant.parse("2026-12-06T08:00:00Z");
        final Instant secondTime = Instant.parse("2026-12-06T08:10:00Z");
        final AtomicReference<Instant> clock = new AtomicReference<>(firstTime);
        final AtomicBoolean failNext = new AtomicBoolean(false);
        final List<Runnable> queue = new ArrayList<>();
        final AtomicInteger notified = new AtomicInteger();

        final UpdateChecks checks = new UpdateChecks(
                service -> {
                    if (failNext.get()) {
                        throw new IllegalStateException("GitHub timed out");
                    }
                    return preview(clock.get(), UpdatePreviewWire.Coverage.COMPLETE, "plan-1");
                },
                Duration.ofHours(6),
                queue::add,
                clock::get,
                notified::incrementAndGet);

        final AgentWire.UpdatePreview initial = checks.preview(null);
        assertEquals(firstTime, initial.resolvedAt());
        assertNotNull(initial.previewRevision());
        assertEquals(0, notified.get());

        clock.set(secondTime);
        failNext.set(true);
        final UpdateChecks.CheckAttempt started = checks.startOrJoin(null);
        assertEquals(UpdateChecks.AttemptStatus.PENDING, started.status());
        assertEquals(firstTime, started.lastUsableResolvedAt());
        assertEquals(started.id(), checks.startOrJoin(null).id(), "concurrent callers join the in-flight attempt");
        assertEquals(1, queue.size());

        queue.removeFirst().run();

        final UpdateChecks.CheckAttempt finished = checks.attempt(started.id()).orElseThrow();
        assertEquals(UpdateChecks.AttemptStatus.FAILED, finished.status());
        assertEquals(firstTime, finished.lastUsableResolvedAt());
        assertEquals(initial.previewRevision(), finished.previewRevision());
        assertEquals("GitHub timed out", finished.error());

        final AgentWire.UpdatePreview retained = checks.preview(null);
        assertEquals(initial, retained);
        assertEquals(firstTime, retained.resolvedAt());
        assertEquals(1, notified.get());
        assertEquals(1, checks.version());
    }

    @Test
    void incompleteCoverageMarksAttemptPartialAndStoresNewPreviewRevision() {
        final Instant now = Instant.parse("2026-12-06T08:00:00Z");
        final UpdateChecks checks = new UpdateChecks(
                service -> preview(now, UpdatePreviewWire.Coverage.INCOMPLETE, "plan-partial"),
                Duration.ofHours(6),
                Runnable::run,
                () -> now,
                () -> {});

        final UpdateChecks.CheckAttempt started = checks.startOrJoin("smp");
        final UpdateChecks.CheckAttempt settled = checks.attempt(started.id()).orElseThrow();

        assertEquals(UpdateChecks.AttemptStatus.PARTIAL, settled.status());
        assertEquals("smp", settled.service());
        assertNull(settled.error());
        assertNotNull(settled.previewRevision());
        assertEquals(settled.previewRevision(), checks.preview("smp").previewRevision());
    }

    @Test
    void recordFreshUpdatesCachedPreviewWithNewRevision() {
        final Instant firstTime = Instant.parse("2026-12-06T08:00:00Z");
        final Instant secondTime = Instant.parse("2026-12-06T08:05:00Z");
        final AtomicReference<Instant> clock = new AtomicReference<>(firstTime);
        final UpdateChecks checks = new UpdateChecks(
                service -> preview(clock.get(), UpdatePreviewWire.Coverage.COMPLETE, "plan-1"),
                Duration.ofHours(6),
                Runnable::run,
                clock::get,
                () -> {});

        final AgentWire.UpdatePreview first = checks.preview(null);
        clock.set(secondTime);
        final AgentWire.UpdatePreview conflictFresh =
                checks.recordFresh(null, preview(secondTime, UpdatePreviewWire.Coverage.COMPLETE, "plan-2"));

        assertNotEquals(first.previewRevision(), conflictFresh.previewRevision());
        assertEquals("plan-2", checks.preview(null).precondition());
    }

    @Test
    void manualCheckInvalidatesSiblingScopesWhilePassiveRefreshesUpdateOnlyTheirOwnScope() {
        final Instant firstTime = Instant.parse("2026-12-06T08:00:00Z");
        final Instant secondTime = Instant.parse("2026-12-06T08:05:00Z");
        final Instant afterTtl = Instant.parse("2026-12-06T15:00:00Z");
        final AtomicReference<Instant> clock = new AtomicReference<>(firstTime);
        final AtomicInteger fetches = new AtomicInteger();
        final AtomicInteger notified = new AtomicInteger();
        final List<Runnable> queue = new ArrayList<>();

        final UpdateChecks checks = new UpdateChecks(
                service -> {
                    final int n = fetches.incrementAndGet();
                    return preview(clock.get(), UpdatePreviewWire.Coverage.COMPLETE, "plan-" + n);
                },
                Duration.ofHours(6),
                queue::add,
                clock::get,
                notified::incrementAndGet);

        // Passive cold reads cache only their own scope without invalidating siblings or notifying subscribers.
        final AgentWire.UpdatePreview stackInitial = checks.preview(null);
        final AgentWire.UpdatePreview smpInitial = checks.preview("smp");
        assertEquals("plan-1", stackInitial.precondition());
        assertEquals("plan-2", smpInitial.precondition());
        assertEquals(0, notified.get());
        assertEquals("plan-1", checks.preview(null).precondition());
        assertEquals("plan-2", checks.preview("smp").precondition());
        assertTrue(queue.isEmpty(), "cold read of one scope must not invalidate another scope");

        // Explicit manual check on whole stack marks sibling scopes stale and notifies once.
        clock.set(secondTime);
        checks.startOrJoin(null);
        queue.removeFirst().run();
        assertEquals("plan-3", checks.preview(null).precondition());
        assertEquals(1, notified.get());

        // Passive refresh on "smp" notifies on change without invalidating whole-stack scope.
        assertEquals("plan-2", checks.preview("smp").precondition());
        assertEquals(1, queue.size(), "stale sibling scope must schedule a background refresh");
        queue.removeFirst().run();
        assertEquals("plan-4", checks.preview("smp").precondition());
        assertEquals(2, notified.get(), "passive refresh must notify when the cached preview changed");
        assertEquals("plan-3", checks.preview(null).precondition());
        assertTrue(queue.isEmpty(), "passive refresh must not invalidate the whole-stack scope");

        // Passive TTL refresh on whole stack notifies when the plan changed without invalidating "smp".
        clock.set(afterTtl);
        checks.preview(null);
        assertEquals(1, queue.size());
        queue.removeFirst().run();
        assertEquals("plan-5", checks.preview(null).precondition());
        assertEquals(3, notified.get(), "passive TTL refresh must notify when preview changed");
        // Re-reading the freshly cached whole stack hits cache and schedules no loop.
        assertEquals("plan-5", checks.preview(null).precondition());
        assertTrue(queue.isEmpty(), "freshly cached preview must not loop");
    }

    @Test
    void passiveTtlRefreshStaysSilentWhenPreviewIsUnchanged() {
        final Instant firstTime = Instant.parse("2026-12-06T08:00:00Z");
        final Instant afterTtl = Instant.parse("2026-12-06T15:00:00Z");
        final AtomicReference<Instant> clock = new AtomicReference<>(firstTime);
        final AtomicInteger notified = new AtomicInteger();
        final List<Runnable> queue = new ArrayList<>();

        final UpdateChecks checks = new UpdateChecks(
                service -> preview(firstTime, UpdatePreviewWire.Coverage.COMPLETE, "plan-stable"),
                Duration.ofHours(6),
                queue::add,
                clock::get,
                notified::incrementAndGet);

        assertEquals("plan-stable", checks.preview(null).precondition());
        assertEquals(0, notified.get());

        clock.set(afterTtl);
        assertEquals("plan-stable", checks.preview(null).precondition());
        assertEquals(1, queue.size());
        queue.removeFirst().run();
        assertEquals(0, notified.get(), "passive refresh with unchanged precondition and resolvedAt must stay silent");
        assertTrue(queue.isEmpty());
    }
}
