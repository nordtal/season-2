package eu.nordtal.season.smp.player;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.game.PlayerPositionStore;
import eu.nordtal.season.database.game.PlayerPositionStore.PlayerPosition;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/** Samples online players on the main thread and publishes live positions asynchronously. */
public final class PlayerPositionPublisher implements Listener {

    static final Duration SAMPLE_INTERVAL = Duration.ofSeconds(2);
    static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(6);
    static final double MOVE_THRESHOLD = 0.5;
    private static final double MOVE_THRESHOLD_SQUARED = MOVE_THRESHOLD * MOVE_THRESHOLD;

    /** One player position sampled on the main thread. */
    record Sample(UUID mcUuid, String world, double x, double z) {}

    /** Persistence target for live player positions. */
    interface Sink {

        void upsertBatch(List<PlayerPosition> positions);

        void delete(UUID mcUuid);

        void deleteAll();

        static Sink of(final PlayerPositionStore store) {
            Objects.requireNonNull(store, "store");
            return new Sink() {
                @Override
                public void upsertBatch(final List<PlayerPosition> positions) {
                    store.upsertBatch(positions);
                }

                @Override
                public void delete(final UUID mcUuid) {
                    store.delete(mcUuid);
                }

                @Override
                public void deleteAll() {
                    store.deleteAll();
                }
            };
        }
    }

    private final Scheduler mainScheduler;
    private final Executor asyncWriter;
    private final Supplier<List<Sample>> onlinePlayers;
    private final Sink sink;
    private final Clock clock;
    private final Logger logger;

    private final ConcurrentHashMap<UUID, PlayerPosition> lastPublished = new ConcurrentHashMap<>();
    private final Object writeLock = new Object();

    private volatile boolean running;
    private Scheduler.@Nullable Task sampleTask;

    public PlayerPositionPublisher(final Plugin plugin, final PlayerPositionStore store, final Clock clock) {
        this(
                PaperScheduler.of(Objects.requireNonNull(plugin, "plugin")).mainThread(),
                PaperScheduler.of(plugin).serial(),
                () -> snapshotOnline(plugin.getServer().getOnlinePlayers()),
                Sink.of(store),
                clock,
                plugin.getLogger());
    }

    PlayerPositionPublisher(
            final Scheduler mainScheduler,
            final Executor asyncWriter,
            final Supplier<List<Sample>> onlinePlayers,
            final Sink sink,
            final Clock clock,
            final Logger logger) {
        this.mainScheduler = Objects.requireNonNull(mainScheduler, "mainScheduler");
        this.asyncWriter = Objects.requireNonNull(asyncWriter, "asyncWriter");
        this.onlinePlayers = Objects.requireNonNull(onlinePlayers, "onlinePlayers");
        this.sink = Objects.requireNonNull(sink, "sink");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Clears stale rows asynchronously and starts sampling online players every two seconds. */
    public void start() {
        cancelTask();
        lastPublished.clear();
        running = true;
        runAsync(this::clearAllWhileRunning);
        sampleTask = mainScheduler.every(SAMPLE_INTERVAL, SAMPLE_INTERVAL, this::sample);
    }

    /** Cancels sampling, clears cached state and deletes all live position rows synchronously. */
    public void stop() {
        running = false;
        cancelTask();
        lastPublished.clear();
        synchronized (writeLock) {
            try {
                sink.deleteAll();
            } catch (final RuntimeException failure) {
                logger.log(Level.WARNING, "player positions not cleared on stop", failure);
            }
        }
    }

    /** Removes a quitting player from the cache and deletes their position row asynchronously. */
    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        handleQuit(event.getPlayer().getUniqueId());
    }

    void handleQuit(final UUID mcUuid) {
        Objects.requireNonNull(mcUuid, "mcUuid");
        lastPublished.remove(mcUuid);
        if (!running) {
            return;
        }
        runAsync(() -> deletePlayer(mcUuid));
    }

    void sample() {
        if (!running) {
            return;
        }
        final Instant now = clock.instant();
        final List<PlayerPosition> batch = new ArrayList<>();
        for (final Sample current : onlinePlayers.get()) {
            final @Nullable PlayerPosition previous = lastPublished.get(current.mcUuid());
            if (shouldPublish(previous, current, now)) {
                final PlayerPosition next =
                        new PlayerPosition(current.mcUuid(), current.world(), current.x(), current.z(), now);
                lastPublished.put(current.mcUuid(), next);
                batch.add(next);
            }
        }
        if (!batch.isEmpty()) {
            final List<PlayerPosition> pending = List.copyOf(batch);
            runAsync(() -> writeBatch(pending));
        }
    }

    int cachedCount() {
        return lastPublished.size();
    }

    private static boolean shouldPublish(
            final @Nullable PlayerPosition previous, final Sample current, final Instant now) {
        if (previous == null || !previous.world().equals(current.world())) {
            return true;
        }
        final double dx = current.x() - previous.x();
        final double dz = current.z() - previous.z();
        if (dx * dx + dz * dz >= MOVE_THRESHOLD_SQUARED) {
            return true;
        }
        return !now.isBefore(previous.updated().plus(HEARTBEAT_INTERVAL));
    }

    private void clearAllWhileRunning() {
        synchronized (writeLock) {
            if (!running) {
                return;
            }
            try {
                sink.deleteAll();
            } catch (final RuntimeException failure) {
                logger.log(Level.WARNING, "player positions not cleared on start", failure);
            }
        }
    }

    private void writeBatch(final List<PlayerPosition> pending) {
        synchronized (writeLock) {
            if (!running) {
                return;
            }
            final List<PlayerPosition> active = new ArrayList<>(pending.size());
            for (final PlayerPosition position : pending) {
                if (Objects.equals(lastPublished.get(position.mcUuid()), position)) {
                    active.add(position);
                }
            }
            if (active.isEmpty()) {
                return;
            }
            try {
                sink.upsertBatch(active);
            } catch (final RuntimeException failure) {
                logger.log(Level.WARNING, "player positions not written", failure);
                for (final PlayerPosition position : active) {
                    lastPublished.remove(position.mcUuid(), position);
                }
            }
        }
    }

    private void deletePlayer(final UUID mcUuid) {
        synchronized (writeLock) {
            if (!running || lastPublished.containsKey(mcUuid)) {
                return;
            }
            try {
                sink.delete(mcUuid);
            } catch (final RuntimeException failure) {
                logger.log(Level.WARNING, "player position not deleted: player=" + mcUuid, failure);
            }
        }
    }

    private void runAsync(final Runnable work) {
        try {
            asyncWriter.execute(work);
        } catch (final RejectedExecutionException ignored) {
            // The plugin is shutting down and stop() clears every row synchronously.
        }
    }

    private void cancelTask() {
        final Scheduler.@Nullable Task task = sampleTask;
        if (task != null) {
            task.cancel();
            sampleTask = null;
        }
    }

    private static List<Sample> snapshotOnline(final Collection<? extends Player> players) {
        final List<Sample> samples = new ArrayList<>(players.size());
        for (final Player player : players) {
            final @Nullable Location location = player.getLocation();
            if (location == null) {
                continue;
            }
            final @Nullable World world = location.getWorld();
            if (world != null) {
                samples.add(new Sample(player.getUniqueId(), world.getName(), location.getX(), location.getZ()));
            }
        }
        return samples;
    }
}
