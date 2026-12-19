package eu.nordtal.season.smp.progress;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.papercommon.game.GameKeys;
import eu.nordtal.season.papercommon.player.Identities;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import eu.nordtal.season.smp.milestone.TrackSnapshot;
import eu.nordtal.season.smp.port.Contributions;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * Credits {@code STATISTIC} objectives with the increase of the vanilla statistics of online players.
 * It reads on the main thread and credits asynchronously.
 * The first read of a statistic per player is a baseline and credits nothing.
 */
public final class StatisticPoller implements Listener {

    private static final Duration PERIOD = Duration.ofSeconds(5);

    private final Plugin plugin;
    private final java.util.function.Supplier<TrackSnapshot> applied;

    private final ObjectiveEngine engine;
    private final Identities identities;

    private final Map<UUID, Map<String, Long>> baselines = new HashMap<>();

    /** Resolved statistic readers per objective for the active track snapshot. */
    private final Map<Objective, ToLongFunction<Player>> resolved = new HashMap<>();

    /** The snapshot of the last poll. A different track, generation or revision clears {@code baselines}. */
    private @Nullable TrackSnapshot sampledUnder;

    private Scheduler.@Nullable Task task;

    public StatisticPoller(
            final Plugin plugin,
            final java.util.function.Supplier<TrackSnapshot> applied,
            final ObjectiveEngine engine,
            final Identities identities) {
        this.plugin = plugin;
        this.applied = applied;
        this.engine = engine;
        this.identities = identities;
    }

    public void start() {
        stop();
        task = PaperScheduler.of(plugin).onMainEvery(PERIOD, PERIOD, this::poll);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        baselines.clear();
        resolved.clear();
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final Player player = event.getPlayer();
        sampleBeforeQuit(player);
        forget(player.getUniqueId());
    }

    private void sampleBeforeQuit(final Player player) {
        if (!baselines.containsKey(player.getUniqueId())) {
            return;
        }
        final TrackSnapshot snapshot = applied.get();
        if (sampledUnder == null
                || snapshot.track() != sampledUnder.track()
                || snapshot.resetGeneration() != sampledUnder.resetGeneration()
                || !snapshot.appliedRevision().equals(sampledUnder.appliedRevision())) {
            return;
        }
        final Optional<String> activeKey = activeMilestone;
        if (activeKey.isEmpty()) {
            return;
        }
        final Milestone milestone = snapshot.track().milestone(activeKey.get()).orElse(null);
        if (milestone == null) {
            return;
        }
        for (final Objective objective : milestone.objectives()) {
            if (objective.type() == ObjectiveType.STATISTIC) {
                sample(player, milestone.key(), objective, snapshot);
            }
        }
    }

    public void forget(final UUID player) {
        baselines.remove(player);
    }

    int baselineCount() {
        return baselines.size();
    }

    int cachedObjectiveCount() {
        return resolved.size();
    }

    private void poll() {
        final TrackSnapshot snapshot = applied.get();
        if (sampledUnder == null
                || snapshot.track() != sampledUnder.track()
                || snapshot.resetGeneration() != sampledUnder.resetGeneration()
                || !snapshot.appliedRevision().equals(sampledUnder.appliedRevision())) {
            baselines.clear();
            resolved.clear();
            sampledUnder = snapshot;
        }

        final Optional<String> activeKey = activeMilestone;
        if (activeKey.isEmpty()) {
            return;
        }
        final Milestone milestone = snapshot.track().milestone(activeKey.get()).orElse(null);
        if (milestone == null) {
            return;
        }

        for (final Objective objective : milestone.objectives()) {
            if (objective.type() != ObjectiveType.STATISTIC) {
                continue;
            }
            for (final Player player : Bukkit.getOnlinePlayers()) {
                sample(player, milestone.key(), objective, snapshot);
            }
        }
    }

    private void sample(
            final Player player, final String milestoneKey, final Objective objective, final TrackSnapshot snapshot) {
        final long now = read(player, objective);
        final Map<String, Long> forPlayer = baselines.computeIfAbsent(player.getUniqueId(), key -> new HashMap<>());
        final Long previous = forPlayer.put(milestoneKey + "/" + objective.key(), now);

        if (previous == null || now <= previous) {
            return;
        }
        final long delta = now - previous;
        final DiscordId discordId = identities.discordIdOf(player.getUniqueId()).orElse(null);
        if (discordId == null) {
            return;
        }
        final Contributions.Target target = new Contributions.Target(
                milestoneKey, objective.key(), snapshot.resetGeneration(), snapshot.appliedRevision());
        PaperScheduler.of(plugin).execute(() -> engine.creditGuarded(target, discordId, delta, player.getUniqueId()));
    }

    long read(final Player player, final Objective objective) {
        return resolved.computeIfAbsent(objective, StatisticPoller::resolve).applyAsLong(player);
    }

    private static ToLongFunction<Player> resolve(final Objective objective) {
        final @Nullable Statistic statistic =
                GameKeys.statistic(objective.statistic()).orElse(null);
        if (statistic == null) {
            return _ -> 0L;
        }
        final List<String> subjects = objective.subjects();
        if (subjects == null || subjects.isEmpty()) {
            return statistic.getType() == Statistic.Type.UNTYPED ? player -> player.getStatistic(statistic) : _ -> 0L;
        }
        return switch (statistic.getType()) {
            case BLOCK, ITEM -> {
                final List<Material> materials = subjects.stream()
                        .map(GameKeys::material)
                        .flatMap(Optional::stream)
                        .toList();
                yield player -> {
                    long total = 0L;
                    for (final Material material : materials) {
                        total += player.getStatistic(statistic, material);
                    }
                    return total;
                };
            }
            case ENTITY -> {
                final List<EntityType> entities = subjects.stream()
                        .map(GameKeys::entity)
                        .flatMap(Optional::stream)
                        .toList();
                yield player -> {
                    long total = 0L;
                    for (final EntityType entity : entities) {
                        total += player.getStatistic(statistic, entity);
                    }
                    return total;
                };
            }
            case UNTYPED -> {
                final int count = subjects.size();
                yield player -> (long) player.getStatistic(statistic) * count;
            }
        };
    }

    private volatile Optional<String> activeMilestone = Optional.empty();

    public void setActiveMilestone(final Optional<String> key) {
        this.activeMilestone = key;
    }
}
