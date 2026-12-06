package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.database.update.ByteSize;
import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ArchiveFiles {

    private static final Logger log = LoggerFactory.getLogger(ArchiveFiles.class);

    /** Maximum gap between consecutive archives that belong to the same backup run. */
    private static final Duration CONSECUTIVE_GAP = Duration.ofMinutes(20);

    /** Container mount path that must be backed by a real mount point when present. */
    private static final Path DEFAULT_CONTAINER_MOUNT = Path.of("/backups");

    private static final Path PROC_MOUNTINFO = Path.of("/proc/self/mountinfo");

    private ArchiveFiles() {}

    /** Verifies whether the configured backup storage directory is genuinely mounted. */
    @FunctionalInterface
    interface MountCheck {

        boolean isMounted(Path backups) throws IOException;

        /** Requires an active mount entry when scanning the default container mount path. */
        static MountCheck defaultCheck() {
            return backups -> {
                if (!backups.normalize().equals(DEFAULT_CONTAINER_MOUNT) || !Files.isReadable(PROC_MOUNTINFO)) {
                    return true;
                }
                return isMountPoint(backups, PROC_MOUNTINFO);
            };
        }

        /** Checks whether {@code backups}'s real path appears as a mount point in {@code mountInfo}. */
        static MountCheck fromMountInfo(final Path mountInfo) {
            return backups -> isMountPoint(backups, mountInfo);
        }
    }

    /** Consumer invoked for each directory entry during a backup scan. */
    @FunctionalInterface
    interface EntryConsumer {

        void accept(Path entry) throws BackupStorageUnavailableException;
    }

    /** Walks every entry in the backup directory; replaceable in tests to inject mid-scan failure. */
    @FunctionalInterface
    interface DirectoryScanner {

        void scan(Path backups, EntryConsumer consumer) throws IOException;

        /** Scans {@code backups} through {@link Files#newDirectoryStream(Path)} inside try-with-resources. */
        static DirectoryScanner defaultScanner() {
            return (backups, consumer) -> {
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(backups)) {
                    for (final Path entry : entries) {
                        consumer.accept(entry);
                    }
                }
            };
        }
    }

    /** Reads attributes of one candidate entry; replaceable in tests to inject unreadable candidate metadata. */
    @FunctionalInterface
    interface AttributeReader {

        BasicFileAttributes read(Path entry) throws IOException;
    }

    static boolean isMountPoint(final Path backups, final Path mountInfo) throws IOException {
        if (!Files.isReadable(mountInfo)) {
            return false;
        }
        final String target = backups.toRealPath().toString();
        for (final String line : Files.readAllLines(mountInfo)) {
            final String[] parts = line.split(" ", -1);
            if (parts.length > 4 && unescapeMountPath(parts[4]).equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static String unescapeMountPath(final String raw) {
        return raw.replace("\\040", " ")
                .replace("\\011", "\t")
                .replace("\\012", "\n")
                .replace("\\134", "\\");
    }

    /**
     * Summarizes the latest complete backup run and local backup filesystem space.
     * Skips an in-progress run with an active {@code .partial} file when an earlier complete run exists.
     */
    static AgentWire.BackupSummary summary(final Path backups, final Predicate<String> inBackup)
            throws BackupStorageUnavailableException {
        return summary(backups, inBackup, MountCheck.defaultCheck());
    }

    static AgentWire.BackupSummary summary(
            final Path backups, final Predicate<String> inBackup, final MountCheck mountCheck)
            throws BackupStorageUnavailableException {
        return summary(
                backups,
                inBackup,
                mountCheck,
                DirectoryScanner.defaultScanner(),
                entry -> Files.readAttributes(entry, BasicFileAttributes.class));
    }

    static AgentWire.BackupSummary summary(
            final Path backups,
            final Predicate<String> inBackup,
            final MountCheck mountCheck,
            final DirectoryScanner scanner,
            final AttributeReader attributes)
            throws BackupStorageUnavailableException {
        final List<AgentWire.Archive> all = list(backups, inBackup, mountCheck, scanner, attributes);
        final List<AgentWire.Archive> complete =
                all.stream().filter(a -> !a.partial()).toList();
        final Optional<Instant> activePartial = all.stream()
                .filter(AgentWire.Archive::partial)
                .map(AgentWire.Archive::modified)
                .findFirst();
        Long usableBytes = null;
        Long totalBytes = null;
        try {
            final FileStore store = Files.getFileStore(backups);
            usableBytes = store.getUsableSpace();
            totalBytes = store.getTotalSpace();
        } catch (final IOException unreadable) {
            log.warn("backup disk space unreadable: dir={}", backups, unreadable);
        }
        if (complete.isEmpty()) {
            return new AgentWire.BackupSummary(null, 0L, 0, AgentWire.OffsiteStatus.NONE, usableBytes, totalBytes);
        }
        final List<List<AgentWire.Archive>> runs = groupRuns(complete);
        List<AgentWire.Archive> chosen = runs.getFirst();
        if (runs.size() > 1 && activePartial.isPresent()) {
            final Instant newestInRun = chosen.getFirst().modified();
            final Duration gap =
                    Duration.between(newestInRun, activePartial.get()).abs();
            if (!gap.minus(CONSECUTIVE_GAP).isPositive()) {
                chosen = runs.get(1);
            }
        }
        final Instant latestAt = chosen.getFirst().modified();
        long runBytes = 0L;
        int offsiteCount = 0;
        for (final AgentWire.Archive archive : chosen) {
            runBytes += archive.bytes();
            if (archive.offsite()) {
                offsiteCount++;
            }
        }
        final AgentWire.OffsiteStatus offsite = offsiteCount == 0
                ? AgentWire.OffsiteStatus.NONE
                : offsiteCount == chosen.size() ? AgentWire.OffsiteStatus.ALL : AgentWire.OffsiteStatus.PARTIAL;
        return new AgentWire.BackupSummary(latestAt, runBytes, chosen.size(), offsite, usableBytes, totalBytes);
    }

    /** Splits newest-first finished archives into runs by consecutive gap and distinct series. */
    private static List<List<AgentWire.Archive>> groupRuns(final List<AgentWire.Archive> complete) {
        final List<List<AgentWire.Archive>> runs = new ArrayList<>();
        List<AgentWire.Archive> current = new ArrayList<>();
        Set<String> seenSeries = new HashSet<>();
        Instant previous = null;
        for (final AgentWire.Archive archive : complete) {
            final String series = archive.restoresInto();
            final boolean gapExceeded = previous != null
                    && Duration.between(archive.modified(), previous).compareTo(CONSECUTIVE_GAP) > 0;
            final boolean duplicateSeries = series != null && seenSeries.contains(series);
            if (!current.isEmpty() && (gapExceeded || duplicateSeries)) {
                runs.add(current);
                current = new ArrayList<>();
                seenSeries = new HashSet<>();
            }
            current.add(archive);
            if (series != null) {
                seenSeries.add(series);
            }
            previous = archive.modified();
        }
        if (!current.isEmpty()) {
            runs.add(current);
        }
        return runs;
    }

    /**
     * Every file in {@code backups}, newest first.
     *
     * @param inBackup whether a volume is in the backup set, which marks the archives of one that has left it
     */
    static List<AgentWire.Archive> list(final Path backups, final Predicate<String> inBackup)
            throws BackupStorageUnavailableException {
        return list(backups, inBackup, MountCheck.defaultCheck());
    }

    static List<AgentWire.Archive> list(
            final Path backups, final Predicate<String> inBackup, final MountCheck mountCheck)
            throws BackupStorageUnavailableException {
        return list(
                backups,
                inBackup,
                mountCheck,
                DirectoryScanner.defaultScanner(),
                entry -> Files.readAttributes(entry, BasicFileAttributes.class));
    }

    static List<AgentWire.Archive> list(
            final Path backups,
            final Predicate<String> inBackup,
            final MountCheck mountCheck,
            final DirectoryScanner scanner,
            final AttributeReader attributes)
            throws BackupStorageUnavailableException {
        validateStorage(backups, mountCheck);
        final List<AgentWire.Archive> all = new ArrayList<>();
        try {
            scanner.scan(
                    backups, entry -> readRowStrict(entry, inBackup, attributes).ifPresent(all::add));
        } catch (final DirectoryIteratorException interrupted) {
            log.warn("backup scan interrupted: dir={}", backups, interrupted);
            throw new BackupStorageUnavailableException("Backup directory scan was interrupted.", interrupted);
        } catch (final BackupStorageUnavailableException unavailable) {
            throw unavailable;
        } catch (final IOException unreadable) {
            log.warn("backups not listed: dir={}", backups, unreadable);
            throw new BackupStorageUnavailableException("Backup directory could not be read.", unreadable);
        }
        all.sort(Comparator.comparing(AgentWire.Archive::modified)
                .reversed()
                .thenComparing(
                        Comparator.comparingLong(AgentWire.Archive::bytes).reversed())
                .thenComparing(AgentWire.Archive::name));
        return all;
    }

    private static void validateStorage(final Path backups, final MountCheck mountCheck)
            throws BackupStorageUnavailableException {
        if (!Files.exists(backups)) {
            throw new BackupStorageUnavailableException("Backup directory does not exist.");
        }
        if (!Files.isDirectory(backups)) {
            throw new BackupStorageUnavailableException("Backup path is not a directory.");
        }
        if (!Files.isReadable(backups)) {
            throw new BackupStorageUnavailableException("Backup directory is not readable.");
        }
        final boolean mounted;
        try {
            mounted = mountCheck.isMounted(backups);
        } catch (final IOException unreadable) {
            throw new BackupStorageUnavailableException("Backup mount could not be verified.", unreadable);
        }
        if (!mounted) {
            throw new BackupStorageUnavailableException("Backup storage is not mounted.");
        }
        final Path marks = backups.resolve(OffsiteCopy.MARKS);
        if (Files.exists(marks) && (!Files.isDirectory(marks) || !Files.isReadable(marks))) {
            throw new BackupStorageUnavailableException("Offsite receipt directory is not readable.");
        }
    }

    /**
     * Streams one archive or dump out of {@code backups}, never buffered.
     *
     * The name must match a finished archive and resolve inside {@code backups}; the regex alone lets {@code ../} in.
     */
    static void download(final Context ctx, final Path backups, final String name) {
        if (!TarSnapshots.isFinishedArchive(name)) {
            throw new BadRequestResponse("not the name of a finished backup: " + name);
        }
        final Path resolved = backups.resolve(name).normalize();
        final Path parent = resolved.getParent();
        if (!resolved.startsWith(backups.normalize()) || parent == null || !parent.equals(backups.normalize())) {
            // A plain filename never reaches this second, independent check.
            throw new BadRequestResponse("not the name of a finished backup: " + name);
        }
        if (!Files.isRegularFile(resolved)) {
            throw new NotFoundResponse("no such backup: " + name);
        }
        final long size;
        try {
            size = Files.size(resolved);
        } catch (final IOException unreadable) {
            throw new NotFoundResponse("no such backup: " + name);
        }
        ctx.contentType("application/octet-stream");
        ctx.header("Content-Length", String.valueOf(size));
        try {
            ctx.result(Files.newInputStream(resolved));
        } catch (final IOException gone) {
            throw new NotFoundResponse("no such backup: " + name);
        }
    }

    /**
     * Returns the row of one entry, or nothing when the entry is no longer a file.
     *
     * It reads the entry once, so a file that changes meanwhile cannot disagree with itself.
     */
    static Optional<AgentWire.Archive> row(final Path entry, final Predicate<String> inBackup) {
        try {
            return readRowStrict(entry, inBackup, path -> Files.readAttributes(path, BasicFileAttributes.class));
        } catch (final BackupStorageUnavailableException unreadable) {
            return Optional.empty();
        }
    }

    private static Optional<AgentWire.Archive> readRowStrict(
            final Path entry, final Predicate<String> inBackup, final AttributeReader reader)
            throws BackupStorageUnavailableException {
        final BasicFileAttributes attributes = readAttributesWithRecheck(entry, reader);
        if (attributes == null || !attributes.isRegularFile()) {
            return Optional.empty();
        }
        final String name = entry.getFileName().toString();
        // A .partial is running now or died halfway, and showing it is the point.
        final String restoresInto = TarSnapshots.restoresInto(name).orElse(null);
        final boolean copied = entry.getParent() != null && OffsiteCopy.isCopiedStrict(entry.getParent(), name);
        return Optional.of(new AgentWire.Archive(
                name,
                attributes.size(),
                ByteSize.of(attributes.size()).toString(),
                attributes.lastModifiedTime().toInstant(),
                name.endsWith(".partial"),
                restoresInto,
                copied,
                restoresInto == null
                        || DatabaseDump.DATABASE_NAME.equals(restoresInto)
                        || inBackup.test(restoresInto)));
    }

    private static @Nullable BasicFileAttributes readAttributesWithRecheck(
            final Path entry, final AttributeReader reader) throws BackupStorageUnavailableException {
        try {
            return reader.read(entry);
        } catch (final NoSuchFileException vanished) {
            // Recheck: a rename from .partial removes the old path cleanly, whereas a lingering broken link fails.
            if (!Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            try {
                return reader.read(entry);
            } catch (final IOException unreadable) {
                throw new BackupStorageUnavailableException(
                        "Backup candidate metadata could not be read: " + entry.getFileName(), unreadable);
            }
        } catch (final IOException unreadable) {
            throw new BackupStorageUnavailableException(
                    "Backup candidate metadata could not be read: " + entry.getFileName(), unreadable);
        }
    }
}
