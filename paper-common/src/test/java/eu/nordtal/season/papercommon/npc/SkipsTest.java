package eu.nordtal.season.papercommon.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.database.npc.NpcStore;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Proves {@link Skips} cleans up completed write chains and avoids main-thread load/quit races. */
class SkipsTest {

    private static final UUID ALEX = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID NPC_ONE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID NPC_TWO = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void quittingWithInFlightWriteCleansUpWritesEntryWhenWriteCompletes() {
        final Queue<Runnable> asyncQueue = new ArrayDeque<>();
        final List<String> ops = new ArrayList<>();
        final Skips skips = new Skips(plugin(), store(Map.of(), ops), asyncQueue::add, Runnable::run, id -> true);

        skips.apply(ALEX, NPC_ONE, "shop", SkipChoice.Change.SKIP);
        assertEquals(1, skips.pendingWrites());

        skips.onQuit(new PlayerQuitEvent(player(ALEX), Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(1, skips.pendingWrites(), "write is still queued");

        drain(asyncQueue);

        assertEquals(List.of("skip:" + NPC_ONE + ":shop"), ops);
        assertEquals(0, skips.pendingWrites());
    }

    @Test
    void chainedWritesRunInOrderAndKeepEntryUntilTheLastOneCompletes() {
        final Queue<Runnable> asyncQueue = new ArrayDeque<>();
        final List<String> ops = new ArrayList<>();
        final Skips skips = new Skips(plugin(), store(Map.of(), ops), asyncQueue::add, Runnable::run, id -> true);

        skips.apply(ALEX, NPC_ONE, "shop", SkipChoice.Change.SKIP);
        skips.apply(ALEX, NPC_ONE, "shop", SkipChoice.Change.UNSKIP);
        assertEquals(1, skips.pendingWrites());
        assertEquals(1, asyncQueue.size());

        asyncQueue.remove().run();
        assertEquals(List.of("skip:" + NPC_ONE + ":shop"), ops);
        assertEquals(1, skips.pendingWrites(), "second write has not finished yet");

        drain(asyncQueue);
        assertEquals(List.of("skip:" + NPC_ONE + ":shop", "unskip:" + NPC_ONE), ops);
        assertEquals(0, skips.pendingWrites());
    }

    @Test
    void slowLoadFinishingAfterQuitDoesNotReinsertOfflinePlayerAndChecksOnlineOnMainThread() {
        final Queue<Runnable> asyncQueue = new ArrayDeque<>();
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final Set<UUID> online = ConcurrentHashMap.newKeySet();
        final AtomicBoolean onMainThread = new AtomicBoolean(false);
        final AtomicBoolean checkedOffMain = new AtomicBoolean(false);
        online.add(ALEX);

        final Skips skips = new Skips(
                plugin(), store(Map.of(NPC_ONE, "shop"), new ArrayList<>()), asyncQueue::add, mainQueue::add, id -> {
                    if (!onMainThread.get()) {
                        checkedOffMain.set(true);
                    }
                    return online.contains(id);
                });

        skips.onJoin(new PlayerJoinEvent(player(ALEX), Component.empty()));
        // Async DB read completes while player is still online, then hands off to main thread.
        drain(asyncQueue);
        assertFalse(checkedOffMain.get(), "online check must happen on the main thread");

        // Player quits on the main thread before the main-thread apply callback runs.
        online.remove(ALEX);
        skips.onQuit(new PlayerQuitEvent(player(ALEX), Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));

        // Now run queued main-thread tasks.
        onMainThread.set(true);
        try {
            drain(mainQueue);
        } finally {
            onMainThread.set(false);
        }

        assertFalse(skips.tracks(ALEX));
        assertNull(skips.of(ALEX, NPC_ONE));
    }

    @Test
    void slowLoadFromPriorSessionDoesNotOverwriteRejoinedSessionChanges() {
        final Queue<Runnable> asyncQueue = new ArrayDeque<>();
        final Queue<Runnable> mainQueue = new ArrayDeque<>();
        final Skips skips = new Skips(
                plugin(),
                store(Map.of(NPC_ONE, "old-menu", NPC_TWO, "kept-menu"), new ArrayList<>()),
                asyncQueue::add,
                mainQueue::add,
                id -> true);

        skips.onJoin(new PlayerJoinEvent(player(ALEX), Component.empty()));
        final Runnable staleRead = asyncQueue.remove();

        // Player quits and immediately rejoins, then unskips NPC_ONE before staleRead runs.
        skips.onQuit(new PlayerQuitEvent(player(ALEX), Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        skips.onJoin(new PlayerJoinEvent(player(ALEX), Component.empty()));
        skips.apply(ALEX, NPC_ONE, "old-menu", SkipChoice.Change.UNSKIP);

        // Stale read from first session finishes and posts to main thread.
        staleRead.run();
        drain(mainQueue);

        assertNull(skips.of(ALEX, NPC_ONE), "stale session load must be ignored");
        assertNull(skips.of(ALEX, NPC_TWO), "second session load has not completed yet");

        // Second session load finishes.
        drain(asyncQueue);
        drain(mainQueue);

        assertNull(skips.of(ALEX, NPC_ONE), "change made during second session must be kept");
        assertEquals("kept-menu", skips.of(ALEX, NPC_TWO));
    }

    private static void drain(final Queue<Runnable> queue) {
        while (!queue.isEmpty()) {
            queue.remove().run();
        }
    }

    private static Plugin plugin() {
        final Logger logger = Logger.getLogger(SkipsTest.class.getName());
        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLogger" -> logger;
                    case "isEnabled" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player player(final UUID id) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static NpcStore store(final Map<UUID, String> initial, final List<String> ops) {
        return (NpcStore) Proxy.newProxyInstance(
                NpcStore.class.getClassLoader(),
                new Class<?>[] {NpcStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "skips" -> initial;
                    case "skip" -> {
                        ops.add("skip:" + args[0] + ":" + args[2]);
                        yield null;
                    }
                    case "unskip" -> {
                        ops.add("unskip:" + args[0]);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
