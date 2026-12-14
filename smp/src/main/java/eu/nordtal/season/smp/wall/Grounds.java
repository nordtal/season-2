package eu.nordtal.season.smp.wall;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntPredicate;
import org.bukkit.HeightMap;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

/**
 * The cached natural terrain contour under each panel.
 * Reads the uneditable outside column for the upper contour so player-built pillars inside the border leave the wall
 * unchanged, and uses the lowest nearby column for ground penetration so the wall reaches into terrain everywhere.
 */
final class Grounds {

    /**
     * How long a complete ground read is cached, in milliseconds.
     * shortcut: Terrain changes other than player placement and breaking can take 60 seconds to appear.
     */
    static final long FRESH = 60_000;

    /** How far from a placed or broken block the surfaces read for a panel may have changed, in blocks. */
    static final double INVALIDATE_RADIUS = 4.0;

    /** How far along the wall a panel's foot stays flat at a lower neighbour before ramping up. */
    static final double FOOT_FLAT = 3.0;

    /** Minimum cosine smoothing half-width along open-sky terrain slopes, in blocks. */
    static final double MIN_SMOOTH_WIDTH = 56.0;

    /** Maximum cosine smoothing half-width along open-sky terrain slopes, in blocks. */
    static final double SPREAD = 64.0;

    /** Maximum span between higher valley rims bridged by the upper chord, in blocks. */
    private static final double VALLEY_BRIDGE_SPAN = 80.0;

    /** Narrower half-width for End void panels so island rims stay local without lifting distant void strips. */
    private static final double END_VOID_SPREAD = 26.0;

    /** Exponent flattening the upper cosine envelope so valleys stay smooth without U-dips or narrow peaks. */
    private static final double SMOOTH_EXPONENT = 0.60;

    /** Fixed world height anchoring pure open-void End borders when no island stands within reach. */
    static final int END_VOID_GROUND = 62;

    /** Maximum upward blocks scanned from player eye height to find a ledge top in a ceiling world. */
    static final int CEILING_UP_SCAN = 20;

    /** Maximum downward blocks scanned through solid rock to find an overhang opening in a ceiling world. */
    static final int CEILING_DOWN_SCAN = 16;

    /** Maximum cached block-column surface reads per world before evicting stale entries. */
    private static final int MAX_CACHED_COLUMNS = 16_384;

    private final Map<String, Map<ColumnKey, ColumnRead>> columns = new HashMap<>();
    private final Map<String, Map<Panel, Shaped>> worlds = new HashMap<>();
    private final Set<String> ceilingWorlds = new HashSet<>();
    private final ColumnProbe columnProbe;

    Grounds() {
        this(Grounds::surface);
    }

    Grounds(final ColumnProbe columnProbe) {
        this.columnProbe = columnProbe;
    }

    @FunctionalInterface
    interface ColumnProbe {

        int surface(World world, int blockX, int blockZ, int fromY);
    }

    /** Whether {@code at} sits underground beneath a solid surface with low sky light in the Overworld. */
    static boolean isUnderground(final Look look, final World world, final org.bukkit.Location at) {
        if (look != Look.FIELD) {
            return false;
        }
        final int bx = at.getBlockX();
        final int bz = at.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        final int highest = world.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        return highest > at.getBlockY() + 4 && at.getBlock().getLightFromSky() <= 2;
    }

    /** Returns the ground for a panel of {@code wall}, or {@link Band.Ground#UNKNOWN} when unloaded or open void. */
    Band.Ground at(final World world, final Wall wall, final Panel panel, final int fromY, final long now) {
        final Map<Panel, Shaped> shapes = worlds.computeIfAbsent(world.getName(), ignored -> new HashMap<>());
        final boolean ceiling = world.hasCeiling();
        if (ceiling) {
            ceilingWorlds.add(world.getName());
        }
        final int height = ceiling ? fromY : 0;
        final Shaped before = shapes.get(panel);
        if (before != null && before.fromY() == height && now - before.at() < FRESH) {
            return before.ground();
        }
        final Map<ColumnKey, ColumnRead> cols = columns.computeIfAbsent(world.getName(), ignored -> new HashMap<>());
        final Map<Panel, @Nullable Surface> local = new HashMap<>();
        final boolean[] complete = {true};
        final @Nullable Integer voidGround =
                world.getEnvironment() == World.Environment.THE_END ? END_VOID_GROUND : null;
        final Function<Panel, @Nullable Surface> reader = near -> {
            if (local.containsKey(near)) {
                return local.get(near);
            }
            final Surface surface = surfaceAt(
                    near,
                    (x, z) -> readColumn(world, cols, x, z, height, now),
                    (x, z) -> BorderWall.outside(wall, (int) Math.floor(x), (int) Math.floor(z)));
            if (surface == null || !surface.complete()) {
                complete[0] = false;
            }
            final Surface result = surface == null ? null : (surface.empty() && voidGround == null ? null : surface);
            local.put(near, result);
            return result;
        };
        final Band.Ground ground =
                shapeWithSeams(panel, wall.near(panel.x(), panel.z(), SPREAD + 2), reader, voidGround);
        if (complete[0]) {
            shapes.put(panel, new Shaped(ground, height, now));
        }
        return ground;
    }

    /**
     * Fills unloaded {@link Band.Ground#UNKNOWN} panels from the nearest known panel along the same edge.
     * Falls back to {@code fallbackHeight} when no panel is known, keeping seams continuous.
     */
    static void fillUnknown(final Map<Panel, Band.Ground> panelGrounds, final @Nullable Integer fallbackHeight) {
        GroundSeams.fillUnknown(panelGrounds, fallbackHeight);
    }

    static void fillUnknown(final Map<Panel, Band.Ground> panelGrounds) {
        GroundSeams.fillUnknown(panelGrounds, null);
    }

    /**
     * Raises steep cliff steps along each physical edge so adjacent tops stay within {@link Band#MAX_SEAM_DELTA}.
     * Guarantees C0 continuity on vertical drops even taller than the smoothing spread.
     */
    static void enforceContinuousSeams(final Map<Panel, Band.Ground> panelGrounds) {
        GroundSeams.enforceContinuousSeams(panelGrounds);
    }

    private int readColumn(
            final World world,
            final Map<ColumnKey, ColumnRead> cols,
            final double x,
            final double z,
            final int fromY,
            final long now) {
        final int blockX = (int) Math.floor(x);
        final int blockZ = (int) Math.floor(z);
        return readCachedColumn(
                cols, blockX, blockZ, fromY, now, () -> columnProbe.surface(world, blockX, blockZ, fromY));
    }

    static int readCachedColumn(
            final Map<ColumnKey, ColumnRead> cols,
            final int blockX,
            final int blockZ,
            final int fromY,
            final long now,
            final java.util.function.IntSupplier probe) {
        final ColumnKey key = new ColumnKey(blockX, blockZ, fromY);
        final ColumnRead cached = cols.get(key);
        if (cached != null && now - cached.at() < FRESH) {
            return cached.surfaceY();
        }
        final int y = probe.getAsInt();
        if (y != UNLOADED) {
            if (cols.size() >= MAX_CACHED_COLUMNS) {
                cols.values().removeIf(read -> now - read.at() >= FRESH);
                if (cols.size() >= MAX_CACHED_COLUMNS) {
                    cols.clear();
                }
            }
            cols.put(key, new ColumnRead(y, now));
        }
        return y;
    }

    /** Forgets what a block change at {@code blockX}, {@code blockZ} may have changed. */
    void invalidate(final String world, final int blockX, final int blockZ) {
        final double cx = blockX + 0.5;
        final double cz = blockZ + 0.5;
        final Map<ColumnKey, ColumnRead> cols = columns.get(world);
        if (cols != null) {
            final double r2 = INVALIDATE_RADIUS * INVALIDATE_RADIUS;
            if (ceilingWorlds.contains(world)) {
                cols.keySet().removeIf(col -> {
                    final double dx = col.blockX() + 0.5 - cx;
                    final double dz = col.blockZ() + 0.5 - cz;
                    return dx * dx + dz * dz <= r2;
                });
            } else {
                final int r = (int) Math.ceil(INVALIDATE_RADIUS);
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (dx * dx + dz * dz <= r2) {
                            cols.remove(new ColumnKey(blockX + dx, blockZ + dz, 0));
                        }
                    }
                }
            }
        }
        final Map<Panel, Shaped> shapes = worlds.get(world);
        if (shapes != null) {
            shapes.keySet().removeIf(panel -> panel.distance(cx, cz) <= INVALIDATE_RADIUS + SPREAD + 2);
        }
    }

    void clear() {
        columns.clear();
        worlds.clear();
        ceilingWorlds.clear();
    }

    void clear(final String world) {
        columns.remove(world);
        worlds.remove(world);
        ceilingWorlds.remove(world);
    }

    /** Drops cached panel shapes for {@code world} while keeping raw block-column reads warm across front steps. */
    void clearShapes(final String world) {
        worlds.remove(world);
    }

    /**
     * Shapes {@code panel}'s ground band with quarter-block precision and matching seam deltas to adjacent panels.
     * Follows natural terrain smoothly across hills, valleys, ledges and cliffs without plateaus or caps.
     */
    static Band.Ground shapeWithSeams(
            final Panel panel, final Collection<Panel> allNear, final Function<Panel, @Nullable Surface> surfaces) {
        return shapeWithSeams(panel, allNear, surfaces, null);
    }

    static Band.Ground shapeWithSeams(
            final Panel panel,
            final Collection<Panel> allNear,
            final Function<Panel, @Nullable Surface> surfaces,
            final @Nullable Integer voidGround) {
        final Band.Ground own = shape(panel, within(panel, allNear, SPREAD), surfaces, voidGround);
        if (own.equals(Band.Ground.UNKNOWN)) {
            return Band.Ground.UNKNOWN;
        }
        final Neighbors neighbors = neighbors(panel, allNear);
        final int leftQ = seamDelta(neighbors.left(), own.topQ(), allNear, surfaces, voidGround);
        final int rightQ = seamDelta(neighbors.right(), own.topQ(), allNear, surfaces, voidGround);
        return new Band.Ground(own.foot(), own.topQ(), leftQ, rightQ);
    }

    private static Neighbors neighbors(final Panel panel, final Collection<Panel> allNear) {
        final double[] tangent = tangent(panel.yaw());
        Panel leftNeighbor = null;
        double leftBest = Double.MAX_VALUE;
        Panel rightNeighbor = null;
        double rightBest = Double.MAX_VALUE;
        for (final Panel other : allNear) {
            if (other.equals(panel) || Math.abs(other.yaw() - panel.yaw()) > 0.5f) {
                continue;
            }
            final double dx = other.x() - panel.x();
            final double dz = other.z() - panel.z();
            final double perp = Math.abs(-dx * tangent[1] + dz * tangent[0]);
            if (perp > 0.25) {
                continue;
            }
            final double expected = (panel.width() + other.width()) * 0.5;
            final double along = dx * tangent[0] + dz * tangent[1];
            if (along < -0.15 && along > -(expected + 0.5)) {
                final double err = Math.abs(along + expected);
                if (err < leftBest) {
                    leftBest = err;
                    leftNeighbor = other;
                }
            } else if (along > 0.15 && along < (expected + 0.5)) {
                final double err = Math.abs(along - expected);
                if (err < rightBest) {
                    rightBest = err;
                    rightNeighbor = other;
                }
            }
        }
        if (leftNeighbor == null || rightNeighbor == null) {
            final double halfW = panel.width() * 0.5;
            if (leftNeighbor == null) {
                leftNeighbor =
                        cornerNeighbor(panel, allNear, panel.x() - tangent[0] * halfW, panel.z() - tangent[1] * halfW);
            }
            if (rightNeighbor == null) {
                rightNeighbor =
                        cornerNeighbor(panel, allNear, panel.x() + tangent[0] * halfW, panel.z() + tangent[1] * halfW);
            }
        }
        return new Neighbors(leftNeighbor, rightNeighbor);
    }

    private static @Nullable Panel cornerNeighbor(
            final Panel panel, final Collection<Panel> allNear, final double endX, final double endZ) {
        Panel best = null;
        double bestDist = 0.25;
        for (final Panel other : allNear) {
            if (other.equals(panel) || Math.abs(other.yaw() - panel.yaw()) <= 0.5f) {
                continue;
            }
            final double[] ot = tangent(other.yaw());
            final double ohw = other.width() * 0.5;
            final double d1 = Math.hypot(endX - (other.x() - ot[0] * ohw), endZ - (other.z() - ot[1] * ohw));
            final double d2 = Math.hypot(endX - (other.x() + ot[0] * ohw), endZ - (other.z() + ot[1] * ohw));
            final double d = Math.min(d1, d2);
            if (d < bestDist) {
                bestDist = d;
                best = other;
            }
        }
        return best;
    }

    private record Neighbors(@Nullable Panel left, @Nullable Panel right) {}

    private static int seamDelta(
            final @Nullable Panel neighbor,
            final int ownTopQ,
            final Collection<Panel> allNear,
            final Function<Panel, @Nullable Surface> surfaces,
            final @Nullable Integer voidGround) {
        if (neighbor == null) {
            return 0;
        }
        final Band.Ground other = shape(neighbor, within(neighbor, allNear, SPREAD), surfaces, voidGround);
        if (other.equals(Band.Ground.UNKNOWN)) {
            return 0;
        }
        return Math.clamp(other.topQ() - ownTopQ, -Band.MAX_SEAM_DELTA, Band.MAX_SEAM_DELTA);
    }

    private static Collection<Panel> within(final Panel center, final Collection<Panel> panels, final double radius) {
        return panels.stream()
                .filter(p -> p.distance(center.x(), center.z()) <= radius)
                .toList();
    }

    /** Canonical unit tangent matching {@code item.vsh} for a panel with {@code yaw}. */
    static double[] tangent(final float yaw) {
        final double rad = Math.toRadians(yaw);
        double tx = Math.cos(rad);
        double tz = Math.sin(rad);
        if (tx < -1e-4 || (Math.abs(tx) <= 1e-4 && tz < 0)) {
            tx = -tx;
            tz = -tz;
        }
        return new double[] {tx, tz};
    }

    /**
     * Shapes {@code panel}'s ground band over {@code near}, or {@link Band.Ground#UNKNOWN} without its surface.
     * The top follows a smooth cosine envelope over natural terrain in quarter-blocks with no height cap, while
     * {@code foot} drops to the lowest nearby surface so every column reaches into the ground on slopes and cliffs.
     */
    static Band.Ground shape(
            final Panel panel, final Collection<Panel> near, final Function<Panel, @Nullable Surface> surfaces) {
        return shape(panel, near, surfaces, null);
    }

    static Band.Ground shape(
            final Panel panel,
            final Collection<Panel> near,
            final Function<Panel, @Nullable Surface> surfaces,
            final @Nullable Integer voidGround) {
        final Surface own = surfaces.apply(panel);
        if (own == null) {
            return Band.Ground.UNKNOWN;
        }
        if (own.empty()) {
            return voidGround == null ? Band.Ground.UNKNOWN : shapeVoid(panel, near, surfaces, voidGround);
        }
        final int maxBucket = (int) SPREAD;
        final int[] leftMax = new int[maxBucket + 1];
        final int[] rightMax = new int[maxBucket + 1];
        Arrays.fill(leftMax, Integer.MIN_VALUE);
        Arrays.fill(rightMax, Integer.MIN_VALUE);
        final double[] tang = tangent(panel.yaw());
        int foot = own.low();
        double top = own.high();
        for (final Panel other : near) {
            final Surface surface = other.equals(panel) ? own : surfaces.apply(other);
            if (surface == null || surface.empty()) {
                continue;
            }
            final double distance = panel.distance(other.x(), other.z());
            if (distance > SPREAD) {
                continue;
            }
            final int lowered = surface.low() + (int) Math.floor(Math.max(0.0, distance - FOOT_FLAT) * 1.5);
            foot = Math.min(foot, lowered);
            final double over = surface.high() - own.high();
            if (over > 0) {
                final double width = Math.clamp(over * 4.0, MIN_SMOOTH_WIDTH, SPREAD);
                if (distance < width) {
                    final double envelope =
                            Math.pow(0.5 * (1.0 + Math.cos(Math.PI * distance / width)), SMOOTH_EXPONENT);
                    top = Math.max(top, own.high() + over * envelope);
                }
                final int bucket = Math.clamp(Math.round(distance), 1, maxBucket);
                final double proj = (other.x() - panel.x()) * tang[0] + (other.z() - panel.z()) * tang[1];
                if (proj < -0.5) {
                    leftMax[bucket] = Math.max(leftMax[bucket], surface.high());
                } else if (proj > 0.5) {
                    rightMax[bucket] = Math.max(rightMax[bucket], surface.high());
                }
            }
        }
        top = bridgeValley(own.high(), top, leftMax, rightMax);
        final int topQ = (int) Math.round(top * 4.0);
        return new Band.Ground(Math.min(foot, (int) Math.floor(top)), topQ, 0, 0);
    }

    private static double bridgeValley(
            final int ownHigh, final double baseTop, final int[] leftMax, final int[] rightMax) {
        double top = baseTop;
        final int limit = Math.min(leftMax.length - 1, (int) SPREAD);
        for (int dl = 1; dl < limit; dl++) {
            final int hl = leftMax[dl];
            if (hl == Integer.MIN_VALUE) {
                continue;
            }
            final double wl = bridgeFade(dl, SPREAD);
            for (int dr = 1; dr < limit && dl + dr < VALLEY_BRIDGE_SPAN; dr++) {
                final int hr = rightMax[dr];
                if (hr == Integer.MIN_VALUE) {
                    continue;
                }
                final double chord = hl + (hr - hl) * (double) dl / (dl + dr);
                final double w = bridgeFade(dl + dr, VALLEY_BRIDGE_SPAN) * wl * bridgeFade(dr, SPREAD);
                top = Math.max(top, ownHigh + (chord - ownHigh) * w);
            }
        }
        return top;
    }

    private static double bridgeFade(final double value, final double cap) {
        final double start = cap * 0.75;
        if (value <= start) {
            return 1.0;
        }
        return 0.5 * (1.0 + Math.cos(Math.PI * (value - start) / (cap - start)));
    }

    private static Band.Ground shapeVoid(
            final Panel panel,
            final Collection<Panel> near,
            final Function<Panel, @Nullable Surface> surfaces,
            final int voidGround) {
        Surface nearest = null;
        double nearestDist = END_VOID_SPREAD;
        for (final Panel other : near) {
            final Surface surface = surfaces.apply(other);
            if (surface == null || surface.empty()) {
                continue;
            }
            final double distance = panel.distance(other.x(), other.z());
            if (distance < nearestDist) {
                nearestDist = distance;
                nearest = surface;
            }
        }
        if (nearest == null) {
            return Band.Ground.flat(voidGround);
        }
        final double blend = 0.5 * (1.0 + Math.cos(Math.PI * nearestDist / END_VOID_SPREAD));
        final double top = voidGround + (nearest.high() - voidGround) * blend;
        final int topQ = (int) Math.round(top * 4.0);
        final double footBlend = voidGround + (nearest.low() - voidGround) * blend;
        final int foot = Math.min(voidGround, (int) Math.floor(footBlend));
        return new Band.Ground(Math.min(foot, (int) Math.floor(top)), topQ, 0, 0);
    }

    /**
     * Reads natural ground surfaces around {@code panel} for contour height and terrain penetration.
     * Samples 1.25 blocks outside (strictly beyond any editable block center even on diagonals) and 0.5/1.5 inside.
     */
    static @Nullable Surface surfaceAt(final Panel panel, final SurfaceReader reader) {
        return surfaceAt(panel, reader, (ignoredX, ignoredZ) -> true);
    }

    /**
     * Reads natural ground surfaces around {@code panel}, verifying outside samples actually lie outside {@code wall}.
     * Falls back to 0.5 blocks outside when 1.25 blocks crosses a narrow concave notch into editable interior blocks.
     */
    static @Nullable Surface surfaceAt(
            final Panel panel, final SurfaceReader reader, final BiPredicate<Double, Double> outside) {
        final double yaw = Math.toRadians(panel.yaw());
        // Panel yaw is oriented so (-sin(yaw), cos(yaw)) points inward from the edge.
        final double inwardX = -Math.sin(yaw);
        final double inwardZ = Math.cos(yaw);
        final double outX = panel.x() - inwardX * 1.25;
        final double outZ = panel.z() - inwardZ * 1.25;
        final int out;
        if (outside.test(outX, outZ)) {
            out = reader.surface(outX, outZ);
        } else {
            final double nearOutX = panel.x() - inwardX * 0.5;
            final double nearOutZ = panel.z() - inwardZ * 0.5;
            out = outside.test(nearOutX, nearOutZ) ? reader.surface(nearOutX, nearOutZ) : EMPTY;
        }
        final int in0 = reader.surface(panel.x() + inwardX * 0.5, panel.z() + inwardZ * 0.5);
        final int in1 = reader.surface(panel.x() + inwardX * 1.5, panel.z() + inwardZ * 1.5);
        final boolean hasOut = out != UNLOADED && out != EMPTY;
        final boolean hasIn0 = in0 != UNLOADED && in0 != EMPTY;
        final boolean hasIn1 = in1 != UNLOADED && in1 != EMPTY;
        if (!hasOut && !hasIn0 && !hasIn1) {
            return out == EMPTY && in0 == EMPTY && in1 == EMPTY ? Surface.VOID : null;
        }
        final int high = hasOut ? out : (hasIn0 ? in0 : in1);
        int low = high;
        if (hasIn0) {
            low = Math.min(low, in0);
        }
        if (hasIn1) {
            low = Math.min(low, in1);
        }
        return new Surface(high, low, out != UNLOADED && in0 != UNLOADED && in1 != UNLOADED, false);
    }

    /** What a {@link SurfaceReader} returns where the chunk is not loaded. */
    static final int UNLOADED = Integer.MIN_VALUE;

    /** What a {@link SurfaceReader} returns where a loaded chunk has no solid or liquid blocks. */
    static final int EMPTY = Integer.MIN_VALUE + 1;

    @FunctionalInterface
    interface SurfaceReader {

        int surface(double x, double z);
    }

    private static int surface(final World world, final int blockX, final int blockZ, final int fromY) {
        if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) {
            return UNLOADED;
        }
        if (world.hasCeiling()) {
            return ceilingFloor(
                    fromY,
                    world.getMinHeight(),
                    world.getMaxHeight(),
                    y -> blocksSurface(world.getBlockAt(blockX, y, blockZ)));
        }
        final int highest = world.getHighestBlockYAt(blockX, blockZ, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (highest < world.getMinHeight()) {
            return EMPTY;
        }
        return surfaceBelowLogs(world, blockX, blockZ, highest);
    }

    private static int surfaceBelowLogs(final World world, final int blockX, final int blockZ, final int startY) {
        final int minY = world.getMinHeight();
        for (int y = startY; y >= minY; y--) {
            final Block block = world.getBlockAt(blockX, y, blockZ);
            if (blocksSurface(block) && !Tag.LOGS.isTagged(block.getType())) {
                return y + 1;
            }
        }
        return EMPTY;
    }

    /**
     * Visible floor surface near {@code fromY} in a ceiling world, or {@link #EMPTY} inside solid rock or open void.
     * Checks beneath overhangs before scanning up through rising ledges so cave overhangs anchor to the floor below.
     */
    static int ceilingFloor(final int fromY, final int minY, final int maxY, final IntPredicate solid) {
        final int start = Math.clamp(fromY, minY, maxY - 1);
        if (!solid.test(start)) {
            return scanDownForFloor(start - 1, minY, solid);
        }
        final int downLimit = Math.max(minY, start - CEILING_DOWN_SCAN);
        for (int y = start - 1; y >= downLimit; y--) {
            if (!solid.test(y)) {
                return scanDownForFloor(y - 1, minY, solid);
            }
        }
        final int upLimit = Math.min(maxY - 1, start + CEILING_UP_SCAN);
        for (int y = start + 1; y <= upLimit; y++) {
            if (!solid.test(y)) {
                return y;
            }
        }
        return EMPTY;
    }

    private static int scanDownForFloor(final int startY, final int minY, final IntPredicate solid) {
        for (int y = startY; y >= minY; y--) {
            if (solid.test(y)) {
                return y + 1;
            }
        }
        return EMPTY;
    }

    /** First surface y at or below {@code fromY}, or {@code minY} when nothing holds below. */
    static int floorFrom(final int fromY, final int minY, final int maxY, final IntPredicate solid) {
        final int start = Math.clamp(fromY, minY, maxY - 1);
        for (int y = start; y >= minY; y--) {
            if (solid.test(y)) {
                return y + 1;
            }
        }
        return minY;
    }

    private static boolean blocksSurface(final Block block) {
        return block.isLiquid() || (!block.isPassable() && !Tag.LEAVES.isTagged(block.getType()));
    }

    /** The surfaces at one panel: natural outside top, lowest overall, whether all columns loaded, and open void. */
    record Surface(int high, int low, boolean complete, boolean empty) {

        static final Surface VOID = new Surface(EMPTY, EMPTY, true, true);

        Surface(final int high, final int low) {
            this(high, low, true, false);
        }

        Surface(final int high, final int low, final boolean complete) {
            this(high, low, complete, false);
        }
    }

    record ColumnKey(int blockX, int blockZ, int fromY) {}

    record ColumnRead(int surfaceY, long at) {}

    private record Shaped(Band.Ground ground, int fromY, long at) {}
}
