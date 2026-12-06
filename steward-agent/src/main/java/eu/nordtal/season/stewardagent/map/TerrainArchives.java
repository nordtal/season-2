package eu.nordtal.season.stewardagent.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Locates and extracts verified SMP backup archives into dedicated scratch directories. */
public final class TerrainArchives {

    /** Suffix of an unverified stop sidecar written beside a backup archive. */
    static final String UNVERIFIED_MARK = ".unverified";

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    /** A verified finished backup archive and its capture timestamp. */
    public record VerifiedArchive(Path file, Instant sourceAt) {}

    /** Extracts a verified archive into {@code targetDir}, throwing on unreadable or corrupt archives. */
    @FunctionalInterface
    public interface Extractor {
        void extract(Path archive, Path targetDir, Duration timeout) throws IOException, InterruptedException;
    }

    private TerrainArchives() {}

    /**
     * Returns the newest verified SMP backup archive in {@code backupsDir}, ignoring partial and unverified files.
     */
    public static Optional<VerifiedArchive> newestVerifiedSmp(final Path backupsDir, final String project)
            throws IOException {
        if (!Files.isDirectory(backupsDir)) {
            return Optional.empty();
        }
        final String volume = project + "_mc-smp";
        final Pattern pattern = Pattern.compile("^\\Q" + volume + "-\\E(?<stamp>\\d{8}T\\d{6}Z)\\.tar\\.zst$");
        try (Stream<Path> listing = Files.list(backupsDir)) {
            return listing.filter(Files::isRegularFile)
                    .map(file -> verifiedOf(file, pattern))
                    .flatMap(Optional::stream)
                    .max(Comparator.comparing(VerifiedArchive::sourceAt));
        }
    }

    private static Optional<VerifiedArchive> verifiedOf(final Path file, final Pattern pattern) {
        final String name = file.getFileName().toString();
        final Matcher matcher = pattern.matcher(name);
        if (!matcher.matches() || Files.exists(file.resolveSibling(name + UNVERIFIED_MARK))) {
            return Optional.empty();
        }
        try {
            final Instant stamp =
                    LocalDateTime.parse(matcher.group("stamp"), STAMP).toInstant(ZoneOffset.UTC);
            return Optional.of(new VerifiedArchive(file, stamp));
        } catch (final DateTimeParseException invalid) {
            return Optional.empty();
        }
    }

    /**
     * Validates a {@code .tar.zst} archive and extracts it into a fresh scratch directory without touching live data.
     */
    public static void extractTarZst(final Path archive, final Path targetDir, final Duration timeout)
            throws IOException, InterruptedException {
        if (!Files.isRegularFile(archive)) {
            throw new IOException("backup archive missing: " + archive);
        }
        final long deadline = System.nanoTime() + timeout.toNanos();
        verifyReadable(archive, remaining(deadline));
        Files.createDirectories(targetDir);
        final List<Process> pipeline = ProcessBuilder.startPipeline(List.of(
                new ProcessBuilder("zstd", "-dc", "-q", archive.toString())
                        .redirectError(ProcessBuilder.Redirect.DISCARD),
                new ProcessBuilder("tar", "-xf", "-", "-C", targetDir.toString())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)));
        awaitPipeline(pipeline, remaining(deadline), "archive extraction");
    }

    private static void verifyReadable(final Path archive, final Duration timeout)
            throws IOException, InterruptedException {
        final Path listing = Files.createTempFile("terrain-archive-check-", ".txt");
        try {
            final Process check = new ProcessBuilder("tar", "--zstd", "-tf", archive.toString())
                    .redirectOutput(listing.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            awaitProcess(check, timeout, "archive verification");
            try (Stream<String> lines = Files.lines(listing, StandardCharsets.UTF_8)) {
                if (lines.findAny().isEmpty()) {
                    throw new IOException("backup archive is empty: " + archive.getFileName());
                }
            }
        } finally {
            Files.deleteIfExists(listing);
        }
    }

    private static void awaitPipeline(final List<Process> pipeline, final Duration timeout, final String phase)
            throws IOException, InterruptedException {
        final long deadline = System.nanoTime() + timeout.toNanos();
        try {
            for (final Process process : pipeline) {
                awaitProcess(process, remaining(deadline), phase);
            }
        } catch (final IOException | InterruptedException failure) {
            pipeline.forEach(TerrainArchives::killTree);
            throw failure;
        }
    }

    private static void awaitProcess(final Process process, final Duration timeout, final String phase)
            throws IOException, InterruptedException {
        final long millis = Math.max(1L, timeout.toMillis());
        if (!process.waitFor(millis, TimeUnit.MILLISECONDS)) {
            killTree(process);
            throw new IOException(phase + " timed out");
        }
        if (process.exitValue() != 0) {
            throw new IOException(phase + " failed with exit code " + process.exitValue());
        }
    }

    /** Kills a child process and every descendant, waiting for them to exit. */
    static void killTree(final Process process) {
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(10, TimeUnit.SECONDS);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static Duration remaining(final long deadlineNanos) throws IOException {
        final long left = deadlineNanos - System.nanoTime();
        if (left <= 0) {
            throw new IOException("timeout");
        }
        return Duration.ofNanos(left);
    }
}
