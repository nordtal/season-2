package eu.nordtal.season.steward.stack;

import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.online.OnlinePlayer;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.update.ServiceHold;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.steward.alert.StackAlerts;
import eu.nordtal.season.steward.alert.StackReading;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Builds the rows of {@code /api/services} and {@code /api/services/{name}}. */
public final class ServiceRows {

    /** The time after a run finishes during which its services still count as moving. */
    static final Duration AFTER_RUN = Duration.ofMinutes(2);

    private final AgentClient agent;
    private final Supplier<AgentWire.Topology> topology;
    private final UpdateDirectory updates;
    private final ServicesApi players;
    private final Supplier<Optional<SeasonMode>> mode;
    private final HealthTracker healthTracker;
    private final RestartMarks restartMarks;
    private final Clock clock;

    /** @param mode the active game mode, empty while it cannot be read */
    ServiceRows(
            final AgentClient agent,
            final Supplier<AgentWire.Topology> topology,
            final UpdateDirectory updates,
            final ServicesApi players,
            final Supplier<Optional<SeasonMode>> mode,
            final RestartMarks restartMarks,
            final Clock clock) {
        this.agent = agent;
        this.topology = topology;
        this.updates = updates;
        this.players = players;
        this.mode = mode;
        this.healthTracker = new HealthTracker();
        this.restartMarks = Objects.requireNonNull(restartMarks, "restartMarks");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    HealthTracker.@Nullable HealthProof observeHealth(final AgentWire.Container container) {
        return healthTracker.observe(container, clock.instant());
    }

    @Nullable
    RestartPending restartPending(final AgentWire.Container container) {
        return restartMarks.evaluateFor(container);
    }

    /**
     * One row of {@code /api/services}. Only {@code /api/services/{name}} fills the last five fields.
     *
     * @param localBuild the image or jars built on the host
     * @param oneShot true for a service that runs once and exits, else absent
     * @param inactiveMode true for the server of the game mode that is not active, which rests, else absent
     * @param lastRun the last run of a one-shot, absent while it runs, before its first run and for other services
     * @param alert {@code DOWN} where {@link StackAlerts#down} finds the row down, else absent
     * @param restarts how often Docker restarted it since it was last started on purpose, absent for none
     * @param restartPending saved non-live settings or plugin files waiting for a restart, absent when none
     */
    public record Service(
            String service,
            String containerId,
            @Nullable String image,
            String state,
            @Nullable String status,
            boolean hasConsole,
            AgentWire.ServiceGroup group,
            boolean inTopology,
            ImageResult.State drift,
            ImageResult.@Nullable LocalBuild localBuild,
            @Nullable Integer players,
            @Nullable Instant playersObservedAt,
            @Nullable Instant playersExpiresAt,
            @Nullable List<Connected> roster,
            @Nullable Boolean standby,
            @Nullable Boolean inactiveMode,
            @Nullable Hold hold,
            @Nullable Boolean oneShot,
            @Nullable LastRun lastRun,
            @Nullable String health,
            HealthTracker.@Nullable HealthProof healthProof,
            Alert.@Nullable Level alert,
            @Nullable String startedAt,
            @Nullable Integer restarts,
            @Nullable RestartPending restartPending,
            @Nullable Long memoryBytes,
            @Nullable Long memoryLimitBytes,
            @Nullable Double cpuPercent,
            @Nullable List<String> digests,
            @Nullable Boolean hasPlugins,
            @Nullable Integer logCapacity,
            @Nullable Long diskBytes,
            @Nullable Instant diskMeasuredAt) {

        /** Returns the reading of this row for the alerts. */
        StackReading.Service reading(final Set<String> moving) {
            return ServiceRows.reading(
                    service,
                    state,
                    health,
                    purpose(service, standby, inactiveMode, hold, oneShot, moving),
                    lastRun == null ? null : lastRun.exitCode(),
                    drift == ImageResult.State.OUTDATED,
                    restarts == null ? 0 : restarts,
                    startedAt == null ? null : Instant.parse(startedAt));
        }

        /** Returns this row with the fields of the service page. */
        Service detailed(
                final List<String> digests,
                final boolean hasPlugins,
                final int logCapacity,
                final @Nullable Long diskBytes,
                final @Nullable Instant diskMeasuredAt) {
            return new Service(
                    service,
                    containerId,
                    image,
                    state,
                    status,
                    hasConsole,
                    group,
                    inTopology,
                    drift,
                    localBuild,
                    players,
                    playersObservedAt,
                    playersExpiresAt,
                    roster,
                    standby,
                    inactiveMode,
                    hold,
                    oneShot,
                    lastRun,
                    health,
                    healthProof,
                    alert,
                    startedAt,
                    restarts,
                    restartPending,
                    memoryBytes,
                    memoryLimitBytes,
                    cpuPercent,
                    digests,
                    hasPlugins,
                    logCapacity,
                    diskBytes,
                    diskMeasuredAt);
        }
    }

    /** Returns the purpose of a service. {@code MOVING} wins over {@code ONCE}, and {@code ONCE} over the rest. */
    static StackReading.Purpose purpose(
            final String service,
            final @Nullable Boolean standby,
            final @Nullable Boolean inactiveMode,
            final @Nullable Object hold,
            final @Nullable Boolean oneShot,
            final Set<String> moving) {
        if (moving.contains(service)) {
            return StackReading.Purpose.MOVING;
        }
        if (Boolean.TRUE.equals(oneShot)) {
            return StackReading.Purpose.ONCE;
        }
        return Boolean.TRUE.equals(standby) || Boolean.TRUE.equals(inactiveMode) || hold != null
                ? StackReading.Purpose.RESTS
                : StackReading.Purpose.SERVES;
    }

    private static StackReading.Service reading(
            final String service,
            final String state,
            final @Nullable String health,
            final StackReading.Purpose purpose,
            final @Nullable Integer exitCode,
            final boolean outdated,
            final int restarts,
            final @Nullable Instant startedAt) {
        return new StackReading.Service(service, state, health, purpose, exitCode, outdated, restarts, startedAt);
    }

    public record Hold(Instant since) {}

    /**
     * The last run of a one-shot.
     *
     * @param startedAt the start time, or {@code null} when Docker gives none
     * @param finishedAt the end time
     */
    public record LastRun(@Nullable String startedAt, String finishedAt, int exitCode) {}

    public record Connected(String uuid, String name) {}

    /** Saved non-live settings or plugin files that need a container restart to take effect. */
    public record RestartPending(Instant since, List<RestartReason> reasons) {

        public RestartPending {
            reasons = List.copyOf(reasons);
        }
    }

    /** One saved setting group or plugin file waiting for a container restart. */
    public record RestartReason(RestartMarkStore.SourceKind kind, String key, Instant markedAt) {}

    List<Service> rows(final ImageResult drift) {
        return table(drift).rows();
    }

    /** Returns the reading of every service for the alerts. */
    public List<StackReading.Service> readings(final ImageResult drift) {
        final Table table = table(drift);
        return table.rows().stream().map(row -> row.reading(table.moving())).toList();
    }

    private record Table(List<Service> rows, Set<String> moving) {}

    private Table table(final ImageResult drift) {
        final AgentWire.Containers containers = agent.containers();
        if (!containers.reached()) {
            throw InternalClient.Failure.behind("docker", String.valueOf(containers.message()));
        }
        final ServicesApi.Online counts = online();
        final Map<String, ServiceHold> holds = holds();
        final Set<String> moving = moving();
        final AgentWire.Topology topology = topology();
        final @Nullable String inactive = inactiveServer();
        final Map<String, List<RestartMarkStore.RestartMark>> marks = restartMarks.allByService();
        final List<Service> all = new ArrayList<>();
        for (final AgentWire.Container container : containers.containers()) {
            final @Nullable RestartPending pending =
                    restartMarks.evaluate(container, marks.getOrDefault(container.service(), List.of()));
            all.add(describe(
                    container, drift, counts, holds, moving, topology, inactive, observeHealth(container), pending));
        }
        return new Table(List.copyOf(all), Set.copyOf(moving));
    }

    /** Returns the services of the open run and of runs finished within {@link #AFTER_RUN}. */
    Set<String> moving() {
        return moving(updates);
    }

    static Set<String> moving(final UpdateDirectory updates) {
        final Set<String> moving = new LinkedHashSet<>();
        updates.open()
                .filter(run -> run.status() == UpdateStatus.RUNNING)
                .ifPresent(run -> moving.addAll(run.moving()));
        for (final UpdateRequest run : updates.finishedWithin(AFTER_RUN)) {
            moving.addAll(run.moving());
        }
        return moving;
    }

    AgentWire.Topology topology() {
        return topology.get();
    }

    /** Returns the server of the game mode that is not active, or {@code null} while the mode cannot be read. */
    @Nullable
    String inactiveServer() {
        return mode.get().map(active -> active.other().server()).orElse(null);
    }

    static Set<String> consoles(final AgentWire.Topology topology) {
        final Set<String> consoles = new LinkedHashSet<>();
        for (final AgentWire.Service service : topology.services()) {
            if (service.console()) {
                consoles.add(service.name());
            }
        }
        return consoles;
    }

    /** Returns the holds from the run inbox and {@code service_hold}. */
    Map<String, ServiceHold> holds() {
        final Map<String, ServiceHold> holds = new LinkedHashMap<>();
        for (final ServiceHold hold : updates.holds()) {
            holds.put(hold.service(), hold);
        }
        return holds;
    }

    static Service describe(
            final AgentWire.Container container,
            final ImageResult drift,
            final ServicesApi.Online counts,
            final Map<String, ServiceHold> holds,
            final Set<String> moving,
            final AgentWire.Topology topology) {
        return describe(container, drift, counts, holds, moving, topology, null);
    }

    /** Returns the row of {@code container}, resting when it is {@code inactive}, the other mode's server. */
    static Service describe(
            final AgentWire.Container container,
            final ImageResult drift,
            final ServicesApi.Online counts,
            final Map<String, ServiceHold> holds,
            final Set<String> moving,
            final AgentWire.Topology topology,
            final @Nullable String inactive) {
        return describe(container, drift, counts, holds, moving, topology, inactive, null);
    }

    /** Returns the row of {@code container} with monotonic {@code healthProof}. */
    static Service describe(
            final AgentWire.Container container,
            final ImageResult drift,
            final ServicesApi.Online counts,
            final Map<String, ServiceHold> holds,
            final Set<String> moving,
            final AgentWire.Topology topology,
            final @Nullable String inactive,
            final HealthTracker.@Nullable HealthProof healthProof) {
        return describe(container, drift, counts, holds, moving, topology, inactive, healthProof, null);
    }

    /** Returns the row of {@code container} with monotonic {@code healthProof} and pending restart marks. */
    static Service describe(
            final AgentWire.Container container,
            final ImageResult drift,
            final ServicesApi.Online counts,
            final Map<String, ServiceHold> holds,
            final Set<String> moving,
            final AgentWire.Topology topology,
            final @Nullable String inactive,
            final HealthTracker.@Nullable HealthProof healthProof,
            final @Nullable RestartPending restartPending) {
        final String service = container.service();
        final @Nullable Boolean inactiveMode = service.equals(inactive) ? Boolean.TRUE : null;
        final ServiceHold hold = holds.get(service);
        final boolean running = container.isRunning();
        final AgentWire.@Nullable Reading sample = running ? container.sample() : null;
        final @Nullable Boolean standby = standby(service, topology);
        final @Nullable Boolean oneShot = topology.oneShots().contains(service) ? Boolean.TRUE : null;
        final @Nullable LastRun lastRun = oneShot == null ? null : lastRun(container);
        final @Nullable String health = running ? container.health() : null;
        final boolean down = isDown(container, health, standby, inactiveMode, hold, oneShot, lastRun, moving);
        final AgentWire.@Nullable Service declared = declaredService(topology, service);
        final AgentWire.ServiceGroup group =
                declared != null && declared.group() != null ? declared.group() : AgentWire.ServiceGroup.INFRASTRUCTURE;
        final boolean inTopology = declared != null && declared.wiring() != null;
        final @Nullable Instant playersObservedAt = counts.observedAt().get(service);
        final @Nullable Instant playersExpiresAt =
                playersObservedAt == null ? null : playersObservedAt.plus(ServicesApi.STALE_AFTER);
        return new Service(
                service,
                container.id(),
                container.image(),
                container.state(),
                container.status(),
                consoles(topology).contains(service),
                group,
                inTopology,
                drift.state(service),
                drift.localBuilds().get(service),
                counts.counts().get(service),
                playersObservedAt,
                playersExpiresAt,
                roster(service, counts),
                standby,
                inactiveMode,
                hold == null ? null : new Hold(hold.since()),
                oneShot,
                lastRun,
                health,
                running ? healthProof : null,
                down ? Alert.Level.DOWN : null,
                running ? container.startedAt() : null,
                container.restarts() > 0 ? container.restarts() : null,
                restartPending,
                sample == null ? null : sample.memoryBytes(),
                sample == null ? null : sample.memoryLimitBytes(),
                sample == null ? null : sample.cpuPercent(),
                null,
                null,
                null,
                null,
                null);
    }

    private static boolean isDown(
            final AgentWire.Container container,
            final @Nullable String health,
            final @Nullable Boolean standby,
            final @Nullable Boolean inactiveMode,
            final @Nullable ServiceHold hold,
            final @Nullable Boolean oneShot,
            final @Nullable LastRun lastRun,
            final Set<String> moving) {
        final String service = container.service();
        return StackAlerts.down(reading(
                service,
                container.state(),
                health,
                purpose(service, standby, inactiveMode, hold, oneShot, moving),
                lastRun == null ? null : lastRun.exitCode(),
                false,
                0,
                null));
    }

    private static AgentWire.@Nullable Service declaredService(
            final AgentWire.Topology topology, final String service) {
        return topology.services().stream()
                .filter(entry -> entry.name().equals(service))
                .findFirst()
                .orElse(null);
    }

    /** Returns the last run of a container, or {@code null} while it runs or before its first end. */
    private static @Nullable LastRun lastRun(final AgentWire.Container container) {
        final String finishedAt = container.finishedAt();
        final Integer exitCode = container.exitCode();
        if (container.isRunning() || finishedAt == null || exitCode == null) {
            return null;
        }
        return new LastRun(container.startedAt(), finishedAt, exitCode);
    }

    /** Returns the player counts and lists, or {@code Online.NONE} without a database. */
    ServicesApi.Online online() {
        return players.read();
    }

    /** Returns true for a standby service and {@code null} for every other. */
    static @Nullable Boolean standby(final String service, final AgentWire.Topology topology) {
        return topology.standbys().contains(service) ? Boolean.TRUE : null;
    }

    /** Returns the players connected to a service, or {@code null} when none are reported. */
    static @Nullable List<Connected> roster(final String service, final ServicesApi.Online online) {
        final List<OnlinePlayer> roster = online.roster().get(service);
        if (roster == null) {
            return null;
        }
        return roster.stream()
                .map(player -> new Connected(player.uuid().toString(), player.name()))
                .toList();
    }
}
