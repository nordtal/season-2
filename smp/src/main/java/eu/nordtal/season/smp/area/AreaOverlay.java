package eu.nordtal.season.smp.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayFilter;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * Pushes read-only configured areas over {@code nordtal:areas} to permitted admins who enable overlay categories.
 * Excludes whichever category the admin is actively editing in a Steward session and refreshes on config reloads.
 */
public final class AreaOverlay {

    /** Supplies read-only overlay regions for one category in a given world and vertical range. */
    @FunctionalInterface
    public interface RegionProvider {

        /** Returns the configured regions in {@code worldName} bounded by {@code minHeight} and {@code maxHeight}. */
        List<OverlayRegion> regions(String worldName, int minHeight, int maxHeight);
    }

    /** Live providers of the four configured area categories on SMP. */
    public record Sources(
            RegionProvider spawnAreas, RegionProvider spawnExceptions, RegionProvider duels, RegionProvider borders) {

        public Sources {
            Objects.requireNonNull(spawnAreas, "spawnAreas");
            Objects.requireNonNull(spawnExceptions, "spawnExceptions");
            Objects.requireNonNull(duels, "duels");
            Objects.requireNonNull(borders, "borders");
        }
    }

    private final Plugin plugin;
    private final AreaChannel channel;
    private final Predicate<UUID> adminOverlay;
    private final Function<UUID, @Nullable OverlayCategory> editingCategory;
    private final Sources sources;
    private final Map<UUID, Set<OverlayCategory>> subscriptions = new HashMap<>();

    public AreaOverlay(
            final Plugin plugin,
            final AreaChannel channel,
            final Predicate<UUID> adminOverlay,
            final Function<UUID, @Nullable OverlayCategory> editingCategory,
            final Sources sources) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.adminOverlay = Objects.requireNonNull(adminOverlay, "adminOverlay");
        this.editingCategory = Objects.requireNonNull(editingCategory, "editingCategory");
        this.sources = Objects.requireNonNull(sources, "sources");
        this.channel.onMessage(this::handleMessage);
        this.channel.onSync(this::sync);
        this.channel.onDisconnect(subscriptions::remove);
    }

    /** Clears all tracked admin overlay subscriptions on plugin disable. */
    public void stop() {
        subscriptions.clear();
    }

    /** Re-sends the active overlay snapshot for {@code player} when an editing session opens or closes. */
    public void refresh(final Player player) {
        sync(player);
    }

    /** Pushes updated overlay snapshots to every connected permitted admin with an active subscription. Main thread. */
    public void refreshAll() {
        for (final UUID id : List.copyOf(subscriptions.keySet())) {
            final Player player = plugin.getServer().getPlayer(id);
            if (player == null || !channel.hasMod(id)) {
                subscriptions.remove(id);
                continue;
            }
            if (!adminOverlay.test(id)) {
                revoke(player);
                continue;
            }
            final Set<OverlayCategory> wanted = subscriptions.get(id);
            if (wanted != null) {
                push(player, wanted);
            }
        }
    }

    private void handleMessage(final Player player, final Message message) {
        if (!(message instanceof final OverlayFilter filter)) {
            return;
        }
        final UUID id = player.getUniqueId();
        if (!adminOverlay.test(id)) {
            revoke(player);
            return;
        }
        if (filter.categories().isEmpty()) {
            subscriptions.remove(id);
            channel.send(player, new OverlayBatch(player.getWorld().getName(), List.of()));
            return;
        }
        subscriptions.put(id, filter.categories());
        push(player, filter.categories());
    }

    private void sync(final Player player) {
        final UUID id = player.getUniqueId();
        if (!adminOverlay.test(id)) {
            revoke(player);
            return;
        }
        final Set<OverlayCategory> wanted = subscriptions.get(id);
        if (wanted != null) {
            push(player, wanted);
        }
    }

    private void revoke(final Player player) {
        final boolean hadSubscription = subscriptions.remove(player.getUniqueId()) != null;
        if (hadSubscription && channel.hasMod(player.getUniqueId())) {
            channel.send(player, new OverlayBatch("", List.of()));
            channel.send(player, new AreaProtocol.HelloAck(AreaProtocol.VERSION, false));
        }
    }

    private void push(final Player player, final Set<OverlayCategory> wanted) {
        final World world = player.getWorld();
        final @Nullable OverlayCategory excluded = editingCategory.apply(player.getUniqueId());
        final List<OverlayRegion> regions =
                collect(world.getName(), world.getMinHeight(), world.getMaxHeight(), wanted, excluded, sources);
        channel.send(player, new OverlayBatch(world.getName(), regions));
    }

    /** Collects all configured overlay regions in {@code worldName} matching {@code wanted} minus {@code excluded}. */
    public static List<OverlayRegion> collect(
            final String worldName,
            final int minHeight,
            final int maxHeight,
            final Set<OverlayCategory> wanted,
            final @Nullable OverlayCategory excluded,
            final Sources sources) {
        final List<OverlayRegion> out = new ArrayList<>();
        if (wanted.contains(OverlayCategory.SPAWN) && excluded != OverlayCategory.SPAWN) {
            out.addAll(sources.spawnAreas().regions(worldName, minHeight, maxHeight));
        }
        if (wanted.contains(OverlayCategory.SPAWN_EXCEPTIONS) && excluded != OverlayCategory.SPAWN_EXCEPTIONS) {
            out.addAll(sources.spawnExceptions().regions(worldName, minHeight, maxHeight));
        }
        if (wanted.contains(OverlayCategory.DUELS) && excluded != OverlayCategory.DUELS) {
            out.addAll(sources.duels().regions(worldName, minHeight, maxHeight));
        }
        if (wanted.contains(OverlayCategory.BORDERS) && excluded != OverlayCategory.BORDERS) {
            out.addAll(sources.borders().regions(worldName, minHeight, maxHeight));
        }
        return out;
    }
}
