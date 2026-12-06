package eu.nordtal.season.stewardagent.backup;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.Retention;
import eu.nordtal.season.internalapi.agent.SnapshotResult;
import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import eu.nordtal.season.stewardagent.run.Snapshots;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Copies the newest finished archive of every series into an encrypted restic repository on Google Drive.
 * Writes an offsite mark only after verifying the archive's presence and size in the destination snapshot receipt.
 */
public final class OffsiteCopy {

    private static final Logger log = LoggerFactory.getLogger(OffsiteCopy.class);

    /** The directory inside the backups that holds one mark per archive the repository has. */
    public static final String MARKS = "offsite";

    /** The rclone remote that the repository lives on. */
    static final String REMOTE = "gdrive";

    /** The time for a first copy of every world over a slow uplink. A run holds the inbox that long. */
    private static final Duration PATIENCE = Duration.ofHours(2);

    /** restic's exit status for a repository that does not exist yet. */
    private static final int NO_REPOSITORY = 10;

    /** restic's exit status when a snapshot was created with some unreadable source files. */
    private static final int PARTIAL_BACKUP = 3;

    /** Where the copies go, as steward names it. */
    public interface Destination {

        /** No destination, so nothing is copied. */
        Destination NONE = new Destination() {
            @Override
            public Optional<BackupDestinationWire.Credentials> credentials() {
                return Optional.empty();
            }

            @Override
            public void report(final BackupDestinationWire.Report outcome) {}
        };

        /** Returns the account and repository of the next copy, or nothing while the stack copies nowhere. */
        Optional<BackupDestinationWire.Credentials> credentials() throws IOException;

        /** Tells steward how a copy went. A failed report is logged and never fails the copy. */
        void report(BackupDestinationWire.Report outcome);
    }

    /** Executes restic commands against the destination repository; replaceable in tests. */
    interface ResticRunner {

        Pipeline.Result run(
                BackupDestinationWire.Credentials credentials, Path config, @Nullable Path stdout, String... arguments)
                throws IOException, InterruptedException;
    }

    private final Path backups;
    private final Destination destination;
    private final String tag;
    private final Clock clock;
    private final ResticRunner runner;

    /**
     * @param tag the host and tag of the snapshots, so one repository can hold several deployments
     */
    public OffsiteCopy(final Path backups, final Destination destination, final String tag, final Clock clock) {
        this(backups, destination, tag, clock, Restic::execute);
    }

    OffsiteCopy(
            final Path backups,
            final Destination destination,
            final String tag,
            final Clock clock,
            final ResticRunner runner) {
        this.backups = Objects.requireNonNull(backups, "backups");
        this.destination = Objects.requireNonNull(destination, "destination");
        this.tag = Objects.requireNonNull(tag, "tag");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.runner = Objects.requireNonNull(runner, "runner");
    }

    /**
     * Copies the newest finished archive of every series, verifies the destination receipt, and prunes retention.
     *
     * @return empty when steward names no destination
     */
    public Optional<SnapshotResult> copy(final Retention policy) {
        final long startedAt = System.nanoTime();
        final Optional<BackupDestinationWire.Credentials> credentials;
        try {
            credentials = destination.credentials();
        } catch (final IOException unread) {
            return Optional.of(failed(startedAt, "steward did not name the destination: " + unread.getMessage()));
        }
        if (credentials.isEmpty()) {
            return Optional.empty();
        }
        final SnapshotResult result = copyTo(credentials.get(), policy, startedAt);
        destination.report(new BackupDestinationWire.Report(
                credentials.get().accountId(),
                result.ok(),
                result.ok() ? clock.instant() : null,
                result.file(),
                result.ok() ? result.bytes() : null,
                result.message()));
        return Optional.of(result);
    }

    private SnapshotResult copyTo(
            final BackupDestinationWire.Credentials credentials, final Retention policy, final long startedAt) {
        final List<Path> newest = newestOfEverySeries();
        if (newest.isEmpty()) {
            return failed(startedAt, "no finished archive");
        }
        final Path config;
        try {
            config = RcloneConfig.write(credentials);
        } catch (final IOException | IllegalArgumentException unwritten) {
            return failed(startedAt, "the rclone config was not written: " + unwritten.getMessage());
        }
        try {
            return executeCopy(new Restic(credentials, config, tag, runner), newest, policy, startedAt);
        } catch (final IOException failure) {
            return failed(startedAt, failure.toString());
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return failed(startedAt, "interrupted");
        } finally {
            RcloneConfig.delete(config);
        }
    }

    private SnapshotResult executeCopy(
            final Restic restic, final List<Path> newest, final Retention policy, final long startedAt)
            throws IOException, InterruptedException {
        final Optional<String> unopened = restic.open();
        if (unopened.isPresent()) {
            return failed(startedAt, unopened.get());
        }
        final BackupOutput output = runBackup(restic, newest);
        if (output.summary().isEmpty()) {
            return failed(startedAt, output.failureMessage());
        }
        final Summary summary = output.summary().get();
        final Optional<Map<String, Long>> receipt = verifyDestinationReceipt(restic, summary.snapshot());
        if (receipt.isEmpty()) {
            return failed(startedAt, "the destination did not confirm snapshot " + summary.snapshot());
        }
        final List<Path> verified = new ArrayList<>();
        final List<String> missing = new ArrayList<>();
        for (final Path file : newest) {
            final String name = file.getFileName().toString();
            final Long expectedSize = receipt.get().get(name);
            if (expectedSize != null && Files.isRegularFile(file) && expectedSize == Files.size(file)) {
                verified.add(file);
            } else {
                missing.add(name);
            }
        }
        if (!verified.isEmpty()) {
            mark(verified, summary.snapshot());
        }
        if (!missing.isEmpty() || output.partial()) {
            return failed(
                    startedAt,
                    "partial offsite copy: verified " + verified.size() + " of " + newest.size()
                            + " archive(s) in snapshot " + summary.snapshot()
                            + (missing.isEmpty() ? "" : ", missing " + String.join(", ", missing)));
        }
        final Pipeline.Result forgot = restic.forget(policy);
        if (forgot.failed()) {
            return failed(startedAt, "the copy is there, and applying the retention failed: " + forgot.describe());
        }
        return SnapshotResult.saved(Snapshots.OFFSITE, summary.added(), since(startedAt), summary.snapshot());
    }

    private static BackupOutput runBackup(final Restic restic, final List<Path> newest)
            throws IOException, InterruptedException {
        final List<String> backup = new ArrayList<>(
                List.of("backup", "--host", restic.tag(), "--tag", restic.tag(), "--no-scan", "--json"));
        newest.forEach(file -> backup.add(file.toString()));
        final Path said = Files.createTempFile("restic-backup-", ".json");
        try {
            final Pipeline.Result copied = restic.run(said, backup.toArray(String[]::new));
            final boolean partialExit = copied.exitCodes().equals(List.of(PARTIAL_BACKUP));
            if (copied.failed() && !partialExit) {
                return new BackupOutput(Optional.empty(), false, "the copy failed: " + copied.describe());
            }
            final Optional<Summary> summary = summary(Files.readAllLines(said));
            if (summary.isEmpty()) {
                return new BackupOutput(Optional.empty(), partialExit, "the copy made no snapshot");
            }
            return new BackupOutput(summary, partialExit, "");
        } finally {
            Files.deleteIfExists(said);
        }
    }

    /** Queries the destination repository for the files and sizes actually recorded in {@code snapshot}. */
    private static Optional<Map<String, Long>> verifyDestinationReceipt(final Restic restic, final String snapshot)
            throws IOException, InterruptedException {
        final Path listed = Files.createTempFile("restic-ls-", ".json");
        try {
            final Pipeline.Result result = restic.run(listed, "ls", "--json", snapshot);
            if (result.failed()) {
                return Optional.empty();
            }
            return parseReceipt(Files.readAllLines(listed));
        } finally {
            Files.deleteIfExists(listed);
        }
    }

    /** Parses {@code restic ls --json} output into a filename-to-size receipt map. */
    static Optional<Map<String, Long>> parseReceipt(final List<String> lines) {
        final Map<String, Long> files = new LinkedHashMap<>();
        boolean sawSnapshot = false;
        for (final String line : lines) {
            if (!line.startsWith("{")) {
                continue;
            }
            final JsonObject message;
            try {
                message = Json.decode(line, JsonObject.class);
            } catch (final JsonParseException malformed) {
                return Optional.empty();
            }
            final String messageType = text(message, "message_type");
            final String kind = messageType != null ? messageType : text(message, "struct_type");
            if ("snapshot".equals(kind)) {
                sawSnapshot = true;
            } else if ("node".equals(kind) && "file".equals(text(message, "type"))) {
                final String name = text(message, "name");
                final JsonElement size = message.get("size");
                if (name != null
                        && size != null
                        && size.isJsonPrimitive()
                        && size.getAsJsonPrimitive().isNumber()) {
                    files.put(name, size.getAsLong());
                }
            }
        }
        return sawSnapshot || !files.isEmpty() ? Optional.of(Map.copyOf(files)) : Optional.empty();
    }

    private record BackupOutput(Optional<Summary> summary, boolean partial, String failureMessage) {}

    /** The snapshot of a backup and the bytes it added to the repository. */
    record Summary(String snapshot, long added) {}

    /** The summary among the lines of {@code restic backup --json}, empty when it made no snapshot. */
    static Optional<Summary> summary(final List<String> lines) {
        for (final String line : lines.reversed()) {
            if (!line.startsWith("{")) {
                continue;
            }
            final JsonObject message = Json.decode(line, JsonObject.class);
            if ("summary".equals(text(message, "message_type")) && message.has("snapshot_id")) {
                final JsonElement packed = message.get("data_added_packed");
                final long added = (packed == null ? message.get("data_added") : packed).getAsLong();
                return Optional.of(new Summary(message.get("snapshot_id").getAsString(), added));
            }
        }
        return Optional.empty();
    }

    private static @Nullable String text(final JsonObject message, final String field) {
        final JsonElement value = message.get(field);
        return value == null || !value.isJsonPrimitive() ? null : value.getAsString();
    }

    static boolean isCopied(final Path backups, final String archive) {
        return Files.isRegularFile(backups.resolve(MARKS).resolve(archive));
    }

    /** Reads offsite mark status strictly, failing the scan if the mark exists but cannot be read. */
    static boolean isCopiedStrict(final Path backups, final String archive) throws BackupStorageUnavailableException {
        final Path mark = backups.resolve(MARKS).resolve(archive);
        if (!Files.exists(mark)) {
            return false;
        }
        if (!Files.isRegularFile(mark) || !Files.isReadable(mark)) {
            throw new BackupStorageUnavailableException("Offsite receipt metadata is unreadable: " + archive);
        }
        return true;
    }

    /** Returns the newest finished archive of every series, oldest series first. */
    List<Path> newestOfEverySeries() {
        final Map<String, Path> newest = new LinkedHashMap<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(backups)) {
            for (final Path entry : entries) {
                final String name = entry.getFileName().toString();
                if (!Files.isRegularFile(entry) || !TarSnapshots.isFinishedArchive(name)) {
                    continue;
                }
                TarSnapshots.restoresInto(name)
                        .ifPresent(series -> newest.merge(
                                series,
                                entry,
                                (one, two) -> one.getFileName()
                                                        .toString()
                                                        .compareTo(two.getFileName()
                                                                .toString())
                                                > 0
                                        ? one
                                        : two));
            }
        } catch (final IOException unreadable) {
            log.warn("backups not listed: dir={}", backups, unreadable);
            return List.of();
        }
        return newest.values().stream()
                .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                .toList();
    }

    /** Marks verified archives atomically with their snapshot receipt and drops marks whose local archive is gone. */
    private void mark(final List<Path> copied, final String snapshot) throws IOException {
        final Path marks = Files.createDirectories(backups.resolve(MARKS));
        for (final Path file : copied) {
            final String name = file.getFileName().toString();
            final Path mark = marks.resolve(name);
            final Path staged = Files.createTempFile(marks, ".receipt-", ".tmp");
            try {
                final JsonObject receipt = new JsonObject();
                receipt.addProperty("snapshot", snapshot);
                receipt.addProperty("bytes", Files.size(file));
                Files.writeString(staged, receipt.toString(), StandardCharsets.UTF_8);
                Files.move(staged, mark, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(staged);
            }
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(marks)) {
            for (final Path mark : entries) {
                if (!Files.exists(backups.resolve(mark.getFileName().toString()))) {
                    Files.deleteIfExists(mark);
                }
            }
        }
    }

    private static SnapshotResult failed(final long startedAt, final String why) {
        log.warn("offsite copy failed: cause={}", why);
        return SnapshotResult.failed(Snapshots.OFFSITE, since(startedAt), why);
    }

    private static Duration since(final long startedAtNanos) {
        return Duration.ofNanos(System.nanoTime() - startedAtNanos);
    }

    /** One restic command against the repository. The password is in the environment, never on the command line. */
    private record Restic(BackupDestinationWire.Credentials credentials, Path config, String tag, ResticRunner runner) {

        /** Creates the repository on the first copy; the reason when it neither answers nor could be created. */
        Optional<String> open() throws IOException, InterruptedException {
            final Pipeline.Result found = run("cat", "config");
            if (!found.exitCodes().equals(List.of(NO_REPOSITORY))) {
                return found.failed()
                        ? Optional.of("the repository did not answer: " + found.describe())
                        : Optional.empty();
            }
            log.info(
                    "offsite repository creation started: account=\"{}\" folder={}",
                    credentials.email(),
                    credentials.subpath());
            final Pipeline.Result created = run("init");
            return created.failed()
                    ? Optional.of("creating the repository failed: " + created.describe())
                    : Optional.empty();
        }

        /** Forgets and prunes what the policy no longer keeps of this deployment's snapshots. */
        Pipeline.Result forget(final Retention policy) throws IOException, InterruptedException {
            // Every snapshot names other files, so grouping by paths would keep each one forever.
            return run(
                    "forget",
                    "--host",
                    tag,
                    "--tag",
                    tag,
                    "--group-by",
                    "host,tags",
                    "--keep-daily",
                    String.valueOf(policy.daily()),
                    "--keep-weekly",
                    String.valueOf(policy.weekly()),
                    "--keep-monthly",
                    String.valueOf(policy.monthly()),
                    "--prune");
        }

        Pipeline.Result run(final String... arguments) throws IOException, InterruptedException {
            return run(null, arguments);
        }

        Pipeline.Result run(final @Nullable Path stdout, final String... arguments)
                throws IOException, InterruptedException {
            return runner.run(credentials, config, stdout, arguments);
        }

        static Pipeline.Result execute(
                final BackupDestinationWire.Credentials credentials,
                final Path config,
                final @Nullable Path stdout,
                final String... arguments)
                throws IOException, InterruptedException {
            final List<String> command = new ArrayList<>(List.of("restic", "--retry-lock", "10m"));
            command.addAll(List.of(arguments));
            return Pipeline.run(
                    PATIENCE,
                    stdout,
                    Map.of(
                            "RESTIC_REPOSITORY",
                            "rclone:" + REMOTE + ":" + credentials.subpath(),
                            "RESTIC_PASSWORD",
                            credentials.resticPassword(),
                            "RCLONE_CONFIG",
                            config.toString()),
                    List.of(command));
        }
    }
}
