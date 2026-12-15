package eu.nordtal.season.smp.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.Hello;
import eu.nordtal.season.areaprotocol.AreaProtocol.HelloAck;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.PolygonRegion;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.database.inbox.AreaShape;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jspecify.annotations.Nullable;

/**
 * The SMP end of {@code nordtal:areas}: tracks connected {@code bridge-mod} clients and routes editor packets.
 * Admins without a completed {@code HELLO} handshake stay on the server-side particle and display fallback.
 */
public final class AreaChannel implements PluginMessageListener, Listener {

    /** RGB tint for 3D areas with heights (spawn and duel areas). */
    public static final int COLOR_3D = 0x4CB4FF;

    /** RGB tint for 2D flat border regions. */
    public static final int COLOR_FLAT = 0xCFE6FF;

    /** RGB tint for marked spawn exception door and trapdoor boxes. */
    public static final int COLOR_EXCEPTION = 0x30D158;

    private static final String SHAPE_PREFIX = "shape:";

    private final Plugin plugin;
    private final Predicate<UUID> adminOverlay;
    private final Set<UUID> connected = new HashSet<>();
    private final List<Consumer<Player>> syncListeners = new ArrayList<>();
    private final List<BiConsumer<Player, Message>> messageListeners = new ArrayList<>();
    private final List<Consumer<UUID>> disconnectListeners = new ArrayList<>();

    public AreaChannel(final Plugin plugin, final Predicate<UUID> adminOverlay) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.adminOverlay = Objects.requireNonNull(adminOverlay, "adminOverlay");
    }

    /** Registers the {@code nordtal:areas} plugin channel and player lifecycle events. */
    public void start() {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, AreaProtocol.CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, AreaProtocol.CHANNEL, this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** Unregisters the {@code nordtal:areas} plugin channel and drops tracked connections. */
    public void stop() {
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, AreaProtocol.CHANNEL);
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(plugin, AreaProtocol.CHANNEL, this);
        connected.clear();
    }

    /** Registers a callback invoked when a player completes handshake or switches worlds. */
    public void onSync(final Consumer<Player> listener) {
        syncListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Registers a handler for incoming client editor messages from handshaked players. */
    public void onMessage(final BiConsumer<Player, Message> listener) {
        messageListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Registers a callback invoked when a player disconnects. */
    public void onDisconnect(final Consumer<UUID> listener) {
        disconnectListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Whether {@code playerId} completed the {@code nordtal:areas} handshake on this connection. */
    public boolean hasMod(final UUID playerId) {
        return connected.contains(playerId);
    }

    /** Sends {@code message} to {@code player} if they completed the handshake. */
    public void send(final Player player, final Message message) {
        if (connected.contains(player.getUniqueId())) {
            player.sendPluginMessage(plugin, AreaProtocol.CHANNEL, AreaProtocol.encode(message));
        }
    }

    @Override
    public void onPluginMessageReceived(final String channel, final Player player, final byte[] payload) {
        if (!AreaProtocol.CHANNEL.equals(channel)) {
            return;
        }
        final Message message = AreaProtocol.decode(payload).orElse(null);
        if (message == null) {
            return;
        }
        if (message instanceof final Hello hello) {
            if (hello.protocolVersion() != AreaProtocol.VERSION) {
                return;
            }
            connected.add(player.getUniqueId());
            final boolean overlayAllowed = adminOverlay.test(player.getUniqueId());
            player.sendPluginMessage(
                    plugin,
                    AreaProtocol.CHANNEL,
                    AreaProtocol.encode(new HelloAck(AreaProtocol.VERSION, overlayAllowed)));
            for (final Consumer<Player> listener : syncListeners) {
                listener.accept(player);
            }
            return;
        }
        if (!connected.contains(player.getUniqueId())) {
            return;
        }
        for (final BiConsumer<Player, Message> listener : messageListeners) {
            listener.accept(player, message);
        }
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final UUID id = event.getPlayer().getUniqueId();
        connected.remove(id);
        for (final Consumer<UUID> listener : disconnectListeners) {
            listener.accept(id);
        }
    }

    @EventHandler
    public void onWorldChange(final PlayerChangedWorldEvent event) {
        final Player player = event.getPlayer();
        if (connected.contains(player.getUniqueId())) {
            for (final Consumer<Player> listener : syncListeners) {
                listener.accept(player);
            }
        }
    }

    /** Builds the wire region for editable shape {@code index} of an {@link AreaDraft}. */
    static PolygonRegion polygonRegion(
            final int index, final AreaShape shape, final boolean heights, final @Nullable World world) {
        final int bottom = heights ? shape.bottom() : (world != null ? world.getMinHeight() : -64);
        final int top = heights ? shape.top() : (world != null ? world.getMaxHeight() - 1 : 319);
        final List<Corner> corners =
                shape.corners().stream().map(c -> new Corner(c.x(), c.z())).toList();
        return new PolygonRegion(
                SHAPE_PREFIX + index,
                shape.name(),
                heights ? COLOR_3D : COLOR_FLAT,
                true,
                heights,
                bottom,
                top,
                corners);
    }

    /** Parses the shape index from a {@code shape:<index>} region identifier, or returns -1. */
    static int shapeIndex(final String regionId) {
        if (!regionId.startsWith(SHAPE_PREFIX)) {
            return -1;
        }
        try {
            return Integer.parseInt(regionId.substring(SHAPE_PREFIX.length()));
        } catch (final NumberFormatException ignored) {
            return -1;
        }
    }
}
