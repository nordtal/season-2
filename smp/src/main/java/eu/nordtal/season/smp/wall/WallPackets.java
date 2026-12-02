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
final class WallPackets implements WallDisplay.Sink {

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

    /** Full sky and block light, so field strips and pixel panels glow evenly at every light level. */
    static final int FULL_BRIGHT = 15 << 4 | 15 << 20;

    /** Overworld daytime fallback light: sky 15, block 0, keeping snow neutral under sunlight. */
    static final int OVERWORLD_DAY_BRIGHT = 0 << 4 | 15 << 20;

    /** Overworld nighttime fallback light: sky 15, block 11, keeping the blue ice veil legible at night. */
    static final int OVERWORLD_NIGHT_BRIGHT = 11 << 4 | 15 << 20;

    /** Nether fallback light: block 14, sky 0, since the Nether has no sky light. */
    static final int NETHER_FALLBACK_BRIGHT = 14 << 4;

    /** End fallback light supplies the same full block and sky light to the veil and its stars. */
    static final int END_FALLBACK_BRIGHT = FULL_BRIGHT;

    private static final long DAY_LENGTH = 24_000L;
    private static final long NIGHT_START = 12_500L;
    private static final long NIGHT_END = 23_500L;

    /** The ticks a pixel panel takes to follow the player up or down. */
    private static final int FOLLOW_TICKS = 3;

    /** Horizontal scale of strip entities: 1 model unit equals 1 world block. */
    private static final float STRIP_SCALE = 16f;

    /** Constant scale of unscaled grounded, floating and sky-snow fallback strips (1 model unit = 1 block). */
    private static final Vector3f FALLBACK_SCALE = new Vector3f(STRIP_SCALE, STRIP_SCALE, 1f);

    /** Constant scale of 96-block flight fallback segments (exact 16 texels per block). */
    private static final Vector3f SKY_FALLBACK_SCALE = new Vector3f(STRIP_SCALE * 2f, STRIP_SCALE * 4f, 1f);

    /** Maximum cached field strip item stacks before clearing stale ground-tint combinations. */
    private static final int FIELD_ITEM_CACHE_CAP = 2048;

    private final Map<Band.Seen, ItemStack> pixelItems = new HashMap<>();
    private final Map<Strips.FieldAppearance, ItemStack> fieldItems = new HashMap<>();
    private final Map<String, ItemStack> fallbackItems = new HashMap<>();

    @Override
    public int newId() {
        return SpigotReflectionUtil.generateEntityId();
    }

    /** Whether {@code worldTime} falls in Overworld night ({@code 12500..23499} modulo 24000). */
    static boolean isNight(final long worldTime) {
        final long dayTime = Math.floorMod(worldTime, DAY_LENGTH);
        return dayTime >= NIGHT_START && dayTime < NIGHT_END;
    }

    /** The packed block and sky light of a fallback strip in {@code look}'s dimension. */
    static int fallbackBright(final Look look, final boolean night) {
        return switch (look) {
            case NETHER -> NETHER_FALLBACK_BRIGHT;
            case END -> END_FALLBACK_BRIGHT;
            default -> night ? OVERWORLD_NIGHT_BRIGHT : OVERWORLD_DAY_BRIGHT;
        };
    }

    /** Spawns a pixel panel that stands from {@code base} up. */
    @Override
    public void spawnPixel(
            final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {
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
    @Override
    public void spawnFieldStrip(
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
    @Override
    public void stretchFieldStrip(
            final UUID viewer, final int id, final double y, final Band.Range range, final int ticks) {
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

    /** Resends a field strip's full metadata in case teleporting hides the initial update. */
    @Override
    public void settleFieldStrip(
            final UUID viewer,
            final int id,
            final double y,
            final float viewRange,
            final Band.Range range,
            final int ticks,
            final Strips.FieldAppearance appearance) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, toEntityData(fieldSettleFields(y, viewRange, range, ticks, appearance))));
    }

    /** Returns the full post-spawn settle metadata fields for a field strip. */
    static List<MetadataField> fieldSettleFields(
            final double y,
            final float viewRange,
            final Band.Range range,
            final int ticks,
            final Strips.FieldAppearance appearance) {
        return List.of(
                new MetadataField(STRETCH_DELAY, 0),
                new MetadataField(STRETCH_DURATION, ticks),
                new MetadataField(TRANSLATION, translation(y, range)),
                new MetadataField(SCALE, fieldScale(range)),
                new MetadataField(BRIGHTNESS, FULL_BRIGHT),
                new MetadataField(VIEW_RANGE, viewRange),
                new MetadataField(SHADOW_RADIUS, 0f),
                new MetadataField(HEIGHT, 0f),
                new MetadataField(ITEM, appearance));
    }

    /** Updates the item model and per-column ground tints of a field strip. */
    @Override
    public void remodelFieldStrip(final UUID viewer, final int id, final Strips.FieldAppearance appearance) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fieldItem(appearance)))));
    }

    /** Spawns an unscaled shader-pack fallback strip anchored at {@code y}, centred at {@code strip.anchorY()}. */
    @Override
    public void spawnFallbackStrip(
            final UUID viewer,
            final int id,
            final Strips.FallbackStrip strip,
            final double y,
            final float viewRange,
            final int brightness) {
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
                                        fallbackScale(strip.key().layer())),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the anchor stands above the build limit.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(strip.model())))));
    }

    /** Resends a fallback strip's full metadata in case teleporting or respawning hides the initial update. */
    @Override
    public void settleFallbackStrip(
            final UUID viewer,
            final int id,
            final Strips.Layer layer,
            final double y,
            final int anchorY,
            final float viewRange,
            final String model,
            final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, toEntityData(fallbackSettleFields(layer, y, anchorY, viewRange, brightness, model))));
    }

    /** Returns the full post-spawn settle metadata fields for a fallback strip. */
    static List<MetadataField> fallbackSettleFields(
            final Strips.Layer layer,
            final double y,
            final int anchorY,
            final float viewRange,
            final int brightness,
            final String model) {
        return List.of(
                new MetadataField(TRANSLATION, new Vector3f(0, (float) (anchorY - y), 0)),
                new MetadataField(SCALE, fallbackScale(layer)),
                new MetadataField(BRIGHTNESS, brightness),
                new MetadataField(VIEW_RANGE, viewRange),
                new MetadataField(SHADOW_RADIUS, 0f),
                new MetadataField(HEIGHT, 0f),
                new MetadataField(ITEM, model));
    }

    private List<EntityData<?>> toEntityData(final List<MetadataField> fields) {
        final List<EntityData<?>> data = new java.util.ArrayList<>(fields.size());
        for (final MetadataField field : fields) {
            final EntityData<?> entry = switch (field.index()) {
                case STRETCH_DELAY, STRETCH_DURATION, BRIGHTNESS ->
                    new EntityData<>(field.index(), EntityDataTypes.INT, (Integer) field.value());
                case TRANSLATION, SCALE ->
                    new EntityData<>(field.index(), EntityDataTypes.VECTOR3F, (Vector3f) field.value());
                case VIEW_RANGE, SHADOW_RADIUS, HEIGHT ->
                    new EntityData<>(field.index(), EntityDataTypes.FLOAT, (Float) field.value());
                case ITEM ->
                    new EntityData<>(
                            ITEM,
                            EntityDataTypes.ITEMSTACK,
                            field.value() instanceof Strips.FieldAppearance app
                                    ? fieldItem(app)
                                    : fallbackItem((String) field.value()));
                default -> throw new IllegalStateException("unexpected metadata index " + field.index());
            };
            data.add(entry);
        }
        return data;
    }

    /** A single entity metadata index and value carried in a settle packet. */
    record MetadataField(int index, Object value) {}

    /** Updates the packed lightmap brightness of an existing fallback strip. */
    @Override
    public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness))));
    }

    /** Moves an unscaled fallback strip's vertical translation to {@code anchorY} over {@code ticks}. */
    @Override
    public void moveFallbackStrip(final UUID viewer, final int id, final double y, final int anchorY, final int ticks) {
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
    @Override
    public void remodelFallbackStrip(final UUID viewer, final int id, final String model) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(model)))));
    }

    private static Vector3f fallbackScale(final Strips.Layer layer) {
        return layer == Strips.Layer.SKY ? SKY_FALLBACK_SCALE : FALLBACK_SCALE;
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

    @Override
    public void move(final UUID viewer, final int id, final Panel panel, final double base) {
        send(
                viewer,
                new WrapperPlayServerEntityTeleport(
                        id, new Vector3d(panel.x(), base, panel.z()), panel.yaw(), 0f, false));
    }

    @Override
    public void remodel(final UUID viewer, final int id, final Band.Seen seen) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, pixelItem(seen)))));
    }

    @Override
    public void remove(final UUID viewer, final int... ids) {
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
