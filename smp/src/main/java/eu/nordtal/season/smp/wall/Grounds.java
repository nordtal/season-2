package eu.nordtal.season.smp.wall;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.ToIntBiFunction;
import org.bukkit.HeightMap;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

/**
 * The cached ground under each panel and how far the wall rises over what stands on it.
 * The ground is the lowest surface around the panel, so a pillar, a wall or a line of blocks overhead leaves it
 * where it is. Each of those raises the wall's upper end in a bell around it.
 */
final class Grounds {

    /**
     * How long a complete ground read is cached, in milliseconds.
     * shortcut: Terrain changes other than player placement and breaking can take 60 seconds to appear.
     */
    static final long FRESH = 60_000;

    /** How far from a placed or broken block the surfaces read for a panel may have changed, in blocks. */
    static final double INVALIDATE_RADIUS = 4.0;

    /** How far along the wall a panel's ground stays flat at the lowest surface before ramping up 1:1. */
    static final double FOOT_FLAT = 4;

    /** The narrowest and the widest bell, in blocks to each side: a bell is twice as wide as its obstacle is high. */
    static final double NARROW = 6;

    static final double SPREAD = 16;

    /** Maximum upward rise of the ground band above its foot, in blocks, before the floating band takes over. */
    static final int MAX_RISE = 20;

    /** Maximum upward blocks scanned from player eye height to find a ledge or hill top in a ceiling world. */
    static final int CEILING_UP_SCAN = 12;

    /** Maximum downward blocks scanned through solid rock to find an overhang opening in a ceiling world. */
    static final int CEILING_DOWN_SCAN = 16;

    /** Maximum height difference between adjacent Nether panels that tilts smoothly across their seam. */
    static final int NETHER_SEAM_STEP = 6;

    /** Maximum cached block-column surface reads per world before evicting stale entries. */
    private static final int MAX_CACHED_COLUMNS = 16_384;

    private final Map<String, Map<ColumnKey, ColumnRead>> columns = new HashMap<>();
    private final Map<String, Map<Panel, Shaped>> worlds = new HashMap<>();
    private final Set<String> ceilingWorlds = new HashSet<>();

    /**
     * The ground for a panel of {@code wall}, or {@link Band.Ground#UNKNOWN} while both inside chunks are unloaded.
     * In a world with a ceiling, anchors each column to its visible terrain surface from {@code fromY}.
     */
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
        final Function<Panel, @Nullable Surface> reader = near -> {
            if (local.containsKey(near)) {
                return local.get(near);
            }
            final Surface surface = surfaceAt(near, (x, z) -> readColumn(world, cols, x, z, height, now));
            if (surface == null || !surface.complete()) {
                complete[0] = false;
            }
            final Surface result = surface == null || surface.empty() ? null : surface;
            local.put(near, result);
            return result;
        };
        final Band.Ground ground = ceiling
                ? shapeCeilingWithSeams(panel, wall.near(panel.x(), panel.z(), 2), reader)
                : shapeWithSeams(
                        panel,
                        wall.near(panel.x(), panel.z(), SPREAD + 2),
                        reader,
                        (near, cap) -> cappedHighAt(near, cap, world));
        if (complete[0]) {
            shapes.put(panel, new Shaped(ground, height, now));
        }
        return ground;
    }

    private static int readColumn(
            final World world,
            final Map<ColumnKey, ColumnRead> cols,
            final double x,
            final double z,
            final int fromY,
            final long now) {
        final int blockX = (int) Math.floor(x);
        final int blockZ = (int) Math.floor(z);
        return readCachedColumn(cols, blockX, blockZ, fromY, now, () -> surface(world, blockX, blockZ, fromY));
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
     * The ground of {@code panel} among the panels {@code near} it, or {@link Band.Ground#UNKNOWN} without its surface.
     * The foot stays at the lowest surface within {@link #FOOT_FLAT} blocks and ramps upward beyond it, and every
     * higher surface nearby raises the wall by a bell capped at {@link #MAX_RISE} blocks above the foot.
     */
    static Band.Ground shape(
            final Panel panel, final Collection<Panel> near, final Function<Panel, @Nullable Surface> surfaces) {
        return shape(panel, near, surfaces, (ignored, ceiling) -> ceiling);
    }

    /** Shapes {@code panel}'s ground band with left and right seam deltas from its immediate same-edge neighbours. */
    static Band.Ground shapeWithSeams(
            final Panel panel,
            final Collection<Panel> allNear,
            final Function<Panel, @Nullable Surface> surfaces,
            final ToIntBiFunction<Panel, Integer> cappedHigh) {
        final Band.Ground own = shape(panel, within(panel, allNear, SPREAD), surfaces, cappedHigh);
        if (own.equals(Band.Ground.UNKNOWN)) {
            return Band.Ground.UNKNOWN;
        }
        final Neighbors neighbors = neighbors(panel, allNear);
        final int ownTop = own.foot() + own.rise();
        final int left = seamDelta(neighbors.left(), ownTop, allNear, surfaces, cappedHigh);
        final int right = seamDelta(neighbors.right(), ownTop, allNear, surfaces, cappedHigh);
        return new Band.Ground(own.foot(), own.rise(), left, right);
    }

    /**
     * Anchors a ceiling-world panel directly to its own column surface so ledges and chasms follow local terrain.
     * Smooths seams across steps up to {@link #NETHER_SEAM_STEP} blocks and leaves sheer drops unsloped.
     */
    static Band.Ground shapeCeilingWithSeams(
            final Panel panel, final Collection<Panel> allNear, final Function<Panel, @Nullable Surface> surfaces) {
        final Band.Ground own = shapeCeiling(surfaces.apply(panel));
        if (own.equals(Band.Ground.UNKNOWN)) {
            return Band.Ground.UNKNOWN;
        }
        final Neighbors neighbors = neighbors(panel, allNear);
        final int ownTop = own.foot() + own.rise();
        final int left = ceilingSeamDelta(neighbors.left(), ownTop, surfaces);
        final int right = ceilingSeamDelta(neighbors.right(), ownTop, surfaces);
        return new Band.Ground(own.foot(), own.rise(), left, right);
    }

    private static Band.Ground shapeCeiling(final @Nullable Surface own) {
        if (own == null) {
            return Band.Ground.UNKNOWN;
        }
        return new Band.Ground(own.low(), Math.clamp(own.high() - own.low(), 0, MAX_RISE));
    }

    private static int ceilingSeamDelta(
            final @Nullable Panel neighbor, final int ownTop, final Function<Panel, @Nullable Surface> surfaces) {
        if (neighbor == null) {
            return 0;
        }
        final Band.Ground other = shapeCeiling(surfaces.apply(neighbor));
        if (other.equals(Band.Ground.UNKNOWN)) {
            return 0;
        }
        final int delta = (other.foot() + other.rise()) - ownTop;
        return Math.abs(delta) <= NETHER_SEAM_STEP ? delta : 0;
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
            final int ownTop,
            final Collection<Panel> allNear,
            final Function<Panel, @Nullable Surface> surfaces,
            final ToIntBiFunction<Panel, Integer> cappedHigh) {
        if (neighbor == null) {
            return 0;
        }
        final Band.Ground other = shape(neighbor, within(neighbor, allNear, SPREAD), surfaces, cappedHigh);
        if (other.equals(Band.Ground.UNKNOWN)) {
            return 0;
        }
        return Math.clamp((other.foot() + other.rise()) - ownTop, -Band.MAX_SEAM_DELTA, Band.MAX_SEAM_DELTA);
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
     * Shapes {@code panel}'s ground band with a callback for surfaces above {@code foot + MAX_RISE}.
     * Calls {@code cappedHigh} whenever a column's highest block stands above that threshold.
     */
    static Band.Ground shape(
            final Panel panel,
            final Collection<Panel> near,
            final Function<Panel, @Nullable Surface> surfaces,
            final ToIntBiFunction<Panel, Integer> cappedHigh) {
        final Surface own = surfaces.apply(panel);
        if (own == null) {
            return Band.Ground.UNKNOWN;
        }
        final Map<Panel, Surface> known = new HashMap<>();
        int foot = own.low();
        for (final Panel other : near) {
            final Surface surface = other.equals(panel) ? own : surfaces.apply(other);
            if (surface != null) {
                known.put(other, surface);
                final double distance = panel.distance(other.x(), other.z());
                if (distance <= SPREAD) {
                    final int excess = Math.max(0, own.low() - surface.low() - MAX_RISE);
                    final double slope = Math.max(1.0, excess / (SPREAD - FOOT_FLAT));
                    final int lowered = surface.low() + (int) Math.round(Math.max(0, distance - FOOT_FLAT) * slope);
                    foot = Math.min(foot, lowered);
                }
            }
        }
        final int ceiling = foot + MAX_RISE;
        double top = effectiveHigh(panel, own.high(), foot, ceiling, cappedHigh);
        for (final Map.Entry<Panel, Surface> other : known.entrySet()) {
            final int high = effectiveHigh(other.getKey(), other.getValue().high(), foot, ceiling, cappedHigh);
            final double over = high - foot;
            final double width = Math.clamp(2 * over, NARROW, SPREAD);
            final double away =
                    panel.distance(other.getKey().x(), other.getKey().z()) / width;
            if (over > 0 && away < 1) {
                top = Math.max(top, foot + over * (1 + Math.cos(Math.PI * away)) / 2);
            }
        }
        final int upper = (int) Math.round(top);
        return new Band.Ground(foot, Math.clamp(upper - foot, 0, MAX_RISE));
    }

    private static int effectiveHigh(
            final Panel panel,
            final int rawHigh,
            final int foot,
            final int ceiling,
            final ToIntBiFunction<Panel, Integer> cappedHigh) {
        if (rawHigh <= ceiling) {
            return rawHigh;
        }
        return Math.clamp(cappedHigh.applyAsInt(panel, ceiling), foot, ceiling);
    }

    /** Highest solid surface at or below {@code ceiling} on the two inside columns of {@code panel}. */
    private static int cappedHighAt(final Panel panel, final int ceiling, final World world) {
        final double yaw = Math.toRadians(panel.yaw());
        final double inwardX = -Math.sin(yaw);
        final double inwardZ = Math.cos(yaw);
        int best = world.getMinHeight();
        for (final double offset : new double[] {0.5, 1.5}) {
            final int blockX = (int) Math.floor(panel.x() + inwardX * offset);
            final int blockZ = (int) Math.floor(panel.z() + inwardZ * offset);
            if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) {
                continue;
            }
            best = Math.max(
                    best,
                    floorFrom(
                            ceiling - 1,
                            world.getMinHeight(),
                            world.getMaxHeight(),
                            y -> blocksSurface(world.getBlockAt(blockX, y, blockZ))));
        }
        return best;
    }

    /**
     * The surfaces at a panel: 0.5 and 1.5 blocks inside the edge and 0.5 outside, where no player builds.
     * Returns {@link Surface#VOID} for loaded open void, or null when no loaded inside column has ground.
     */
    static @Nullable Surface surfaceAt(final Panel panel, final SurfaceReader reader) {
        final double yaw = Math.toRadians(panel.yaw());
        // Panel yaw is oriented so (-sin(yaw), cos(yaw)) points inward from the edge.
        final double inwardX = -Math.sin(yaw);
        final double inwardZ = Math.cos(yaw);
        final int in0 = reader.surface(panel.x() + inwardX * 0.5, panel.z() + inwardZ * 0.5);
        final int in1 = reader.surface(panel.x() + inwardX * 1.5, panel.z() + inwardZ * 1.5);
        final boolean hasIn0 = in0 != UNLOADED && in0 != EMPTY;
        final boolean hasIn1 = in1 != UNLOADED && in1 != EMPTY;
        if (!hasIn0 && !hasIn1) {
            return in0 == EMPTY && in1 == EMPTY ? Surface.VOID : null;
        }
        final int high;
        int low;
        if (!hasIn0) {
            high = in1;
            low = in1;
        } else if (!hasIn1) {
            high = in0;
            low = in0;
        } else {
            high = Math.max(in0, in1);
            low = Math.min(in0, in1);
        }
        final int out = reader.surface(panel.x() - inwardX * 0.5, panel.z() - inwardZ * 0.5);
        if (out != UNLOADED && out != EMPTY) {
            low = Math.min(low, out);
        }
        return new Surface(high, low, in0 != UNLOADED && in1 != UNLOADED && out != UNLOADED, false);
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
        return highest < world.getMinHeight() ? EMPTY : highest + 1;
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

    /**
     * First surface y at or below {@code fromY}, or {@code minY} when nothing holds below.
     */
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

    /** The surfaces at one panel: higher inside, lowest overall, whether all columns loaded, and whether open void. */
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
