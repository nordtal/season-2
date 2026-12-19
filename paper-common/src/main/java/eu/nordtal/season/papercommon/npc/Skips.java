package eu.nordtal.season.papercommon.npc;

import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * The NPCs each online player skips, read at join and kept here, so a right-click asks no database.
 * Reads and writes run off the main thread, one player's writes in order; a skip not read yet counts as none.
 */
public final class Skips implements Listener {

    private final Plugin plugin;
    private final NpcStore store;
    private final Executor async;
    private final Executor mainThread;
    private final Predicate<UUID> isOnline;
    private final Map<UUID, Map<UUID, String>> known = new ConcurrentHashMap<>();
    // The NPCs whose skip a hand-off changed since the join, which the read at join must leave as they are.
    private final Map<UUID, Set<UUID>> changed = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sessions = new ConcurrentHashMap<>();
    private final AtomicLong nextSession = new AtomicLong();
    private final Map<UUID, CompletableFuture<Void>> writes = new ConcurrentHashMap<>();

    public Skips(final Plugin plugin, final NpcStore store) {
        this(
                plugin,
                store,
                PaperScheduler.of(Objects.requireNonNull(plugin, "plugin")),
                PaperScheduler.of(plugin).mainThread(),
                player -> {
                    final Player online = plugin.getServer().getPlayer(player);
                    return online != null && online.isOnline();
                });
    }

    Skips(
            final Plugin plugin,
            final NpcStore store,
            final Executor async,
            final Executor mainThread,
            final Predicate<UUID> isOnline) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.store = Objects.requireNonNull(store, "store");
        this.async = Objects.requireNonNull(async, "async");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.isOnline = Objects.requireNonNull(isOnline, "isOnline");
    }

    int pendingWrites() {
        return writes.size();
    }

    boolean tracks(final UUID player) {
        return known.containsKey(player);
    }

    /** Reads the skips of every player online already, as after a reload. */
    public void start() {
        plugin.getServer().getOnlinePlayers().forEach(player -> beginLoad(player.getUniqueId()));
    }

    /** Returns the menu {@code player} skips to at {@code npc}, or null. */
    public @Nullable String of(final UUID player, final UUID npc) {
        final Map<UUID, String> skips = known.get(player);
        return skips == null ? null : skips.get(npc);
    }

    /** Writes what a hand-off to {@code menu} changed. */
    public void apply(final UUID player, final UUID npc, final String menu, final SkipChoice.Change change) {
        final Map<UUID, String> skips = known.computeIfAbsent(player, key -> new ConcurrentHashMap<>());
        if (change != SkipChoice.Change.NONE) {
            changed.computeIfAbsent(player, key -> ConcurrentHashMap.newKeySet())
                    .add(npc);
        }
        switch (change) {
            case NONE -> {}
            case SKIP -> {
                skips.put(npc, menu);
                write("skip", player, npc, () -> store.skip(npc, player, menu));
            }
            case UNSKIP -> {
                skips.remove(npc);
                write("unskip", player, npc, () -> store.unskip(npc, player));
            }
        }
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        beginLoad(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final UUID player = event.getPlayer().getUniqueId();
        sessions.remove(player);
        known.remove(player);
        changed.remove(player);
    }

    private void beginLoad(final UUID player) {
        final long token = nextSession.incrementAndGet();
        sessions.put(player, token);
        load(player, token);
    }

    private void load(final UUID player, final long token) {
        async.execute(() -> {
            try {
                final Map<UUID, String> read = new ConcurrentHashMap<>(store.skips(player));
                if (!plugin.isEnabled()) {
                    return;
                }
                mainThread.execute(() -> applyLoaded(player, token, read));
            } catch (final RejectedExecutionException ignored) {
                // The plugin disabled while the read was running.
            } catch (final RuntimeException failure) {
                plugin.getLogger()
                        .warning("npc skips not read, dialogues play: player=" + player + " cause="
                                + failure.getMessage());
            }
        });
    }

    private void applyLoaded(final UUID player, final long token, final Map<UUID, String> read) {
        if (!Objects.equals(sessions.get(player), token) || !isOnline.test(player)) {
            return;
        }
        final Set<UUID> touched = changed.getOrDefault(player, Set.of());
        known.merge(player, read, (now, earlier) -> {
            earlier.forEach((npc, menu) -> {
                if (!touched.contains(npc)) {
                    now.put(npc, menu);
                }
            });
            return now;
        });
    }

    // Chains the write after the player's last one, so a skip and a quick unskip land in that order.
    private void write(final String what, final UUID player, final UUID npc, final Runnable step) {
        final Runnable guarded = () -> {
            try {
                step.run();
            } catch (final RuntimeException failure) {
                plugin.getLogger()
                        .warning("npc " + what + " not saved: player=" + player + " npc=" + npc + " cause="
                                + failure.getMessage());
            }
        };
        final CompletableFuture<Void> chained = writes.compute(
                player,
                (key, last) -> (last == null ? CompletableFuture.<Void>completedFuture(null) : last)
                        .thenRunAsync(guarded, async));
        if (chained != null) {
            final var _ = chained.whenComplete((ignored, failure) -> writes.remove(player, chained));
        }
    }
}
