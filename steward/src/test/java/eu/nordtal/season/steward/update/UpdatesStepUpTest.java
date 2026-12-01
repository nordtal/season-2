package eu.nordtal.season.steward.update;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.update.UpdateKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the step-up policy for update runs. */
class UpdatesStepUpTest {

    @Test
    void aWholeNetworkRestartRequiresStepUpWhileASingleServiceRestartDoesNot() {
        assertTrue(Updates.needsStepUp(UpdateKind.RESTART, null));
        assertTrue(Updates.needsStepUp(UpdateKind.RESTART, List.of()));
        assertFalse(Updates.needsStepUp(UpdateKind.RESTART, List.of("smp")));
    }
}
