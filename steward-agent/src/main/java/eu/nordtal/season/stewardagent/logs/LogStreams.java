package eu.nordtal.season.stewardagent.logs;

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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One service's log as events: what Docker holds, the server's rotated logs before it, then every new line.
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
     * {@link AgentWire#LOGS}: the backlog first, then the live log, until steward hangs up or an exited container ends.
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
        final boolean multiplexed = !docker.inspect(containerId).tty();
        final String tail = client.ctx().queryParamAsClass("tail", String.class).getOrDefault("200");
        final String since = client.ctx().queryParam("since");
        if (since != null && !since.isBlank()) {
            final DockerSocket.Stream stream = docker.logs(containerId, running, "all", since);
            follows.serve(client, service, stream, Follows.Wanted.ALWAYS, sink -> {
                LogFrames.read(stream.body(), multiplexed, line -> sink.send("line", line));
                if (!running) {
                    sink.send("eof", "stopped");
                }
            });
            return;
        }
        final int wanted = parseTail(tail);
        if (running
                && (wanted == 0 || archive.archives(service, clock.instant()).isEmpty())) {
            followDirectly(client, service, containerId, multiplexed, wanted);
            return;
        }
        final List<String> dockerLines = wanted > 0 ? docker.recentLines(containerId, wanted, multiplexed) : List.of();
        if (!running) {
            follows.serve(client, service, () -> {}, Follows.Wanted.ALWAYS, sink -> {
                emitBacklog(sink, service, wanted, dockerLines);
                for (final String line : dockerLines) {
                    sink.send("line", line);
                }
                sink.send("eof", "stopped");
            });
            return;
        }
        final @Nullable String followSince = newestTimestamp(dockerLines);
        final Set<String> overlap = overlapAtTimestamp(dockerLines, followSince);
        final DockerSocket.Stream stream = followSince != null
                ? docker.logs(containerId, true, "all", followSince)
                : docker.logs(containerId, true, "0", null);
        follows.serve(client, service, stream, Follows.Wanted.ALWAYS, sink -> {
            emitBacklog(sink, service, wanted, dockerLines);
            for (final String line : dockerLines) {
                sink.send("line", line);
            }
            LogFrames.read(stream.body(), multiplexed, line -> {
                if (!overlap.remove(line)) {
                    sink.send("line", line);
                }
            });
        });
    }

    private void followDirectly(
            final SseClient client,
            final String service,
            final String containerId,
            final boolean multiplexed,
            final int wanted) {
        final DockerSocket.Stream stream = docker.logs(containerId, true, String.valueOf(wanted), null);
        follows.serve(
                client,
                service,
                stream,
                Follows.Wanted.ALWAYS,
                sink -> LogFrames.read(stream.body(), multiplexed, line -> sink.send("line", line)));
    }

    /** {@link AgentWire#LOG_CAPACITY}: lines the console can offer, Docker's and then the archive's. */
    public void capacity(final Context ctx) {
        final int max = Math.min(
                CAPACITY_MAX, ctx.queryParamAsClass("max", Integer.class).getOrDefault(CAPACITY_MAX));
        ctx.json(new AgentWire.LogCapacity(capacity(ctx.pathParam("service"), max)));
    }

    int capacity(final String service, final int max) {
        final Docker.Container container = docker.latest(project, service).orElse(null);
        if (container == null) {
            return 0;
        }
        final String containerId = container.id();
        final boolean multiplexed = !docker.inspect(containerId).tty();
        final List<String> lines = docker.recentLines(containerId, max, multiplexed);
        if (lines.size() >= max) {
            return max;
        }
        return lines.size()
                + archive.before(service, oldest(lines, clock.instant()), max - lines.size())
                        .lineCount();
    }

    /**
     * What the console shows above the live lines when Docker alone cannot fill the window.
     *
     * Earlier runs from the volume, oldest first, and an empty {@code end} event first when nothing older is left.
     */
    private void emitBacklog(
            final Follows.Sink sink, final String service, final int wanted, final List<String> dockerLines) {
        if (wanted <= 0 || dockerLines.size() >= wanted) {
            return;
        }
        final LogArchive.Backlog earlier =
                archive.before(service, oldest(dockerLines, clock.instant()), wanted - dockerLines.size());
        if (earlier.exhausted()) {
            sink.send("end", "");
        }
        for (final LogArchive.Run run : earlier.runs()) {
            sink.send("run", run.label());
            for (final String line : run.lines()) {
                sink.send("line", line);
            }
        }
    }

    private static int parseTail(final String tail) {
        try {
            return Math.max(0, Integer.parseInt(tail));
        } catch (final NumberFormatException notNumber) {
            return 0;
        }
    }

    private static @Nullable String newestTimestamp(final List<String> dockerLines) {
        for (int i = dockerLines.size() - 1; i >= 0; i--) {
            final String line = dockerLines.get(i);
            final int space = line.indexOf(' ');
            if (space > 0) {
                final String stamp = line.substring(0, space);
                try {
                    Instant.parse(stamp);
                    return stamp;
                } catch (final DateTimeParseException notStamped) {
                    // keep walking backward
                }
            }
        }
        return null;
    }

    private static Set<String> overlapAtTimestamp(final List<String> dockerLines, final @Nullable String stamp) {
        final Set<String> seen = new HashSet<>();
        if (stamp == null) {
            return seen;
        }
        for (int i = dockerLines.size() - 1; i >= 0; i--) {
            final String line = dockerLines.get(i);
            if (line.startsWith(stamp)) {
                seen.add(line);
            } else if (!seen.isEmpty()) {
                break;
            }
        }
        return seen;
    }

    /** The timestamp Docker put in front of the first line, or now when there is none. */
    static Instant oldest(final List<String> dockerLines, final Instant now) {
        if (!dockerLines.isEmpty()) {
            final String first = dockerLines.getFirst();
            final int space = first.indexOf(' ');
            if (space > 0) {
                try {
                    return Instant.parse(first.substring(0, space));
                } catch (final DateTimeParseException notStamped) {
                    // falls through to now
                }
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
