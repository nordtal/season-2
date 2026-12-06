package eu.nordtal.season.proxy.gate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Records which backends are suspended. {@link BackendKick} and {@code PackStation#releaseFailed} suspend a backend.
 */
public final class BackendHealth {

    /** The time that a backend stays suspended. */
    public static final Duration RETRY = Duration.ofSeconds(10);

    /** Observed routing state for one backend server. */
    public record Status(
            String server,
            boolean suspended,
            @Nullable Instant suspendedUntil,
            @Nullable Instant lastOutcomeAt,
            @Nullable String lastOutcome) {}

    private record Entry(@Nullable Instant suspendedUntil, Instant lastOutcomeAt, String lastOutcome) {}

    private final Clock clock;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    public BackendHealth(final Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Suspends the server for {@link #RETRY}. A {@code null} server is ignored. */
    public void suspend(final String server) {
        if (server != null) {
            final Instant now = clock.instant();
            entries.put(server, new Entry(now.plus(RETRY), now, "suspended"));
        }
    }

    /** Ends the suspension of the server. A {@code null} server is ignored. */
    public void clear(final String server) {
        if (server != null) {
            final Instant now = clock.instant();
            entries.put(server, new Entry(null, now, "reachable"));
        }
    }

    /** Returns whether the server is suspended. It is {@code false} for {@code null} and for an unknown server. */
    public boolean isSuspended(final String server) {
        if (server == null) {
            return false;
        }
        final Entry entry = entries.get(server);
        return entry != null
                && entry.suspendedUntil() != null
                && clock.instant().isBefore(entry.suspendedUntil());
    }

    /** Returns a snapshot of observed backend routing states at {@code now}. */
    public Map<String, Status> snapshot(final Instant now) {
        final Map<String, Status> result = new LinkedHashMap<>();
        entries.forEach((server, entry) -> {
            final boolean suspended = entry.suspendedUntil() != null && now.isBefore(entry.suspendedUntil());
            result.put(
                    server,
                    new Status(
                            server,
                            suspended,
                            suspended ? entry.suspendedUntil() : null,
                            entry.lastOutcomeAt(),
                            entry.lastOutcome()));
        });
        return Map.copyOf(result);
    }
}
