package eu.nordtal.season.steward.stack;

import eu.nordtal.season.internalapi.agent.AgentWire;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/** Tracks monotonic container health observations and computes freshness deadlines per service. */
final class HealthTracker {

    static final Duration INSPECTION_WINDOW = Duration.ofSeconds(90);
    static final Duration MIN_PROBE_WINDOW = Duration.ofSeconds(90);
    static final Duration PROBE_MARGIN = Duration.ofSeconds(30);
    static final Duration DEFAULT_INTERVAL = Duration.ofSeconds(30);
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_RETIRED_GENERATIONS = 32;

    private final Map<String, ServiceMemory> memory = new ConcurrentHashMap<>();

    /**
     * Effective health evidence for one service row after monotonic ordering.
     *
     * @param kind whether the container's healthcheck was read, absent or unreadable
     * @param verified true only when a fresh passing probe after process start is proven
     * @param retrying true when Docker still reports healthy after a failed probe
     * @param unreadableInspection true when the latest container inspection failed
     * @param healthExpiresAt when verified health proof expires, or {@code null} when unverified
     * @param observedExpiresAt when the container observation expires
     */
    public record HealthProof(
            AgentWire.HealthCheckKind kind,
            boolean verified,
            boolean retrying,
            boolean unreadableInspection,
            Instant listReadAt,
            @Nullable Instant inspectedAt,
            @Nullable Instant probeCompletedAt,
            @Nullable Integer probeExitCode,
            int failingStreak,
            @Nullable Long probeSequence,
            @Nullable Instant healthExpiresAt,
            Instant observedExpiresAt,
            String producerGeneration,
            long readSequence) {}

    private record ServiceMemory(
            String containerId,
            @Nullable Instant startedAt,
            String producerGeneration,
            long readSequence,
            AgentWire.HealthCheckKind kind,
            @Nullable String status,
            Instant listReadAt,
            @Nullable Instant inspectedAt,
            @Nullable Instant probeCompletedAt,
            @Nullable Integer probeExitCode,
            int failingStreak,
            @Nullable Long probeSequence,
            @Nullable String probeProducerGeneration,
            @Nullable Long intervalMillis,
            @Nullable Long timeoutMillis,
            boolean unreadableInspection,
            List<String> retiredGenerations) {}

    /** Updates monotonic state for {@code container} and returns its effective health proof at {@code now}. */
    @Nullable
    HealthProof observe(final AgentWire.Container container, final Instant now) {
        final AgentWire.HealthObservation obs = container.healthObservation();
        if (obs == null) {
            return null;
        }
        final @Nullable Instant startedAt = parseInstant(container.startedAt());
        final ServiceMemory updated =
                memory.compute(container.service(), (service, prev) -> merge(prev, container.id(), startedAt, obs));
        return toProof(updated, container.isRunning(), now);
    }

    private static ServiceMemory merge(
            final @Nullable ServiceMemory prev,
            final String containerId,
            final @Nullable Instant startedAt,
            final AgentWire.HealthObservation obs) {
        if (prev == null) {
            return initial(containerId, startedAt, obs, List.of());
        }
        final List<String> retired;
        if (prev.producerGeneration().equals(obs.producerGeneration())) {
            if (obs.readSequence() < prev.readSequence()) {
                return prev;
            }
            retired = prev.retiredGenerations();
        } else {
            if (prev.retiredGenerations().contains(obs.producerGeneration())) {
                return prev;
            }
            if (obs.listReadAt().isBefore(prev.listReadAt())) {
                return withRetired(prev, appendRetired(prev.retiredGenerations(), obs.producerGeneration()));
            }
            retired = appendRetired(prev.retiredGenerations(), prev.producerGeneration());
        }

        final boolean sameContainer = prev.containerId().equals(containerId);
        // Failed Docker inspect omits startedAt; preserve prior start and probe memory for the same container.
        final boolean keepUnreadableStart = obs.kind() == AgentWire.HealthCheckKind.UNREADABLE && startedAt == null;
        if (!sameContainer || (!Objects.equals(prev.startedAt(), startedAt) && !keepUnreadableStart)) {
            return initial(containerId, startedAt, obs, retired);
        }
        return switch (obs.kind()) {
            case UNREADABLE -> mergeUnreadable(prev, obs, retired);
            case ABSENT -> mergeAbsent(prev, obs, retired);
            case CHECKED -> mergeChecked(prev, startedAt, obs, retired);
        };
    }

    private static ServiceMemory initial(
            final String containerId,
            final @Nullable Instant startedAt,
            final AgentWire.HealthObservation obs,
            final List<String> retired) {
        final boolean probeValid = isProbeAfterStart(obs.probeCompletedAt(), startedAt);
        final boolean checked = obs.kind() == AgentWire.HealthCheckKind.CHECKED;
        return new ServiceMemory(
                containerId,
                startedAt,
                obs.producerGeneration(),
                obs.readSequence(),
                obs.kind(),
                checked ? obs.status() : null,
                obs.listReadAt(),
                obs.inspectedAt(),
                checked && probeValid ? obs.probeCompletedAt() : null,
                checked && probeValid ? obs.probeExitCode() : null,
                checked && probeValid ? obs.failingStreak() : 0,
                checked && probeValid ? obs.probeSequence() : null,
                checked && probeValid ? obs.producerGeneration() : null,
                obs.intervalMillis(),
                obs.timeoutMillis(),
                obs.kind() == AgentWire.HealthCheckKind.UNREADABLE,
                retired);
    }

    private static ServiceMemory mergeUnreadable(
            final ServiceMemory prev, final AgentWire.HealthObservation obs, final List<String> retired) {
        final Instant listReadAt = maxInstant(prev.listReadAt(), obs.listReadAt());
        return new ServiceMemory(
                prev.containerId(),
                prev.startedAt(),
                obs.producerGeneration(),
                obs.readSequence(),
                prev.kind(),
                prev.status(),
                listReadAt,
                prev.inspectedAt(),
                prev.probeCompletedAt(),
                prev.probeExitCode(),
                prev.failingStreak(),
                prev.probeSequence(),
                prev.probeProducerGeneration(),
                prev.intervalMillis(),
                prev.timeoutMillis(),
                true,
                retired);
    }

    private static ServiceMemory mergeAbsent(
            final ServiceMemory prev, final AgentWire.HealthObservation obs, final List<String> retired) {
        return new ServiceMemory(
                prev.containerId(),
                prev.startedAt(),
                obs.producerGeneration(),
                obs.readSequence(),
                AgentWire.HealthCheckKind.ABSENT,
                null,
                maxInstant(prev.listReadAt(), obs.listReadAt()),
                obs.inspectedAt(),
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                false,
                retired);
    }

    private static ServiceMemory mergeChecked(
            final ServiceMemory prev,
            final @Nullable Instant startedAt,
            final AgentWire.HealthObservation obs,
            final List<String> retired) {
        final boolean incomingValid = isProbeAfterStart(obs.probeCompletedAt(), startedAt);
        final boolean acceptProbe = isProbeNewerOrEqual(prev, obs, incomingValid);
        final Instant listReadAt = maxInstant(prev.listReadAt(), obs.listReadAt());
        final @Nullable Instant inspectedAt = maxNullable(prev.inspectedAt(), obs.inspectedAt());
        final @Nullable Long interval = obs.intervalMillis() != null ? obs.intervalMillis() : prev.intervalMillis();
        final @Nullable Long timeout = obs.timeoutMillis() != null ? obs.timeoutMillis() : prev.timeoutMillis();
        if (!acceptProbe) {
            return new ServiceMemory(
                    prev.containerId(),
                    prev.startedAt(),
                    obs.producerGeneration(),
                    obs.readSequence(),
                    AgentWire.HealthCheckKind.CHECKED,
                    prev.status(),
                    listReadAt,
                    inspectedAt,
                    prev.probeCompletedAt(),
                    prev.probeExitCode(),
                    prev.failingStreak(),
                    prev.probeSequence(),
                    prev.probeProducerGeneration(),
                    interval,
                    timeout,
                    false,
                    retired);
        }
        return new ServiceMemory(
                prev.containerId(),
                prev.startedAt(),
                obs.producerGeneration(),
                obs.readSequence(),
                AgentWire.HealthCheckKind.CHECKED,
                obs.status(),
                listReadAt,
                inspectedAt,
                incomingValid ? obs.probeCompletedAt() : null,
                incomingValid ? obs.probeExitCode() : null,
                incomingValid ? obs.failingStreak() : 0,
                incomingValid ? obs.probeSequence() : null,
                incomingValid ? obs.producerGeneration() : null,
                interval,
                timeout,
                false,
                retired);
    }

    private static boolean isProbeNewerOrEqual(
            final ServiceMemory prev, final AgentWire.HealthObservation obs, final boolean incomingValid) {
        if (prev.kind() != AgentWire.HealthCheckKind.CHECKED || prev.probeCompletedAt() == null) {
            return true;
        }
        if (!incomingValid || obs.probeCompletedAt() == null) {
            return "starting".equalsIgnoreCase(obs.status()) || "unhealthy".equalsIgnoreCase(obs.status());
        }
        final int timeCmp = obs.probeCompletedAt().compareTo(prev.probeCompletedAt());
        if (timeCmp > 0) {
            return true;
        }
        if (timeCmp < 0) {
            return false;
        }
        final boolean sameProbeGeneration = Objects.equals(obs.producerGeneration(), prev.probeProducerGeneration());
        if (sameProbeGeneration && obs.probeSequence() != null && prev.probeSequence() != null) {
            if (obs.probeSequence() > prev.probeSequence()) {
                return true;
            }
            if (obs.probeSequence() < prev.probeSequence()) {
                return false;
            }
        }
        return Objects.equals(obs.probeExitCode(), prev.probeExitCode())
                || (obs.probeExitCode() != null && obs.probeExitCode() != 0);
    }

    private static ServiceMemory withRetired(final ServiceMemory prev, final List<String> retired) {
        return new ServiceMemory(
                prev.containerId(),
                prev.startedAt(),
                prev.producerGeneration(),
                prev.readSequence(),
                prev.kind(),
                prev.status(),
                prev.listReadAt(),
                prev.inspectedAt(),
                prev.probeCompletedAt(),
                prev.probeExitCode(),
                prev.failingStreak(),
                prev.probeSequence(),
                prev.probeProducerGeneration(),
                prev.intervalMillis(),
                prev.timeoutMillis(),
                prev.unreadableInspection(),
                retired);
    }

    private static List<String> appendRetired(final List<String> existing, final String generation) {
        if (existing.contains(generation)) {
            return existing;
        }
        final List<String> next = new ArrayList<>(existing.size() + 1);
        final int start = existing.size() >= MAX_RETIRED_GENERATIONS ? 1 : 0;
        for (int i = start; i < existing.size(); i++) {
            next.add(existing.get(i));
        }
        next.add(generation);
        return List.copyOf(next);
    }

    private static HealthProof toProof(final ServiceMemory state, final boolean running, final Instant now) {
        final Instant observedExpiresAt = state.listReadAt().plus(INSPECTION_WINDOW);
        final boolean probeValid = isProbeAfterStart(state.probeCompletedAt(), state.startedAt());
        final boolean healthyStatus =
                state.kind() == AgentWire.HealthCheckKind.CHECKED && "healthy".equalsIgnoreCase(state.status());
        final boolean failedProbe =
                state.failingStreak() > 0 || (state.probeExitCode() != null && state.probeExitCode() != 0);
        final boolean retrying = running && !state.unreadableInspection() && healthyStatus && probeValid && failedProbe;
        final @Nullable Instant healthExpiresAt = computeHealthExpiry(state, healthyStatus, probeValid, failedProbe);
        final boolean verified = running
                && !state.unreadableInspection()
                && healthExpiresAt != null
                && now.isBefore(healthExpiresAt)
                && now.isBefore(observedExpiresAt);
        return new HealthProof(
                state.kind(),
                verified,
                retrying,
                state.unreadableInspection(),
                state.listReadAt(),
                state.inspectedAt(),
                state.probeCompletedAt(),
                state.probeExitCode(),
                state.failingStreak(),
                state.probeSequence(),
                healthExpiresAt,
                observedExpiresAt,
                state.producerGeneration(),
                state.readSequence());
    }

    private static @Nullable Instant computeHealthExpiry(
            final ServiceMemory state,
            final boolean healthyStatus,
            final boolean probeValid,
            final boolean failedProbe) {
        if (!healthyStatus
                || !probeValid
                || failedProbe
                || state.inspectedAt() == null
                || state.probeCompletedAt() == null
                || !Integer.valueOf(0).equals(state.probeExitCode())) {
            return null;
        }
        final Instant inspectLimit = state.inspectedAt().plus(INSPECTION_WINDOW);
        final Instant probeLimit =
                state.probeCompletedAt().plus(probeWindow(state.intervalMillis(), state.timeoutMillis()));
        return inspectLimit.isBefore(probeLimit) ? inspectLimit : probeLimit;
    }

    static Duration probeWindow(final @Nullable Long intervalMillis, final @Nullable Long timeoutMillis) {
        final long interval =
                intervalMillis != null && intervalMillis > 0 ? intervalMillis : DEFAULT_INTERVAL.toMillis();
        final long timeout = timeoutMillis != null && timeoutMillis > 0 ? timeoutMillis : DEFAULT_TIMEOUT.toMillis();
        final long computed = 2L * (interval + timeout) + PROBE_MARGIN.toMillis();
        return Duration.ofMillis(Math.max(MIN_PROBE_WINDOW.toMillis(), computed));
    }

    private static boolean isProbeAfterStart(
            final @Nullable Instant probeCompletedAt, final @Nullable Instant startedAt) {
        return probeCompletedAt != null && (startedAt == null || !probeCompletedAt.isBefore(startedAt));
    }

    private static @Nullable Instant parseInstant(final @Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (final DateTimeParseException ignored) {
            return null;
        }
    }

    private static Instant maxInstant(final Instant first, final Instant second) {
        return second.isAfter(first) ? second : first;
    }

    private static @Nullable Instant maxNullable(final @Nullable Instant first, final @Nullable Instant second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return second.isAfter(first) ? second : first;
    }
}
