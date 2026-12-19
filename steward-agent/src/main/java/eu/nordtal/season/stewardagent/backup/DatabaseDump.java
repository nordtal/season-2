package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.database.update.ByteSize;
import eu.nordtal.season.internalapi.agent.SnapshotResult;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerException;
import eu.nordtal.season.stewardagent.run.Snapshots;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The database dump, by {@code pg_dump} inside the postgres container, into a directory both mount.
 *
 * Written as a partial, verified, then renamed, so a torn file never looks like a dump.
 */
public final class DatabaseDump {

    private static final Logger log = LoggerFactory.getLogger(DatabaseDump.class);

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    /** Default budget for a dump or restore when the caller supplies none. */
    static final Duration DEFAULT_DEADLINE = Duration.ofMinutes(30);

    /** The database compose.yml creates, which a dump is named after and a restore is confirmed by. */
    static final String DATABASE_NAME = "nordtal";

    /** {@code nordtal-<stamp>.dump}, in two halves, so {@link TarSnapshots#prune} can match what this writes. */
    static final String PREFIX = DATABASE_NAME + "-";

    static final String SUFFIX = ".dump";

    private final Docker docker;
    private final String project;
    private final String directory;
    private final Clock clock;

    public DatabaseDump(final Docker docker, final String project, final String directory, final Clock clock) {
        this.docker = docker;
        this.project = project;
        this.directory = directory;
        this.clock = clock;
    }

    /**
     * Dumps the database one service runs, logged in as {@code role}, within the default deadline.
     *
     * @param service the compose service running PostgreSQL, normally {@code postgres}
     * @param role the backup role, which reads everything and changes nothing
     */
    public SnapshotResult save(final String service, final String role) {
        return save(service, role, DEFAULT_DEADLINE);
    }

    /**
     * Dumps the database one service runs, logged in as {@code role}, within {@code deadline}.
     */
    public SnapshotResult save(final String service, final String role, final Duration deadline) {
        final Instant started = clock.instant();
        final String containerId;
        try {
            containerId = docker.running(project, service).orElse(null);
        } catch (final DockerException e) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "could not ask docker which container runs " + service + ": " + e.getMessage());
        }
        if (containerId == null) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "no running container for " + service + ", so there is nothing to dump. The "
                            + "database being down is the reason, not a detail of the backup.");
        }

        final String base = PREFIX + STAMP.format(started) + SUFFIX;
        final String finalPath = directory + "/" + base;
        final String partialPath = finalPath + ".partial";

        final SnapshotResult failure = prepareDirectory(containerId, started);
        if (failure != null) {
            return failure;
        }
        return dumpAndVerify(containerId, role, finalPath, partialPath, started, deadline);
    }

    /**
     * Replaces the database with a dump in the same directory, in one transaction, within the default deadline.
     */
    public SnapshotResult restore(final String service, final String dump) {
        return restore(service, dump, DEFAULT_DEADLINE);
    }

    /**
     * Replaces the database with a dump in the same directory, in one transaction, within {@code deadline}.
     *
     * The schema is dropped first, because a table of a later migration is in no dump and would stay.
     */
    public SnapshotResult restore(final String service, final String dump, final Duration deadline) {
        final Instant started = clock.instant();
        final String containerId;
        try {
            containerId = docker.running(project, service).orElse(null);
        } catch (final DockerException e) {
            return SnapshotResult.failed(Snapshots.DATABASE, took(started), "could not ask docker: " + e.getMessage());
        }
        if (containerId == null) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE, took(started), "no running container for " + service + " to restore into");
        }
        final String path = directory + "/" + dump;
        final String appName = "nordtal-restore-" + shortToken();
        final String pidFile = "/tmp/" + appName + ".pid";
        try {
            final Docker.ExecResult listed = run(
                    containerId,
                    "echo $$ > " + quote(pidFile) + "; exec pg_restore --list " + quote(path) + " > /dev/null",
                    deadline);
            if (!listed.ok()) {
                return SnapshotResult.failed(
                        Snapshots.DATABASE,
                        took(started),
                        dump + " is not a readable dump, so the database was not touched: "
                                + firstLine(listed.output()));
            }
            // The owner over the trusted socket; a lock held elsewhere fails it. Prism's schema goes too.
            final Docker.ExecResult restored = run(containerId, restoreScript(path, appName, pidFile), deadline);
            if (!restored.ok()) {
                return SnapshotResult.failed(
                        Snapshots.DATABASE,
                        took(started),
                        "the restore was rolled back, so the database is as it was: " + errorLine(restored.output()));
            }
            log.info("database restored: file={}", dump);
        } catch (final DockerException failure) {
            cancelOperation(containerId, appName, pidFile);
            return SnapshotResult.failed(
                    Snapshots.DATABASE, took(started), "database restore failed: " + failure.getMessage());
        } finally {
            removeQuietly(containerId, pidFile);
        }
        return SnapshotResult.saved(
                Snapshots.DATABASE, Math.max(0, sizeOfQuietly(containerId, path)), took(started), path);
    }

    private static String restoreScript(final String path, final String appName, final String pidFile) {
        return "set -o pipefail; echo $$ > "
                + quote(pidFile)
                + "; { printf '%s\\n' 'DROP SCHEMA IF EXISTS prism CASCADE;'"
                + " 'DROP SCHEMA public CASCADE;' 'CREATE SCHEMA public AUTHORIZATION pg_database_owner;';"
                + " pg_restore --file=- "
                + quote(path)
                + "; } | PGAPPNAME="
                + quote(appName)
                + " PGOPTIONS='-c lock_timeout=60s -c client_min_messages=warning'"
                + " psql -X -q -o /dev/null -v ON_ERROR_STOP=1"
                + " --single-transaction -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" 2>&1";
    }

    // As root, before the dump: pg_dump runs as `postgres` and the volume's root belongs to root.
    private @Nullable SnapshotResult prepareDirectory(final String containerId, final Instant started) {
        final Docker.ExecResult prepared;
        try {
            prepared = docker.exec(
                    containerId,
                    List.of("sh", "-c", "mkdir -p " + quote(directory) + " && chown postgres " + quote(directory)),
                    null);
        } catch (final DockerException failure) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "could not prepare " + directory + " in postgres container: " + failure.getMessage());
        }
        if (!prepared.ok()) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "could not hand " + directory + " to the postgres user, so pg_dump would not"
                            + " have been able to write there: " + firstLine(prepared.output()));
        }
        return null;
    }

    private SnapshotResult dumpAndVerify(
            final String containerId,
            final String role,
            final String finalPath,
            final String partialPath,
            final Instant started,
            final Duration deadline) {
        final String appName = "nordtal-dump-" + shortToken();
        final String pidFile = "/tmp/" + appName + ".pid";
        boolean completed = false;
        try {
            // One {@code sh -c} per step, so a failure names the step.
            final Docker.ExecResult dumped = run(
                    containerId,
                    "echo $$ > "
                            + quote(pidFile)
                            + "; exec env PGAPPNAME="
                            + quote(appName)
                            + " pg_dump --format=custom --compress=9 --file="
                            + quote(partialPath)
                            + " -U "
                            + quote(role)
                            + " -d \"$POSTGRES_DB\"",
                    deadline);
            if (!dumped.ok()) {
                return SnapshotResult.failed(
                        Snapshots.DATABASE,
                        took(started),
                        "pg_dump exited " + dumped.exitCode() + ": " + firstLine(dumped.output()));
            }
            final SnapshotResult result =
                    verifyAndRename(containerId, finalPath, partialPath, pidFile, started, deadline);
            completed = result.ok();
            return result;
        } catch (final DockerException failure) {
            cancelOperation(containerId, appName, pidFile);
            return SnapshotResult.failed(
                    Snapshots.DATABASE, took(started), "database dump failed: " + failure.getMessage());
        } finally {
            removeQuietly(containerId, pidFile);
            if (!completed) {
                removeQuietly(containerId, partialPath);
            }
        }
    }

    private SnapshotResult verifyAndRename(
            final String containerId,
            final String finalPath,
            final String partialPath,
            final String pidFile,
            final Instant started,
            final Duration deadline) {
        // Reading the table of contents back catches a truncated file.
        final Docker.ExecResult listed = run(
                containerId,
                "echo $$ > " + quote(pidFile) + "; exec pg_restore --list " + quote(partialPath) + " > /dev/null",
                deadline);
        if (!listed.ok()) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "the dump is not a readable archive (pg_restore --list exited " + listed.exitCode()
                            + "), discarded rather than kept");
        }

        final long bytes = sizeOf(containerId, partialPath);
        if (bytes <= 0) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "pg_dump wrote an empty file and reported success. Nothing was saved.");
        }

        final Docker.ExecResult renamed = run(containerId, "mv " + quote(partialPath) + " " + quote(finalPath));
        if (!renamed.ok()) {
            return SnapshotResult.failed(
                    Snapshots.DATABASE,
                    took(started),
                    "the dump was written and verified but could not be named: " + firstLine(renamed.output()));
        }

        log.info("database dumped: file={} size={}", finalPath, ByteSize.of(bytes));
        return SnapshotResult.saved(Snapshots.DATABASE, bytes, took(started), finalPath);
    }

    // The official image trusts the local socket only for {@code postgres}.
    private Docker.ExecResult run(final String containerId, final String script) {
        return docker.exec(containerId, List.of("sh", "-c", script), "postgres");
    }

    private Docker.ExecResult run(final String containerId, final String script, final Duration deadline) {
        return docker.exec(containerId, List.of("sh", "-c", script), "postgres", deadline);
    }

    private void cancelOperation(final String containerId, final String appName, final String pidFile) {
        try {
            run(
                    containerId,
                    "psql -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" -Atc"
                            + " \"SELECT pg_terminate_backend(pid) FROM pg_stat_activity"
                            + " WHERE application_name = '"
                            + appName
                            + "' AND pid <> pg_backend_pid()\"");
        } catch (final DockerException failed) {
            log.warn("postgres backend cancel failed: app={} cause={}", appName, failed.getMessage());
        }
        try {
            run(
                    containerId,
                    "if [ -f "
                            + quote(pidFile)
                            + " ]; then pid=$(cat "
                            + quote(pidFile)
                            + "); kill -TERM -\"$pid\" 2>/dev/null || true;"
                            + " pkill -TERM -P \"$pid\" 2>/dev/null || true;"
                            + " kill -TERM \"$pid\" 2>/dev/null || true; fi");
        } catch (final DockerException failed) {
            log.warn("postgres exec process cancel failed: pidFile={} cause={}", pidFile, failed.getMessage());
        }
    }

    private long sizeOfQuietly(final String containerId, final String path) {
        try {
            return sizeOf(containerId, path);
        } catch (final DockerException failed) {
            log.warn("could not read restored dump size: file={} cause={}", path, failed.getMessage());
            return 0;
        }
    }

    private long sizeOf(final String containerId, final String path) {
        final Docker.ExecResult stat = run(containerId, "stat -c %s " + quote(path));
        if (!stat.ok()) {
            return -1;
        }
        try {
            return Long.parseLong(stat.output().strip());
        } catch (final NumberFormatException e) {
            return -1;
        }
    }

    private void removeQuietly(final String containerId, final String path) {
        try {
            final Docker.ExecResult removed = run(containerId, "rm -f " + quote(path));
            if (!removed.ok()) {
                log.warn("temporary dump file not removed: file={} cause={}", path, firstLine(removed.output()));
            }
        } catch (final DockerException failed) {
            log.warn("temporary dump file not removed: file={} cause={}", path, failed.getMessage());
        }
    }

    private static String shortToken() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private Duration took(final Instant started) {
        return Duration.between(started, clock.instant());
    }

    /** Quotes a path in single quotes. The paths are ours, not user input. */
    private static String quote(final String path) {
        return "'" + path.replace("'", "'\\''") + "'";
    }

    /** Returns the line psql stopped on, which an earlier warning would hide. */
    private static String errorLine(final String output) {
        return output.lines()
                .filter(line -> line.startsWith("ERROR:") || line.startsWith("FATAL:"))
                .findFirst()
                .orElseGet(() -> firstLine(output));
    }

    private static String firstLine(final String output) {
        final String stripped = output.strip();
        final int newline = stripped.indexOf('\n');
        return newline < 0 ? stripped : stripped.substring(0, newline);
    }
}
