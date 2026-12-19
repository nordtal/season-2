package eu.nordtal.season.stewardagent.backup;

import com.google.gson.JsonArray;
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
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Encrypts the newest finished archive of every series with age and copies it into a timestamped Drive folder.
 * Verifies every uploaded file via {@code rclone lsjson} before writing local offsite marks or pruning retention.
 */
public final class OffsiteCopy {

    private static final Logger log = LoggerFactory.getLogger(OffsiteCopy.class);

    /** The directory inside the backups that holds one mark per verified offsite archive. */
    public static final String MARKS = "offsite";

    /** The directory inside the backups volume where encrypted archives are staged before upload. */
    public static final String STAGING = ".staging";

    /** The rclone remote that the backup folder lives on. */
    static final String REMOTE = "gdrive";

    /** The time for a copy of every world over a slow uplink. A run holds the inbox that long. */
    private static final Duration PATIENCE = Duration.ofHours(2);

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

        /** Returns the account and age recipient of the next copy, or nothing while the stack copies nowhere. */
        Optional<BackupDestinationWire.Credentials> credentials() throws IOException;

        /** Tells steward how a copy went. A failed report is logged and never fails the copy. */
        void report(BackupDestinationWire.Report outcome);
    }

    /** Executes age and rclone commands; replaceable in tests. */
    interface ToolRunner {

        Pipeline.Result run(Map<String, String> environment, @Nullable Path stdout, List<String> command)
                throws IOException, InterruptedException;
    }

    /** Parsed entry from {@code rclone lsjson}. */
    record DriveEntry(String name, long size, String id, boolean isDir) {}

    private record CopyOutcome(SnapshotResult result, BackupDestinationWire.Report report) {}

    private final Path backups;
    private final Destination destination;
    private final Clock clock;
    private final ToolRunner runner;
    private final @Nullable LongSupplier usableSpace;

    public OffsiteCopy(final Path backups, final Destination destination, final Clock clock) {
        this(
                backups,
                destination,
                clock,
                (env, stdout, cmd) -> Pipeline.run(PATIENCE, stdout, env, List.of(cmd)),
                null);
    }

    OffsiteCopy(final Path backups, final Destination destination, final Clock clock, final ToolRunner runner) {
        this(backups, destination, clock, runner, null);
    }

    OffsiteCopy(
            final Path backups,
            final Destination destination,
            final Clock clock,
            final ToolRunner runner,
            final @Nullable LongSupplier usableSpace) {
        this.backups = Objects.requireNonNull(backups, "backups");
        this.destination = Objects.requireNonNull(destination, "destination");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.runner = Objects.requireNonNull(runner, "runner");
        this.usableSpace = usableSpace;
    }

    /** Removes leftover staging directories inside {@code backups/.staging} from interrupted runs. */
    public static void cleanStaleStaging(final Path backups) {
        final Path stagingRoot = backups.resolve(STAGING);
        if (!Files.isDirectory(stagingRoot)) {
            return;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(stagingRoot)) {
            for (final Path entry : entries) {
                deleteRecursively(entry);
            }
        } catch (final IOException unreadable) {
            log.warn("stale offsite staging not cleaned: dir={}", stagingRoot, unreadable);
        }
    }

    /**
     * Encrypts and copies the newest finished archive of every series, verifies Drive read-back, and prunes retention.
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
        final CopyOutcome outcome = copyTo(credentials.get(), policy, startedAt);
        destination.report(outcome.report());
        return Optional.of(outcome.result());
    }

    private CopyOutcome copyTo(
            final BackupDestinationWire.Credentials credentials, final Retention policy, final long startedAt) {
        final List<Path> newest = newestOfEverySeries();
        if (newest.isEmpty()) {
            return failedOutcome(credentials, startedAt, "no finished archive");
        }
        final String recipient = credentials.ageRecipient();
        if (recipient == null
                || recipient.isBlank()
                || !recipient.startsWith("age1")
                || recipient.chars().anyMatch(c -> c == '\n' || c == '\r')) {
            return failedOutcome(credentials, startedAt, "steward sent an invalid age recipient");
        }
        final Path config;
        try {
            config = RcloneConfig.write(credentials);
        } catch (final IOException | IllegalArgumentException unwritten) {
            return failedOutcome(
                    credentials, startedAt, "the rclone config was not written: " + unwritten.getMessage());
        }
        Path staging = null;
        try {
            cleanStaleStaging(backups);
            final Path stagingRoot = Files.createDirectories(backups.resolve(STAGING));
            staging = Files.createTempDirectory(
                    stagingRoot,
                    "age-upload-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            return executeCopy(credentials, config, staging, newest, policy, startedAt);
        } catch (final IOException failure) {
            return failedOutcome(credentials, startedAt, failure.toString());
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return failedOutcome(credentials, startedAt, "interrupted");
        } finally {
            deleteDirectory(staging);
            RcloneConfig.delete(config);
        }
    }

    private CopyOutcome executeCopy(
            final BackupDestinationWire.Credentials credentials,
            final Path config,
            final Path staging,
            final List<Path> newest,
            final Retention policy,
            final long startedAt)
            throws IOException, InterruptedException {
        final Map<String, String> env = Map.of("RCLONE_CONFIG", config.toString());
        final String runFolder = DriveRetention.formatRunFolder(clock.instant());
        final String runPath = BackupDestinationWire.STACK + "/" + runFolder;

        final Map<String, Long> expectedSizes = new LinkedHashMap<>();
        final Optional<String> uploadError =
                uploadArchives(credentials.ageRecipient(), env, staging, runPath, newest, expectedSizes);
        if (uploadError.isPresent()) {
            purgeBestEffort(env, runPath);
            return failedOutcome(credentials, startedAt, uploadError.get());
        }

        final Optional<VerifiedRun> verified = verifyRunFolder(env, runFolder, runPath, expectedSizes);
        if (verified.isEmpty()) {
            purgeBestEffort(env, runPath);
            return failedOutcome(credentials, startedAt, "Drive read-back verification failed for " + runPath);
        }

        final VerifiedRun run = verified.get();
        final Instant verifiedAt = clock.instant();
        final long totalBytes = run.files().stream()
                .mapToLong(BackupDestinationWire.VerifiedFile::bytes)
                .sum();
        mark(newest, runFolder, run.folderId(), run.files());

        final boolean legacyCleaned = cleanupLegacyRestic(env, credentials.legacyResticSubpath());
        final Optional<String> pruneError = pruneRetention(env, run.stackDirs(), policy, runFolder);
        if (pruneError.isPresent()) {
            final String why =
                    "the verified upload is in Drive, and applying the retention failed: " + pruneError.get();
            return new CopyOutcome(
                    failed(startedAt, why),
                    verifiedReport(
                            credentials, false, verifiedAt, runFolder, runPath, totalBytes, why, run, legacyCleaned));
        }
        return new CopyOutcome(
                SnapshotResult.saved(Snapshots.OFFSITE, totalBytes, since(startedAt), runFolder),
                verifiedReport(
                        credentials, true, verifiedAt, runFolder, runPath, totalBytes, null, run, legacyCleaned));
    }

    private static BackupDestinationWire.Report verifiedReport(
            final BackupDestinationWire.Credentials credentials,
            final boolean ok,
            final Instant verifiedAt,
            final String runFolder,
            final String runPath,
            final long totalBytes,
            final @Nullable String error,
            final VerifiedRun run,
            final boolean legacyCleaned) {
        return new BackupDestinationWire.Report(
                credentials.accountId(),
                ok,
                verifiedAt,
                runFolder,
                totalBytes,
                error,
                run.folderId(),
                runPath,
                verifiedAt,
                run.files(),
                legacyCleaned);
    }

    private record VerifiedRun(
            String folderId, List<BackupDestinationWire.VerifiedFile> files, List<DriveEntry> stackDirs) {}

    /** Upper bound for the encrypted staging size of an archive of {@code archiveBytes}, including age framing. */
    static long stagedBytes(final long archiveBytes) {
        if (archiveBytes <= 0) {
            return 0;
        }
        final long chunks = (archiveBytes + 65_535L) / 65_536L;
        return archiveBytes + 4096L + chunks * 16L;
    }

    private Optional<String> uploadArchives(
            final String recipient,
            final Map<String, String> env,
            final Path staging,
            final String runPath,
            final List<Path> newest,
            final Map<String, Long> expectedSizes)
            throws IOException, InterruptedException {
        for (final Path archive : newest) {
            final long archiveBytes = Files.size(archive);
            final long neededBytes = Math.max(4096L, stagedBytes(archiveBytes));
            final long availableBytes = usableStagingBytes(staging);
            if (availableBytes >= 0 && availableBytes < neededBytes) {
                return Optional.of("not enough free space in " + backups.resolve(STAGING) + " to stage "
                        + archive.getFileName() + " (" + neededBytes + " bytes needed, " + availableBytes
                        + " bytes usable)");
            }
            final String encryptedName = archive.getFileName().toString() + ".age";
            final Path staged = staging.resolve(encryptedName);
            try {
                final Pipeline.Result encrypted = runner.run(
                        Map.of(), null, List.of("age", "-r", recipient, "-o", staged.toString(), archive.toString()));
                if (encrypted.failed()) {
                    return Optional.of("encrypting " + archive.getFileName() + " failed: " + encrypted.describe());
                }
                final long encryptedBytes = Files.size(staged);
                final Pipeline.Result uploaded = runner.run(
                        env,
                        null,
                        List.of(
                                "rclone",
                                "copyto",
                                "--drive-use-trash=false",
                                staged.toString(),
                                REMOTE + ":" + runPath + "/" + encryptedName));
                if (uploaded.failed()) {
                    return Optional.of("uploading " + encryptedName + " failed: " + uploaded.describe());
                }
                expectedSizes.put(encryptedName, encryptedBytes);
            } finally {
                Files.deleteIfExists(staged);
            }
        }
        return Optional.empty();
    }

    private Optional<VerifiedRun> verifyRunFolder(
            final Map<String, String> env,
            final String runFolder,
            final String runPath,
            final Map<String, Long> expectedSizes)
            throws IOException, InterruptedException {
        final Optional<List<DriveEntry>> listedFiles = listDrive(env, "--files-only", REMOTE + ":" + runPath);
        if (listedFiles.isEmpty()) {
            return Optional.empty();
        }
        final Optional<List<BackupDestinationWire.VerifiedFile>> verified =
                verifyUploadedFiles(expectedSizes, listedFiles.get());
        if (verified.isEmpty()) {
            return Optional.empty();
        }
        final Optional<List<DriveEntry>> stackDirs =
                listDrive(env, "--dirs-only", REMOTE + ":" + BackupDestinationWire.STACK);
        if (stackDirs.isEmpty()) {
            return Optional.empty();
        }
        final Optional<String> folderId = stackDirs.get().stream()
                .filter(entry -> entry.name().equals(runFolder) && !entry.id().isBlank())
                .map(DriveEntry::id)
                .findFirst();
        return folderId.map(id -> new VerifiedRun(id, verified.get(), stackDirs.get()));
    }

    private Optional<List<DriveEntry>> listDrive(
            final Map<String, String> env, final String filterFlag, final String target)
            throws IOException, InterruptedException {
        final Path out = Files.createTempFile("rclone-lsjson-", ".json");
        try {
            final Pipeline.Result listed = runner.run(env, out, List.of("rclone", "lsjson", filterFlag, target));
            if (listed.failed()) {
                return Optional.empty();
            }
            return parseLsJson(Files.readString(out, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(out);
        }
    }

    static Optional<List<DriveEntry>> parseLsJson(final String json) {
        final JsonArray array;
        try {
            array = Json.decode(json, JsonArray.class);
        } catch (final JsonParseException malformed) {
            return Optional.empty();
        }
        if (array == null) {
            return Optional.empty();
        }
        final List<DriveEntry> entries = new ArrayList<>();
        for (final JsonElement element : array) {
            if (!element.isJsonObject()) {
                return Optional.empty();
            }
            final JsonObject obj = element.getAsJsonObject();
            final String name = text(obj, "Name");
            final String id = Objects.requireNonNullElse(text(obj, "ID"), "");
            final JsonElement sizeEl = obj.get("Size");
            final long size = sizeEl != null
                            && sizeEl.isJsonPrimitive()
                            && sizeEl.getAsJsonPrimitive().isNumber()
                    ? sizeEl.getAsLong()
                    : -1L;
            final JsonElement dirEl = obj.get("IsDir");
            final boolean isDir = dirEl != null && dirEl.isJsonPrimitive() && dirEl.getAsBoolean();
            if (name != null) {
                entries.add(new DriveEntry(name, size, id, isDir));
            }
        }
        return Optional.of(List.copyOf(entries));
    }

    static Optional<List<BackupDestinationWire.VerifiedFile>> verifyUploadedFiles(
            final Map<String, Long> expectedSizes, final List<DriveEntry> remoteFiles) {
        final Map<String, DriveEntry> byName = new LinkedHashMap<>();
        for (final DriveEntry entry : remoteFiles) {
            if (!entry.isDir()) {
                byName.put(entry.name(), entry);
            }
        }
        final List<BackupDestinationWire.VerifiedFile> verified = new ArrayList<>();
        for (final Map.Entry<String, Long> expected : expectedSizes.entrySet()) {
            final DriveEntry found = byName.get(expected.getKey());
            if (found == null || found.id().isBlank() || found.size() != expected.getValue()) {
                return Optional.empty();
            }
            verified.add(new BackupDestinationWire.VerifiedFile(found.name(), found.size(), found.id()));
        }
        return Optional.of(List.copyOf(verified));
    }

    private boolean cleanupLegacyRestic(final Map<String, String> env, final @Nullable String legacySubpath)
            throws IOException, InterruptedException {
        if (legacySubpath == null || legacySubpath.isBlank()) {
            return false;
        }
        final String clean = legacySubpath.strip().replaceAll("^/+|/+$", "");
        if (clean.isEmpty()
                || clean.equals(BackupDestinationWire.STACK)
                || clean.equals(BackupDestinationWire.PLANE)
                || clean.contains("/")
                || clean.equals(".")
                || clean.equals("..")) {
            return false;
        }
        final Optional<List<DriveEntry>> rootDirs = listDrive(env, "--dirs-only", REMOTE + ":");
        if (rootDirs.isEmpty()) {
            log.warn("legacy restic cleanup skipped, root folder could not be listed: subpath={}", clean);
            return false;
        }
        final boolean present =
                rootDirs.get().stream().anyMatch(entry -> entry.name().equals(clean));
        if (!present) {
            return true;
        }
        final Pipeline.Result purged = deleteDriveFolder(env, REMOTE + ":" + clean);
        if (purged.failed()) {
            log.warn(
                    "legacy restic folder purge failed, will retry next run: subpath={} cause={}",
                    clean,
                    purged.describe());
            return false;
        }
        log.info("legacy restic folder purged: subpath={}", clean);
        return true;
    }

    private Optional<String> pruneRetention(
            final Map<String, String> env,
            final List<DriveEntry> stackDirs,
            final Retention policy,
            final String currentRunFolder)
            throws IOException, InterruptedException {
        final List<String> names = stackDirs.stream().map(DriveEntry::name).toList();
        final List<String> expired = DriveRetention.expiredFolders(names, policy, currentRunFolder);
        for (final String folder : expired) {
            final String target = REMOTE + ":" + BackupDestinationWire.STACK + "/" + folder;
            final Pipeline.Result purged = deleteDriveFolder(env, target);
            if (purged.failed()) {
                return Optional.of("purging " + folder + " failed: " + purged.describe());
            }
        }
        return Optional.empty();
    }

    private void purgeBestEffort(final Map<String, String> env, final String runPath) {
        try {
            final Pipeline.Result purged = deleteDriveFolder(env, REMOTE + ":" + runPath);
            if (purged.failed()) {
                log.warn("partial offsite folder purge failed: path={} cause={}", runPath, purged.describe());
            }
        } catch (final IOException failed) {
            log.warn("partial offsite folder purge failed: path={}", runPath, failed);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Deletes a Drive folder under the {@code drive.file} scope by removing files first, then empty folders. */
    private Pipeline.Result deleteDriveFolder(final Map<String, String> env, final String target)
            throws IOException, InterruptedException {
        final Pipeline.Result deleted =
                runner.run(env, null, List.of("rclone", "delete", "--drive-use-trash=false", target));
        if (deleted.failed()) {
            return deleted;
        }
        return runner.run(env, null, List.of("rclone", "rmdirs", "--drive-use-trash=false", target));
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

    /** Marks verified archives atomically with their Drive receipt and drops marks whose local archive is gone. */
    private void mark(
            final List<Path> copied,
            final String runFolder,
            final String folderId,
            final List<BackupDestinationWire.VerifiedFile> verifiedFiles)
            throws IOException {
        final Map<String, BackupDestinationWire.VerifiedFile> byName = new LinkedHashMap<>();
        for (final BackupDestinationWire.VerifiedFile file : verifiedFiles) {
            byName.put(file.name(), file);
        }
        final Path marks = Files.createDirectories(backups.resolve(MARKS));
        for (final Path file : copied) {
            final String name = file.getFileName().toString();
            final BackupDestinationWire.VerifiedFile verified = byName.get(name + ".age");
            final Path mark = marks.resolve(name);
            final Path staged = Files.createTempFile(marks, ".receipt-", ".tmp");
            try {
                final JsonObject receipt = new JsonObject();
                receipt.addProperty("runFolder", runFolder);
                receipt.addProperty("folderId", folderId);
                if (verified != null) {
                    receipt.addProperty("driveFileId", verified.driveFileId());
                    receipt.addProperty("encryptedBytes", verified.bytes());
                }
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

    private long usableStagingBytes(final Path staging) {
        if (usableSpace != null) {
            return usableSpace.getAsLong();
        }
        try {
            return Files.getFileStore(staging).getUsableSpace();
        } catch (final IOException unreadable) {
            log.warn("staging free space unreadable: dir={}", staging, unreadable);
            return -1L;
        }
    }

    private static void deleteRecursively(final Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            for (final Path entry : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        } catch (final IOException left) {
            log.warn("stale staging entry not deleted: path={}", root, left);
        }
    }

    private static void deleteDirectory(final @Nullable Path directory) {
        if (directory == null || !Files.exists(directory)) {
            return;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (final Path entry : entries) {
                Files.deleteIfExists(entry);
            }
            Files.deleteIfExists(directory);
        } catch (final IOException left) {
            log.warn("staging directory not deleted: dir={}", directory, left);
        }
    }

    private static CopyOutcome failedOutcome(
            final BackupDestinationWire.Credentials credentials, final long startedAt, final String why) {
        return new CopyOutcome(
                failed(startedAt, why),
                new BackupDestinationWire.Report(
                        credentials.accountId(), false, null, null, null, why, null, null, null, null, false));
    }

    private static SnapshotResult failed(final long startedAt, final String why) {
        log.warn("offsite copy failed: cause={}", why);
        return SnapshotResult.failed(Snapshots.OFFSITE, since(startedAt), why);
    }

    private static Duration since(final long startedAtNanos) {
        return Duration.ofNanos(System.nanoTime() - startedAtNanos);
    }
}
