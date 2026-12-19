package eu.nordtal.season.stewardagent.measure;

import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Measures the disk space of the volume of one service with {@code du -sk}, cached briefly per service. */
public final class VolumeSizes {

    private static final Logger log = LoggerFactory.getLogger(VolumeSizes.class);

    /** A compose service name, so a path segment cannot climb out of the volumes. */
    private static final Pattern SERVICE = Pattern.compile("[a-z0-9][a-z0-9-]*");

    /** Maximum wall time for a single {@code du -sk} walk before killing the subprocess. */
    private static final Duration DU_TIMEOUT = Duration.ofSeconds(30);

    /** How long one successful measurement stays cached to absorb bursts of disk-usage polls. */
    static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private record Cached(OptionalLong bytes, long expiresAtNanos) {}

    private final @Nullable Path volumes;
    private final Function<Path, OptionalLong> measurer;
    private final LongSupplier nanoClock;
    private final Duration ttl;
    private final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<OptionalLong>> inFlight = new ConcurrentHashMap<>();

    public VolumeSizes(final @Nullable Path volumes) {
        this(volumes, VolumeSizes::du, System::nanoTime, CACHE_TTL);
    }

    VolumeSizes(
            final @Nullable Path volumes,
            final Function<Path, OptionalLong> measurer,
            final LongSupplier nanoClock,
            final Duration ttl) {
        this.volumes = volumes;
        this.measurer = Objects.requireNonNull(measurer, "measurer");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
    }

    /** {@code GET} {@link AgentWire#DISK}: a {@code 404} for a service without a volume here. */
    public void route(final Context ctx) {
        final String service = ctx.pathParam("service");
        final Path root = volumes;
        if (root == null || !SERVICE.matcher(service).matches() || !Files.isDirectory(root.resolve(service))) {
            throw new NotFoundResponse("no volume of " + service + " is mounted here");
        }
        final OptionalLong bytes = measure(service, root.resolve(service));
        ctx.json(new AgentWire.Disk(bytes.isPresent() ? bytes.getAsLong() : null));
    }

    OptionalLong measure(final String service, final Path path) {
        final long now = nanoClock.getAsLong();
        final @Nullable Cached cached = cache.get(service);
        if (cached != null && now - cached.expiresAtNanos() < 0) {
            return cached.bytes();
        }
        final CompletableFuture<OptionalLong> created = new CompletableFuture<>();
        final @Nullable CompletableFuture<OptionalLong> existing = inFlight.putIfAbsent(service, created);
        if (existing != null) {
            return awaitInFlight(existing);
        }
        try {
            final OptionalLong measured = measurer.apply(path);
            if (measured.isPresent()) {
                cache.put(service, new Cached(measured, nanoClock.getAsLong() + ttl.toNanos()));
            }
            created.complete(measured);
            return measured;
        } catch (final Throwable failed) {
            created.completeExceptionally(failed);
            throw failed;
        } finally {
            inFlight.remove(service, created);
        }
    }

    private static OptionalLong awaitInFlight(final CompletableFuture<OptionalLong> existing) {
        try {
            return existing.get();
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return OptionalLong.empty();
        } catch (final ExecutionException failed) {
            return OptionalLong.empty();
        }
    }

    /** {@code du -sk}, in bytes; empty when it fails or takes longer than half a minute. */
    public static OptionalLong du(final Path path) {
        final Process process;
        try {
            process = new ProcessBuilder("du", "-sk", path.toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (final IOException failed) {
            log.warn("du failed: path={} cause={}", path, failed.toString());
            return OptionalLong.empty();
        }
        return awaitDu(process, path, DU_TIMEOUT);
    }

    static OptionalLong awaitDu(final Process process, final Path path, final Duration timeout) {
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                log.warn("du timed out, process stopped: path={} timeout={}", path, timeout);
                return OptionalLong.empty();
            }
            // du exits 1 when a file vanished under it, which a running server does all the time; the total stands.
            final String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            final int tab = out.indexOf('\t');
            if (tab <= 0) {
                return OptionalLong.empty();
            }
            return OptionalLong.of(Long.parseLong(out.substring(0, tab)) * 1024L);
        } catch (final IOException | NumberFormatException failed) {
            process.destroyForcibly();
            log.warn("du failed: path={} cause={}", path, failed.toString());
            return OptionalLong.empty();
        } catch (final InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return OptionalLong.empty();
        }
    }
}
