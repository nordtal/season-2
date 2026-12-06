package eu.nordtal.season.stewardagent;

import eu.nordtal.season.internalapi.InternalServer;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.stewardagent.docker.Console;
import eu.nordtal.season.stewardagent.docker.Containers;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerException;
import eu.nordtal.season.stewardagent.docker.ProxyStatusReader;
import eu.nordtal.season.stewardagent.measure.Sampler;
import eu.nordtal.season.stewardagent.topology.ComposeTopology;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.HttpResponseException;
import io.javalin.http.NotFoundResponse;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The routes that read the daemon. Every failure leaves as an {@link AgentWire.Refusal}. */
final class AgentRoutes {

    private static final Logger log = LoggerFactory.getLogger(AgentRoutes.class);

    /** How long a {@code /system/df} reading stays cached before Docker is asked again. */
    static final Duration DISK_USAGE_TTL = Duration.ofSeconds(90);

    private final Docker docker;
    private final Containers containers;
    private final Console console;
    private final ProxyStatusReader proxyStatuses;
    private final Sampler sampler;
    private final ComposeTopology topology;
    private final Clock clock;

    private final Object diskLock = new Object();
    private Docker.@Nullable DiskUsage cachedDiskUsage;
    private @Nullable Instant diskUsageAt;

    AgentRoutes(
            final Docker docker,
            final Containers containers,
            final Console console,
            final ProxyStatusReader proxyStatuses,
            final Sampler sampler,
            final ComposeTopology topology,
            final Clock clock) {
        this.docker = docker;
        this.containers = containers;
        this.console = console;
        this.proxyStatuses = proxyStatuses;
        this.sampler = sampler;
        this.topology = topology;
        this.clock = clock;
    }

    void register(final JavalinConfig config) {
        config.routes.get(AgentWire.TOPOLOGY, ctx -> ctx.json(topology.read()));
        config.routes.get(AgentWire.CONTAINERS, ctx -> ctx.json(containers.list(sampler.latestByService())));
        config.routes.get(AgentWire.CONTAINER, this::one);
        config.routes.get(AgentWire.PROXY_STATUS, ctx -> ctx.json(proxyStatuses.read()));
        config.routes.get(AgentWire.IMAGES, ctx -> ctx.json(containers.images()));
        config.routes.post(AgentWire.CONSOLE, this::console);
        config.routes.get(AgentWire.HOST, ctx -> ctx.json(host()));
        config.routes.get(AgentWire.SAMPLES, ctx -> ctx.json(sampler.after(after(ctx))));
        refusals(config);
    }

    private void one(final Context ctx) {
        final String service = ctx.pathParam("service");
        ctx.json(containers
                .one(service, sampler.latestByService().get(service))
                .orElseThrow(() -> new NotFoundResponse("no container for " + service)));
    }

    private void console(final Context ctx) {
        final AgentWire.ConsoleLine line = InternalServer.body(ctx, AgentWire.ConsoleLine.class);
        // Gson leaves a missing field null whatever the record declares.
        if (line == null || line.command() == null || line.actor() == null) {
            throw new BadRequestResponse("a console line carries the command and who typed it");
        }
        final AgentWire.ConsoleReceipt receipt =
                console.send(ctx.pathParam("service"), line.command().strip(), line.actor(), line.commandId());
        ctx.status(202).json(receipt);
    }

    private AgentWire.Host host() {
        final AgentWire.Round round = sampler.latest();
        final AgentWire.HostNumbers numbers = round == null ? null : round.host();
        final String unreadable = numbers != null
                ? null
                : round == null ? "the sampler has not taken its first round yet" : "/proc could not be read";
        try {
            final Docker.DiskUsage usage = cachedDiskUsage();
            return new AgentWire.Host(numbers, unreadable, usage.imagesBytes(), usage.volumesBytes(), null);
        } catch (final DockerException e) {
            return new AgentWire.Host(numbers, unreadable, null, null, e.getMessage());
        }
    }

    private Docker.DiskUsage cachedDiskUsage() {
        synchronized (diskLock) {
            final Instant now = clock.instant();
            if (cachedDiskUsage != null
                    && diskUsageAt != null
                    && !diskUsageAt.plus(DISK_USAGE_TTL).isBefore(now)) {
                return cachedDiskUsage;
            }
            final Docker.DiskUsage fresh = docker.diskUsage();
            cachedDiskUsage = fresh;
            diskUsageAt = now;
            return fresh;
        }
    }

    private static @Nullable Instant after(final Context ctx) {
        final String after = ctx.queryParam("after");
        if (after == null || after.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(after);
        } catch (final DateTimeParseException malformed) {
            throw new BadRequestResponse("after is an ISO instant, not " + after);
        }
    }

    /** Maps a daemon failure and a compose failure to 502 and a refused request to 400. */
    static void refusals(final JavalinConfig config) {
        config.routes.exception(DockerException.class, (failure, ctx) -> {
            log.warn("docker daemon not answering: cause={}", failure.getMessage());
            ctx.status(502).json(new AgentWire.Refusal(String.valueOf(failure.getMessage()), "docker"));
        });
        config.routes.exception(UncheckedIOException.class, (failure, ctx) -> {
            log.warn("compose not answering: cause={}", failure.getMessage());
            ctx.status(502).json(new AgentWire.Refusal(String.valueOf(failure.getMessage()), "compose"));
        });
        config.routes.exception(
                HttpResponseException.class,
                (failure, ctx) -> ctx.status(failure.getStatus())
                        .json(new AgentWire.Refusal(String.valueOf(failure.getMessage()), AgentWire.SERVICE)));
        config.routes.exception(
                IllegalArgumentException.class,
                (failure, ctx) -> ctx.status(400)
                        .json(new AgentWire.Refusal(String.valueOf(failure.getMessage()), AgentWire.SERVICE)));
    }
}
