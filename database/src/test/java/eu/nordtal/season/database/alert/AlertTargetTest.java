package eu.nordtal.season.database.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.update.UpdateKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests how {@link Alert} computes its Steward path and structured target. */
class AlertTargetTest {

    @Test
    void diskFullAndMemoryFullRouteToSystemWithTheirMetricId() {
        final Alert disk = new Alert(
                JournalAction.DISK_FULL,
                Alert.Level.WARN,
                List.of(Measure.against(Measure.Gauge.DISK_PERCENT, "disk", 92.0, 85.0)));
        final Alert memory = new Alert(
                JournalAction.MEMORY_FULL,
                Alert.Level.WARN,
                List.of(Measure.against(Measure.Gauge.MEMORY_PERCENT, "memory", 91.0, 85.0)));

        assertEquals("/system", disk.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.SYSTEM, "disk"), disk.target());
        assertEquals("/system", memory.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.SYSTEM, "memory"), memory.target());
    }

    @Test
    void multipleServicesDownRouteToOverview() {
        final Alert alert = new Alert(
                JournalAction.SERVICE_DOWN,
                Alert.Level.DOWN,
                List.of(
                        Measure.state(Measure.Gauge.CONTAINER_STATE, "smp", "exited"),
                        Measure.state(Measure.Gauge.CONTAINER_STATE, "limbo", "exited")));

        assertEquals("/", alert.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.OVERVIEW, null), alert.target());
    }

    @Test
    void singleServiceDownTargetsThatServiceAndProxyRoutesToNetwork() {
        final Alert smp = new Alert(
                JournalAction.SERVICE_DOWN,
                Alert.Level.DOWN,
                List.of(Measure.state(Measure.Gauge.CONTAINER_STATE, "smp", "exited")));
        final Alert proxy = new Alert(
                JournalAction.SERVICE_DOWN,
                Alert.Level.DOWN,
                List.of(Measure.state(Measure.Gauge.CONTAINER_STATE, "proxy", "exited")));
        final Alert empty = new Alert(JournalAction.SERVICE_DOWN, Alert.Level.DOWN, List.of());

        assertEquals("/services/smp", smp.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.SERVICE, "smp"), smp.target());
        assertEquals("/network", proxy.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.SERVICE, "proxy"), proxy.target());
        assertEquals("/operations", empty.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.UPDATES, null), empty.target());
    }

    @Test
    void backupStaleAndImageDriftRouteToOperationsTabs() {
        final Alert staleBackup = new Alert(
                JournalAction.BACKUP_STALE,
                Alert.Level.DOWN,
                List.of(new Measure(Measure.Gauge.BACKUP_AGE_HOURS, Alert.DUMP, null, 26.0, null)));
        final Alert drift = new Alert(
                JournalAction.IMAGE_DRIFT,
                Alert.Level.WARN,
                List.of(Measure.state(Measure.Gauge.OLDER_IMAGE, "smp", null)));

        assertEquals("/operations?tab=backups", staleBackup.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.BACKUPS, Alert.DUMP), staleBackup.target());
        assertEquals("/operations", drift.path());
        assertEquals(new Alert.Target(Alert.Target.Kind.UPDATES, null), drift.target());
    }

    @Test
    void runFailedTargetsBackupsForBackupRunsAndUpdatesOtherwise() {
        final Alert backup = new Alert(
                JournalAction.RUN_FAILED,
                Alert.Level.DOWN,
                new JournalDetail.RunFailed(12L, UpdateKind.BACKUP, List.of()));
        final Alert update = new Alert(
                JournalAction.RUN_FAILED,
                Alert.Level.DOWN,
                new JournalDetail.RunFailed(13L, UpdateKind.UPDATE, List.of()));

        assertEquals(new Alert.Target(Alert.Target.Kind.BACKUPS, "12"), backup.target());
        assertEquals(new Alert.Target(Alert.Target.Kind.UPDATES, "13"), update.target());
    }
}
