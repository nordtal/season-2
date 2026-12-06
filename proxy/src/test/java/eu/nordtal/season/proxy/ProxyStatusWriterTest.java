package eu.nordtal.season.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.proxy.InboundConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.database.access.AccessDirectory;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.database.update.RunProgress;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.proxy.config.GateSpec;
import eu.nordtal.season.proxy.gate.BackendHealth;
import eu.nordtal.season.proxy.gate.FallbackCache;
import eu.nordtal.season.proxy.gate.GateMessages;
import eu.nordtal.season.proxy.gate.LoginGate;
import eu.nordtal.season.proxy.gate.LoginRoster;
import eu.nordtal.season.proxy.season.SeasonWatch;
import eu.nordtal.season.proxy.update.Evacuation;
import eu.nordtal.season.proxy.update.Homecoming;
import eu.nordtal.season.settings.network.PlayersSpec;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** Tests proxy status snapshots, cached policy timestamp preservation, standby and switch-hold release. */
class ProxyStatusWriterTest {

    @TempDir
    private Path tempDir;

    @Test
    void failedSeasonReadPreservesPriorSeasonObservedAtAndFlagsCachedPolicy() throws IOException {
        final Instant t1 = Instant.parse("2026-12-06T12:00:00Z");
        final AtomicReference<Instant> now = new AtomicReference<>(t1);
        final Clock clock = mutableClock(now);
        final AtomicBoolean failDb = new AtomicBoolean(false);
        final SeasonWatch seasonWatch = seasonWatch(t1, clock, failDb);
        assertTrue(seasonWatch.refresh());

        final Player alice = fakePlayer(UUID.randomUUID(), "Alice", "limbo-standby");
        final RegisteredServer limboStandby =
                fakeServer("limbo-standby", List.of(alice, fakePlayer(UUID.randomUUID(), "Bob", "limbo-standby")));
        final ProxyServer proxy = fakeProxy(List.of(alice), Map.of("limbo-standby", limboStandby), 2);
        final NetworkServers servers = new NetworkServers("limbo", "limbo-standby", "smp", "hunger-games");
        final Evacuation evacuation = new Evacuation(
                proxy,
                TestScheduler.SHARED,
                LoggerFactory.getLogger("test"),
                updateDir(Optional.empty(), Optional.empty(), Optional.empty(), List.of()),
                servers,
                noHomecoming(servers),
                clock);
        evacuation.check();
        final BackendHealth health = new BackendHealth(clock);
        health.suspend("smp");
        final ProxyStatusWriter writer = standbyWriter(proxy, servers, seasonWatch, evacuation, health, clock);

        final Instant t2 = t1.plusSeconds(20);
        now.set(t2);
        health.suspend("smp");
        failDb.set(true);
        assertFalse(seasonWatch.refresh());
        writer.write();

        final Path written = tempDir.resolve("tmp/proxy-status.json");
        assertTrue(Files.isRegularFile(written));
        final ProxyStatusWriter.Snapshot parsed =
                Json.decode(Files.readString(written), ProxyStatusWriter.Snapshot.class);
        assertNotNull(parsed);
        assertEquals("proxy-standby", parsed.service());
        assertTrue(parsed.standby());
        assertEquals(t2, parsed.observedAt());
        assertEquals(t1, parsed.seasonObservedAt());
        assertTrue(parsed.seasonReadFailed());
        assertTrue(parsed.appliedMaintenance());
        assertEquals(2, parsed.serverCounts().get("limbo-standby"));
        assertEquals(List.of("limbo-standby"), parsed.registeredWaitingRooms());
        assertEquals(1, parsed.routes().size());
        assertTrue(parsed.routes().getFirst().suspended());
    }

    private SeasonWatch seasonWatch(final Instant t1, final Clock clock, final AtomicBoolean failDb) {
        final SeasonDirectory seasons = proxyOf(SeasonDirectory.class, (method, args) -> {
            if ("state".equals(method)) {
                if (failDb.get()) {
                    throw new IllegalStateException("db timeout");
                }
                return new SeasonState(t1.minusSeconds(3600), true, SeasonMode.SMP);
            }
            return defaultValue(method);
        });
        return new SeasonWatch(seasons, TestScheduler.SHARED, clock, LoggerFactory.getLogger("test"), (a, b) -> {});
    }

    private ProxyStatusWriter standbyWriter(
            final ProxyServer proxy,
            final NetworkServers servers,
            final SeasonWatch seasonWatch,
            final Evacuation evacuation,
            final BackendHealth health,
            final Clock clock) {
        return new ProxyStatusWriter(
                proxy,
                servers,
                ProxyRole.STANDBY,
                seasonWatch,
                evacuation,
                health,
                () -> false,
                tempDir,
                clock,
                LoggerFactory.getLogger("test"));
    }

    @Test
    void switchHoldReleasesOnTargetVerifySkipped() {
        final Instant t0 = Instant.parse("2026-12-06T12:00:00Z");
        final Clock clock = Clock.fixed(t0.plusSeconds(10), ZoneOffset.UTC);
        final ProxyServer proxy = fakeProxy(List.of(), Map.of("limbo", fakeServer("limbo", List.of())), 0);
        final UpdateRequest runningSwitch = new UpdateRequest(
                42L,
                UpdateKind.SWITCH_MODE,
                UpdateStatus.RUNNING,
                Actor.HOST,
                t0,
                t0,
                t0.plusSeconds(5),
                List.of("smp"),
                t0,
                null,
                null);
        final AtomicReference<List<RunProgress.Step>> steps = new AtomicReference<>(List.of());
        final UpdateDirectory updates = proxyOf(UpdateDirectory.class, (method, args) -> switch (method) {
            case "holds" -> List.of();
            case "running" -> Optional.of(runningSwitch);
            case "lastStartedSwitch" -> Optional.of(runningSwitch);
            case "requestOf" -> Optional.of(new StewardRequest.SwitchMode(SeasonMode.HUNGER_GAMES, null));
            case "stepsOf" -> steps.get();
            default -> defaultValue(method);
        });

        final NetworkServers servers = new NetworkServers("limbo", "limbo-standby", "smp", "hunger-games");
        final Evacuation evacuation = new Evacuation(
                proxy,
                TestScheduler.SHARED,
                LoggerFactory.getLogger("test"),
                updates,
                servers,
                noHomecoming(servers),
                clock);
        evacuation.check();
        assertTrue(evacuation.switchObservation().holdsEveryone());
        assertEquals(42L, evacuation.switchObservation().runId());
        assertEquals("hunger-games", evacuation.switchObservation().targetServer());

        steps.set(List.of(new RunProgress.Step(RunStep.Kind.VERIFY, "hunger-games", RunStep.Outcome.SKIPPED)));
        evacuation.check();
        assertFalse(evacuation.switchObservation().holdsEveryone());
    }

    @Test
    @SuppressWarnings("removal")
    void loginGateSeparatesKnownFallbackFromUnknownDbBlockAndTracksPreLoginHandshakes() {
        final Instant t1 = Instant.parse("2026-12-06T12:00:00Z");
        final AtomicReference<Instant> now = new AtomicReference<>(t1);
        final Clock clock = mutableClock(now);
        final AtomicBoolean failDb = new AtomicBoolean(false);
        final UUID knownUuid = UUID.fromString("11111111-1111-1111-1111-111111111111");
        final UUID unknownUuid = UUID.fromString("22222222-2222-2222-2222-222222222222");
        final LoginGate gate = testLoginGate(t1, clock, failDb);

        final InboundConnection handshake = proxyOf(InboundConnection.class, (method, args) -> switch (method) {
            case "isActive" -> true;
            case "getRemoteAddress" -> InetSocketAddress.createUnresolved("10.0.0.1", 50001);
            default -> defaultValue(method);
        });
        gate.onPreLogin(new PreLoginEvent(handshake, "Alice", knownUuid));
        assertEquals(1, gate.observation().pendingHandshakes());

        final Player alice = fakePlayerAt(knownUuid, "Alice", "10.0.0.1", 50001);
        final LoginEvent firstLogin = new LoginEvent(alice);
        gate.onLogin(firstLogin);
        assertTrue(firstLogin.getResult().isAllowed());
        assertEquals(0, gate.observation().pendingHandshakes());
        assertEquals(t1, gate.observation().dbObservedAt());
        assertEquals(1, gate.observation().fallbackCacheEntries());
        assertEquals(900L, gate.observation().fallbackCacheWindowSeconds());
        assertFalse(gate.observation().unknownLoginBlocked());

        final Instant t2 = t1.plusSeconds(45);
        now.set(t2);
        failDb.set(true);
        final LoginEvent knownFallback = new LoginEvent(alice);
        gate.onLogin(knownFallback);
        assertTrue(knownFallback.getResult().isAllowed(), "known cached player is admitted via fallback");
        final LoginGate.Observation obs = gate.observation();
        assertTrue(obs.dbReadFailed());
        assertTrue(obs.unknownLoginBlocked(), "known fallback success must never clear unknown-player block");
        assertEquals(t1, obs.dbObservedAt(), "failed DB read must keep prior dbObservedAt");
        assertEquals(t2, obs.lastKnownFallbackAt());

        final LoginEvent unknownLogin = new LoginEvent(fakePlayerAt(unknownUuid, "Bob", "10.0.0.2", 50002));
        gate.onLogin(unknownLogin);
        assertFalse(unknownLogin.getResult().isAllowed());
    }

    private LoginGate testLoginGate(final Instant t1, final Clock clock, final AtomicBoolean failDb) {
        final AccessDirectory access = proxyOf(AccessDirectory.class, (method, args) -> {
            if ("accessState".equals(method)) {
                if (failDb.get()) {
                    throw new IllegalStateException("db down");
                }
                return new AccessState(
                        (UUID) args[0],
                        DiscordId.of("300000000000000001"),
                        MemberState.MEMBER,
                        true,
                        t1.plusSeconds(3600),
                        false,
                        false,
                        false,
                        0L,
                        Locale.ENGLISH,
                        null,
                        new SeasonState(Instant.EPOCH, false, SeasonMode.SMP));
            }
            return defaultValue(method);
        });
        final GateMessages messages = new GateMessages(eu.nordtal.season.messagerendering.MessageRenderer.of(
                        eu.nordtal.season.messages.Messages.load("messages/database"))
                .reading(new eu.nordtal.season.database.document.AppliedDocuments(
                        getClass().getClassLoader(), java.util.Set.of("proxy"))));
        return new LoginGate(
                LoggerFactory.getLogger("test"),
                fakeProxy(List.of(), Map.of(), 0),
                access,
                new FallbackCache(Duration.ofMinutes(15), clock),
                new LoginRoster(),
                messages,
                new GateSpec() {},
                new PlayersSpec() {},
                clock);
    }

    private static Player fakePlayerAt(final UUID uuid, final String name, final String host, final int port) {
        final InetSocketAddress address = InetSocketAddress.createUnresolved(host, port);
        return proxyOf(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> uuid;
            case "getUsername" -> name;
            case "getRemoteAddress" -> address;
            case "isActive" -> true;
            case "getCurrentServer" -> Optional.empty();
            default -> defaultValue(method);
        });
    }

    private static Homecoming noHomecoming(final NetworkServers servers) {
        return new Homecoming(
                LoggerFactory.getLogger("test"),
                eu.nordtal.season.messagerendering.MessageRenderer.of(
                        eu.nordtal.season.messages.Messages.load("messages/database")),
                new eu.nordtal.season.proxy.gate.LoginRoster(),
                servers,
                eu.nordtal.season.database.update.RunRecorder.NONE);
    }

    private static UpdateDirectory updateDir(
            final Optional<UpdateRequest> running,
            final Optional<UpdateRequest> lastSwitch,
            final Optional<StewardRequest> req,
            final List<RunProgress.Step> steps) {
        return proxyOf(UpdateDirectory.class, (method, args) -> switch (method) {
            case "holds" -> List.of();
            case "running" -> running;
            case "lastStartedSwitch" -> lastSwitch;
            case "requestOf" -> req;
            case "stepsOf" -> steps;
            default -> defaultValue(method);
        });
    }

    private static ProxyServer fakeProxy(
            final List<Player> players, final Map<String, RegisteredServer> servers, final int count) {
        return proxyOf(ProxyServer.class, (method, args) -> switch (method) {
            case "getPlayerCount" -> count;
            case "getAllPlayers" -> players;
            case "getServer" -> Optional.ofNullable(servers.get(String.valueOf(args[0])));
            default -> defaultValue(method);
        });
    }

    private static RegisteredServer fakeServer(final String name, final List<Player> connected) {
        final ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return proxyOf(RegisteredServer.class, (method, args) -> switch (method) {
            case "getServerInfo" -> info;
            case "getPlayersConnected" -> connected;
            default -> defaultValue(method);
        });
    }

    private static Player fakePlayer(final UUID uuid, final String name, final String serverName) {
        final ServerInfo info = new ServerInfo(serverName, InetSocketAddress.createUnresolved(serverName, 25565));
        final ServerConnection conn = proxyOf(
                ServerConnection.class, (method, args) -> "getServerInfo".equals(method) ? info : defaultValue(method));
        return proxyOf(Player.class, (method, args) -> switch (method) {
            case "getUniqueId" -> uuid;
            case "getUsername" -> name;
            case "getCurrentServer" -> Optional.of(conn);
            default -> defaultValue(method);
        });
    }

    @FunctionalInterface
    private interface Call {
        Object invoke(String method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxyOf(final Class<T> type, final Call handler) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> handler.invoke(method.getName(), args == null ? new Object[0] : args));
    }

    private static Object defaultValue(final String method) {
        if ("toString".equals(method)) {
            return "fake";
        }
        if ("hashCode".equals(method)) {
            return 0;
        }
        if ("equals".equals(method)) {
            return false;
        }
        return null;
    }

    private static Clock mutableClock(final AtomicReference<Instant> now) {
        return new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(final java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
    }
}
