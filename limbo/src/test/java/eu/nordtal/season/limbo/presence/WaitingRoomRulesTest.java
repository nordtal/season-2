package eu.nordtal.season.limbo.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.limbo.config.LimboSpec;
import eu.nordtal.season.limbo.net.LimboChannel;
import eu.nordtal.season.limbo.waiting.WaitingRoom;
import eu.nordtal.season.limbo.world.WaitingWorld;
import eu.nordtal.season.limboprotocol.LimboProtocol;
import eu.nordtal.season.limboprotocol.WaitReason;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.papercommon.player.Identities;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Checks READY repeat cancellation on WAIT and quit, and flight-toggle protection in the waiting room. */
class WaitingRoomRulesTest {

    @Test
    void disablingFlightInTheWaitingRoomIsCancelled() {
        final Fixture fixture = new Fixture();
        final Player player = fixture.player(UUID.randomUUID(), "waiting");

        final PlayerToggleFlightEvent disable = new PlayerToggleFlightEvent(player, false);
        fixture.rules.onToggleFlight(disable);
        assertTrue(disable.isCancelled());

        final PlayerToggleFlightEvent enable = new PlayerToggleFlightEvent(player, true);
        fixture.rules.onToggleFlight(enable);
        assertFalse(enable.isCancelled());
    }

    @Test
    void readyStopsRepeatingOnFirstWaitFromTheProxy() {
        final Fixture fixture = new Fixture();
        final Player player = fixture.player(UUID.randomUUID(), "waiting");

        fixture.rules.startReady(player);
        assertEquals(1, fixture.scheduled.get());
        assertEquals(0, fixture.cancelled.get());

        fixture.lastTick.run();
        assertEquals(1, fixture.readySent.get());
        assertEquals(0, fixture.cancelled.get(), "READY keeps repeating until WAIT arrives");

        fixture.channel.onPluginMessageReceived(
                LimboProtocol.CHANNEL, player, LimboProtocol.wait(WaitReason.UPDATE, 40));

        assertEquals(1, fixture.cancelled.get(), "first WAIT after READY must cancel the READY repeat task");
    }

    @Test
    void waitArrivingBeforeFirstReadyStillSendsOneReadyThenStops() {
        final Fixture fixture = new Fixture();
        final Player player = fixture.player(UUID.randomUUID(), "waiting");

        fixture.rules.startReady(player);
        fixture.channel.onPluginMessageReceived(
                LimboProtocol.CHANNEL, player, LimboProtocol.wait(WaitReason.UPDATE, 40));

        assertEquals(0, fixture.cancelled.get(), "WAIT before first READY must not suppress the initial READY");

        fixture.lastTick.run();
        assertEquals(1, fixture.readySent.get(), "the initial READY must still be sent to the proxy");
        assertEquals(1, fixture.cancelled.get(), "task must cancel right after sending the initial READY");
    }

    @Test
    void readyStopsRepeatingImmediatelyOnQuit() {
        final Fixture fixture = new Fixture();
        final Player player = fixture.player(UUID.randomUUID(), "waiting");

        fixture.rules.startReady(player);
        assertEquals(1, fixture.scheduled.get());
        assertEquals(0, fixture.cancelled.get());

        fixture.rules.onQuit(new PlayerQuitEvent(
                player, (net.kyori.adventure.text.Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED));

        assertEquals(1, fixture.cancelled.get(), "onQuit must cancel the READY repeat task immediately");
    }

    private static final class Fixture {

        private final AtomicInteger scheduled = new AtomicInteger();
        private final AtomicInteger cancelled = new AtomicInteger();
        private final AtomicInteger readySent = new AtomicInteger();
        private Runnable lastTick = () -> {};
        private final LimboChannel channel;
        private final WaitingRoomRules rules;

        private Fixture() {
            final Server server = (Server) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {Server.class}, (self, method, arguments) -> {
                        if ("getOnlinePlayers".equals(method.getName())) {
                            return List.of();
                        }
                        throw new UnsupportedOperationException(method.getName());
                    });
            final Plugin plugin = (Plugin) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {Plugin.class}, (self, method, arguments) -> {
                        if ("getServer".equals(method.getName())) {
                            return server;
                        }
                        throw new UnsupportedOperationException(method.getName());
                    });
            final World world = (World) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {World.class}, (self, method, arguments) -> null);
            final WaitingWorld waitingWorld = WaitingWorld.of(world, new Location(world, 0.5, 64.0, 0.5));
            final MessageRenderer renderer = MessageRenderer.of(Messages.load("messages/database", Locale.ENGLISH))
                    .reading(new AppliedDocuments(getClass().getClassLoader(), Set.of("limbo")));
            final Identities identities = new Identities(ids -> List.of());
            final LimboSpec spec = new LimboSpec() {};
            final WaitingRoom room = new WaitingRoom(plugin, spec, renderer, identities, waitingWorld);
            this.channel = new LimboChannel(plugin, room);
            final Scheduler scheduler = new Scheduler() {
                @Override
                public void execute(final Runnable work) {
                    work.run();
                }

                @Override
                public Task after(final Duration delay, final Runnable work) {
                    scheduled.incrementAndGet();
                    return cancelled::incrementAndGet;
                }

                @Override
                public Task every(final Duration delay, final Duration period, final Runnable work) {
                    scheduled.incrementAndGet();
                    lastTick = work;
                    return cancelled::incrementAndGet;
                }
            };
            this.rules = new WaitingRoomRules(plugin, waitingWorld, room, channel, renderer, identities, scheduler);
            this.channel.whenWait(rules::onWait);
        }

        private Player player(final UUID id, final String name) {
            final PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] {PlayerInventory.class},
                    (self, method, arguments) -> null);
            final AttributeInstance maxHealth = (AttributeInstance) Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] {AttributeInstance.class},
                    (self, method, arguments) -> {
                        if ("getValue".equals(method.getName())) {
                            return 20.0;
                        }
                        throw new UnsupportedOperationException(method.getName());
                    });
            return (Player) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {Player.class}, (self, method, arguments) -> {
                        return switch (method.getName()) {
                            case "getUniqueId" -> id;
                            case "getName" -> name;
                            case "isOnline" -> true;
                            case "getInventory" -> inventory;
                            case "getAttribute" -> maxHealth;
                            case "teleport" -> true;
                            case "addPotionEffect" -> true;
                            case "sendPluginMessage" -> {
                                readySent.incrementAndGet();
                                yield null;
                            }
                            case "equals" -> arguments[0] instanceof Player other && id.equals(other.getUniqueId());
                            case "hashCode" -> id.hashCode();
                            default -> null;
                        };
                    });
        }
    }
}
