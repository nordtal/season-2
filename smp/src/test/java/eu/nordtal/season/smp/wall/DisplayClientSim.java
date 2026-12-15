package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3f;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** Faithful Minecraft 26.3 client {@code Display.Transformation} interpolator and packet queue simulator for tests. */
final class DisplayClientSim implements WallSink {

    private static final double TILT_LIMIT = 0.005;

    private int nextId = 1;
    private int nextPing = 1;
    private long clientTick;
    private final Map<Integer, SimEntity> entities = new HashMap<>();
    private final Map<Integer, Long> pongTick = new HashMap<>();
    private final List<Runnable> inboundQueue = new ArrayList<>();
    private boolean queuePackets;

    /** Drains every queued packet in FIFO order (matching {@code PacketProcessor}), then runs {@code ticks} ticks. */
    void drainAndTick(final int ticks) {
        queuePackets = true;
        final List<Runnable> batch = new ArrayList<>(inboundQueue);
        inboundQueue.clear();
        for (final Runnable r : batch) {
            r.run();
        }
        for (int i = 0; i < ticks; i++) {
            clientTick();
        }
    }

    void clientTick() {
        clientTick++;
        for (final SimEntity e : entities.values()) {
            e.tick(clientTick);
        }
    }

    private void enqueueOrRun(final Runnable action) {
        if (queuePackets) {
            inboundQueue.add(action);
        } else {
            action.run();
        }
    }

    @Override
    public int newId() {
        return nextId++;
    }

    @Override
    public int ping(final UUID viewer) {
        final int token = nextPing++;
        // Matches Minecraft 26.3: handlePing runs in processQueuedPackets() FIFO before tick().
        enqueueOrRun(() -> pongTick.put(token, clientTick));
        return token;
    }

    @Override
    public int clientTicksAfterPing(final UUID viewer, final int token) {
        final Long ack = pongTick.get(token);
        return ack == null ? -1 : (int) Math.max(0L, clientTick - ack);
    }

    @Override
    public void spawnPixel(
            final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {}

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
        final boolean dynamic = width == 1;
        final float sx = dynamic ? 16f : (float) (16.0 * columnWidth);
        final Pose pose = new Pose(
                (float) (x - anchorX),
                (float) ((range.bottom() + range.top()) * 0.5 - anchorY),
                (float) (z - anchorZ),
                sx,
                (float) (range.top() - range.bottom()),
                1f,
                WallPackets.yawRotation(yaw),
                new Quaternion4f(0f, 0f, 0f, 1f));
        enqueueOrRun(() -> entities.put(
                id,
                new SimEntity(
                        true, "FIELD", anchorX, anchorY, anchorZ, yaw, width, pose, brightness, appearance != null)));
    }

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
        enqueueOrRun(() -> {
            final SimEntity e = entities.get(id);
            if (e == null) {
                return;
            }
            final boolean dynamic = width == 1;
            final float sx = dynamic ? 16f : (float) (16.0 * columnWidth);
            e.queueTransform(
                    new Pose(
                            (float) (x - anchorX),
                            (float) ((range.bottom() + range.top()) * 0.5 - anchorY),
                            (float) (z - anchorZ),
                            sx,
                            (float) (range.top() - range.bottom()),
                            1f,
                            WallPackets.yawRotation(e.yaw),
                            new Quaternion4f(0f, 0f, 0f, 1f)),
                    ticks);
            if (brightness != null) {
                e.pendingBrightness = brightness;
            }
            if (appearance != null) {
                e.pendingVisible = true;
            }
        });
    }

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
        final float sx = (float) (16.0 * columnWidth);
        final Vector3f rawScale =
                layer == Strips.Layer.SKY ? new Vector3f(sx * 2f, 64f, 1f) : new Vector3f(sx, 16f, 1f);
        final WallPackets.FallbackTransform tf = WallPackets.fallbackTransform(yaw, rawScale, slope);
        final Pose pose = new Pose(
                (float) (x - anchorX),
                (float) (stripAnchorY - anchorY),
                (float) (z - anchorZ),
                tf.scale().x,
                tf.scale().y,
                tf.scale().z,
                tf.left(),
                tf.right());
        final String band = fallbackBand(layer, model, stripAnchorY);
        final int colCount = modelWidth(model);
        enqueueOrRun(() -> entities.put(
                id,
                new SimEntity(false, band, anchorX, anchorY, anchorZ, yaw, colCount, pose, brightness, model != null)));
    }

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
        enqueueOrRun(() -> {
            final SimEntity e = entities.get(id);
            if (e == null) {
                return;
            }
            final float sx = (float) (16.0 * columnWidth);
            final Vector3f rawScale =
                    layer == Strips.Layer.SKY ? new Vector3f(sx * 2f, 64f, 1f) : new Vector3f(sx, 16f, 1f);
            final WallPackets.FallbackTransform tf = WallPackets.fallbackTransform(yaw, rawScale, slope);
            e.queueTransform(
                    new Pose(
                            (float) (x - anchorX),
                            (float) (stripAnchorY - anchorY),
                            (float) (z - anchorZ),
                            tf.scale().x,
                            tf.scale().y,
                            tf.scale().z,
                            tf.left(),
                            tf.right()),
                    ticks);
            if (brightness != null) {
                e.pendingBrightness = brightness;
            }
            if (model != null) {
                e.pendingVisible = true;
                e.width = modelWidth(model);
                e.band = fallbackBand(layer, model, stripAnchorY);
            }
        });
    }

    @Override
    public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {
        enqueueOrRun(() -> {
            final SimEntity e = entities.get(id);
            if (e != null) {
                e.pendingBrightness = brightness;
            }
        });
    }

    @Override
    public void move(final UUID viewer, final int id, final Panel panel, final double base) {}

    @Override
    public void remodel(final UUID viewer, final int id, final Band.Seen seen) {}

    @Override
    public void hideStrips(final UUID viewer, final int... ids) {
        final int[] copy = ids.clone();
        enqueueOrRun(() -> {
            for (final int id : copy) {
                final SimEntity e = entities.get(id);
                if (e != null) {
                    e.pendingVisible = false;
                }
            }
        });
    }

    @Override
    public void remove(final UUID viewer, final int... ids) {
        final int[] copy = ids.clone();
        enqueueOrRun(() -> {
            for (final int id : copy) {
                entities.remove(id);
            }
        });
    }

    int visibleFieldCount() {
        return (int) entities.values().stream()
                .filter(e -> e.field && e.initialized && e.visible)
                .count();
    }

    int visibleFallbackCount() {
        return (int) entities.values().stream()
                .filter(e -> !e.field && e.initialized && e.visible)
                .count();
    }

    List<Span> renderFieldSpans(final double pt) {
        final List<Span> spans = new ArrayList<>();
        for (final SimEntity e : entities.values()) {
            if (!e.field || !e.initialized || !e.visible) {
                continue;
            }
            final Pose p = e.sample(clientTick, pt);
            final int code = (((e.brightness >> 4) & 15) - 1) * 16 + ((e.brightness >> 20) & 15);
            final boolean dynamic = code >= 2;
            final double colWidth;
            if (dynamic) {
                final double lowerEnd = e.anchorY + p.ty - 0.5 * p.sy;
                colWidth = Math.clamp((-lowerEnd - 256.0) / 128.0, 0.0, 4.0);
            } else {
                colWidth = p.sx / 16.0;
            }
            final double worldX = e.anchorX + p.tx;
            final double worldZ = e.anchorZ + p.tz;
            spans.add(toSpan("FIELD", e.yaw, worldX, worldZ, e.width * colWidth));
        }
        return spans;
    }

    List<Span> renderFallbackSpans(final double pt, final String label) {
        final List<Span> spans = new ArrayList<>();
        for (final SimEntity e : entities.values()) {
            if (e.field || !e.initialized || !e.visible) {
                continue;
            }
            final Pose p = e.sample(clientTick, pt);
            final Matrix3f m =
                    new Matrix3f().rotate(joml(p.left)).scale(p.sx, p.sy, p.sz).rotate(joml(p.right));
            final org.joml.Vector3f up = m.transform(new org.joml.Vector3f(0f, 1f, 0f));
            final double horizTilt = Math.hypot(up.x, up.z) / Math.max(1e-6, Math.abs(up.y));
            assertTrue(
                    horizTilt <= TILT_LIMIT,
                    "fallback quad tilted by " + horizTilt + " at " + label + " band=" + e.band);
            final org.joml.Vector3f alongX = m.transform(new org.joml.Vector3f(1f, 0f, 0f));
            final double horizScale = Math.hypot(alongX.x, alongX.z);
            final double colWidth =
                    e.band.startsWith("SKY:") || e.band.startsWith("RISING:") ? horizScale / 32.0 : horizScale / 16.0;
            final double worldX = e.anchorX + p.tx;
            final double worldZ = e.anchorZ + p.tz;
            spans.add(toSpan(e.band, e.yaw, worldX, worldZ, e.width * colWidth));
        }
        return spans;
    }

    private static Span toSpan(
            final String band, final float yaw, final double x, final double z, final double totalWidth) {
        final double[] t = Grounds.tangent(yaw);
        final double s = x * t[0] + z * t[1];
        final double perp = -x * t[1] + z * t[0];
        return new Span(band, yaw, perp, s - totalWidth * 0.5, s + totalWidth * 0.5);
    }

    private static String fallbackBand(
            final Strips.Layer layer, final @Nullable String model, final double stripAnchorY) {
        if (layer == Strips.Layer.GROUND) {
            return "GROUND:main";
        }
        if (layer == Strips.Layer.SKY_SNOW) {
            final double snowMod = Math.abs(((stripAnchorY + 16.0) % 32.0 + 32.0) % 32.0);
            final boolean isRisingTop = model != null && model.contains("_top_") && stripAnchorY < 280.0;
            if (!isRisingTop && (snowMod < 0.01 || Math.abs(snowMod - 32.0) < 0.01)) {
                return "SKY_SNOW:" + Math.round(stripAnchorY);
            }
            return "SKY_SNOW:" + (model != null && model.contains("_top_") ? "rising_top" : "rising_lower");
        }
        final double mod = Math.abs(((stripAnchorY + 16.0) % 96.0 + 96.0) % 96.0);
        if (mod < 0.01 || Math.abs(mod - 96.0) < 0.01) {
            return "SKY:" + Math.round(stripAnchorY);
        }
        return "RISING:" + (model != null && model.contains("_sky_top_") ? "top" : "lower");
    }

    private static int modelWidth(final @Nullable String model) {
        if (model == null) {
            return 1;
        }
        final String[] parts = model.split("_", -1);
        for (int i = parts.length - 1; i >= 0; i--) {
            if (parts[i].matches("[1248]")) {
                return Integer.parseInt(parts[i]);
            }
        }
        return 1;
    }

    record Span(String band, float yaw, double perp, double sMin, double sMax) {
        double width() {
            return sMax - sMin;
        }
    }

    private static final class SimEntity {
        final boolean field;
        String band;
        final double anchorX;
        final double anchorY;
        final double anchorZ;
        final float yaw;
        int width;
        boolean initialized;
        boolean visible;
        boolean pendingVisible;
        int brightness;
        int pendingBrightness;
        Pose prevPose;
        Pose targetPose;
        Pose pendingPose;
        boolean hasPendingTransform;
        int pendingTicks;
        long interpStartTick;
        int interpDuration;
        double lastProgress = 1.0;

        SimEntity(
                final boolean field,
                final String band,
                final double anchorX,
                final double anchorY,
                final double anchorZ,
                final float yaw,
                final int width,
                final Pose initial,
                final int brightness,
                final boolean visible) {
            this.field = field;
            this.band = band;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
            this.yaw = yaw;
            this.width = width;
            this.prevPose = initial;
            this.targetPose = initial;
            this.pendingPose = initial;
            this.brightness = brightness;
            this.pendingBrightness = brightness;
            this.pendingVisible = visible;
        }

        void queueTransform(final Pose pose, final int ticks) {
            this.pendingPose = pose;
            this.pendingTicks = ticks;
            this.hasPendingTransform = true;
        }

        void tick(final long clientTick) {
            brightness = pendingBrightness;
            visible = pendingVisible;
            if (!initialized) {
                // Exact Minecraft Display.createFreshRenderState: snaps to latest pose without interpolation.
                prevPose = pendingPose;
                targetPose = pendingPose;
                interpStartTick = clientTick;
                interpDuration = 0;
                lastProgress = 1.0;
                hasPendingTransform = false;
                initialized = true;
                return;
            }
            if (hasPendingTransform) {
                prevPose = lerpPose(prevPose, targetPose, lastProgress);
                targetPose = pendingPose;
                interpStartTick = clientTick;
                interpDuration = pendingTicks;
                hasPendingTransform = false;
            }
        }

        Pose sample(final long clientTick, final double pt) {
            final double p = interpDuration <= 0
                    ? 1.0
                    : Math.clamp((clientTick - interpStartTick + pt) / (double) interpDuration, 0.0, 1.0);
            lastProgress = p;
            return lerpPose(prevPose, targetPose, p);
        }
    }

    private record Pose(
            float tx, float ty, float tz, float sx, float sy, float sz, Quaternion4f left, Quaternion4f right) {}

    private static Pose lerpPose(final Pose a, final Pose b, final double p) {
        final float t = (float) p;
        return new Pose(
                a.tx + (b.tx - a.tx) * t,
                a.ty + (b.ty - a.ty) * t,
                a.tz + (b.tz - a.tz) * t,
                a.sx + (b.sx - a.sx) * t,
                a.sy + (b.sy - a.sy) * t,
                a.sz + (b.sz - a.sz) * t,
                slerp(a.left, b.left, t),
                slerp(a.right, b.right, t));
    }

    private static Quaternion4f slerp(final Quaternion4f a, final Quaternion4f b, final float t) {
        final Quaternionf q = joml(a).slerp(joml(b), t);
        return new Quaternion4f(q.x, q.y, q.z, q.w);
    }

    private static Quaternionf joml(final Quaternion4f q) {
        return new Quaternionf(q.getX(), q.getY(), q.getZ(), q.getW());
    }
}
