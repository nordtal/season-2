package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.metric.Metric;
import eu.nordtal.season.database.metric.MetricDirectory;
import eu.nordtal.season.database.metric.MetricSample;
import eu.nordtal.season.database.update.RunRecorder;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.agent.Topology;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.sql.DataSource;

/** Seeds completed and failed update and backup runs with step facts and archive catalogue entries. */
final class StewardPreviewRuns {

    private static final long MIB = 1024L * 1024L;

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private StewardPreviewRuns() {}

    /** Seeds historical update and backup runs, step details, archive catalogue rows and a failed-run alert. */
    static void seed(final TestDatabase postgres, final String adminId, final Instant now) throws SQLException {
        final DataSource owner = postgres.dataSource();
        final UpdateDirectory runs = UpdateDirectory.using(owner);
        if (!runs.recent(1).isEmpty()) {
            return;
        }
        final Actor admin = Actor.person(DiscordId.of(adminId));
        final RunRecorder recorder = runs.recorder();

        final long failedUpdateId = seedFailedUpdate(runs, recorder, admin);
        shiftRunTimes(owner, failedUpdateId, now.minus(Duration.ofDays(2).plusHours(3)));

        final long completedUpdateId = seedCompletedUpdate(runs, recorder, admin);
        shiftRunTimes(owner, completedUpdateId, now.minus(Duration.ofHours(28)));

        final long failedBackupId = seedFailedBackup(runs, recorder);
        shiftRunTimes(owner, failedBackupId, now.minus(Duration.ofHours(22)));

        final Instant newestDump = now.minus(Duration.ofHours(7).plusMinutes(15));
        final long completedBackupId = seedCompletedBackup(runs, recorder, newestDump);
        shiftRunTimes(owner, completedBackupId, newestDump);

        AlertBook.using(owner)
                .raiseOnce(
                        new Alert(
                                JournalAction.RUN_FAILED,
                                Alert.Level.WARN,
                                new JournalDetail.RunFailed(failedBackupId, UpdateKind.BACKUP, List.of())),
                        Actor.STEWARD);
    }

    private static long seedCompletedUpdate(final UpdateDirectory runs, final RunRecorder recorder, final Actor admin) {
        final UpdateRequest run = runs.record(
                new StewardRequest.Update(false),
                List.of(Topology.SMP, Topology.PROXY, Topology.DISCORD_BOT),
                admin,
                UpdateStatus.DONE,
                Duration.ofMinutes(4).plusSeconds(18));
        final long id = run.id();

        final long resolve = recorder.begin(id, RunStep.Kind.RESOLVE, null);
        recorder.change(resolve, Topology.SMP, "0.79.4", "0.80.0", RunStep.Image.PULLED);
        recorder.change(resolve, Topology.PAPER, "26.3-38", "26.3-41", null);
        recorder.change(resolve, Topology.PROXY, "0.79.4", "0.80.0", RunStep.Image.PULLED);
        recorder.change(resolve, Topology.DISCORD_BOT, "0.79.4", "0.80.0", RunStep.Image.PULLED);
        recorder.end(id, resolve, RunStep.Outcome.DONE, null);

        final long standby = recorder.begin(id, RunStep.Kind.STANDBY_UP, Topology.LIMBO);
        recorder.end(id, standby, RunStep.Outcome.DONE, null);

        final long moved = recorder.begin(id, RunStep.Kind.PLAYERS_MOVED, Topology.SMP);
        recorder.moved(id, Topology.SMP, Topology.LIMBO, 4);
        recorder.end(id, moved, RunStep.Outcome.DONE, null);

        final long migrate = recorder.begin(id, RunStep.Kind.MIGRATE, null);
        recorder.end(id, migrate, RunStep.Outcome.DONE, null);

        final long installSmp = recorder.begin(id, RunStep.Kind.INSTALL, Topology.SMP);
        recorder.change(installSmp, Topology.SMP, "0.79.4", "0.80.0", RunStep.Image.PULLED);
        recorder.end(id, installSmp, RunStep.Outcome.DONE, null);

        final long verifySmp = recorder.begin(id, RunStep.Kind.VERIFY, Topology.SMP);
        recorder.end(id, verifySmp, RunStep.Outcome.DONE, null);

        final long back = recorder.begin(id, RunStep.Kind.PLAYERS_BACK, Topology.SMP);
        recorder.returned(Topology.SMP, Topology.LIMBO, 4);
        recorder.end(id, back, RunStep.Outcome.DONE, null);

        final long cleanup = recorder.begin(id, RunStep.Kind.CLEANUP, null);
        recorder.imageRemoved(cleanup, "ghcr.io/nordtal/minecraft:0.79.4", 412 * MIB);
        recorder.cacheFreed(cleanup, 128 * MIB);
        recorder.end(id, cleanup, RunStep.Outcome.DONE, null);
        return id;
    }

    private static long seedFailedUpdate(final UpdateDirectory runs, final RunRecorder recorder, final Actor admin) {
        final UpdateRequest run = runs.record(
                new StewardRequest.Update(false),
                List.of(Topology.HUNGER_GAMES),
                admin,
                UpdateStatus.FAILED,
                Duration.ofMinutes(1).plusSeconds(42));
        final long id = run.id();

        final long resolve = recorder.begin(id, RunStep.Kind.RESOLVE, null);
        recorder.change(resolve, Topology.HUNGER_GAMES, "0.74.0", "0.74.1", RunStep.Image.PULLED);
        recorder.end(id, resolve, RunStep.Outcome.DONE, null);

        final long install = recorder.begin(id, RunStep.Kind.INSTALL, Topology.HUNGER_GAMES);
        recorder.change(install, Topology.HUNGER_GAMES, "0.74.0", "0.74.1", RunStep.Image.PULLED);
        recorder.end(id, install, RunStep.Outcome.DONE, null);

        final long verify = recorder.begin(id, RunStep.Kind.VERIFY, Topology.HUNGER_GAMES);
        recorder.refusal(verify, "container exited with status 137 during startup health check");
        recorder.end(id, verify, RunStep.Outcome.FAILED, RunStep.Reason.NOT_HEALTHY);
        return id;
    }

    private static long seedCompletedBackup(
            final UpdateDirectory runs, final RunRecorder recorder, final Instant dumpAt) {
        final UpdateRequest run = runs.record(
                new StewardRequest.Backup(),
                List.of(),
                Actor.STEWARD,
                UpdateStatus.DONE,
                Duration.ofMinutes(2).plusSeconds(14));
        final long id = run.id();

        final long room = recorder.begin(id, RunStep.Kind.ROOM_CHECK, null);
        recorder.room(room, 5_120 * MIB, 72_800 * MIB);
        recorder.end(id, room, RunStep.Outcome.DONE, null);

        final long dump = recorder.begin(id, RunStep.Kind.DUMP_DATABASE, null);
        recorder.archive(
                dump,
                "database",
                "nordtal-" + STAMP.format(dumpAt) + ".dump",
                26_892_558L,
                Duration.ofSeconds(6),
                true);
        recorder.end(id, dump, RunStep.Outcome.DONE, null);

        final long saveSmp = recorder.begin(id, RunStep.Kind.SAVE_VOLUME, Topology.SMP);
        recorder.archive(
                saveSmp,
                "s2_mc-smp",
                "nordtal-s2_mc-smp-" + STAMP.format(dumpAt.plusSeconds(74)) + ".tar.zst",
                4_561_760_232L,
                Duration.ofSeconds(10),
                true);
        recorder.archive(
                saveSmp,
                "s2_mc-smp-plugins",
                "nordtal-s2_mc-smp-plugins-" + STAMP.format(dumpAt.plusSeconds(87)) + ".tar.zst",
                48_920_694L,
                Duration.ofSeconds(2),
                true);
        recorder.end(id, saveSmp, RunStep.Outcome.DONE, null);

        final long saveHg = recorder.begin(id, RunStep.Kind.SAVE_VOLUME, Topology.HUNGER_GAMES);
        archiveVolume(recorder, saveHg, "s2_mc-hunger-games", dumpAt.plusSeconds(87), 379_662_880L, 3);
        archiveVolume(recorder, saveHg, "s2_mc-hunger-games-plugins", dumpAt.plusSeconds(88), 5_055_659L, 1);
        recorder.end(id, saveHg, RunStep.Outcome.DONE, null);

        final long offsite = recorder.begin(id, RunStep.Kind.OFFSITE_COPY, null);
        recorder.offsite(offsite, "9a4f2c1e", 184 * MIB);
        recorder.end(id, offsite, RunStep.Outcome.DONE, null);
        return id;
    }

    private static void archiveVolume(
            final RunRecorder recorder,
            final long step,
            final String volume,
            final Instant at,
            final long bytes,
            final long seconds) {
        recorder.archive(
                step,
                volume,
                "nordtal-" + volume + "-" + STAMP.format(at) + ".tar.zst",
                bytes,
                Duration.ofSeconds(seconds),
                true);
    }

    private static long seedFailedBackup(final UpdateDirectory runs, final RunRecorder recorder) {
        final UpdateRequest run = runs.record(
                new StewardRequest.Backup(), List.of(), Actor.STEWARD, UpdateStatus.FAILED, Duration.ofSeconds(38));
        final long id = run.id();

        final long room = recorder.begin(id, RunStep.Kind.ROOM_CHECK, null);
        recorder.room(room, 5_120 * MIB, 71_400 * MIB);
        recorder.end(id, room, RunStep.Outcome.DONE, null);

        final long dump = recorder.begin(id, RunStep.Kind.DUMP_DATABASE, null);
        recorder.refusal(dump, "pg_dump: connection to server failed: timeout expired");
        recorder.end(id, dump, RunStep.Outcome.FAILED, RunStep.Reason.TOOL_FAILED, 1);
        return id;
    }

    private static void shiftRunTimes(final DataSource owner, final long runId, final Instant startedAt)
            throws SQLException {
        final Timestamp started = Timestamp.from(startedAt);
        final Timestamp finished = Timestamp.from(startedAt.plusSeconds(95));
        try (Connection connection = owner.getConnection();
                PreparedStatement runStmt = connection.prepareStatement(
                        "UPDATE steward_inbox SET requested = ?, scheduled_for = ?, started = ?, finished = ? WHERE id = ?");
                PreparedStatement stepStmt =
                        connection.prepareStatement("UPDATE run_step SET started = ?, finished = ? WHERE run = ?")) {
            runStmt.setTimestamp(1, started);
            runStmt.setTimestamp(2, started);
            runStmt.setTimestamp(3, started);
            runStmt.setTimestamp(4, finished);
            runStmt.setLong(5, runId);
            runStmt.executeUpdate();
            stepStmt.setTimestamp(1, started);
            stepStmt.setTimestamp(2, finished);
            stepStmt.setLong(3, runId);
            stepStmt.executeUpdate();
        }
    }

    /** Seeds 6 hours of host and service metric samples so Overview and Service charts render live curves. */
    static void seedMetrics(final TestDatabase postgres, final Instant now) {
        final MetricDirectory metrics = MetricDirectory.using(postgres.dataSourceAs(DatabaseRole.STEWARD));
        final List<MetricSample> samples = new java.util.ArrayList<>();
        final Instant base = now.minus(Duration.ofHours(6));
        for (int i = 0; i <= 36; i++) {
            final Instant at = base.plus(Duration.ofMinutes(i * 10L));
            final double wave = Math.sin(i * 0.45);
            samples.add(new MetricSample("host", Metric.CPU_PERCENT, at, 11.5 + wave * 4.2));
            samples.add(
                    new MetricSample("host", Metric.MEMORY_USED_BYTES, at, 10_400_000_000.0 + wave * 350_000_000.0));
            samples.add(new MetricSample("host", Metric.LOAD1, at, 0.72 + wave * 0.18));
            samples.add(new MetricSample("host", Metric.DISK_USED_BYTES, at, 135_100_000_000.0 + i * 2_000_000.0));
            samples.add(new MetricSample(Topology.SMP, Metric.CPU_PERCENT, at, 3.1 + wave * 1.4));
            samples.add(new MetricSample(Topology.SMP, Metric.MEMORY_BYTES, at, (2860.0 + wave * 120.0) * MIB));
            samples.add(new MetricSample(Topology.LIMBO, Metric.CPU_PERCENT, at, 2.0 + wave * 0.4));
            samples.add(new MetricSample(Topology.LIMBO, Metric.MEMORY_BYTES, at, (980.0 + wave * 20.0) * MIB));
            samples.add(new MetricSample(Topology.PROXY, Metric.CPU_PERCENT, at, 1.2 + wave * 0.3));
            samples.add(new MetricSample(Topology.PROXY, Metric.MEMORY_BYTES, at, (760.0 + wave * 18.0) * MIB));
            samples.add(new MetricSample(Topology.DISCORD_BOT, Metric.CPU_PERCENT, at, 0.15 + wave * 0.05));
            samples.add(new MetricSample(Topology.DISCORD_BOT, Metric.MEMORY_BYTES, at, (242.0 + wave * 8.0) * MIB));
            samples.add(new MetricSample("steward", Metric.CPU_PERCENT, at, 1.9 + wave * 0.4));
            samples.add(new MetricSample("steward", Metric.MEMORY_BYTES, at, (575.0 + wave * 12.0) * MIB));
        }
        metrics.record(samples);
    }
}
