package eu.nordtal.season.proxy.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.proxy.MutableClock;
import eu.nordtal.season.proxy.ProxyRenderer;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Checks that {@link ExpiryWatch} does not warn or schedule looks for a player who disconnected mid-lookup. */
class ExpiryWatchTest {

    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");

    @Test
    void aPlayerWhoDisconnectsDuringTheLookupGetsNoWarningAndNoScheduledLook() {
        final AtomicBoolean active = new AtomicBoolean(true);
        final List<Component> messages = new ArrayList<>();
        final Player player = player(UUID.randomUUID(), active, messages);
        final AtomicInteger scheduled = new AtomicInteger();
        final AtomicInteger cancelled = new AtomicInteger();
        final MutableClock clock = new MutableClock(NOW);
        final ExpiryWatch[] holder = new ExpiryWatch[1];

        final ExpiryWatch watch = new ExpiryWatch(
                countingScheduler(scheduled, cancelled),
                proxyHolding(player),
                LoggerFactory.getLogger(ExpiryWatchTest.class),
                disconnectingAccess(player, active, holder),
                new FallbackCache(Duration.ofMinutes(15), clock),
                new GateMessages(ProxyRenderer.RENDERER),
                Duration.ofMinutes(5),
                clock);
        holder[0] = watch;

        watch.check();

        assertTrue(messages.isEmpty(), "disconnected player must not receive an expiry warning");
        assertEquals(0, scheduled.get() - cancelled.get(), "disconnected player must leave no active scheduled look");
    }

    @Test
    void aPlayerWithoutActiveAccessIsDisconnectedEvenWhenSeasonModeReadsHungerGames() {
        final AtomicBoolean active = new AtomicBoolean(true);
        final List<Component> disconnected = new ArrayList<>();
        final Player player = (Player) Proxy.newProxyInstance(
                ExpiryWatchTest.class.getClassLoader(), new Class<?>[] {Player.class}, (self, method, arguments) -> {
                    return switch (method.getName()) {
                        case "getUniqueId" -> UUID.randomUUID();
                        case "getUsername" -> "expired";
                        case "isActive" -> active.get();
                        case "disconnect" -> {
                            disconnected.add((Component) arguments[0]);
                            yield null;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
        final AccessReader access = (AccessReader) Proxy.newProxyInstance(
                ExpiryWatchTest.class.getClassLoader(), new Class<?>[] {AccessReader.class}, (self, method, args) -> {
                    if ("accessState".equals(method.getName())) {
                        return new AccessState(
                                (UUID) args[0],
                                DiscordId.of("300000000000000001"),
                                MemberState.MEMBER,
                                false,
                                null,
                                false,
                                false,
                                false,
                                0L,
                                Locale.ENGLISH,
                                null,
                                new SeasonState(Instant.EPOCH, false, SeasonMode.HUNGER_GAMES));
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final MutableClock clock = new MutableClock(NOW);
        final FallbackCache cache = new FallbackCache(Duration.ofMinutes(15), clock);
        final ExpiryWatch watch = new ExpiryWatch(
                countingScheduler(new AtomicInteger(), new AtomicInteger()),
                proxyHolding(player),
                LoggerFactory.getLogger(ExpiryWatchTest.class),
                access,
                cache,
                new GateMessages(ProxyRenderer.RENDERER),
                Duration.ofMinutes(5),
                clock);

        watch.check();

        assertEquals(1, disconnected.size(), "expired member must be disconnected even on legacy mode");
        assertEquals(0, cache.size(), "refused member must not be cached in fallback");
    }

    private static Scheduler countingScheduler(final AtomicInteger scheduled, final AtomicInteger cancelled) {
        return new Scheduler() {
            @Override
            public void execute(final Runnable work) {
                work.run();
            }

            @Override
            public Task after(final Duration delay, final Runnable work) {
                scheduled.incrementAndGet();
                return cancelled::incrementAndGet;
            }
        };
    }

    private static ProxyServer proxyHolding(final Player player) {
        return (ProxyServer) Proxy.newProxyInstance(
                ExpiryWatchTest.class.getClassLoader(), new Class<?>[] {ProxyServer.class}, (self, method, args) -> {
                    if ("getAllPlayers".equals(method.getName())) {
                        return List.of(player);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static AccessReader disconnectingAccess(
            final Player player, final AtomicBoolean active, final ExpiryWatch[] holder) {
        return (AccessReader) Proxy.newProxyInstance(
                ExpiryWatchTest.class.getClassLoader(), new Class<?>[] {AccessReader.class}, (self, method, args) -> {
                    if ("accessState".equals(method.getName())) {
                        active.set(false);
                        holder[0].onDisconnect(
                                new DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));
                        return new AccessState(
                                (UUID) args[0],
                                DiscordId.of("300000000000000001"),
                                MemberState.MEMBER,
                                true,
                                NOW.plus(Duration.ofMinutes(2)),
                                false,
                                false,
                                false,
                                0L,
                                Locale.ENGLISH,
                                null,
                                new SeasonState(Instant.EPOCH, false, SeasonMode.SMP));
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player player(final UUID id, final AtomicBoolean active, final List<Component> messages) {
        return (Player) Proxy.newProxyInstance(
                ExpiryWatchTest.class.getClassLoader(), new Class<?>[] {Player.class}, (self, method, arguments) -> {
                    return switch (method.getName()) {
                        case "getUniqueId" -> id;
                        case "getUsername" -> "leaving";
                        case "isActive" -> active.get();
                        case "sendMessage" -> {
                            messages.add((Component) arguments[0]);
                            yield null;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }
}
