package eu.nordtal.season.papercommon.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.mode.ModeStateStore;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Held;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.mode.ModeStateStore.SlotChange;
import eu.nordtal.season.database.mode.ModeStateStore.Stack;
import eu.nordtal.season.database.mode.ModeStateStore.State;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Tests mode state selection, slot bounds and aborted-login lifecycle cleanup. */
class ModeStatesTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModeStatesTest.class);
    private static final UUID ALEX = UUID.fromString("00000000-0000-4000-8000-00000000000a");

    @Test
    void adventureSharesSurvivalsStateAndSpectatorUsesNone() {
        assertEquals(Mode.SURVIVAL, ModeStates.of(GameMode.SURVIVAL));
        assertEquals(Mode.SURVIVAL, ModeStates.of(GameMode.ADVENTURE));
        assertEquals(Mode.CREATIVE, ModeStates.of(GameMode.CREATIVE));
        assertNull(ModeStates.of(GameMode.SPECTATOR));
    }

    @Test
    void theRecordedStateWinsOverTheGameModeWhichWinsOverSurvival() {
        assertEquals(Mode.CREATIVE, ModeStates.held("CREATIVE", GameMode.SPECTATOR), "Creative, then Spectator");
        assertEquals(Mode.SURVIVAL, ModeStates.held("SURVIVAL", GameMode.CREATIVE), "a switch another handler undid");
        assertEquals(Mode.CREATIVE, ModeStates.held(null, GameMode.CREATIVE), "before the first switch");
        assertEquals(Mode.SURVIVAL, ModeStates.held(null, GameMode.SPECTATOR));
    }

    @Test
    void onlyAnAdminKeepsCreativesStateOnJoining() {
        assertTrue(ModeStates.leavesCreative(false, Mode.CREATIVE));
        assertFalse(ModeStates.leavesCreative(true, Mode.CREATIVE));
        assertFalse(ModeStates.leavesCreative(false, Mode.SURVIVAL));
    }

    @Test
    void placeStacksSkipsOutOfBoundsSlotsWhileKeepingValidOnes() {
        final List<Stack> stacks = List.of(
                stack(Container.INVENTORY, -1, "neg-inv"),
                stack(Container.INVENTORY, 0, "first-inv"),
                stack(Container.INVENTORY, 40, "offhand"),
                stack(Container.INVENTORY, 41, "over-inv"),
                stack(Container.ENDER_CHEST, -2, "neg-ec"),
                stack(Container.ENDER_CHEST, 26, "last-ec"),
                stack(Container.ENDER_CHEST, 27, "over-ec"));
        final @Nullable String[] inventory = new String[41];
        final @Nullable String[] enderChest = new String[27];

        ModeStates.placeStacks(
                ALEX, stacks, bytes -> new String(bytes, StandardCharsets.UTF_8), inventory, enderChest, LOGGER);

        assertEquals("first-inv", inventory[0]);
        assertEquals("offhand", inventory[40]);
        assertEquals("last-ec", enderChest[26]);
    }

    @Test
    void abortedLoginReleasesHeldStateAndEvictsArrivingEntry() {
        final FakeStore store = new FakeStore();
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(4, 0.5f, List.of())));
        final ModeStates states = modeStates(store, List.of(), Runnable::run);

        states.beginPreLogin(ALEX);
        assertTrue(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)));

        states.onConnectionClose(connectionClose(ALEX));

        assertFalse(states.isArriving(ALEX));
        assertFalse(store.held.containsKey(PlayerId.of(ALEX)));
        assertTrue(store.away.containsKey(PlayerId.of(ALEX)));
        assertEquals(List.of(PlayerId.of(ALEX)), store.releasedPlayers);
    }

    @Test
    void disconnectDuringInFlightArriveReleasesOnceArriveCompletes() throws Exception {
        final CountDownLatch arriveEntered = new CountDownLatch(1);
        final CountDownLatch allowFinish = new CountDownLatch(1);
        final FakeStore store = new FakeStore() {
            @Override
            public Optional<Held> arrive(final String server, final PlayerId player) {
                arriveEntered.countDown();
                try {
                    assertTrue(allowFinish.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return super.arrive(server, player);
            }
        };
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(2, 0f, List.of())));
        final Executor threadLane = task -> {
            final Thread worker = new Thread(task, "mode-states-test-lane");
            worker.setDaemon(true);
            worker.start();
        };
        final ModeStates states = modeStates(store, List.of(), threadLane);

        final Thread preLoginThread = new Thread(() -> states.beginPreLogin(ALEX), "pre-login-test");
        preLoginThread.start();
        assertTrue(arriveEntered.await(5, TimeUnit.SECONDS));

        states.onConnectionClose(connectionClose(ALEX));
        allowFinish.countDown();
        preLoginThread.join(5000);

        assertFalse(states.isArriving(ALEX));
        assertFalse(store.held.containsKey(PlayerId.of(ALEX)));
        assertTrue(store.away.containsKey(PlayerId.of(ALEX)));
    }

    @Test
    void normalQuitConnectionCloseDoesNotAbortAReconnectingLogin() {
        final FakeStore store = new FakeStore();
        final Player alex = player(ALEX);
        final ModeStates states = modeStates(store, List.of(alex), Runnable::run);

        states.onQuit(new PlayerQuitEvent(alex, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertTrue(store.away.containsKey(PlayerId.of(ALEX)));

        states.beginPreLogin(ALEX);
        assertTrue(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)));

        // Delayed close from the prior session must not abort the reconnecting session.
        states.onConnectionClose(connectionClose(ALEX));

        assertTrue(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)));
        assertTrue(store.releasedPlayers.isEmpty());
    }

    @Test
    void supersededPreLoginCloseDoesNotAbortReplacementLogin() {
        final FakeStore store = new FakeStore();
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(4, 0f, List.of())));
        final ModeStates states = modeStates(store, List.of(), Runnable::run);

        states.beginPreLogin(ALEX);
        states.beginPreLogin(ALEX);
        assertEquals(List.of(PlayerId.of(ALEX)), store.releasedPlayers);
        assertTrue(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)));

        // Delayed close from the superseded attempt must not abort the replacement login.
        states.onConnectionClose(connectionClose(ALEX));

        assertTrue(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)));
        assertEquals(1, store.releasedPlayers.size());
    }

    @Test
    void overlappingCloseAndReplacementPreLoginKeepRowHeldForReplacement() throws Exception {
        final FakeStore store = new FakeStore();
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(4, 0f, List.of())));
        final java.util.concurrent.ExecutorService fifo = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            final ModeStates states = modeStates(store, List.of(), fifo, 5_000L);
            states.beginPreLogin(ALEX);
            assertTrue(store.held.containsKey(PlayerId.of(ALEX)));

            final CountDownLatch start = new CountDownLatch(1);
            final java.util.concurrent.Future<?> close = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                states.onConnectionClose(connectionClose(ALEX));
            });
            final java.util.concurrent.Future<?> reconnect = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                states.beginPreLogin(ALEX);
            });
            start.countDown();
            close.get(5, TimeUnit.SECONDS);
            reconnect.get(5, TimeUnit.SECONDS);
            fifo.submit(() -> {}).get(5, TimeUnit.SECONDS);

            assertTrue(states.isArriving(ALEX));
            assertTrue(store.held.containsKey(PlayerId.of(ALEX)));
            assertFalse(store.away.containsKey(PlayerId.of(ALEX)));
        } finally {
            fifo.shutdownNow();
        }
    }

    @Test
    void preLoginTimeoutKeepsStateHeldWhenPlayerProceedsToJoin() throws Exception {
        final CountDownLatch arriveEntered = new CountDownLatch(1);
        final CountDownLatch allowFinish = new CountDownLatch(1);
        final CountDownLatch arriveFinished = new CountDownLatch(1);
        final FakeStore store = new FakeStore() {
            @Override
            public Optional<Held> arrive(final String server, final PlayerId player) {
                arriveEntered.countDown();
                try {
                    assertTrue(allowFinish.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return super.arrive(server, player);
            }
        };
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(3, 0f, List.of())));
        final Executor threadLane = task -> {
            final Thread worker = new Thread(
                    () -> {
                        try {
                            task.run();
                        } finally {
                            arriveFinished.countDown();
                        }
                    },
                    "mode-states-timeout-join-lane");
            worker.setDaemon(true);
            worker.start();
        };
        final Player alex = player(ALEX);
        final ModeStates states = modeStates(store, List.of(alex), threadLane, 50L);

        states.beginPreLogin(ALEX);
        assertTrue(arriveEntered.await(5, TimeUnit.SECONDS));
        states.onJoin(new PlayerJoinEvent(alex, Component.empty()));
        allowFinish.countDown();
        assertTrue(arriveFinished.await(5, TimeUnit.SECONDS));

        assertFalse(states.isArriving(ALEX));
        assertTrue(store.held.containsKey(PlayerId.of(ALEX)), "online player must remain held");
        assertTrue(store.releasedPlayers.isEmpty());
    }

    @Test
    void preLoginTimeoutReleasesStateWhenPlayerAbortsBeforeJoin() throws Exception {
        final CountDownLatch arriveEntered = new CountDownLatch(1);
        final CountDownLatch allowFinish = new CountDownLatch(1);
        final CountDownLatch releaseFinished = new CountDownLatch(1);
        final FakeStore store = new FakeStore() {
            @Override
            public Optional<Held> arrive(final String server, final PlayerId player) {
                arriveEntered.countDown();
                try {
                    assertTrue(allowFinish.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return super.arrive(server, player);
            }

            @Override
            public boolean release(final String server, final PlayerId player) {
                final boolean released = super.release(server, player);
                releaseFinished.countDown();
                return released;
            }
        };
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(3, 0f, List.of())));
        final Executor threadLane = task -> {
            final Thread worker = new Thread(task, "mode-states-timeout-abort-lane");
            worker.setDaemon(true);
            worker.start();
        };
        final ModeStates states = modeStates(store, List.of(), threadLane, 50L);

        states.beginPreLogin(ALEX);
        assertTrue(arriveEntered.await(5, TimeUnit.SECONDS));
        states.onConnectionClose(connectionClose(ALEX));
        allowFinish.countDown();
        assertTrue(releaseFinished.await(5, TimeUnit.SECONDS));

        assertFalse(states.isArriving(ALEX));
        assertFalse(store.held.containsKey(PlayerId.of(ALEX)));
        assertTrue(store.away.containsKey(PlayerId.of(ALEX)));
    }

    @Test
    void closeReleasesUnjoinedArrivingStates() {
        final FakeStore store = new FakeStore();
        store.away.put(PlayerId.of(ALEX), new Held(Mode.SURVIVAL, new State(5, 0f, List.of())));
        final ModeStates states = modeStates(store, List.of(), Runnable::run);

        states.beginPreLogin(ALEX);
        assertTrue(states.isArriving(ALEX));

        states.close();

        assertFalse(states.isArriving(ALEX));
        assertFalse(store.held.containsKey(PlayerId.of(ALEX)));
        assertTrue(store.away.containsKey(PlayerId.of(ALEX)));
    }

    private static Stack stack(final Container container, final int slot, final String tag) {
        return new Stack(container, slot, "minecraft:stone", 1, tag.getBytes(StandardCharsets.UTF_8));
    }

    private static PlayerConnectionCloseEvent connectionClose(final UUID id) {
        return new PlayerConnectionCloseEvent(
                id, "Alex", new InetSocketAddress(InetAddress.getLoopbackAddress(), 25565), false);
    }

    private static ModeStates modeStates(
            final FakeStore store, final Collection<Player> onlinePlayers, final Executor lane) {
        return modeStates(store, onlinePlayers, lane, 5000L);
    }

    private static ModeStates modeStates(
            final FakeStore store, final Collection<Player> onlinePlayers, final Executor lane, final long waitMillis) {
        final Server server = (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(), new Class<?>[] {Server.class}, (proxy, method, args) -> {
                    if ("getOnlinePlayers".equals(method.getName())) {
                        return onlinePlayers;
                    }
                    if ("getPlayer".equals(method.getName()) && args != null) {
                        return onlinePlayers.stream()
                                .filter(p -> p.getUniqueId().equals(args[0]))
                                .findFirst()
                                .orElse(null);
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final Plugin plugin = (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName", "namespace" -> "smp";
                    case "getServer" -> server;
                    case "isEnabled" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return new ModeStates(
                plugin, store, id -> false, LOGGER, PaperScheduler.of(plugin), Runnable::run, lane, waitMillis);
    }

    private static Player player(final UUID id) {
        final PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[] {PlayerInventory.class},
                (proxy, method, args) -> {
                    if ("getContents".equals(method.getName())) {
                        return new ItemStack[41];
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final Inventory enderChest = (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(), new Class<?>[] {Inventory.class}, (proxy, method, args) -> {
                    if ("getContents".equals(method.getName())) {
                        return new ItemStack[27];
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        final PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
                PersistentDataContainer.class.getClassLoader(),
                new Class<?>[] {PersistentDataContainer.class},
                (proxy, method, args) -> {
                    if ("get".equals(method.getName())) {
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> "Alex";
                    case "getGameMode" -> GameMode.SURVIVAL;
                    case "getInventory" -> inventory;
                    case "getEnderChest" -> enderChest;
                    case "getPersistentDataContainer" -> pdc;
                    case "getLevel" -> 0;
                    case "getExp" -> 0f;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    /** In-memory store recording mode-state transitions for lifecycle tests. */
    private static class FakeStore implements ModeStateStore {

        final Map<PlayerId, Held> away = new ConcurrentHashMap<>();
        final Map<PlayerId, Held> held = new ConcurrentHashMap<>();
        final List<PlayerId> releasedPlayers = new ArrayList<>();

        @Override
        public Optional<State> swap(
                final String server, final PlayerId player, final Mode left, final State leaving, final Mode entered) {
            return Optional.empty();
        }

        @Override
        public void leave(final String server, final PlayerId player, final Mode mode, final State state) {
            held.remove(player);
            away.put(player, new Held(mode, state));
        }

        @Override
        public Optional<Held> arrive(final String server, final PlayerId player) {
            final Held found = away.remove(player);
            if (found != null) {
                held.put(player, found);
            }
            return Optional.ofNullable(found);
        }

        @Override
        public boolean release(final String server, final PlayerId player) {
            final Held current = held.remove(player);
            if (current == null) {
                return false;
            }
            away.put(player, current);
            releasedPlayers.add(player);
            return true;
        }

        @Override
        public Optional<Captured> capture(
                final String server, final PlayerId player, final Mode mode, final State state) {
            return Optional.empty();
        }

        @Override
        public boolean copy(final String server, final PlayerId player, final Mode mode, final State state) {
            return false;
        }

        @Override
        public List<Stored> states(final PlayerId player) {
            return List.of();
        }

        @Override
        public Set<Integer> edit(
                final String server,
                final PlayerId player,
                final Mode mode,
                final Container container,
                final List<SlotChange> changes) {
            return Set.of();
        }
    }
}
