package eu.nordtal.season.smp.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.smp.capture.CaptureMode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Verifies ID-bound area draft lifecycle, idempotency, revision checks, and quit semantics. */
class AreaDraftSessionsTest {

    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-000000000042");

    private static List<AreaShape> initialShapes() {
        return List.of(new AreaShape("Spawn", PolygonsTest.corners(0, 0, 10, 0, 10, 10, 0, 10), 40, 140));
    }

    private static SmpRequest.AreaDraft.Answer openDraft(
            final AreaDraftSessions sessions,
            final String requestId,
            final String purpose,
            final String mode,
            final boolean heights,
            final List<AreaShape> shapes,
            final boolean claim,
            final Optional<CaptureMode> activeMode,
            final AtomicInteger equipCount) {
        return sessions.open(
                ADMIN,
                requestId,
                purpose,
                mode,
                "nordtal",
                heights,
                shapes,
                true,
                "nordtal",
                () -> claim,
                () -> activeMode,
                () -> {
                    equipCount.incrementAndGet();
                    return true;
                },
                () -> {});
    }

    @Test
    void openIsIdempotentByRequestIdAndBlocksWhenAnotherCaptureIsActive() {
        final AreaDraftSessions sessions = new AreaDraftSessions();
        final AtomicInteger equipCount = new AtomicInteger();

        final SmpRequest.AreaDraft.Answer opened = openDraft(
                sessions,
                "req-1",
                "smp/spawn/protected-areas",
                "edit",
                true,
                initialShapes(),
                true,
                Optional.empty(),
                equipCount);
        assertEquals("ok", opened.status());
        assertNotNull(opened.draftId());
        assertEquals(1L, opened.revision());
        assertEquals("smp/spawn/protected-areas", opened.purpose());
        assertEquals("edit", opened.mode());
        assertEquals(1, equipCount.get());

        // Retrying the same requestId returns the identical draft without re-equipping.
        final SmpRequest.AreaDraft.Answer retry = openDraft(
                sessions,
                "req-1",
                "smp/spawn/protected-areas",
                "edit",
                true,
                initialShapes(),
                false,
                Optional.of(CaptureMode.AREA_EDITOR),
                equipCount);
        assertEquals("ok", retry.status());
        assertEquals(opened.draftId(), retry.draftId());
        assertEquals(1, equipCount.get());

        // Another request while busy reports capture-active with activeMode.
        final SmpRequest.AreaDraft.Answer busy = openDraft(
                sessions,
                "req-2",
                "smp/custom-border/areas",
                "edit",
                false,
                List.of(),
                false,
                Optional.of(CaptureMode.SPAWN_EXCEPTIONS),
                equipCount);
        assertEquals("capture-active", busy.status());
        assertEquals("SPAWN_EXCEPTIONS", busy.activeMode());
    }

    @Test
    void idempotentOpenRetryAfterCloseOrQuitReportsClosedOrGoneInsteadOfStaleOk() {
        final AreaDraftSessions sessions = new AreaDraftSessions();
        final AtomicInteger equipCount = new AtomicInteger();

        final SmpRequest.AreaDraft.Answer first = openDraft(
                sessions,
                "req-close",
                "smp/custom-border/areas",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                equipCount);
        assertEquals("ok", first.status());
        sessions.close(ADMIN, first.draftId(), "op-close", 1L, "nordtal", () -> {});

        final SmpRequest.AreaDraft.Answer retryAfterClose = openDraft(
                sessions,
                "req-close",
                "smp/custom-border/areas",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                equipCount);
        assertEquals("closed", retryAfterClose.status());
        assertEquals(first.draftId(), retryAfterClose.draftId());
        assertEquals(1, equipCount.get());

        final SmpRequest.AreaDraft.Answer second = openDraft(
                sessions,
                "req-quit",
                "smp/custom-border/areas",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                equipCount);
        assertEquals("ok", second.status());
        sessions.onQuit(ADMIN);

        final SmpRequest.AreaDraft.Answer retryAfterQuit = openDraft(
                sessions,
                "req-quit",
                "smp/custom-border/areas",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                equipCount);
        assertEquals("gone", retryAfterQuit.status());
        assertEquals(second.draftId(), retryAfterQuit.draftId());
        assertEquals(2, equipCount.get());
    }

    @Test
    void addDeduplicatesByOpIdAndChecksPlayerWorld() {
        final AreaDraftSessions sessions = new AreaDraftSessions();
        final SmpRequest.AreaDraft.Answer opened = openDraft(
                sessions, "req-add", "border", "create", false, List.of(), true, Optional.empty(), new AtomicInteger());

        final SmpRequest.AreaDraft.Answer wrongWorld =
                sessions.add(ADMIN, opened.draftId(), "op-1", "North", "nordtal_nether", 10, 64, 20);
        assertEquals("wrong-world", wrongWorld.status());
        assertEquals("nordtal_nether", wrongWorld.playerWorld());

        // Same opId succeeds once the admin is in the target world.
        final SmpRequest.AreaDraft.Answer added =
                sessions.add(ADMIN, opened.draftId(), "op-1", "North", "nordtal", 10, 64, 20);
        assertEquals("ok", added.status());
        assertEquals(1, added.shapes().size());
        assertEquals(2L, added.revision());

        // Retrying the same opId does not add a duplicate polygon.
        final SmpRequest.AreaDraft.Answer duplicate =
                sessions.add(ADMIN, opened.draftId(), "op-1", "North", "nordtal", 99, 64, 99);
        assertEquals("ok", duplicate.status());
        assertEquals(1, duplicate.shapes().size());
        assertEquals(2L, duplicate.revision());
    }

    @Test
    void closeRefusesStaleRevisionWithoutClosingAndReportsClosedOrGoneAfterward() {
        final AreaDraftSessions sessions = new AreaDraftSessions();
        final AtomicInteger closedCallbacks = new AtomicInteger();
        final SmpRequest.AreaDraft.Answer opened = openDraft(
                sessions,
                "req-c",
                "border",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                new AtomicInteger());

        // Mutate the draft so revision advances from 1 to 2.
        sessions.get(ADMIN).move(0, 0, 5, 5);
        assertEquals(2L, sessions.get(ADMIN).revision());

        final SmpRequest.AreaDraft.Answer stale =
                sessions.close(ADMIN, opened.draftId(), "op-close-1", 1L, "nordtal", closedCallbacks::incrementAndGet);
        assertEquals("changed", stale.status());
        assertEquals(2L, stale.revision());
        assertEquals(0, closedCallbacks.get());

        // Close with current revision succeeds and deduplicates by opId.
        final SmpRequest.AreaDraft.Answer closed =
                sessions.close(ADMIN, opened.draftId(), "op-close-2", 2L, "nordtal", closedCallbacks::incrementAndGet);
        assertEquals("ok", closed.status());
        assertEquals(1, closedCallbacks.get());
        final SmpRequest.AreaDraft.Answer replay =
                sessions.close(ADMIN, opened.draftId(), "op-close-2", 2L, "nordtal", closedCallbacks::incrementAndGet);
        assertEquals("ok", replay.status());
        assertEquals(1, closedCallbacks.get());

        // Subsequent READ on closed ID returns closed; probe returns none.
        assertEquals(
                "closed",
                sessions.read(ADMIN, opened.draftId(), Optional::empty, "nordtal")
                        .status());
        assertEquals(
                "none", sessions.read(ADMIN, null, Optional::empty, "nordtal").status());

        // Opening a new draft and quitting SMP causes READ to report gone.
        final SmpRequest.AreaDraft.Answer second = openDraft(
                sessions,
                "req-q",
                "border",
                "edit",
                false,
                initialShapes(),
                true,
                Optional.empty(),
                new AtomicInteger());
        assertNotEquals(opened.draftId(), second.draftId());
        sessions.onQuit(ADMIN);
        assertEquals(
                "gone",
                sessions.read(ADMIN, second.draftId(), Optional::empty, "nordtal")
                        .status());
    }

    @Test
    void inGameCancelMarksDraftClosedAndInvokesCleanup() {
        final AreaDraftSessions sessions = new AreaDraftSessions();
        final AtomicInteger closedCallbacks = new AtomicInteger();
        final SmpRequest.AreaDraft.Answer opened = openDraft(
                sessions,
                "req-cancel",
                "smp/spawn/protected-areas",
                "edit",
                true,
                initialShapes(),
                true,
                Optional.empty(),
                new AtomicInteger());

        assertEquals(true, sessions.cancel(ADMIN, closedCallbacks::incrementAndGet));
        assertEquals(1, closedCallbacks.get());
        assertEquals(false, sessions.cancel(ADMIN, closedCallbacks::incrementAndGet));
        assertEquals(
                "closed",
                sessions.read(ADMIN, opened.draftId(), Optional::empty, "nordtal")
                        .status());
        assertEquals(
                "none", sessions.read(ADMIN, null, Optional::empty, "nordtal").status());
    }
}
