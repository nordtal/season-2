package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Proves which step kinds contribute services to the shared recordedServices projection. */
class RecordedServicesTest {

    @Test
    void serviceBearingStepsIncludeScopeOnlyForNonRestoreRuns() {
        for (final RunStep.Kind kind : List.of(
                RunStep.Kind.RESOLVE,
                RunStep.Kind.INSTALL,
                RunStep.Kind.STOP,
                RunStep.Kind.START,
                RunStep.Kind.VERIFY,
                RunStep.Kind.HOLD,
                RunStep.Kind.UNHOLD,
                RunStep.Kind.STANDBY_UP,
                RunStep.Kind.STANDBY_DOWN)) {
            assertTrue(RecordedServices.isServiceStep(UpdateKind.UPDATE, kind), kind.name());
            assertTrue(RecordedServices.isServiceStep(UpdateKind.RESTORE, kind), kind.name());
        }
        assertTrue(RecordedServices.isServiceStep(UpdateKind.UPDATE, RunStep.Kind.SCOPE));
        assertTrue(RecordedServices.isServiceStep(UpdateKind.BACKUP, RunStep.Kind.SCOPE));
        assertFalse(RecordedServices.isServiceStep(UpdateKind.RESTORE, RunStep.Kind.SCOPE));
        assertFalse(RecordedServices.isServiceStep(UpdateKind.RESTORE, RunStep.Kind.RESTORE));
        assertFalse(RecordedServices.isServiceStep(UpdateKind.BACKUP, RunStep.Kind.SAVE_VOLUME));
        assertFalse(RecordedServices.isServiceStep(UpdateKind.RESTORE, RunStep.Kind.SAVE_VOLUME));
    }

    @Test
    void unionsRunServicesAndServiceBearingStepsDeduplicatedAndSorted() {
        final List<RunStep.Row> steps = List.of(
                step(1, RunStep.Kind.STANDBY_UP, "limbo-standby"),
                step(2, RunStep.Kind.SAVE_VOLUME, "smp"),
                step(3, RunStep.Kind.VERIFY, "proxy"),
                step(4, RunStep.Kind.INSTALL, "smp"));
        assertEquals(
                List.of("limbo-standby", "proxy", "smp"),
                RecordedServices.of(UpdateKind.UPDATE, List.of("smp"), steps));
    }

    @Test
    void restoreStepsNamingAVolumeOrArchiveNeverBecomeRecordedServices() {
        final List<RunStep.Row> steps = List.of(
                step(1, RunStep.Kind.SCOPE, "smp"),
                step(2, RunStep.Kind.SAVE_VOLUME, "smp"),
                step(3, RunStep.Kind.RESTORE, "smp"),
                step(4, RunStep.Kind.STOP, "proxy"));
        assertEquals(List.of("proxy"), RecordedServices.of(UpdateKind.RESTORE, List.of(), steps));
    }

    private static RunStep.Row step(final int seq, final RunStep.Kind kind, final String service) {
        return new RunStep.Row(
                seq,
                kind,
                service,
                null,
                null,
                RunStep.Outcome.DONE,
                null,
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                null,
                List.of(),
                List.of());
    }
}
