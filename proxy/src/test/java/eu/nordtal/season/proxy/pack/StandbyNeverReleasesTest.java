package eu.nordtal.season.proxy.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.limboprotocol.WaitReason;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Nobody is released from a standby proxy's waiting room.
 *
 * They are going home to the other proxy, so any backend here is one they would be pulled off again.
 */
class StandbyNeverReleasesTest {

    @Test
    void everybodyIsHeldOnAStandby() {
        for (final boolean maintenance : new boolean[] {false, true}) {
            for (final boolean admin : new boolean[] {false, true}) {
                final Optional<WaitReason> reason =
                        LimboHold.reason(true, maintenance, admin, true, true, false, false);
                // Maintenance for a non-admin outranks it, as the longer-lived truth.
                final WaitReason expected = maintenance && !admin ? WaitReason.MAINTENANCE : WaitReason.UPDATE;
                assertEquals(Optional.of(expected), reason, "maintenance=" + maintenance + ", admin=" + admin);
            }
        }
    }

    @Test
    void thePackStillComesFirst() {
        assertEquals(Optional.of(WaitReason.PACK), LimboHold.reason(false, false, false, true, true, false, false));
    }

    @Test
    void theLiveProxyIsUnchanged() {
        assertEquals(Optional.empty(), LimboHold.reason(true, false, false, false, true, false, false));
    }
}
