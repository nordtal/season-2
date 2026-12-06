package eu.nordtal.season.steward.stack;

import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Caches read-only update previews per scope and coordinates explicit manual check attempts across Updates and Plugins.
 *
 * On failure, prior cached previews and their last successful check timestamp are preserved.
 */
public final class UpdateChecks {

    private static final Logger log = LoggerFactory.getLogger(UpdateChecks.class);

    private static final int MAX_ATTEMPTS = 100;

    /** Lifecycle state of a manual update check attempt. */
    public enum AttemptStatus {
        PENDING,
        SUCCEEDED,
        PARTIAL,
        FAILED
    }

    /** Optional body of {@code POST /api/updates/checks}; omit {@code service} for whole-stack scope. */
    public record StartCheck(@Nullable String service) {}

    /**
     * One manual check attempt returned by {@code POST /api/updates/checks} and {@code GET /api/updates/checks/{id}}.
     *
     * @param lastUsableResolvedAt last successful resolver timestamp, preserved when this attempt fails
     */
    public record CheckAttempt(
            String id,
            AttemptStatus status,
            Instant attemptedAt,
            @Nullable Instant completedAt,
            @Nullable String service,
            @Nullable String resolverRevision,
            @Nullable String previewRevision,
            @Nullable Instant lastUsableResolvedAt,
            @Nullable String error) {}

    private record CachedPreview(AgentWire.UpdatePreview preview, Instant cachedAt) {}

    private final Function<@Nullable String, AgentWire.UpdatePreview> fetcher;
    private final Duration ttl;
    private final Executor executor;
    private final Supplier<Instant> clock;
    private final Runnable onChange;

    private final AtomicLong previewSequence = new AtomicLong();
    private final AtomicLong liveVersion = new AtomicLong();
    private final Map<String, CachedPreview> previews = new HashMap<>();
    private final Map<String, CheckAttempt> attempts = new HashMap<>();
    private final Deque<String> attemptOrder = new ArrayDeque<>();
    private final Map<String, String> inFlightByScope = new HashMap<>();
    private final Set<String> explicitAttempts = new HashSet<>();

    public UpdateChecks(
            final Function<@Nullable String, AgentWire.UpdatePreview> fetcher,
            final Duration ttl,
            final Executor executor,
            final Supplier<Instant> clock,
            final Runnable onChange) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.onChange = Objects.requireNonNull(onChange, "onChange");
    }

    /** Monotonic version incremented when any cached preview or check attempt changes, for the live stream. */
    public long version() {
        return liveVersion.get();
    }

    /** Returns the cached preview for {@code service}, refreshing only its own scope on cold read or TTL. */
    public AgentWire.UpdatePreview preview(final @Nullable String service) {
        final String key = scopeKey(service);
        final CachedPreview existing;
        synchronized (this) {
            existing = previews.get(key);
            if (existing != null) {
                if (existing.cachedAt().plus(ttl).isBefore(clock.get())) {
                    startOrJoinLocked(service, key, false);
                }
                return existing.preview();
            }
        }
        final AgentWire.UpdatePreview fresh = fetcher.apply(service);
        return cacheScoped(key, fresh);
    }

    /** Starts a new manual check attempt for {@code service} (or whole stack), or joins one already in flight. */
    public synchronized CheckAttempt startOrJoin(final @Nullable String service) {
        return startOrJoinLocked(service, scopeKey(service), true);
    }

    /** Looks up a check attempt by its opaque attempt ID. */
    public synchronized Optional<CheckAttempt> attempt(final String id) {
        return Optional.ofNullable(attempts.get(id));
    }

    /** Stores a freshly evaluated preview (for example from a 409 conflict) and notifies live subscribers. */
    public AgentWire.UpdatePreview recordFresh(final @Nullable String service, final AgentWire.UpdatePreview preview) {
        final String previewRev = "prev-" + previewSequence.incrementAndGet();
        final AgentWire.UpdatePreview stamped =
                UpdatePreviewWire.withRevisions(preview, preview.resolverRevision(), previewRev);
        synchronized (this) {
            invalidateAll();
            previews.put(scopeKey(service), new CachedPreview(stamped, clock.get()));
        }
        notifyChanged();
        return stamped;
    }

    private AgentWire.UpdatePreview cacheScoped(final String key, final AgentWire.UpdatePreview preview) {
        final String previewRev = "prev-" + previewSequence.incrementAndGet();
        final AgentWire.UpdatePreview stamped =
                UpdatePreviewWire.withRevisions(preview, preview.resolverRevision(), previewRev);
        synchronized (this) {
            previews.put(key, new CachedPreview(stamped, clock.get()));
        }
        return stamped;
    }

    /** Marks all cached previews stale after a run mutates the stack without discarding prior usable data. */
    public synchronized void invalidateAll() {
        final Instant expired = Instant.EPOCH;
        for (final Map.Entry<String, CachedPreview> entry : previews.entrySet()) {
            entry.setValue(new CachedPreview(entry.getValue().preview(), expired));
        }
    }

    private CheckAttempt startOrJoinLocked(final @Nullable String service, final String key, final boolean explicit) {
        final String activeId = inFlightByScope.get(key);
        if (activeId != null) {
            final CheckAttempt active = attempts.get(activeId);
            if (active != null && active.status() == AttemptStatus.PENDING) {
                if (explicit) {
                    explicitAttempts.add(activeId);
                }
                return active;
            }
        }
        final CachedPreview prior = previews.get(key);
        final String id = UUID.randomUUID().toString();
        final CheckAttempt started = new CheckAttempt(
                id,
                AttemptStatus.PENDING,
                clock.get(),
                null,
                service,
                prior == null ? null : prior.preview().resolverRevision(),
                prior == null ? null : prior.preview().previewRevision(),
                prior == null ? null : prior.preview().resolvedAt(),
                null);
        putAttemptLocked(started);
        inFlightByScope.put(key, id);
        if (explicit) {
            explicitAttempts.add(id);
        }
        try {
            executor.execute(() -> runAttempt(id, service, key));
        } catch (final RejectedExecutionException shuttingDown) {
            final CheckAttempt failed = new CheckAttempt(
                    id,
                    AttemptStatus.FAILED,
                    started.attemptedAt(),
                    clock.get(),
                    service,
                    started.resolverRevision(),
                    started.previewRevision(),
                    started.lastUsableResolvedAt(),
                    "Steward is shutting down.");
            putAttemptLocked(failed);
            inFlightByScope.remove(key, id);
            explicitAttempts.remove(id);
            return failed;
        }
        return started;
    }

    private void runAttempt(final String id, final @Nullable String service, final String key) {
        try {
            final AgentWire.UpdatePreview fresh = fetcher.apply(service);
            final String previewRev = "prev-" + previewSequence.incrementAndGet();
            final AgentWire.UpdatePreview stamped =
                    UpdatePreviewWire.withRevisions(fresh, fresh.resolverRevision(), previewRev);
            final AttemptStatus status =
                    stamped.coverage() == UpdatePreviewWire.Coverage.INCOMPLETE || stamped.hasFailures()
                            ? AttemptStatus.PARTIAL
                            : AttemptStatus.SUCCEEDED;
            final boolean explicit;
            final boolean shouldNotify;
            synchronized (this) {
                explicit = explicitAttempts.remove(id);
                final CachedPreview prior = previews.get(key);
                if (explicit) {
                    invalidateAll();
                }
                previews.put(key, new CachedPreview(stamped, clock.get()));
                final CheckAttempt priorAttempt = attempts.get(id);
                final Instant attemptedAt = priorAttempt == null ? clock.get() : priorAttempt.attemptedAt();
                putAttemptLocked(new CheckAttempt(
                        id,
                        status,
                        attemptedAt,
                        clock.get(),
                        service,
                        stamped.resolverRevision(),
                        stamped.previewRevision(),
                        stamped.resolvedAt(),
                        null));
                inFlightByScope.remove(key, id);
                shouldNotify = explicit || passivePreviewChanged(prior, stamped);
            }
            if (shouldNotify) {
                notifyChanged();
            }
        } catch (final RuntimeException failed) {
            recordAttemptFailure(id, service, key, failed);
        }
    }

    private void recordAttemptFailure(
            final String id, final @Nullable String service, final String key, final RuntimeException failed) {
        final String message = failureMessage(failed);
        log.warn("update check attempt failed, previous preview kept: id={} service={} cause={}", id, service, message);
        final boolean explicit;
        synchronized (this) {
            explicit = explicitAttempts.remove(id);
            final CheckAttempt prior = attempts.get(id);
            final CachedPreview existing = previews.get(key);
            final Instant attemptedAt = prior == null ? clock.get() : prior.attemptedAt();
            putAttemptLocked(new CheckAttempt(
                    id,
                    AttemptStatus.FAILED,
                    attemptedAt,
                    clock.get(),
                    service,
                    existing == null ? null : existing.preview().resolverRevision(),
                    existing == null ? null : existing.preview().previewRevision(),
                    existing == null ? null : existing.preview().resolvedAt(),
                    message));
            inFlightByScope.remove(key, id);
        }
        if (explicit) {
            notifyChanged();
        }
    }

    private void putAttemptLocked(final CheckAttempt attempt) {
        if (!attempts.containsKey(attempt.id())) {
            attemptOrder.addLast(attempt.id());
            while (attemptOrder.size() > MAX_ATTEMPTS) {
                final String oldest = attemptOrder.removeFirst();
                attempts.remove(oldest);
            }
        }
        attempts.put(attempt.id(), attempt);
    }

    private void notifyChanged() {
        liveVersion.incrementAndGet();
        onChange.run();
    }

    private static boolean passivePreviewChanged(
            final @Nullable CachedPreview prior, final AgentWire.UpdatePreview fresh) {
        if (prior == null) {
            return true;
        }
        final AgentWire.UpdatePreview previous = prior.preview();
        return !Objects.equals(previous.precondition(), fresh.precondition())
                || !Objects.equals(previous.resolvedAt(), fresh.resolvedAt())
                || previous.coverage() != fresh.coverage();
    }

    private static String scopeKey(final @Nullable String service) {
        return service == null ? "" : service;
    }

    private static String failureMessage(final RuntimeException failure) {
        if (failure instanceof InternalClient.Failure internal) {
            return AgentClient.sentence(internal);
        }
        return failure.getMessage() == null || failure.getMessage().isBlank()
                ? failure.getClass().getSimpleName()
                : failure.getMessage();
    }
}
