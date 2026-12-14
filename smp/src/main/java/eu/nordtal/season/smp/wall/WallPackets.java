package eu.nordtal.season.smp.wall;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPong;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPing;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Material;
import org.jspecify.annotations.Nullable;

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

    /** Full sky and block light, used by pixel panels and Nether fallbacks. */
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

    /** Top headroom added to dynamic 1-column field stubs so {@code 1 - span.x} keeps sub-pixel width precision. */
    private static final double DYNAMIC_TOP_HEADROOM = 32.0;

    /** Base lower-end coordinate for encoding dynamic 1-column stub width in {@code wallSpan.z}. */
    private static final double DYNAMIC_WIDTH_BASE = -256.0;

    /** Scale in blocks per unit width encoded into {@code lowerEnd = -256 - 128 * columnWidth}. */
    private static final double DYNAMIC_WIDTH_SCALE = 128.0;

    /** Maximum dynamic 1-column stub width encoded into {@code lowerEnd}. */
    static final double MAX_DYNAMIC_WIDTH = 4.0;

    /** Lowest world height encoded into dynamic 1-column {@code UV2} real-bottom steps. */
    private static final double REAL_BOTTOM_ORIGIN = -96.0;

    /** Maximum 4-block step index for dynamic 1-column {@code UV2} real-bottom encoding. */
    private static final int MAX_REAL_BOTTOM_IDX = 118;

    /** Minimum cosine of quaternion dot product required to reuse a fallback entity without an atomic swap. */
    private static final double QUAT_REUSE_DOT = 0.9999;

    /** Maximum slope delta tolerated when reusing a fallback entity without an atomic swap. */
    private static final double MAX_REUSE_SLOPE_DELTA = 0.02;

    /** Maximum cached field strip item stacks before clearing stale ground-tint combinations. */
    private static final int FIELD_ITEM_CACHE_CAP = 2048;

    /** Upper packet limit per bundle, well below Minecraft's 4096-packet client disconnect threshold. */
    static final int MAX_BUNDLE_PACKETS = 2048;

    private static final int PING_MAGIC = 0x4E54_0000;
    private static final int PING_MASK = 0xFFFF_0000;
    private static final int PING_SEQ_MASK = 0x0000_FFFF;
    private static final int MAX_TRACKED_PONGS = 32;

    private final Map<Band.Seen, ItemStack> pixelItems = new HashMap<>();
    private final Map<Strips.FieldAppearance, ItemStack> fieldItems = new HashMap<>();
    private final Map<String, ItemStack> fallbackItems = new HashMap<>();
    private final BundleLimiter bundler = new BundleLimiter(MAX_BUNDLE_PACKETS);
    private final AtomicInteger pingSeq = new AtomicInteger();
    private final Map<UUID, PingState> pingStates = new ConcurrentHashMap<>();
    private final AtomicBoolean listenerRegistered = new AtomicBoolean();
    private final PacketListenerAbstract tickAckListener = new TickAckListener(pingStates);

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

    /** Returns a float-precision Y rotation matching {@code DisplayRenderer} without protocol yaw quantization. */
    static Quaternion4f yawRotation(final float yaw) {
        final double half = -Math.toRadians(yaw) * 0.5;
        return new Quaternion4f(0f, (float) Math.sin(half), 0f, (float) Math.cos(half));
    }

    /**
     * Packs underground mode, dynamic stub flag and 4-block real lower bound into {@code UV2}.
     * Static multi-column strips use code 0 or 1; dynamic 1-column stubs use codes 2..239 for {@code core/item.vsh}.
     */
    static int fieldBright(final boolean underground, final boolean dynamic, final double realBottom) {
        final int code;
        if (!dynamic) {
            code = underground ? 1 : 0;
        } else {
            final int idx =
                    (int) Math.clamp(Math.floor((realBottom - REAL_BOTTOM_ORIGIN) / 4.0), 0, MAX_REAL_BOTTOM_IDX);
            code = (underground ? 121 : 2) + idx;
        }
        final int blockLight = 1 + code / 16;
        final int skyLight = code % 16;
        return (blockLight << 4) | (skyLight << 20);
    }

    /**
     * Returns the vertical quad range sent to the client for a field strip at flight progress {@code stretched}.
     * Dynamic 1-column stubs encode {@code columnWidth} linearly in {@code bottom} and add top headroom for precision.
     */
    static Band.Range fieldVisualRange(
            final boolean dynamic,
            final Band.Range grounded,
            final Band.Range sky,
            final double stretched,
            final double columnWidth) {
        if (!dynamic) {
            return Band.range(grounded, sky, stretched);
        }
        final double bottom =
                DYNAMIC_WIDTH_BASE - DYNAMIC_WIDTH_SCALE * Math.clamp(columnWidth, 0.0, MAX_DYNAMIC_WIDTH);
        final double gTop = Math.min(grounded.top() + DYNAMIC_TOP_HEADROOM, Band.RISE_FROM - 1.0);
        final double top = gTop + (sky.top() - gTop) * stretched;
        return new Band.Range(bottom, top);
    }

    /**
     * Returns whether reusing an existing fallback entity from {@code (widthA, slopeA)} to {@code (widthB, slopeB)}
     * avoids any shear rotation SLERP that would tilt its vertical edges.
     */
    static boolean canGlideFallbackTransform(
            final float yaw,
            final Strips.Layer layer,
            final double widthA,
            final double slopeA,
            final double widthB,
            final double slopeB) {
        final boolean widthChanges = Math.abs(widthA - widthB) > 1e-4;
        if (widthChanges && (Math.abs(slopeA) > 1e-6 || Math.abs(slopeB) > 1e-6)) {
            return false;
        }
        if (Math.abs(slopeA - slopeB) > MAX_REUSE_SLOPE_DELTA) {
            return false;
        }
        final FallbackTransform a = fallbackTransform(yaw, fallbackScale(layer, widthA), slopeA);
        final FallbackTransform b = fallbackTransform(yaw, fallbackScale(layer, widthB), slopeB);
        return Math.abs(quatDot(a.left(), b.left())) >= QUAT_REUSE_DOT
                && Math.abs(quatDot(a.right(), b.right())) >= QUAT_REUSE_DOT;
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

    /** Spawns a field strip anchored at {@code (anchorX, anchorY, anchorZ)}, visible iff {@code appearance != null}. */
    @Override
    public void spawnFieldStrip(
            final UUID viewer,
            final int id,
            final double anchorX,
            final double anchorY,
            final double anchorZ,
            final double x,
            final double z,
            final float yaw,
            final int width,
            final double columnWidth,
            final float viewRange,
            final Band.Range range,
            final int brightness,
            final Strips.@Nullable FieldAppearance appearance) {
        spawnEntity(viewer, id, anchorX, anchorY, anchorZ);
        final boolean dynamic = width == 1;
        final ItemStack stack = appearance == null ? ItemStack.EMPTY : fieldItem(appearance);
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(
                                        TRANSLATION,
                                        EntityDataTypes.VECTOR3F,
                                        translation(
                                                anchorX, anchorY, anchorZ, x, (range.bottom() + range.top()) * 0.5, z)),
                                new EntityData<>(
                                        SCALE, EntityDataTypes.VECTOR3F, fieldScale(dynamic, range, columnWidth)),
                                new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, yawRotation(yaw)),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the shader decides what shows.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, stack))));
    }

    /** Updates a field strip's transform, and optionally its brightness and item, in one metadata packet. */
    @Override
    public void updateFieldStrip(
            final UUID viewer,
            final int id,
            final double anchorX,
            final double anchorY,
            final double anchorZ,
            final double x,
            final double z,
            final int width,
            final double columnWidth,
            final Band.Range range,
            final int ticks,
            final @Nullable Integer brightness,
            final Strips.@Nullable FieldAppearance appearance) {
        final boolean dynamic = width == 1;
        final List<EntityData<?>> data = new ArrayList<>(7);
        // The client starts a transformation interpolation only when the packet carries the delay.
        data.add(new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0));
        data.add(new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks));
        data.add(new EntityData<>(
                TRANSLATION,
                EntityDataTypes.VECTOR3F,
                translation(anchorX, anchorY, anchorZ, x, (range.bottom() + range.top()) * 0.5, z)));
        data.add(new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, fieldScale(dynamic, range, columnWidth)));
        if (brightness != null) {
            data.add(new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness));
        }
        if (appearance != null) {
            data.add(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fieldItem(appearance)));
        }
        send(viewer, new WrapperPlayServerEntityMetadata(id, data));
    }

    /** Spawns a shader-pack fallback strip anchored at {@code (anchorX, anchorY, anchorZ)}, hidden if model is null. */
    @Override
    public void spawnFallbackStrip(
            final UUID viewer,
            final int id,
            final double anchorX,
            final double anchorY,
            final double anchorZ,
            final double x,
            final double z,
            final Strips.Layer layer,
            final float yaw,
            final double stripAnchorY,
            final double slope,
            final double columnWidth,
            final float viewRange,
            final int brightness,
            final @Nullable String model) {
        spawnEntity(viewer, id, anchorX, anchorY, anchorZ);
        final FallbackTransform shape = fallbackTransform(yaw, fallbackScale(layer, columnWidth), slope);
        final ItemStack stack = model == null ? ItemStack.EMPTY : fallbackItem(model);
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id,
                        List.of(
                                new EntityData<>(
                                        TRANSLATION,
                                        EntityDataTypes.VECTOR3F,
                                        translation(anchorX, anchorY, anchorZ, x, stripAnchorY, z)),
                                new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, shape.scale()),
                                new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, shape.left()),
                                new EntityData<>(RIGHT_ROTATION, EntityDataTypes.QUATERNION, shape.right()),
                                new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness),
                                new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                                new EntityData<>(SHADOW_RADIUS, EntityDataTypes.FLOAT, 0f),
                                // A box of no height is never culled: the anchor stands above the build limit.
                                new EntityData<>(HEIGHT, EntityDataTypes.FLOAT, 0f),
                                new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, stack))));
    }

    /** Updates a fallback strip's transform, and optionally its brightness and model, in one metadata packet. */
    @Override
    public void updateFallbackStrip(
            final UUID viewer,
            final int id,
            final double anchorX,
            final double anchorY,
            final double anchorZ,
            final double x,
            final double z,
            final Strips.Layer layer,
            final float yaw,
            final double stripAnchorY,
            final double slope,
            final double columnWidth,
            final int ticks,
            final @Nullable Integer brightness,
            final @Nullable String model) {
        final FallbackTransform shape = fallbackTransform(yaw, fallbackScale(layer, columnWidth), slope);
        final List<EntityData<?>> data = new ArrayList<>(8);
        data.add(new EntityData<>(STRETCH_DELAY, EntityDataTypes.INT, 0));
        data.add(new EntityData<>(STRETCH_DURATION, EntityDataTypes.INT, ticks));
        data.add(new EntityData<>(
                TRANSLATION, EntityDataTypes.VECTOR3F, translation(anchorX, anchorY, anchorZ, x, stripAnchorY, z)));
        data.add(new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, shape.scale()));
        data.add(new EntityData<>(LEFT_ROTATION, EntityDataTypes.QUATERNION, shape.left()));
        data.add(new EntityData<>(RIGHT_ROTATION, EntityDataTypes.QUATERNION, shape.right()));
        if (brightness != null) {
            data.add(new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness));
        }
        if (model != null) {
            data.add(new EntityData<>(ITEM, EntityDataTypes.ITEMSTACK, fallbackItem(model)));
        }
        send(viewer, new WrapperPlayServerEntityMetadata(id, data));
    }

    /** Updates the packed lightmap brightness of an existing fallback strip. */
    @Override
    public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        id, List.of(new EntityData<>(BRIGHTNESS, EntityDataTypes.INT, brightness))));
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

    private static double quatDot(final Quaternion4f a, final Quaternion4f b) {
        return a.getX() * b.getX() + a.getY() * b.getY() + a.getZ() * b.getZ() + a.getW() * b.getW();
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

    private static Vector3f translation(
            final double anchorX,
            final double anchorY,
            final double anchorZ,
            final double x,
            final double centerY,
            final double z) {
        return new Vector3f((float) (x - anchorX), (float) (centerY - anchorY), (float) (z - anchorZ));
    }

    private static Vector3f fieldScale(final boolean dynamic, final Band.Range range, final double columnWidth) {
        final float sx = dynamic ? STRIP_SCALE : (float) (STRIP_SCALE * columnWidth);
        return new Vector3f(sx, (float) (range.top() - range.bottom()), 1f);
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

    @Override
    public int ping(final UUID viewer) {
        if (PacketEvents.getAPI() == null) {
            return 0;
        }
        if (listenerRegistered.compareAndSet(false, true)) {
            PacketEvents.getAPI().getEventManager().registerListener(tickAckListener);
        }
        int seq = pingSeq.incrementAndGet() & PING_SEQ_MASK;
        if (seq == 0) {
            seq = pingSeq.incrementAndGet() & PING_SEQ_MASK;
        }
        final int token = PING_MAGIC | seq;
        pingStates.computeIfAbsent(viewer, ignored -> new PingState()).pongTick.remove(token);
        sendRaw(viewer, new WrapperPlayServerPing(token));
        return token;
    }

    @Override
    public int clientTicksAfterPing(final UUID viewer, final int token) {
        final PingState state = pingStates.get(viewer);
        if (state == null) {
            return -1;
        }
        final Long ackTick = state.pongTick.get(token);
        if (ackTick == null) {
            return -1;
        }
        return (int) Math.max(0L, state.clientTick.get() - ackTick);
    }

    @Override
    public void close() {
        if (listenerRegistered.compareAndSet(true, false) && PacketEvents.getAPI() != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(tickAckListener);
        }
        pingStates.clear();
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

    private static final class PingState {
        final AtomicLong clientTick = new AtomicLong();
        final Map<Integer, Long> pongTick = new ConcurrentHashMap<>();
    }

    private static final class TickAckListener extends PacketListenerAbstract {

        private final Map<UUID, PingState> states;

        TickAckListener(final Map<UUID, PingState> states) {
            super(PacketListenerPriority.NORMAL);
            this.states = states;
        }

        @Override
        public void onPacketReceive(final PacketReceiveEvent event) {
            if (!(event.getPacketType() instanceof final PacketType.Play.Client type)) {
                return;
            }
            if (type == PacketType.Play.Client.PONG) {
                final int id = new WrapperPlayClientPong(event).getId();
                if ((id & PING_MASK) != PING_MAGIC) {
                    return;
                }
                final UUID uuid = event.getUser().getUUID();
                if (uuid == null) {
                    return;
                }
                final PingState state = states.computeIfAbsent(uuid, ignored -> new PingState());
                final long tick = state.clientTick.get();
                if (state.pongTick.size() >= MAX_TRACKED_PONGS) {
                    state.pongTick.clear();
                }
                state.pongTick.put(id, tick);
            } else if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                final UUID uuid = event.getUser().getUUID();
                if (uuid == null) {
                    return;
                }
                final PingState state = states.get(uuid);
                if (state != null) {
                    state.clientTick.incrementAndGet();
                }
            }
        }

        @Override
        public void onUserDisconnect(final UserDisconnectEvent event) {
            final UUID uuid = event.getUser().getUUID();
            if (uuid != null) {
                states.remove(uuid);
            }
        }
    }
}
