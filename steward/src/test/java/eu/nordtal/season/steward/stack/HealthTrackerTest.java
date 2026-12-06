package eu.nordtal.season.steward.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.internalapi.agent.AgentWire;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Tests monotonic health probe ordering, freshness deadlines, restarts and reconnects. */
class HealthTrackerTest {

    private static final Instant START = Instant.parse("2026-12-06T10:00:00Z");

    @Test
    void success41ThenFailure42ThenStaleReadCarrying41ThenReconnectPreservesMonotonicOrder() {
        final HealthTracker tracker = new HealthTracker();
        final Instant t1 = START.plusSeconds(60);
        final Instant t2 = t1.plusSeconds(15);
        final Instant t3 = t2.plusSeconds(5);
        final Instant t4 = t3.plusSeconds(10);
        final Instant t5 = t4.plusSeconds(15);

        final HealthTracker.HealthProof p41 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t1, t1, t1.minusSeconds(2), 0, 0, 41L, "gen-1", 10L)),
                t1);
        assertNotNull(p41);
        assertTrue(p41.verified());
        assertFalse(p41.retrying());
        assertEquals(41L, p41.probeSequence());
        assertEquals(t1.minusSeconds(2).plusSeconds(90), p41.healthExpiresAt());

        final HealthTracker.HealthProof p42 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t2, t2, t2.minusSeconds(1), 1, 1, 42L, "gen-1", 11L)),
                t2);
        assertNotNull(p42);
        assertFalse(p42.verified());
        assertTrue(p42.retrying());
        assertEquals(42L, p42.probeSequence());
        assertEquals(1, p42.probeExitCode());
        assertNull(p42.healthExpiresAt());

        // Newer read (seq 12) carrying stale passing probe 41 must not restore Healthy after failure 42.
        final HealthTracker.HealthProof stale41 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t3, t3, t1.minusSeconds(2), 0, 0, 41L, "gen-1", 12L)),
                t3);
        assertNotNull(stale41);
        assertFalse(stale41.verified());
        assertTrue(stale41.retrying());
        assertEquals(42L, stale41.probeSequence());
        assertEquals(1, stale41.probeExitCode());

        final HealthTracker.HealthProof delayed = tracker.observe(
                container("c1", START, obs("checked", "healthy", t1, t1, t1.minusSeconds(2), 0, 0, 41L, "gen-1", 10L)),
                t3.plusSeconds(2));
        assertNotNull(delayed);
        assertFalse(delayed.verified());
        assertEquals(42L, delayed.probeSequence());

        final HealthTracker.HealthProof reconnectStale = tracker.observe(
                container("c1", START, obs("checked", "healthy", t4, t4, t1.minusSeconds(2), 0, 0, 41L, "gen-2", 1L)),
                t4);
        assertNotNull(reconnectStale);
        assertFalse(reconnectStale.verified());
        assertEquals(42L, reconnectStale.probeSequence());

        final HealthTracker.HealthProof p43 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t5, t5, t5.minusSeconds(1), 0, 0, 43L, "gen-2", 2L)),
                t5);
        assertNotNull(p43);
        assertTrue(p43.verified());
        assertFalse(p43.retrying());
        assertEquals(43L, p43.probeSequence());
        assertEquals("gen-2", p43.producerGeneration());
    }

    @Test
    void restartWithSameContainerIdInvalidatesProbesBeforeNewStartedAt() {
        final HealthTracker tracker = new HealthTracker();
        final Instant t1 = START.plusSeconds(30);
        final HealthTracker.HealthProof first = tracker.observe(
                container("c1", START, obs("checked", "healthy", t1, t1, t1.minusSeconds(1), 0, 0, 1L, "gen-1", 1L)),
                t1);
        assertNotNull(first);
        assertTrue(first.verified());

        // Same containerId c1, but process restarted at t2: a probe from before t2 cannot prove Healthy.
        final Instant t2 = t1.plusSeconds(20);
        final HealthTracker.HealthProof restarted = tracker.observe(
                container(
                        "c1",
                        t2,
                        obs(
                                "checked",
                                "healthy",
                                t2.plusSeconds(2),
                                t2.plusSeconds(2),
                                t1.minusSeconds(1),
                                0,
                                0,
                                1L,
                                "gen-1",
                                2L)),
                t2.plusSeconds(2));
        assertNotNull(restarted);
        assertFalse(restarted.verified(), "probe before process start must not prove Healthy");
    }

    @Test
    void unreadableInspectionPreservesPriorTimestampsWithoutAdvancingHealthExpiry() {
        final HealthTracker tracker = new HealthTracker();
        final Instant t1 = START.plusSeconds(30);
        final HealthTracker.HealthProof ok = tracker.observe(
                container("c1", START, obs("checked", "healthy", t1, t1, t1.minusSeconds(5), 0, 0, 1L, "gen-1", 1L)),
                t1);
        assertNotNull(ok);
        final Instant originalExpiry = ok.healthExpiresAt();
        assertNotNull(originalExpiry);

        // Failed Docker inspect omits startedAt; listReadAt advances while prior timestamps stay intact.
        final Instant t2 = t1.plusSeconds(40);
        final HealthTracker.HealthProof unreadable = tracker.observe(
                container("c1", null, obs("unreadable", null, t2, null, null, null, 0, null, "gen-1", 2L)), t2);
        assertNotNull(unreadable);
        assertTrue(unreadable.unreadableInspection());
        assertEquals(t2, unreadable.listReadAt());
        assertEquals(t1, unreadable.inspectedAt());
        assertEquals(originalExpiry, unreadable.healthExpiresAt());
        assertFalse(unreadable.verified(), "unreadable inspection cannot confirm Healthy");
    }

    @Test
    void unreadableInspectionWithNullStartedAtPreservesFailureSoStalePassingProbeCannotRestoreHealthy() {
        final HealthTracker tracker = new HealthTracker();
        final Instant t1 = START.plusSeconds(30);
        final Instant t2 = t1.plusSeconds(15);
        final Instant t3 = t2.plusSeconds(5);
        final Instant t4 = t3.plusSeconds(5);

        final HealthTracker.HealthProof fail42 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t2, t2, t2.minusSeconds(1), 1, 1, 42L, "gen-1", 10L)),
                t2);
        assertNotNull(fail42);
        assertTrue(fail42.retrying());
        assertFalse(fail42.verified());

        // Docker inspect fails -> Containers.describe sets startedAt = null and kind = UNREADABLE.
        final HealthTracker.HealthProof unreadable = tracker.observe(
                container("c1", null, obs("unreadable", null, t3, null, null, null, 0, null, "gen-1", 11L)), t3);
        assertNotNull(unreadable);
        assertTrue(unreadable.unreadableInspection());
        assertEquals(42L, unreadable.probeSequence());
        assertEquals(1, unreadable.probeExitCode());
        assertFalse(unreadable.verified());

        // Subsequent stale read carrying earlier passing probe 41 must NOT restore Healthy.
        final HealthTracker.HealthProof stale41 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t4, t4, t1.minusSeconds(1), 0, 0, 41L, "gen-1", 12L)),
                t4);
        assertNotNull(stale41);
        assertFalse(stale41.verified(), "stale passing probe 41 after unreadable inspection must not restore Healthy");
        assertTrue(stale41.retrying());
        assertEquals(42L, stale41.probeSequence());
        assertEquals(1, stale41.probeExitCode());
    }

    @Test
    void delayedOlderGenerationObservationIsIgnoredAndProbeSequenceIsNotComparedAcrossGenerations() {
        final HealthTracker tracker = new HealthTracker();
        final Instant t1 = START.plusSeconds(30);
        final Instant t2 = t1.plusSeconds(10);
        final Instant t3 = t2.plusSeconds(5);

        // gen-1 sees passing probe at t1 with sequence 50.
        final HealthTracker.HealthProof gen1 = tracker.observe(
                container("c1", START, obs("checked", "healthy", t1, t1, t1.minusSeconds(1), 0, 0, 50L, "gen-1", 50L)),
                t1);
        assertNotNull(gen1);
        assertTrue(gen1.verified());

        // Agent restarts as gen-2 (sequence resets to 1L) and reports failing probe at the SAME probeCompletedAt.
        final HealthTracker.HealthProof gen2Fail = tracker.observe(
                container("c1", START, obs("checked", "healthy", t2, t2, t1.minusSeconds(1), 1, 1, 1L, "gen-2", 1L)),
                t2);
        assertNotNull(gen2Fail);
        assertFalse(
                gen2Fail.verified(), "gen-2 failure at equal timestamp must not lose to gen-1's higher sequence 50");
        assertTrue(gen2Fail.retrying());
        assertEquals("gen-2", gen2Fail.producerGeneration());

        // Delayed gen-1 UNREADABLE or ABSENT observation arriving after gen-2 must be ignored.
        final HealthTracker.HealthProof delayedUnreadable = tracker.observe(
                container("c1", null, obs("unreadable", null, t3, null, null, null, 0, null, "gen-1", 51L)), t3);
        assertNotNull(delayedUnreadable);
        assertFalse(delayedUnreadable.unreadableInspection(), "delayed gen-1 observation must not overwrite gen-2");
        assertEquals("gen-2", delayedUnreadable.producerGeneration());
        assertTrue(delayedUnreadable.retrying());

        final HealthTracker.HealthProof delayedAbsent = tracker.observe(
                container("c1", START, obs("absent", null, t3, t3, null, null, 0, null, "gen-1", 52L)), t3);
        assertNotNull(delayedAbsent);
        assertEquals(AgentWire.HealthCheckKind.CHECKED, delayedAbsent.kind());
        assertEquals("gen-2", delayedAbsent.producerGeneration());
    }

    @Test
    void probeWindowUsesConfiguredIntervalAndTimeoutWithMargin() {
        // 15s interval + 5s timeout -> 2*(20s)+30s = 70s -> clamped to 90s minimum.
        assertEquals(90, HealthTracker.probeWindow(15_000L, 5_000L).toSeconds());
        // 30s interval + 10s timeout -> 2*(40s)+30s = 110s.
        assertEquals(110, HealthTracker.probeWindow(30_000L, 10_000L).toSeconds());
    }

    private static AgentWire.Container container(
            final String id, final @Nullable Instant startedAt, final AgentWire.HealthObservation observation) {
        return new AgentWire.Container(
                "smp",
                id,
                "ghcr.io/nordtal/minecraft:latest",
                "sha256:1",
                "running",
                "Up",
                observation.status(),
                startedAt == null ? null : startedAt.toString(),
                null,
                null,
                null,
                null,
                0,
                observation);
    }

    private static AgentWire.HealthObservation obs(
            final String kind,
            final @Nullable String status,
            final Instant listReadAt,
            final @Nullable Instant inspectedAt,
            final @Nullable Instant probeCompletedAt,
            final @Nullable Integer exitCode,
            final int failingStreak,
            final @Nullable Long probeSeq,
            final String generation,
            final long readSeq) {
        final AgentWire.HealthCheckKind parsed = switch (kind) {
            case "checked" -> AgentWire.HealthCheckKind.CHECKED;
            case "absent" -> AgentWire.HealthCheckKind.ABSENT;
            default -> AgentWire.HealthCheckKind.UNREADABLE;
        };
        return new AgentWire.HealthObservation(
                parsed,
                status,
                listReadAt,
                inspectedAt,
                probeCompletedAt,
                exitCode,
                failingStreak,
                probeSeq,
                15_000L,
                5_000L,
                generation,
                readSeq);
    }
}
