package eu.nordtal.season.stewardagent.logs;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.sse.Follows;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerSocket;
import eu.nordtal.season.stewardagent.docker.LogFrames;
import io.javalin.http.Context;
import io.javalin.http.sse.SseClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One service's log as events with explicit stream generation, occurrence cursors and history boundaries.
 *
 * The backlog reaches into earlier runs only when Docker alone cannot fill the window.
 */
public final class LogStreams implements AutoCloseable {

    /** The console's steps are 1000, 5000 and 10000 lines; counting past the top one buys nothing. */
    private static final int CAPACITY_MAX = 10_000;

    private final Docker docker;
    private final String project;
    private final LogArchive archive;
    private final Clock clock;
    private final Follows follows;

    record Meta(
            String generation,
            String mode,
            boolean gap,
            @Nullable String reason) {}

    record Boundary(String kind, boolean verified, boolean gap, boolean empty) {}

    private record ParsedCursor(String stamp, int ordinal) {}

    public LogStreams(
            final Docker docker,
            final String project,
            final @Nullable Path volumesRoot,
            final Clock clock,
            final Scheduler scheduler) {
        this.docker = docker;
        this.project = project;
        this.archive = new LogArchive(volumesRoot, clock::instant);
        this.clock = clock;
        this.follows = new Follows(AgentWire.SERVICE, scheduler);
    }

    /**
     * Streams logs on {@link AgentWire#LOGS} with {@code meta}, occurrence cursors and explicit {@code boundary}.
     * Follows live lines until steward disconnects or an exited container ends.
     */
    public void follow(final SseClient client) {
        final String service = client.ctx().pathParam("service");
        final Docker.Container container = docker.latest(project, service).orElse(null);
        if (container == null) {
            client.sendEvent("gone", "no container for " + service);
            client.close();
            return;
        }
        final String containerId = container.id();
        final boolean running = container.isRunning();
        final Docker.Inspection inspection = docker.inspect(containerId);
        final boolean multiplexed = !inspection.tty();
        final String generation = generationOf(service, containerId, inspection.startedAt());
        final int wanted =
                parseTail(client.ctx().queryParamAsClass("tail", String.class).getOrDefault("200"));
        final @Nullable String reqGen = blankToNull(client.ctx().queryParam("generation"));
        final @Nullable String reqCursor = blankToNull(client.ctx().queryParam("cursor"));
        final @Nullable String since = blankToNull(client.ctx().queryParam("since"));

        if (reqGen != null && !reqGen.equals(generation)) {
            serveWindow(
                    client,
                    service,
                    containerId,
                    running,
                    multiplexed,
                    wanted,
                    generation,
                    "refill",
                    true,
                    "restarted");
            return;
        }
        if (reqCursor != null) {
            final @Nullable ParsedCursor parsed = parseCursor(reqCursor);
            if (parsed != null) {
                serveReplay(client, service, containerId, running, multiplexed, wanted, generation, parsed);
                return;
            }
        }
        if (since != null) {
            serveReplay(
                    client,
                    service,
                    containerId,
                    running,
                    multiplexed,
                    wanted,
                    generation,
                    new ParsedCursor(since, -1));
            return;
        }
        serveWindow(client, service, containerId, running, multiplexed, wanted, generation, "history", false, null);
    }

    private void serveReplay(
            final SseClient client,
            final String service,
            final String containerId,
            final boolean running,
            final boolean multiplexed,
            final int wanted,
            final String generation,
            final ParsedCursor cursor) {
        final List<String> replayLines = readSince(containerId, cursor.stamp(), multiplexed);
        if (!cursorPresent(replayLines, cursor)) {
            serveWindow(
                    client, service, containerId, running, multiplexed, wanted, generation, "refill", true, "rotated");
            return;
        }
        final DockerSocket.@Nullable Stream liveStream =
                openLiveFollow(containerId, running, replayLines, cursor.stamp());
        follows.serve(client, service, liveStream == null ? () -> {} : liveStream, Follows.Wanted.ALWAYS, sink -> {
            sink.send("meta", Json.encode(new Meta(generation, "replay", false, null)));
            final CursorTracker tracker = new CursorTracker();
            int emitted = 0;
            for (final String line : replayLines) {
                final @Nullable String stamp = timestampOf(line);
                final int ord = tracker.nextOrdinal(stamp);
                if (stamp != null && stamp.equals(cursor.stamp()) && ord <= cursor.ordinal()) {
                    continue;
                }
                sink.send("line", line, cursorId(stamp, ord));
                emitted++;
            }
            sink.send("boundary", Json.encode(new Boundary("replay_complete", true, false, emitted == 0)));
            if (liveStream == null) {
                sink.send("eof", "stopped");
                return;
            }
            final @Nullable String followStamp = newestTimestamp(replayLines);
            final Map<String, Integer> overlap = overlapCounts(replayLines, followStamp);
            LogFrames.read(liveStream.body(), multiplexed, line -> {
                if (!consumeOverlap(overlap, line)) {
                    final @Nullable String stamp = timestampOf(line);
                    final int ord = tracker.nextOrdinal(stamp);
                    sink.send("line", line, cursorId(stamp, ord));
                }
            });
        });
    }

    private void serveWindow(
            final SseClient client,
            final String service,
            final String containerId,
            final boolean running,
            final boolean multiplexed,
            final int wanted,
            final String generation,
            final String mode,
            final boolean gap,
            final @Nullable String reason) {
        // Capture pre-snapshot instant so an empty snapshot never drops lines emitted before follow opens.
        final Instant preSnapshotCut = clock.instant();
        final List<String> recent = wanted > 0 ? docker.recentLines(containerId, wanted, multiplexed) : List.of();
        final WindowSnapshot snapshot = resolveWindowSnapshot(containerId, recent, wanted, multiplexed);
        final String effectiveSince =
                snapshot.followSince() != null ? snapshot.followSince() : preSnapshotCut.toString();
        final DockerSocket.@Nullable Stream liveStream =
                running ? docker.logs(containerId, true, "all", effectiveSince) : null;
        follows.serve(client, service, liveStream == null ? () -> {} : liveStream, Follows.Wanted.ALWAYS, sink -> {
            sink.send("meta", Json.encode(new Meta(generation, mode, gap, reason)));
            final boolean hasArchive = emitBacklog(sink, service, wanted, snapshot.emitLines());
            final CursorTracker tracker = new CursorTracker();
            for (final String skipped : snapshot.skippedPrefix()) {
                tracker.nextOrdinal(timestampOf(skipped));
            }
            for (final String line : snapshot.emitLines()) {
                final @Nullable String stamp = timestampOf(line);
                final int ord = tracker.nextOrdinal(stamp);
                sink.send("line", line, cursorId(stamp, ord));
            }
            final boolean empty = !hasArchive && snapshot.emitLines().isEmpty();
            final boolean verified = snapshot.emitLines().isEmpty() || snapshot.followSince() != null;
            sink.send("boundary", Json.encode(new Boundary("history_complete", verified, gap, empty)));
            if (liveStream == null) {
                sink.send("eof", "stopped");
                return;
            }
            final Map<String, Integer> overlap = overlapCounts(snapshot.overlapSource(), snapshot.followSince());
            LogFrames.read(liveStream.body(), multiplexed, line -> {
                if (!consumeOverlap(overlap, line)) {
                    final @Nullable String stamp = timestampOf(line);
                    final int ord = tracker.nextOrdinal(stamp);
                    sink.send("line", line, cursorId(stamp, ord));
                }
            });
        });
    }

    private record WindowSnapshot(
            List<String> emitLines,
            List<String> skippedPrefix,
            List<String> overlapSource,
            @Nullable String followSince) {}

    /** Expands a tail cut that landed mid-timestamp so overlap accounting covers the whole burst at that stamp. */
    private WindowSnapshot resolveWindowSnapshot(
            final String containerId, final List<String> recent, final int wanted, final boolean multiplexed) {
        final @Nullable String followSince = newestTimestamp(recent);
        final @Nullable String oldestStamp = oldestTimestamp(recent);
        if (followSince == null
                || recent.isEmpty()
                || wanted <= 0
                || recent.size() < wanted
                || !followSince.equals(oldestStamp)) {
            return new WindowSnapshot(recent, List.of(), recent, followSince);
        }
        final List<String> fullAtStamp = readSince(containerId, followSince, multiplexed);
        if (fullAtStamp.size() <= recent.size()) {
            return new WindowSnapshot(recent, List.of(), recent, followSince);
        }
        final int drop = Math.max(0, fullAtStamp.size() - wanted);
        final List<String> emit = fullAtStamp.subList(drop, fullAtStamp.size());
        final List<String> skipped = fullAtStamp.subList(0, drop);
        return new WindowSnapshot(emit, skipped, fullAtStamp, newestTimestamp(fullAtStamp));
    }

    private static boolean cursorPresent(final List<String> replayLines, final ParsedCursor cursor) {
        if (cursor.ordinal() < 0) {
            return true;
        }
        int atStamp = 0;
        for (final String line : replayLines) {
            final @Nullable String stamp = timestampOf(line);
            if (cursor.stamp().equals(stamp)) {
                atStamp++;
            } else if (atStamp > 0) {
                break;
            }
        }
        return atStamp >= cursor.ordinal() + 1;
    }

    private static @Nullable String oldestTimestamp(final List<String> dockerLines) {
        for (final String line : dockerLines) {
            final @Nullable String stamp = timestampOf(line);
            if (stamp != null) {
                return stamp;
            }
        }
        return null;
    }

    private List<String> readSince(final String containerId, final String since, final boolean multiplexed) {
        final List<String> lines = new java.util.ArrayList<>();
        try (DockerSocket.Stream stream = docker.logs(containerId, false, "all", since)) {
            LogFrames.read(stream.body(), multiplexed, lines::add);
        } catch (final java.io.IOException e) {
            throw new eu.nordtal.season.stewardagent.docker.DockerException(
                    "reading the replay log of " + containerId, e);
        }
        return lines;
    }

    private DockerSocket.@Nullable Stream openLiveFollow(
            final String containerId,
            final boolean running,
            final List<String> replayLines,
            final String fallbackSince) {
        if (!running) {
            return null;
        }
        final @Nullable String newest = newestTimestamp(replayLines);
        return docker.logs(containerId, true, "all", newest != null ? newest : fallbackSince);
    }

    /** {@link AgentWire#LOG_CAPACITY}: lines the console can offer, Docker's and then the archive's. */
    public void capacity(final Context ctx) {
        final int requested = ctx.queryParamAsClass("max", Integer.class).getOrDefault(CAPACITY_MAX);
        ctx.json(new AgentWire.LogCapacity(capacity(ctx.pathParam("service"), clampTail(requested))));
    }

    int capacity(final String service, final int max) {
        final int bounded = clampTail(max);
        if (bounded <= 0) {
            return 0;
        }
        final Docker.Container container = docker.latest(project, service).orElse(null);
        if (container == null) {
            return 0;
        }
        final String containerId = container.id();
        final boolean multiplexed = !docker.inspect(containerId).tty();
        final List<String> lines = docker.recentLines(containerId, bounded, multiplexed);
        if (lines.size() >= bounded) {
            return bounded;
        }
        return lines.size()
                + archive.before(service, oldest(lines, clock.instant()), bounded - lines.size())
                        .lineCount();
    }

    /**
     * What the console shows above the live lines when Docker alone cannot fill the window.
     *
     * Earlier runs from the volume, oldest first, and an empty {@code end} event first when nothing older is left.
     */
    private boolean emitBacklog(
            final Follows.Sink sink, final String service, final int wanted, final List<String> dockerLines) {
        if (wanted <= 0 || dockerLines.size() >= wanted) {
            return false;
        }
        final LogArchive.Backlog earlier =
                archive.before(service, oldest(dockerLines, clock.instant()), wanted - dockerLines.size());
        if (earlier.exhausted()) {
            sink.send("end", "");
        }
        boolean emitted = false;
        for (final LogArchive.Run run : earlier.runs()) {
            sink.send("run", run.label());
            for (final String line : run.lines()) {
                sink.send("line", line);
                emitted = true;
            }
        }
        return emitted;
    }

    static String generationOf(final String service, final String containerId, final @Nullable String startedAt) {
        return service + ":" + containerId + ":" + Objects.requireNonNullElse(startedAt, "unknown");
    }

    static @Nullable String cursorId(final @Nullable String stamp, final int ordinal) {
        return stamp == null ? null : stamp + "#" + ordinal;
    }

    private static @Nullable ParsedCursor parseCursor(final String raw) {
        final int hash = raw.lastIndexOf('#');
        if (hash <= 0 || hash >= raw.length() - 1) {
            return null;
        }
        try {
            final String stamp = raw.substring(0, hash);
            Instant.parse(stamp);
            return new ParsedCursor(stamp, Integer.parseInt(raw.substring(hash + 1)));
        } catch (final DateTimeParseException | NumberFormatException invalid) {
            return null;
        }
    }

    private static final class CursorTracker {
        private @Nullable String lastStamp;
        private int count;

        int nextOrdinal(final @Nullable String stamp) {
            if (stamp == null) {
                return -1;
            }
            if (stamp.equals(lastStamp)) {
                return ++count;
            }
            lastStamp = stamp;
            count = 0;
            return 0;
        }
    }

    private static int parseTail(final String tail) {
        try {
            return clampTail(Integer.parseInt(tail.trim()));
        } catch (final NumberFormatException notNumber) {
            return 0;
        }
    }

    private static int clampTail(final int value) {
        return Math.max(0, Math.min(CAPACITY_MAX, value));
    }

    private static @Nullable String blankToNull(final @Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static @Nullable String timestampOf(final String line) {
        final int space = line.indexOf(' ');
        if (space <= 0) {
            return null;
        }
        final String stamp = line.substring(0, space);
        try {
            Instant.parse(stamp);
            return stamp;
        } catch (final DateTimeParseException notStamped) {
            return null;
        }
    }

    private static @Nullable String newestTimestamp(final List<String> dockerLines) {
        for (int i = dockerLines.size() - 1; i >= 0; i--) {
            final @Nullable String stamp = timestampOf(dockerLines.get(i));
            if (stamp != null) {
                return stamp;
            }
        }
        return null;
    }

    /** Preserves duplicate line multiplicity at {@code stamp} so identical lines are never dropped on overlap. */
    static Map<String, Integer> overlapCounts(final List<String> dockerLines, final @Nullable String stamp) {
        final Map<String, Integer> counts = new HashMap<>();
        if (stamp == null) {
            return counts;
        }
        for (int i = dockerLines.size() - 1; i >= 0; i--) {
            final String line = dockerLines.get(i);
            if (line.startsWith(stamp)) {
                counts.merge(line, 1, Integer::sum);
            } else if (!counts.isEmpty()) {
                break;
            }
        }
        return counts;
    }

    static boolean consumeOverlap(final Map<String, Integer> overlap, final String line) {
        final Integer remaining = overlap.get(line);
        if (remaining == null || remaining <= 0) {
            return false;
        }
        if (remaining == 1) {
            overlap.remove(line);
        } else {
            overlap.put(line, remaining - 1);
        }
        return true;
    }

    /** The timestamp Docker put in front of the first line, or now when there is none. */
    static Instant oldest(final List<String> dockerLines, final Instant now) {
        if (!dockerLines.isEmpty()) {
            final @Nullable String first = timestampOf(dockerLines.getFirst());
            if (first != null) {
                return Instant.parse(first);
            }
        }
        return now;
    }

    /** Ends every open follow, before Jetty stops. */
    @Override
    public void close() {
        follows.close();
    }
}
