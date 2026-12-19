package eu.nordtal.season.steward.stack;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.steward.settings.SettingsApi;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Records saved non-live settings and plugin files as pending restarts and evaluates them against container starts. */
final class RestartMarks implements SettingsApi.RestartMarker {

    private static final Logger log = LoggerFactory.getLogger(RestartMarks.class);

    private final RestartMarkStore store;
    private final AgentClient agent;
    private final Supplier<AgentWire.Topology> topology;

    RestartMarks(final RestartMarkStore store, final AgentClient agent, final Supplier<AgentWire.Topology> topology) {
        this.store = Objects.requireNonNull(store, "store");
        this.agent = Objects.requireNonNull(agent, "agent");
        this.topology = Objects.requireNonNull(topology, "topology");
    }

    @Override
    public void mark(
            final String service, final RestartMarkStore.SourceKind kind, final String key, final Actor actor) {
        if (SettingStore.NETWORK.equals(service)) {
            for (final String target : networkFallbackTargets()) {
                markOne(target, kind, key, actor);
            }
            return;
        }
        markOne(service, kind, key, actor);
    }

    private void markOne(
            final String service, final RestartMarkStore.SourceKind kind, final String key, final Actor actor) {
        final @Nullable Instant startedAt = currentStartedAt(service);
        try {
            store.mark(service, kind, key, startedAt, actor);
        } catch (final RuntimeException failed) {
            log.warn(
                    "recording restart mark failed: service={} kind={} key={} cause={}",
                    service,
                    kind,
                    key,
                    failed.toString());
        }
    }

    private List<String> networkFallbackTargets() {
        try {
            return topology.get().services().stream()
                    .filter(entry -> !entry.oneShot() && entry.standbyOf() == null)
                    .filter(entry -> entry.group() == AgentWire.ServiceGroup.GAME
                            || entry.group() == AgentWire.ServiceGroup.NETWORK)
                    .map(AgentWire.Service::name)
                    .toList();
        } catch (final InternalClient.Failure unreachable) {
            log.warn("topology unreadable while marking network restart: cause={}", unreachable.getMessage());
            return List.of();
        }
    }

    private @Nullable Instant currentStartedAt(final String service) {
        try {
            return agent.container(service).map(RestartMarks::startedAtOf).orElse(null);
        } catch (final InternalClient.Failure unreachable) {
            log.warn(
                    "container start time unreadable while marking restart: service={} cause={}",
                    service,
                    unreachable.getMessage());
            return null;
        }
    }

    /** Reads every stored restart mark once and groups them by container service name. */
    Map<String, List<RestartMarkStore.RestartMark>> allByService() {
        final Map<String, List<RestartMarkStore.RestartMark>> byService = new LinkedHashMap<>();
        for (final RestartMarkStore.RestartMark mark : store.listAll()) {
            byService
                    .computeIfAbsent(mark.service(), ignored -> new ArrayList<>())
                    .add(mark);
        }
        return byService;
    }

    /** Evaluates pending restart marks for one container by reading only its marks from the store. */
    ServiceRows.@Nullable RestartPending evaluateFor(final AgentWire.Container container) {
        return evaluate(container, store.listFor(container.service()));
    }

    /** Evaluates {@code marks} against {@code container} and deletes marks already applied by a newer start. */
    ServiceRows.@Nullable RestartPending evaluate(
            final AgentWire.Container container, final List<RestartMarkStore.RestartMark> marks) {
        if (marks.isEmpty()) {
            return null;
        }
        final @Nullable Instant currentStartedAt = startedAtOf(container);
        final List<RestartMarkStore.RestartMark> active = new ArrayList<>(marks.size());
        for (final RestartMarkStore.RestartMark mark : marks) {
            if (RestartMarkStore.isActive(mark, currentStartedAt)) {
                active.add(mark);
            }
        }
        if (active.size() < marks.size()) {
            try {
                store.clearApplied(container.service(), currentStartedAt);
            } catch (final RuntimeException failed) {
                log.warn(
                        "clearing applied restart marks failed: service={} cause={}",
                        container.service(),
                        failed.toString());
            }
        }
        if (active.isEmpty()) {
            return null;
        }
        final Instant since = active.stream()
                .map(RestartMarkStore.RestartMark::markedAt)
                .min(Instant::compareTo)
                .orElseThrow();
        final List<ServiceRows.RestartReason> reasons = active.stream()
                .map(mark -> new ServiceRows.RestartReason(mark.kind(), mark.key(), mark.markedAt()))
                .toList();
        return new ServiceRows.RestartPending(since, reasons);
    }

    /** Returns the running container's parsed start time, or {@code null} when stopped or unparseable. */
    static @Nullable Instant startedAtOf(final AgentWire.Container container) {
        final @Nullable String raw = container.isRunning() ? container.startedAt() : null;
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (final DateTimeParseException malformed) {
            return null;
        }
    }
}
