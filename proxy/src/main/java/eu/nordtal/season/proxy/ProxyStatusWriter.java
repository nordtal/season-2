package eu.nordtal.season.proxy;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.proxy.gate.BackendHealth;
import eu.nordtal.season.proxy.gate.LoginGate;
import eu.nordtal.season.proxy.season.SeasonWatch;
import eu.nordtal.season.proxy.update.Evacuation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Atomically publishes one proxy instance's applied gate, routing and presence snapshot to disk. */
public final class ProxyStatusWriter {

    /** How often the in-memory snapshot is written to disk. */
    public static final Duration INTERVAL = Duration.ofSeconds(5);

    static final String DIR = "tmp";
    static final String FILE = "proxy-status.json";

    private static final LoginGate.Observation EMPTY_LOGIN =
            new LoginGate.Observation(false, null, false, null, null, false, 0, 0L, null, 0);

    private final ProxyServer proxy;
    private final NetworkServers servers;
    private final ProxyRole role;
    private final SeasonWatch seasonWatch;
    private final Evacuation evacuation;
    private final BackendHealth backendHealth;
    private final Supplier<LoginGate.Observation> loginObservation;
    private final BooleanSupplier stopping;
    private final Path dataDirectory;
    private final Clock clock;
    private final Logger logger;
    private final String instanceId = UUID.randomUUID().toString();
    private final AtomicLong revision = new AtomicLong();

    /** Wire-compatible snapshot written as JSON; field names mirror {@code ProxyStatusWire.ProxyStatus}. */
    record Snapshot(
            String instanceId,
            String service,
            boolean standby,
            Instant observedAt,
            long revision,
            boolean acceptingAdmissions,
            int players,
            int pendingHandshakes,
            Map<String, Integer> serverCounts,
            List<String> registeredWaitingRooms,
            List<RosterEntry> roster,
            String appliedOpening,
            @Nullable Instant appliedLaunch,
            boolean appliedMaintenance,
            String appliedMode,
            boolean seasonEverRead,
            @Nullable Instant seasonObservedAt,
            boolean seasonReadFailed,
            boolean switchHoldActive,
            @Nullable Long switchRunId,
            @Nullable String switchTargetServer,
            @Nullable Instant switchObservedAt,
            boolean switchReadFailed,
            List<String> movingServers,
            List<String> heldServers,
            List<RouteStatus> routes,
            boolean loginDbEverRead,
            @Nullable Instant loginDbObservedAt,
            boolean loginDbReadFailed,
            @Nullable Instant lastKnownFallbackAt,
            @Nullable Instant lastUnknownLoginAt,
            boolean unknownLoginBlocked,
            int fallbackCacheEntries,
            long fallbackCacheWindowSeconds,
            @Nullable Instant fallbackCacheOldestAt) {}

    record RosterEntry(UUID uuid, String name, @Nullable String server) {}

    record RouteStatus(
            String server,
            boolean suspended,
            @Nullable Instant suspendedUntil,
            @Nullable Instant lastOutcomeAt,
            @Nullable String lastOutcome) {}

    public ProxyStatusWriter(
            final ProxyServer proxy,
            final NetworkServers servers,
            final ProxyRole role,
            final SeasonWatch seasonWatch,
            final Evacuation evacuation,
            final BackendHealth backendHealth,
            final BooleanSupplier stopping,
            final Path dataDirectory,
            final Clock clock,
            final Logger logger) {
        this(
                proxy,
                servers,
                role,
                seasonWatch,
                evacuation,
                backendHealth,
                () -> EMPTY_LOGIN,
                stopping,
                dataDirectory,
                clock,
                logger);
    }

    public ProxyStatusWriter(
            final ProxyServer proxy,
            final NetworkServers servers,
            final ProxyRole role,
            final SeasonWatch seasonWatch,
            final Evacuation evacuation,
            final BackendHealth backendHealth,
            final Supplier<LoginGate.Observation> loginObservation,
            final BooleanSupplier stopping,
            final Path dataDirectory,
            final Clock clock,
            final Logger logger) {
        this.proxy = Objects.requireNonNull(proxy, "proxy");
        this.servers = Objects.requireNonNull(servers, "servers");
        this.role = Objects.requireNonNull(role, "role");
        this.seasonWatch = Objects.requireNonNull(seasonWatch, "seasonWatch");
        this.evacuation = Objects.requireNonNull(evacuation, "evacuation");
        this.backendHealth = Objects.requireNonNull(backendHealth, "backendHealth");
        this.loginObservation = Objects.requireNonNull(loginObservation, "loginObservation");
        this.stopping = Objects.requireNonNull(stopping, "stopping");
        this.dataDirectory = Objects.requireNonNull(dataDirectory, "dataDirectory");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Captures the current in-memory proxy state without reading the database. */
    public Snapshot capture() {
        final Instant now = clock.instant();
        final SeasonWatch.Observation season = seasonWatch.observation();
        final Evacuation.SwitchObservation sw = evacuation.switchObservation();
        final LoginGate.Observation login = loginObservation.get();
        final List<RouteStatus> routes = backendHealth.snapshot(now).values().stream()
                .map(entry -> new RouteStatus(
                        entry.server(),
                        entry.suspended(),
                        entry.suspendedUntil(),
                        entry.lastOutcomeAt(),
                        entry.lastOutcome()))
                .toList();
        return new Snapshot(
                instanceId,
                role.isStandby() ? "proxy-standby" : "proxy",
                role.isStandby(),
                now,
                revision.incrementAndGet(),
                !stopping.getAsBoolean(),
                proxy.getPlayerCount(),
                login.pendingHandshakes(),
                captureServerCounts(),
                captureWaitingRooms(),
                captureRoster(),
                season.opening().name(),
                season.state().launch(),
                season.state().maintenance(),
                season.state().mode().name(),
                season.everRead(),
                season.observedAt(),
                season.readFailed(),
                sw.holdsEveryone(),
                sw.runId(),
                sw.targetServer(),
                sw.observedAt(),
                sw.readFailed(),
                sw.movingServers().stream().sorted().toList(),
                sw.heldServers().stream().sorted().toList(),
                routes,
                login.dbEverRead(),
                login.dbObservedAt(),
                login.dbReadFailed(),
                login.lastKnownFallbackAt(),
                login.lastUnknownLoginAt(),
                login.unknownLoginBlocked(),
                login.fallbackCacheEntries(),
                login.fallbackCacheWindowSeconds(),
                login.fallbackCacheOldestAt());
    }

    private Map<String, Integer> captureServerCounts() {
        final Map<String, Integer> serverCounts = new LinkedHashMap<>();
        for (final String name :
                List.of(servers.smp(), servers.hungerGames(), servers.limbo(), servers.limboStandby())) {
            proxy.getServer(name)
                    .ifPresent(server ->
                            serverCounts.put(name, server.getPlayersConnected().size()));
        }
        return serverCounts;
    }

    private List<String> captureWaitingRooms() {
        final List<String> registeredWaitingRooms = new ArrayList<>();
        for (final String room : List.of(servers.limbo(), servers.limboStandby())) {
            if (proxy.getServer(room).isPresent()) {
                registeredWaitingRooms.add(room);
            }
        }
        return registeredWaitingRooms;
    }

    private List<RosterEntry> captureRoster() {
        final List<RosterEntry> roster = new ArrayList<>();
        for (final Player player : proxy.getAllPlayers()) {
            roster.add(new RosterEntry(
                    player.getUniqueId(),
                    player.getUsername(),
                    player.getCurrentServer()
                            .map(connection -> connection.getServerInfo().getName())
                            .orElse(null)));
        }
        return roster;
    }

    /** Atomically writes the current snapshot to {@code tmp/proxy-status.json}. Never throws. */
    public synchronized void write() {
        final Snapshot snapshot = capture();
        final Path dir = dataDirectory.resolve(DIR);
        final Path target = dir.resolve(FILE);
        final Path temp = dir.resolve(FILE + ".tmp");
        try {
            Files.createDirectories(dir);
            Files.writeString(temp, Json.encode(snapshot), StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (final AtomicMoveNotSupportedException fallback) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (final IOException | RuntimeException failure) {
            logger.warn("proxy status snapshot not written: path={}", target, failure);
        }
    }
}
