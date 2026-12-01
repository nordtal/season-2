package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.database.update.ByteSize;
import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ArchiveFiles {

    private static final Logger log = LoggerFactory.getLogger(ArchiveFiles.class);

    /** Maximum gap between consecutive archives that belong to the same backup run. */
    private static final Duration CONSECUTIVE_GAP = Duration.ofMinutes(20);

    private ArchiveFiles() {}

    /**
     * Summarizes the latest complete backup run and local backup filesystem space.
     *
     * Consecutive archives within {@link #CONSECUTIVE_GAP} with distinct series form one run. When a {@code .partial}
     * file is actively being written within that gap of the newest finished archive, that in-progress run is skipped
     * in favour of the previous complete run if one exists.
     */
    static AgentWire.BackupSummary summary(final Path backups, final Predicate<String> inBackup) {
        final List<AgentWire.Archive> all = list(backups, inBackup);
        final List<AgentWire.Archive> complete =
                all.stream().filter(a -> !a.partial()).toList();
        final Optional<Instant> activePartial = all.stream()
                .filter(AgentWire.Archive::partial)
                .map(AgentWire.Archive::modified)
                .findFirst();
        Long usableBytes = null;
        Long totalBytes = null;
        if (Files.isDirectory(backups)) {
            try {
                final FileStore store = Files.getFileStore(backups);
                usableBytes = store.getUsableSpace();
                totalBytes = store.getTotalSpace();
            } catch (final IOException unreadable) {
                log.warn("backup disk space unreadable: dir={}", backups, unreadable);
            }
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
    static List<AgentWire.Archive> list(final Path backups, final Predicate<String> inBackup) {
        final List<AgentWire.Archive> all = new ArrayList<>();
        if (!Files.isDirectory(backups)) {
            return all;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(backups)) {
            for (final Path entry : entries) {
                row(entry, inBackup).ifPresent(all::add);
            }
        } catch (final IOException e) {
            log.warn("backups not listed: dir={}", backups, e);
        }
        all.sort(Comparator.comparing(AgentWire.Archive::modified)
                .reversed()
                .thenComparing(
                        Comparator.comparingLong(AgentWire.Archive::bytes).reversed())
                .thenComparing(AgentWire.Archive::name));
        return all;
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
        final BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(entry, BasicFileAttributes.class);
        } catch (final IOException gone) {
            return Optional.empty();
        }
        if (!attributes.isRegularFile()) {
            return Optional.empty();
        }
        final String name = entry.getFileName().toString();
        // A .partial is running now or died halfway, and showing it is the point.
        final String restoresInto = TarSnapshots.restoresInto(name).orElse(null);
        return Optional.of(new AgentWire.Archive(
                name,
                attributes.size(),
                ByteSize.of(attributes.size()).toString(),
                attributes.lastModifiedTime().toInstant(),
                name.endsWith(".partial"),
                restoresInto,
                entry.getParent() != null && OffsiteCopy.isCopied(entry.getParent(), name),
                restoresInto == null
                        || DatabaseDump.DATABASE_NAME.equals(restoresInto)
                        || inBackup.test(restoresInto)));
    }
}
