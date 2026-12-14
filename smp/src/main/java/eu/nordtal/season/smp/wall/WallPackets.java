package eu.nordtal.season.smp.wall;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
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
final class WallPackets implements WallSink {

    private static final int STRETCH_DELAY = 8;
    private static final int STRETCH_DURATION = 9;
    private static final int POSITION_INTERPOLATION = 10;
    private static final int TRANSLATION = 11;
    private static final int SCALE = 12;
    private static final int LEFT_ROTATION = 13;
    private static final int RIGHT_ROTATION = 14;
    private static final int BRIGHTNESS = 16;
    private static final int VIEW_RANGE = 17;
    private static final int SHADOW_RADIUS = 18;
    private static final int WIDTH = 20;
    private static final int HEIGHT = 21;
    private static final int ITEM = 23;

    /** Full sky and block light, used by pixel panels and End fallbacks. */
    static final int FULL_BRIGHT = 15 << 4 | 15 << 20;

    /** Overworld daytime fallback light: sky 10, block 14, keeping midday bright and diagonal face shading even. */
    static final int OVERWORLD_DAY_BRIGHT = 14 << 4 | 10 << 20;

    /** Overworld nighttime fallback light: sky 10, block 8, keeping the veil legible without orange glare. */
    static final int OVERWORLD_NIGHT_BRIGHT = 8 << 4 | 10 << 20;

    /** Nether fallback light: full block and sky light so the ember veil stays legible through Nether fog. */
    static final int NETHER_FALLBACK_BRIGHT = FULL_BRIGHT;

    /** End fallback light: sky 15, block 10, keeping cosmic lavender visible without pink blowout. */
    static final int END_FALLBACK_BRIGHT = 10 << 4 | 15 << 20;

    private static final long DAY_LENGTH = 24_000L;
    private static final long NIGHT_START = 12_500L;
    private static final long NIGHT_END = 23_500L;

    /** The ticks a pixel panel takes to follow the player up or down. */
    private static final int FOLLOW_TICKS = 3;

    /** The ticks a moving front strip interpolates across each expansion step on the client. */
    static final int SPREAD_INTERP_TICKS = 4;

    /** Horizontal scale of strip entities: 1 model unit equals 1 world block. */
    private static final float STRIP_SCALE = 16f;

    /** Maximum cached field strip item stacks before clearing stale ground-tint combinations. */
    private static final int FIELD_ITEM_CACHE_CAP = 2048;

    /** Upper packet limit per bundle, well below Minecraft's 4096-packet client disconnect threshold. */
    static final int MAX_BUNDLE_PACKETS = 2048;

    private final Map<Band.Seen, ItemStack> pixelItems = new HashMap<>();
    private final Map<Strips.FieldAppearance, ItemStack> fieldItems = new HashMap<>();
    private final Map<String, ItemStack> fallbackItems = new HashMap<>();
    private final BundleLimiter bundler = new BundleLimiter(MAX_BUNDLE_PACKETS);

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

    /**
     * Returns a float-precision Y rotation matching {@code DisplayRenderer} without protocol yaw quantization.
     */
    static Quaternion4f yawRotation(final float yaw) {
        final double half = -Math.toRadians(yaw) * 0.5;
        return new Quaternion4f(0f, (float) Math.sin(half), 0f, (float) Math.cos(half));
    }

    /**
     * Packs display mode and 80-step {@code columnWidth} into lightmap metadata for {@code core/item.vsh}.
     * Mode is 0 grounded or 1 underground cave extension; width rounds to the nearest 0.015 step over
     * {@code 0.01..1.195} and pairs with {@link #fieldWidthSubStep(double)} for 0.001875-block precision.
     */
    static int fieldBright(final boolean underground, final double columnWidth) {
        final int mode = underground ? 1 : 0;
        final int widthIdx = (int) Math.clamp(Math.round((columnWidth - 0.01) / 0.015), 0, 79);
        final int code = mode * 80 + widthIdx;
        final int blockLight = 1 + code / 16;
        final int skyLight = code % 16;
        return (blockLight << 4) | (skyLight << 20);
    }

    /** Returns the 0..8 fine width sub-step (4 is zero offset) around the coarse {@link #fieldBright} step. */
    static int fieldWidthSubStep(final double columnWidth) {
        final int widthIdx = (int) Math.clamp(Math.round((columnWidth - 0.01) / 0.015), 0, 79);
        final double coarse = 0.01 + widthIdx * 0.015;
        return (int) Math.clamp(Math.round((columnWidth - coarse) / 0.001875) + 4, 0, 8);
    }

    /** Spawns a pixel panel that stands from {@code base} up. */
    @Override
    public void spawnPixel(
            final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {
        spawnEntity(viewer, id, panel.x(), base, panel.z());
        final float height = Look.PIXEL.height();
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, FOLLOW_TICKS),
                                // The model is one block, centred on the entity: it stands from the base up.
                                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0, height / 2, 0)),
                                new EntityData<>(
                                        SCALE,
                                        EntityDataTypes.VECTOR3F,
                                        new Vector3f((float) panel.width(), height, 1)),
                                new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, yawRotation(panel.yaw())),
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
            final Band.Range range,
            final int brightness,
            final int positionInterpTicks) {
        spawnEntity(viewer, id, strip.x(), y, strip.z());
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, positionInterpTicks),
                                new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, translation(y, range)),
                                new EntityData<>(
                                        SCALE, EntityDataTypes.VECTOR3F, fieldScale(range, strip.columnWidth())),
                                new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, yawRotation(strip.yaw())),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the shader decides what shows.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fieldItem(strip.appearance())))));
    }

    /** Stretches a field strip anchored at {@code y} over {@code range} within {@code ticks}. */
    @Override
    public void stretchFieldStrip(
            final UUID viewer,
            final int id,
            final double y,
            final Band.Range range,
            final double columnWidth,
            final int ticks) {
        final List<EntityData<?>> data = ticks == SPREAD_INTERP_TICKS
                ? List.of(
                        new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                        new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                        new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, SPREAD_INTERP_TICKS),
                        new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, translation(y, range)),
                        new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, fieldScale(range, columnWidth)))
                : List.of(
                        // The client starts a stretch only when the packet carries the delay.
                        new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                        new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                        new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, translation(y, range)),
                        new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, fieldScale(range, columnWidth)));
        send(viewer, new WrapperPlayServerEntityMetadata(id, data));
    }

    /** Updates the packed shader flags (underground mode and column width) of an existing field strip. */
    @Override
    public void updateFieldBrightness(final UUID viewer, final int id, final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness))));
    }

    /** Resends a field strip's full metadata in case teleporting hides the initial update. */
    @Override
    public void settleFieldStrip(
            final UUID viewer,
            final int id,
            final double y,
            final float yaw,
            final float viewRange,
            final Band.Range range,
            final double columnWidth,
            final int ticks,
            final Strips.FieldAppearance appearance,
            final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        toEntityData(fieldSettleFields(
                                y, yaw, viewRange, range, columnWidth, ticks, appearance, brightness))));
    }

    /** Returns the full post-spawn settle metadata fields for a field strip. */
    static List<MetadataField> fieldSettleFields(
            final double y,
            final float yaw,
            final float viewRange,
            final Band.Range range,
            final double columnWidth,
            final int ticks,
            final Strips.FieldAppearance appearance,
            final int brightness) {
        return List.of(
                new MetadataField(STRETCH_DELAY, 0),
                new MetadataField(STRETCH_DURATION, ticks),
                new MetadataField(POSITION_INTERPOLATION, SPREAD_INTERP_TICKS),
                new MetadataField(TRANSLATION, translation(y, range)),
                new MetadataField(SCALE, fieldScale(range, columnWidth)),
                new MetadataField(LEFT_ROTATION, yawRotation(yaw)),
                new MetadataField(BRIGHTNESS, brightness),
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
            final int brightness,
            final int positionInterpTicks) {
        spawnEntity(viewer, id, strip.x(), y, strip.z());
        final FallbackTransform shape =
                fallbackTransform(strip.yaw(), fallbackScale(strip.key().layer(), strip.columnWidth()), strip.slope());
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, positionInterpTicks),
                                new EntityData<>(
                                        TRANSLATION,
                                        EntityDataTypes.VECTOR3F,
                                        new Vector3f(0, (float) (strip.anchorY() - y), 0)),
                                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, shape.scale()),
                                new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, shape.left()),
                                new EntityData<>(RIGHT_ROTATION, EntityDataTypes.QUATERNION, shape.right()),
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
            final float yaw,
            final double anchorY,
            final double slope,
            final double columnWidth,
            final float viewRange,
            final String model,
            final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        toEntityData(fallbackSettleFields(
                                layer, y, yaw, anchorY, slope, columnWidth, viewRange, brightness, model))));
    }

    /** Returns the full post-spawn settle metadata fields for a fallback strip. */
    static List<MetadataField> fallbackSettleFields(
            final Strips.Layer layer,
            final double y,
            final float yaw,
            final double anchorY,
            final double slope,
            final double columnWidth,
            final float viewRange,
            final int brightness,
            final String model) {
        final FallbackTransform shape = fallbackTransform(yaw, fallbackScale(layer, columnWidth), slope);
        return List.of(
                new MetadataField(POSITION_INTERPOLATION, SPREAD_INTERP_TICKS),
                new MetadataField(TRANSLATION, new Vector3f(0, (float) (anchorY - y), 0)),
                new MetadataField(SCALE, shape.scale()),
                new MetadataField(LEFT_ROTATION, shape.left()),
                new MetadataField(RIGHT_ROTATION, shape.right()),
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
                case STRETCH_DELAY, STRETCH_DURATION, POSITION_INTERPOLATION, BRIGHTNESS ->
                    new EntityData<>(field.index(), EntityDataTypes.INT, (Integer) field.value());
                case TRANSLATION, SCALE ->
                    new EntityData<>(field.index(), EntityDataTypes.VECTOR3F, (Vector3f) field.value());
                case LEFT_ROTATION, RIGHT_ROTATION ->
                    new EntityData<>(field.index(), EntityDataTypes.QUATERNION, (Quaternion4f) field.value());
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

    /** Moves an unscaled fallback strip's vertical translation, slope and horizontal width scale over {@code ticks}. */
    @Override
    public void moveFallbackStrip(
            final UUID viewer,
            final int id,
            final Strips.Layer layer,
            final double y,
            final float yaw,
            final double anchorY,
            final double slope,
            final double columnWidth,
            final int ticks) {
        final FallbackTransform shape = fallbackTransform(yaw, fallbackScale(layer, columnWidth), slope);
        final List<EntityData<?>> data = ticks == SPREAD_INTERP_TICKS
                ? List.of(
                        new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                        new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                        new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, SPREAD_INTERP_TICKS),
                        new EntityData<>(
                                TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0, (float) (anchorY - y), 0)),
                        new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, shape.scale()),
                        new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, shape.left()),
                        new EntityData<>(RIGHT_ROTATION, EntityDataTypes.QUATERNION, shape.right()))
                : List.of(
                        // The client starts a stretch only when the packet carries the delay.
                        new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0),
                        new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks),
                        new EntityData<>(
                                TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0, (float) (anchorY - y), 0)),
                        new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, shape.scale()),
                        new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, shape.left()),
                        new EntityData<>(RIGHT_ROTATION, EntityDataTypes.QUATERNION, shape.right()));
        send(viewer, new WrapperPlayServerEntityMetadata(id, data));
    }

    /** Moves an existing strip entity to a new world position via client-side position interpolation. */
    @Override
    public void teleportStrip(final UUID viewer, final int id, final double x, final double y, final double z) {
        send(viewer, new WrapperPlayServerEntityTeleport(id, new Vector3d(x, y, z), 0f, 0f, false));
    }

    /** Restores the 4-tick position interpolation length for future teleports without disturbing an active glide. */
    @Override
    public void resetPositionInterpolation(final UUID viewer, final int id) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(new EntityData<>(POSITION_INTERPOLATION, EntityDataTypes.INT, SPREAD_INTERP_TICKS))));
    }

    /** Updates the item model of an unscaled fallback strip. */
    @Override
    public void remodelFallbackStrip(final UUID viewer, final int id, final String model) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(model)))));
    }

    private static Vector3f fallbackScale(final Strips.Layer layer, final double columnWidth) {
        final float sx = (float) (STRIP_SCALE * columnWidth);
        return layer == Strips.Layer.SKY
                ? new Vector3f(sx * 2f, STRIP_SCALE * 4f, 1f)
                : new Vector3f(sx, STRIP_SCALE, 1f);
    }

    /**
     * The left rotation, scale and right rotation that turn a strip scaled by {@code scale} by {@code yaw}.
     * They shear it so its edges rise {@code slope} blocks per block along +X, and vertical lines stay vertical.
     */
    static FallbackTransform fallbackTransform(final float yaw, final Vector3f scale, final double slope) {
        if (Math.abs(slope) < 1e-9) {
            return new FallbackTransform(yawRotation(yaw), scale, new Quaternion4f(0f, 0f, 0f, 1f));
        }
        // Singular value decomposition of the 2x2 x-y block [[sx, 0], [slope * sx, sy]] as R(phi) diag R(theta).
        final double e = (scale.x + scale.y) * 0.5;
        final double f = (scale.x - scale.y) * 0.5;
        final double g = slope * scale.x * 0.5;
        // The sign keeps both rotations within a quarter turn of the unsheared strip.
        final double sign = f != 0 ? Math.signum(f) : Math.signum(g);
        final double q = Math.hypot(e, g);
        final double r = sign * Math.hypot(f, g);
        final double a1 = Math.atan2(sign * g, sign * f);
        final double a2 = Math.atan2(g, e);
        final double theta = (a2 - a1) * 0.5;
        final double phi = (a2 + a1) * 0.5;
        return new FallbackTransform(
                multiply(yawRotation(yaw), zRotation(phi)),
                new Vector3f((float) (q + r), (float) (q - r), scale.z),
                zRotation(theta));
    }

    private static Quaternion4f zRotation(final double angle) {
        return new Quaternion4f(0f, 0f, (float) Math.sin(angle * 0.5), (float) Math.cos(angle * 0.5));
    }

    private static Quaternion4f multiply(final Quaternion4f a, final Quaternion4f b) {
        return new Quaternion4f(
                a.getW() * b.getX() + a.getX() * b.getW() + a.getY() * b.getZ() - a.getZ() * b.getY(),
                a.getW() * b.getY() - a.getX() * b.getZ() + a.getY() * b.getW() + a.getZ() * b.getX(),
                a.getW() * b.getZ() + a.getX() * b.getY() - a.getY() * b.getX() + a.getZ() * b.getW(),
                a.getW() * b.getW() - a.getX() * b.getX() - a.getY() * b.getY() - a.getZ() * b.getZ());
    }

    /** The rotations and scale of a sheared, turned fallback strip, in the order the display applies them. */
    record FallbackTransform(Quaternion4f left, Vector3f scale, Quaternion4f right) {}

    private void spawnEntity(final UUID viewer, final int id, final double x, final double y, final double z) {
        send(
                viewer,
                new WrapperPlayServerSpawnEntity(
                        id,
                        Optional.of(UUID.randomUUID()),
                        EntityTypes.ITEM_DISPLAY,
                        new Vector3d(x, y, z),
                        0f,
                        0f,
                        0f,
                        0,
                        Optional.of(Vector3d.zero())));
    }

    private static Vector3f translation(final double y, final Band.Range range) {
        return new Vector3f(0, (float) ((range.bottom() + range.top()) / 2 - y), 0);
    }

    private static Vector3f fieldScale(final Band.Range range, final double columnWidth) {
        return new Vector3f((float) (STRIP_SCALE * columnWidth), (float) (range.top() - range.bottom()), 1f);
    }

    @Override
    public void move(final UUID viewer, final int id, final Panel panel, final double base) {
        send(viewer, new WrapperPlayServerEntityTeleport(id, new Vector3d(panel.x(), base, panel.z()), 0f, 0f, false));
    }

    @Override
    public void remodel(final UUID viewer, final int id, final Band.Seen seen) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, pixelItem(seen)))));
    }

    @Override
    public void bundle(final UUID viewer, final Runnable batch) {
        bundler.run(batch, () -> sendRaw(viewer, new WrapperPlayServerBundle()));
    }

    @Override
    public void hideStrips(final UUID viewer, final int... ids) {
        for (final int id : ids) {
            send(
                    viewer,
                    new WrapperPlayServerEntityMetadata(
                            id, List.of(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, ItemStack.EMPTY))));
        }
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

    private void send(final UUID viewer, final PacketWrapper<?> packet) {
        bundler.beforePacket(() -> sendRaw(viewer, new WrapperPlayServerBundle()));
        sendRaw(viewer, packet);
    }

    private static void sendRaw(final UUID viewer, final PacketWrapper<?> packet) {
        final ProtocolManager protocol = PacketEvents.getAPI().getProtocolManager();
        final Object channel = protocol.getChannel(viewer);
        if (channel != null) {
            protocol.sendPacket(channel, packet);
        }
    }

    /** Caps packets per bundle delimiter below the client limit; splits past the cap trade atomicity for stability. */
    static final class BundleLimiter {

        private final int maxPackets;
        private int count = -1;

        BundleLimiter(final int maxPackets) {
            this.maxPackets = maxPackets;
        }

        void run(final Runnable batch, final Runnable delimiter) {
            if (count >= 0) {
                batch.run();
                return;
            }
            delimiter.run();
            count = 0;
            try {
                batch.run();
            } finally {
                count = -1;
                delimiter.run();
            }
        }

        void beforePacket(final Runnable delimiter) {
            if (count >= maxPackets) {
                delimiter.run();
                delimiter.run();
                count = 0;
            }
            if (count >= 0) {
                count++;
            }
        }
    }
}
