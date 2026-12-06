package eu.nordtal.season.smp.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.junit.jupiter.api.Test;

/** Verifies offer-specific protocol UUIDs, session binding, and hold isolation across consecutive offers. */
class SwapHoldsTest {

    private static final UUID ANNA = new UUID(0, 1);
    private static final UUID BEN = new UUID(0, 2);
    private static final UUID SESSION_1 = new UUID(1, 1);
    private static final UUID SESSION_2 = new UUID(1, 2);
    private static final UUID OFFER_A = new UUID(2, 1);
    private static final UUID OFFER_B = new UUID(2, 2);
    private static final UUID PROTO_A_MAIN = new UUID(9, 1);
    private static final UUID PROTO_A_MAP = new UUID(9, 2);
    private static final UUID PROTO_B_MAIN = new UUID(9, 3);

    private final SwapHolds holds = new SwapHolds();

    @Test
    void aPlayerIsHeldUntilTheirPackHasLoaded() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, null, 0);

        assertTrue(
                holds.answer(ANNA, SESSION_1, PROTO_A_MAIN, Status.ACCEPTED, 1).isEmpty());
        assertTrue(holds.answer(ANNA, SESSION_1, PROTO_A_MAIN, Status.DOWNLOADED, 2)
                .isEmpty());
        assertTrue(holds.holds(ANNA, SESSION_1));

        final SwapHolds.Answered answered = holds.answer(
                        ANNA, SESSION_1, PROTO_A_MAIN, Status.SUCCESSFULLY_LOADED, 9_000_000_000L)
                .orElseThrow();
        assertEquals(1L, answered.request());
        assertEquals(9000L, answered.millis());
        assertTrue(answered.lastOfRequest());
        assertTrue(answered.activeHold());
        assertFalse(holds.holds(ANNA));
    }

    @Test
    void delayedCallbackFromOfferACannotClearOfferBHoldInSameSession() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, null, 0);
        assertEquals(
                Optional.of(new SwapHolds.Completed(1L, OFFER_A)),
                holds.hold(ANNA, SESSION_1, 2, OFFER_B, PROTO_B_MAIN, null, 5));

        // Delayed callback from offer A reports late receipt for A without clearing B's hold.
        final SwapHolds.Answered lateA = holds.answer(ANNA, SESSION_1, PROTO_A_MAIN, Status.SUCCESSFULLY_LOADED, 10)
                .orElseThrow();
        assertEquals(OFFER_A, lateA.offerId());
        assertFalse(lateA.activeHold());
        assertTrue(lateA.allDone());
        assertTrue(holds.holds(ANNA, SESSION_1));

        // Offer B's own protocol UUID clears B's hold.
        final SwapHolds.Answered doneB = holds.answer(ANNA, SESSION_1, PROTO_B_MAIN, Status.SUCCESSFULLY_LOADED, 20)
                .orElseThrow();
        assertEquals(OFFER_B, doneB.offerId());
        assertTrue(doneB.activeHold());
        assertTrue(doneB.lastOfRequest());
        assertFalse(holds.holds(ANNA));
    }

    @Test
    void callbackFromDifferentSessionDoesNotClearActiveHoldOrOverwriteReceipt() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, null, 0);

        assertFalse(holds.holds(ANNA, SESSION_2));
        assertTrue(holds.answer(ANNA, SESSION_2, PROTO_A_MAIN, Status.SUCCESSFULLY_LOADED, 10)
                .isEmpty());
        assertTrue(holds.holds(ANNA, SESSION_1));
    }

    @Test
    void dualPackFailureIsNotOverwrittenBySecondPackSuccess() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, PROTO_A_MAP, 0);

        final SwapHolds.Answered first = holds.answer(ANNA, SESSION_1, PROTO_A_MAIN, Status.FAILED_DOWNLOAD, 1)
                .orElseThrow();
        assertFalse(first.allDone());
        assertEquals(
                eu.nordtal.season.database.pack.PackOfferStore.RecipientState.FAILED,
                PackSwap.receiptState(first.mainStatus(), first.mapStatus(), first.allDone()));

        final SwapHolds.Answered second = holds.answer(ANNA, SESSION_1, PROTO_A_MAP, Status.SUCCESSFULLY_LOADED, 2)
                .orElseThrow();
        assertTrue(second.allDone());
        assertEquals("FAILED_DOWNLOAD", second.mainStatus());
        assertEquals("SUCCESSFULLY_LOADED", second.mapStatus());
        assertEquals(
                eu.nordtal.season.database.pack.PackOfferStore.RecipientState.FAILED,
                PackSwap.receiptState(second.mainStatus(), second.mapStatus(), second.allDone()));
    }

    @Test
    void aPlayerSentBothPacksIsHeldUntilBothHaveLoaded() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, PROTO_A_MAP, 0);

        final SwapHolds.Answered first = holds.answer(ANNA, SESSION_1, PROTO_A_MAIN, Status.SUCCESSFULLY_LOADED, 1)
                .orElseThrow();
        assertFalse(first.allDone());
        assertTrue(holds.holds(ANNA, SESSION_1));

        final SwapHolds.Answered second = holds.answer(ANNA, SESSION_1, PROTO_A_MAP, Status.SUCCESSFULLY_LOADED, 2)
                .orElseThrow();
        assertTrue(second.allDone());
        assertTrue(second.lastOfRequest());
        assertFalse(holds.holds(ANNA));
    }

    @Test
    void theLastPlayerLeavingEndsTheSwap() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, null, 0);
        holds.hold(BEN, SESSION_2, 1, OFFER_A, PROTO_A_MAIN, null, 0);

        assertFalse(holds.leave(ANNA).orElseThrow().lastOfRequest());
        assertTrue(holds.leave(BEN).orElseThrow().lastOfRequest());
        assertTrue(holds.leave(BEN).isEmpty());
    }

    @Test
    void theHoldRunningOutLetsGoOfThatSwapsPlayersOnly() {
        holds.hold(ANNA, SESSION_1, 1, OFFER_A, PROTO_A_MAIN, null, 0);
        holds.hold(BEN, SESSION_2, 2, OFFER_B, PROTO_B_MAIN, null, 0);

        final List<SwapHolds.Released> released = holds.release(1);
        assertEquals(1, released.size());
        assertTrue(released.getFirst().lastOfRequest());
        assertFalse(holds.holds(ANNA));
        assertTrue(holds.holds(BEN));
        assertTrue(holds.release(1).isEmpty());
    }
}
