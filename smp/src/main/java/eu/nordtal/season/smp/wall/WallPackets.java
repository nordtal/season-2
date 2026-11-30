package eu.nordtal.season.smp.wall;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Material;

/** Sends wall panels and strips to one player each, as item displays that exist only in that player's client. */
final class WallPackets {

    private static final int STRETCH_DELAY = 8;
    private static final int STRETCH_DURATION = 9;
    private static final int POSITION_INTERPOLATION = 10;
    private static final int TRANSLATION = 11;
    private static final int SCALE = 12;
    private static final int BRIGHTNESS = 16;
    private static final int VIEW_RANGE = 17;
    private static final int SHADOW_RADIUS = 18;
    private static final int WIDTH = 20;
    private static final int HEIGHT = 21;
    private static final int ITEM = 23;

    /** Full sky and block light, so the wall looks the same by day, by night and underground. */
    private static final int FULL_BRIGHT = 15 << 4 | 15 << 20;

    /** The ticks a pixel panel takes to follow the player up or down. */
    private static final int FOLLOW_TICKS = 3;

    /** Horizontal scale of strip entities: 1 model unit equals 1 world block. */
    private static final float STRIP_SCALE = 16f;

    /** Constant scale of unscaled grounded/floating shader-pack fallback strips (1 model unit = 1 block). */
    private static final Vector3f FALLBACK_SCALE = new Vector3f(STRIP_SCALE, STRIP_SCALE, 1f);

    /** Constant scale of 96-block flight fallback segments (1 model unit = 2 blocks, exact 16 texels/block). */
    private static final Vector3f SKY_FALLBACK_SCALE = new Vector3f(STRIP_SCALE * 2f, STRIP_SCALE * 2f, 1f);

    /** Maximum cached field strip item stacks before clearing stale ground-tint combinations. */
    private static final int FIELD_ITEM_CACHE_CAP = 2048;

    private final Map<Band.Seen, ItemStack> pixelItems = new HashMap<>();
    private final Map<Strips.FieldAppearance, ItemStack> fieldItems = new HashMap<>();
    private final Map<String, ItemStack> fallbackItems = new HashMap<>();

    int newId() {
        return SpigotReflectionUtil.generateEntityId();
    }

    /** Spawns a pixel panel that stands from {@code base} up. */
    void spawnPixel(final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {
        spawnEntity(viewer, id, panel.x(), base, panel.z(), panel.yaw());
        final float height = Look.PIXEL.height();
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, FOLLOW_TICKS),
                                // The model is one block, centred on the entity: it stands from the base up.
                                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0, height / 2, 0)),
                                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, new Vector3f(1, height, 1)),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // The box the client culls by, so the panel stays while its foot is out of view.
                                new EntityData<>(WIDTH, EntityDataTypes.FLOAT, 1.5f),
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, height),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, pixelItem(seen)))));
    }

    /** Spawns a 1 to 8 column field strip anchored at {@code y}, covering {@code range}. */
    void spawnFieldStrip(
            final UUID viewer,
            final int id,
            final Strips.FieldStrip strip,
            final double y,
            final float viewRange,
            final Band.Range range) {
        spawnEntity(viewer, id, strip.x(), y, strip.z(), strip.yaw());
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, translation(y, range)),
                                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, fieldScale(range)),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the shader decides what shows.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fieldItem(strip.appearance())))));
    }

    /** Stretches a field strip anchored at {@code y} over {@code range} within {@code ticks}. */
    void stretchFieldStrip(final UUID viewer, final int id, final double y, final Band.Range range, final int ticks) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                // The client starts a stretch only when the packet carries the delay.
                                new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                                new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, translation(y, range)),
                                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, fieldScale(range)))));
    }

    /** Updates the item model and per-column ground tints of a field strip. */
    void remodelFieldStrip(final UUID viewer, final int id, final Strips.FieldAppearance appearance) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fieldItem(appearance)))));
    }

    /** Spawns an unscaled shader-pack fallback strip anchored at {@code y}, centred at {@code strip.anchorY()}. */
    void spawnFallbackStrip(
            final UUID viewer, final int id, final Strips.FallbackStrip strip, final double y, final float viewRange) {
        spawnEntity(viewer, id, strip.x(), y, strip.z(), strip.yaw());
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(
                                        TRANSLATION,
                                        EntityDataTypes.VECTOR3F,
                                        new Vector3f(0, (float) (strip.anchorY() - y), 0)),
                                new EntityData<>(
                                        SCALE,
                                        EntityDataTypes.VECTOR3F,
                                        strip.key().layer() == Strips.Layer.SKY ? SKY_FALLBACK_SCALE : FALLBACK_SCALE),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, FULL_BRIGHT),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the anchor stands above the build limit.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(strip.model())))));
    }

    /** Moves an unscaled fallback strip's vertical translation to {@code anchorY} over {@code ticks}. */
    void moveFallbackStrip(final UUID viewer, final int id, final double y, final int anchorY, final int ticks) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                // The client starts a stretch only when the packet carries the delay.
                                new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                                new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                                new EntityData<>(
                                        TRANSLATION,
                                        EntityDataTypes.VECTOR3F,
                                        new Vector3f(0, (float) (anchorY - y), 0)))));
    }

    /** Updates the item model of an unscaled fallback strip. */
    void remodelFallbackStrip(final UUID viewer, final int id, final String model) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(model)))));
    }

    private void spawnEntity(
            final UUID viewer, final int id, final double x, final double y, final double z, final float yaw) {
        send(
                viewer,
                new WrapperPlayServerSpawnEntity(
                        id,
                        Optional.of(UUID.randomUUID()),
                        EntityTypes.ITEM_DISPLAY,
                        new Vector3d(x, y, z),
                        0f,
                        yaw,
                        yaw,
                        0,
                        Optional.of(Vector3d.zero())));
    }

    private static Vector3f translation(final double y, final Band.Range range) {
        return new Vector3f(0, (float) ((range.bottom() + range.top()) / 2 - y), 0);
    }

    private static Vector3f fieldScale(final Band.Range range) {
        return new Vector3f(STRIP_SCALE, (float) (range.top() - range.bottom()), 1f);
    }

    void move(final UUID viewer, final int id, final Panel panel, final double base) {
        send(
                viewer,
                new WrapperPlayServerEntityTeleport(
                        id, new Vector3d(panel.x(), base, panel.z()), panel.yaw(), 0f, false));
    }

    void remodel(final UUID viewer, final int id, final Band.Seen seen) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, pixelItem(seen)))));
    }

    void remove(final UUID viewer, final int... ids) {
        if (ids.length > 0) {
            send(viewer, new WrapperPlayServerDestroyEntities(ids));
        }
    }

    private ItemStack pixelItem(final Band.Seen seen) {
        return pixelItems.computeIfAbsent(seen, ignored -> {
            final org.bukkit.inventory.ItemStack stack = org.bukkit.inventory.ItemStack.of(Material.PAPER);
            stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("nordtal", seen.model()));
            stack.setData(
                    DataComponentTypes.CUSTOM_MODEL_DATA,
                    CustomModelData.customModelData()
                            .addColor(Color.fromRGB(Band.tint(seen.ground())))
                            .build());
            return SpigotConversionUtil.fromBukkitItemStack(stack);
        });
    }

    private ItemStack fieldItem(final Strips.FieldAppearance appearance) {
        if (fieldItems.size() >= FIELD_ITEM_CACHE_CAP) {
            fieldItems.clear();
        }
        return fieldItems.computeIfAbsent(appearance, ignored -> {
            final org.bukkit.inventory.ItemStack stack = org.bukkit.inventory.ItemStack.of(Material.PAPER);
            stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("nordtal", appearance.model()));
            final CustomModelData.Builder data = CustomModelData.customModelData();
            for (final int rgb : appearance.tints()) {
                data.addColor(Color.fromRGB(rgb));
            }
            stack.setData(DataComponentTypes.CUSTOM_MODEL_DATA, data.build());
            return SpigotConversionUtil.fromBukkitItemStack(stack);
        });
    }

    private ItemStack fallbackItem(final String model) {
        return fallbackItems.computeIfAbsent(model, ignored -> {
            final org.bukkit.inventory.ItemStack stack = org.bukkit.inventory.ItemStack.of(Material.PAPER);
            stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("nordtal", model));
            return SpigotConversionUtil.fromBukkitItemStack(stack);
        });
    }

    private static void send(final UUID viewer, final PacketWrapper<?> packet) {
        final ProtocolManager protocol = PacketEvents.getAPI().getProtocolManager();
        final Object channel = protocol.getChannel(viewer);
        if (channel != null) {
            protocol.sendPacket(channel, packet);
        }
    }
}
