package eu.nordtal.season.papercommon.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PlayersSpec;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** Proves reloading the network players allowlist refreshes online players' command trees on the main thread. */
class NordtalPluginReloadTest {

    @Test
    void changedCommandAllowlistUpdatesCommandsForEveryOnlinePlayerOnMainThread() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<PlayersSpec> players = store.settings("smp").load(NetworkSettings.PLAYERS);
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final AtomicInteger firstUpdates = new AtomicInteger();
        final AtomicInteger secondUpdates = new AtomicInteger();
        final List<Player> online = List.of(player(firstUpdates), player(secondUpdates));
        final List<String> problems = new ArrayList<>();

        store.set(SettingStore.NETWORK, "players", "command-allowlist", List.of("msg", "rules"));
        NordtalPlugin.reloadPlayers(problems, players, mainQueue::add, () -> online);

        assertTrue(problems.isEmpty());
        assertEquals(0, firstUpdates.get(), "updateCommands must not run off the main thread");
        assertEquals(1, mainQueue.size(), "must schedule a main-thread refresh");

        mainQueue.remove().run();

        assertEquals(1, firstUpdates.get());
        assertEquals(1, secondUpdates.get());
    }

    @Test
    void unchangedAllowlistDoesNotScheduleCommandRefresh() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<PlayersSpec> players = store.settings("smp").load(NetworkSettings.PLAYERS);
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final AtomicInteger updates = new AtomicInteger();
        final List<String> problems = new ArrayList<>();

        NordtalPlugin.reloadPlayers(problems, players, mainQueue::add, () -> List.of(player(updates)));

        assertTrue(problems.isEmpty());
        assertTrue(mainQueue.isEmpty());
        assertEquals(0, updates.get());
    }

    @Test
    void maxPlayersChangeAloneDoesNotScheduleCommandRefresh() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<PlayersSpec> players = store.settings("smp").load(NetworkSettings.PLAYERS);
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final AtomicInteger updates = new AtomicInteger();
        final List<String> problems = new ArrayList<>();

        store.set(SettingStore.NETWORK, "players", "max-players", 250);
        NordtalPlugin.reloadPlayers(problems, players, mainQueue::add, () -> List.of(player(updates)));

        assertTrue(problems.isEmpty());
        assertTrue(mainQueue.isEmpty());
        assertEquals(0, updates.get());
    }

    @Test
    void invalidAllowlistRecordsProblemWithoutRefreshingCommands() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<PlayersSpec> players = store.settings("smp").load(NetworkSettings.PLAYERS);
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final AtomicInteger updates = new AtomicInteger();
        final List<String> problems = new ArrayList<>();

        store.set(SettingStore.NETWORK, "players", "command-allowlist", List.of("   "));
        NordtalPlugin.reloadPlayers(problems, players, mainQueue::add, () -> List.of(player(updates)));

        assertFalse(problems.isEmpty());
        assertTrue(mainQueue.isEmpty());
        assertEquals(0, updates.get());
    }

    private static Player player(final AtomicInteger updateCalls) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(), new Class<?>[] {Player.class}, (proxy, method, args) -> {
                    if ("updateCommands".equals(method.getName())) {
                        updateCalls.incrementAndGet();
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
