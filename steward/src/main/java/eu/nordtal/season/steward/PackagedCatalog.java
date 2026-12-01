package eu.nordtal.season.steward;

import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.MessageBundle;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Shared cached snapshot of packaged message and document bundles read from steward-agent.
 * Eliminates repeated HTTP fan-out across Steward's text, document, search and settings endpoints.
 */
public final class PackagedCatalog {

    /** Immutable snapshot of every bundle ref and its parsed payload. */
    public record Snapshot(List<AgentWire.BundleRef> refs, Map<AgentWire.BundleRef, MessageBundle> bundles) {

        public Snapshot {
            refs = List.copyOf(refs);
            bundles = Map.copyOf(bundles);
        }

        /** Returns the bundle for {@code ref}, or {@code null} if not in this snapshot. */
        public @Nullable MessageBundle bundle(final AgentWire.BundleRef ref) {
            return bundles.get(ref);
        }
    }

    private record TimedSnapshot(Snapshot snapshot, Instant expiresAt) {}

    private final AgentClient agent;
    private final @Nullable Clock clock;
    private final Duration ttl;
    private volatile @Nullable TimedSnapshot cached;

    private PackagedCatalog(final AgentClient agent, final @Nullable Clock clock, final Duration ttl) {
        this.agent = Objects.requireNonNull(agent, "agent");
        this.clock = clock;
        this.ttl = Objects.requireNonNull(ttl, "ttl");
    }

    /** Returns a catalog that caches each full snapshot for {@code ttl} using {@code clock}. */
    public static PackagedCatalog cached(final AgentClient agent, final Clock clock, final Duration ttl) {
        return new PackagedCatalog(agent, Objects.requireNonNull(clock, "clock"), ttl);
    }

    /** Returns an uncached catalog that fetches fresh from {@code agent} on every call. */
    public static PackagedCatalog uncached(final AgentClient agent) {
        return new PackagedCatalog(agent, null, Duration.ZERO);
    }

    /** Returns the current packaged catalog snapshot, refreshing when expired. */
    public Snapshot snapshot() {
        if (clock == null || ttl.isZero() || ttl.isNegative()) {
            return fetch();
        }
        final Instant now = clock.instant();
        final @Nullable TimedSnapshot current = cached;
        if (current != null && now.isBefore(current.expiresAt())) {
            return current.snapshot();
        }
        synchronized (this) {
            final Instant check = clock.instant();
            final @Nullable TimedSnapshot recheck = cached;
            if (recheck != null && check.isBefore(recheck.expiresAt())) {
                return recheck.snapshot();
            }
            final Snapshot fresh = fetch();
            cached = new TimedSnapshot(fresh, check.plus(ttl));
            return fresh;
        }
    }

    /** Drops the cached snapshot so the next caller fetches fresh from steward-agent. */
    public void invalidate() {
        cached = null;
    }

    private Snapshot fetch() {
        final List<AgentWire.BundleRef> refs = List.copyOf(agent.bundles());
        final Map<AgentWire.BundleRef, MessageBundle> bundles = new LinkedHashMap<>();
        for (final AgentWire.BundleRef ref : refs) {
            bundles.put(ref, agent.bundle(ref.service(), ref.module()));
        }
        return new Snapshot(refs, bundles);
    }
}
