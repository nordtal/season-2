package eu.nordtal.season.stewardagent.logs;

import eu.nordtal.season.common.time.NetworkTime;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The lines of earlier runs, out of the server's own rotated logs in its data volume.
 *
 * Only archives older than Docker's oldest line are read, and {@link #BUDGET} bounds the walk.
 */
final class LogArchive {

    private static final Logger log = LoggerFactory.getLogger(LogArchive.class);

    static final Duration SLACK = Duration.ofMinutes(5);
    static final Duration BUDGET = Duration.ofSeconds(1);

    /** log4j's rotated name, {@code YYYY-MM-DD-N.log.gz}: the date the file was started on. */
    private static final Pattern NAME = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})-(\\d+)\\.log\\.gz");

    private static final Pattern CLOCK = Pattern.compile("^\\[(\\d{2}):(\\d{2}):\\d{2}]");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    /** One earlier run, oldest line first, and the grey line above it. */
    record Run(String label, List<String> lines) {}

    /** What the archive gave, oldest run first; {@code exhausted} when nothing older is left. */
    record Backlog(List<Run> runs, boolean exhausted) {
        int lineCount() {
            return runs.stream().mapToInt(run -> run.lines().size()).sum();
        }
    }

    private final @Nullable Path volumesRoot;
    private final Supplier<Instant> clock;

    LogArchive(final @Nullable Path volumesRoot) {
        this(volumesRoot, NetworkTime.clock()::instant);
    }

    LogArchive(final @Nullable Path volumesRoot, final Supplier<Instant> clock) {
        this.volumesRoot = volumesRoot;
        this.clock = clock;
    }

    /** Bounded tail read from one archive, retaining its first clock label without buffering every line. */
    private record Tail(List<String> lines, @Nullable String firstClock, boolean truncated) {}

    /** Up to {@code wanted} lines from the runs before {@code oldest}, oldest run first. */
    Backlog before(final String service, final Instant oldest, final int wanted) {
        final List<Path> archives = archives(service, oldest);
        final Deque<Run> runs = new ArrayDeque<>();
        int missing = wanted;
        final Instant started = clock.get();
        boolean exhausted = true;
        for (int index = 0; index < archives.size(); index++) {
            if (missing <= 0) {
                exhausted = false;
                break;
            }
            if (index > 0 && Duration.between(started, clock.get()).compareTo(BUDGET) > 0) {
                log.warn("archived log read timed out: service={} timeout={} count={}", service, BUDGET, index);
                exhausted = false;
                break;
            }
            final Path archive = archives.get(index);
            final Tail tail = readTail(archive, missing);
            if (tail.lines().isEmpty()) {
                continue;
            }
            runs.addFirst(new Run(label(archive, tail.firstClock()), tail.lines()));
            missing -= tail.lines().size();
            if (tail.truncated()) {
                exhausted = false;
            }
        }
        return new Backlog(List.copyOf(runs), exhausted);
    }

    /** The rotated archives of this service from before {@code oldest}, newest first. */
    List<Path> archives(final String service, final Instant oldest) {
        if (volumesRoot == null) {
            return List.of();
        }
        final Path logs = volumesRoot.resolve(service).resolve("logs");
        if (!Files.isDirectory(logs)) {
            return List.of();
        }
        final Instant limit = oldest.plus(SLACK);
        try (Stream<Path> files = Files.list(logs)) {
            return files.filter(
                            file -> NAME.matcher(file.getFileName().toString()).matches())
                    .filter(file -> modified(file).isBefore(limit))
                    .sorted(Comparator.comparing(LogArchive::modified).reversed())
                    .toList();
        } catch (IOException e) {
            log.warn("log directory not listed: dir={} cause={}", logs, e.toString());
            return List.of();
        }
    }

    private static Instant modified(final Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant();
        } catch (IOException e) {
            return Instant.MAX;
        }
    }

    private static Tail readTail(final Path archive, final int limit) {
        if (limit <= 0) {
            return new Tail(List.of(), null, false);
        }
        final Deque<String> ring = new ArrayDeque<>(Math.min(limit, 1024));
        @Nullable String firstClock = null;
        boolean truncated = false;
        final var decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new GZIPInputStream(Files.newInputStream(archive)), decoder))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (firstClock == null) {
                    firstClock = clockOf(line);
                }
                if (ring.size() == limit) {
                    ring.removeFirst();
                    truncated = true;
                }
                ring.addLast(line);
            }
        } catch (final IOException e) {
            log.warn("log archive unreadable: file={} cause={}", archive, e.toString());
        }
        return new Tail(List.copyOf(ring), firstClock, truncated);
    }

    private static @Nullable String clockOf(final String line) {
        final Matcher clock = CLOCK.matcher(line);
        return clock.find() ? clock.group(1) + ":" + clock.group(2) : null;
    }

    /** "Earlier run, 22 Sep 19:44": the day from the name, the time from its first stamped line. */
    static String label(final Path archive, final @Nullable String firstClock) {
        final Matcher name = NAME.matcher(archive.getFileName().toString());
        final StringBuilder label = new StringBuilder("Earlier run");
        if (name.matches()) {
            label.append(", ").append(LocalDate.parse(name.group(1)).format(DAY));
            if (firstClock != null) {
                label.append(' ').append(firstClock);
            }
        }
        return label.toString();
    }
}
