package eu.nordtal.season.smp.wall;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decomposes grounded shader-pack fallback strips along aligned 8-slot runs.
 * Each strip is sheared so its top runs straight between the ground heights it shares with its neighbours.
 */
final class GroundFallbacks {

    /** Body depth classes in blocks for Overworld grounded fallbacks. */
    private static final int[] OVERWORLD_DEPTHS = {10, 16, 24, 30};

    /** Body depth classes in blocks for End grounded fallbacks. */
    private static final int[] END_DEPTHS = {8, 12, 16};

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    private static final int[] NETHER_EXTENSIONS = {0, 4, 8, 16, 24, 28};

    /** Nether body depth without extension, from the model's body top down. */
    private static final int NETHER_BASE_DEPTH = 8;

    /** Maximum reach below ground of the deepest Overworld grounded model (depth 30 minus 7 above ground). */
    private static final double OVERWORLD_MAX_BELOW = 23.0;

    /** Height above cave floor reached by the deep-cave Overworld fallback band including its top fade. */
    private static final double CAVE_BAND_TOP = 14.0;

    /** Segment key distinguishing a deep-cave Overworld band from the surface ground band at segment 0. */
    static final int CAVE_SEGMENT_Y = 1;

    private static final int END_SUPPRESS_TOP = -32;
    private static final int END_VOID_FLOOR = -48;

    /** Largest gap in blocks between a column seam and a merged strip's straight top. */
    private static final double MERGE_TOLERANCE = 0.25;

    /** Minimum vertical climb of a rising fallback strip above the chunk's ground top, in blocks. */
    private static final double RISING_CLIMB = 82.0;

    /** Vertical offset placing rising {@code SKY_SNOW} fade aligned with the rising {@code sky_top} veil. */
    private static final double RISING_SNOW_OFFSET = 30.0;

    private GroundFallbacks() {}

    static void add(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final boolean underground,
            final Map<Strips.ChunkKey, Integer> prevChunkTiers,
            final Set<Panel> zeroSlope) {
        final int floorFeet = (int) Math.floor(playerY);
        for (final List<Panel> run : runs) {
            final GroundContext ctx = new GroundContext(look, floorFeet, underground, run.size(), zeroSlope);
            computeAttributes(ctx, run, grounds);
            Strips.emitAlignedRun(
                    run,
                    Strips.Layer.GROUND,
                    0,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    true,
                    (p, s, t, fade) -> decompose(out, ctx, p, s, 0, Strips.MAX_WIDTH, t, fade, false, 0.0, playerY));
        }
    }

    /** Emits sheared rising flight fallbacks and matching snowfall so take-off glides smoothly without flat steps. */
    static void addRising(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final double stretched,
            final boolean underground,
            final Map<Strips.ChunkKey, Integer> prevChunkTiers,
            final Set<Panel> zeroSlope) {
        final double ease = stretched * stretched * stretched;
        final int floorFeet = (int) Math.floor(playerY);
        for (final List<Panel> run : runs) {
            final GroundContext ctx = new GroundContext(look, floorFeet, underground, run.size(), zeroSlope);
            computeAttributes(ctx, run, grounds);
            Strips.emitAlignedRun(
                    run,
                    Strips.Layer.SKY,
                    Strips.RISING_SEGMENT_Y,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    true,
                    (p, s, t, fade) -> decompose(out, ctx, p, s, 0, Strips.MAX_WIDTH, t, fade, true, ease, playerY));
        }
    }

    private static void computeAttributes(
            final GroundContext ctx, final List<Panel> run, final Map<Panel, Band.Ground> grounds) {
        final Look look = ctx.look;
        final int floorFeet = ctx.floorFeet;
        final double[] tops = new double[run.size()];
        for (int i = 0; i < run.size(); i++) {
            final Panel panel = run.get(i);
            final Band.Ground ground = grounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            final double top = ground.equals(Band.Ground.UNKNOWN) ? floorFeet : ground.top();
            final int ownFoot = ground.equals(Band.Ground.UNKNOWN) ? floorFeet : ground.foot();
            final int minFoot = Math.min(ownFoot, neighborMinFoot(run, i, grounds, ownFoot));
            tops[i] = top;
            if (look == Look.NETHER) {
                ctx.bottoms[i] = minFoot - 4.0;
                ctx.active[i] = true;
            } else if (look == Look.END) {
                ctx.bottoms[i] = Math.max(minFoot - 3.0, END_VOID_FLOOR);
                ctx.active[i] = top >= END_SUPPRESS_TOP;
            } else {
                ctx.bottoms[i] = ctx.underground ? Math.min(minFoot, floorFeet) - 6.0 : minFoot - 3.0;
                ctx.active[i] = true;
            }
        }
        // Precomputed left/right seam deltas join polygon corners and stub splits; interior seams average neighbours.
        final double angle = Math.toRadians(run.getFirst().yaw());
        final double alongX = -Math.cos(angle);
        final double alongZ = -Math.sin(angle);
        final double[] tangent = Grounds.tangent(run.getFirst().yaw());
        final boolean aligned = alongX * tangent[0] + alongZ * tangent[1] > 0;
        for (int i = 0; i < run.size(); i++) {
            final Band.Ground ground = grounds.getOrDefault(run.get(i), Band.Ground.UNKNOWN);
            if (!ground.equals(Band.Ground.UNKNOWN)) {
                ctx.lowEdges[i] = tops[i] + (aligned ? ground.leftQ() : ground.rightQ()) * 0.125;
                ctx.highEdges[i] = tops[i] + (aligned ? ground.rightQ() : ground.leftQ()) * 0.125;
            } else {
                ctx.lowEdges[i] = tops[i];
                ctx.highEdges[i] = tops[i];
            }
        }
        for (int i = 0; i + 1 < run.size(); i++) {
            if (!ctx.active[i] || !ctx.active[i + 1]) {
                continue;
            }
            final Panel a = run.get(i);
            final Panel b = run.get(i + 1);
            final double seam = (tops[i] + tops[i + 1]) * 0.5;
            if ((b.x() - a.x()) * alongX + (b.z() - a.z()) * alongZ > 0) {
                ctx.highEdges[i] = seam;
                ctx.lowEdges[i + 1] = seam;
            } else {
                ctx.lowEdges[i] = seam;
                ctx.highEdges[i + 1] = seam;
            }
        }
    }

    private static int neighborMinFoot(
            final List<Panel> run, final int idx, final Map<Panel, Band.Ground> grounds, final int ownFoot) {
        int minFoot = ownFoot;
        for (final int neighbor : new int[] {idx - 1, idx + 1}) {
            if (neighbor >= 0 && neighbor < run.size()) {
                final Band.Ground g = grounds.getOrDefault(run.get(neighbor), Band.Ground.UNKNOWN);
                if (!g.equals(Band.Ground.UNKNOWN)) {
                    minFoot = Math.min(minFoot, g.foot());
                }
            }
        }
        return minFoot;
    }

    private static int pickDepthClass(final int needed, final int[] classes) {
        for (final int c : classes) {
            if (c >= needed) {
                return c;
            }
        }
        return classes[classes.length - 1];
    }

    /**
     * Emits one sheared strip over {@code panels[lo, hi)} or splits the range in half.
     * One strip needs every column active and every inner seam within {@link #MERGE_TOLERANCE} of its line.
     */
    private static void decompose(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final GroundContext ctx,
            final Panel[] panels,
            final int[] runIndices,
            final int lo,
            final int hi,
            final int chunkTier,
            final Strips.Fade fade,
            final boolean rising,
            final double ease,
            final double playerY) {
        final int size = hi - lo;
        boolean mergeable = true;
        for (int i = lo; i < hi && mergeable; i++) {
            mergeable = runIndices[i] >= 0 && (rising || ctx.active[runIndices[i]]);
        }
        if (mergeable) {
            final double start = ctx.lowEdges[runIndices[lo]];
            final double end = ctx.highEdges[runIndices[hi - 1]];
            final double rise = (end - start) / size;
            double needed = 1;
            for (int i = lo; i < hi && mergeable; i++) {
                final int ri = runIndices[i];
                final double low = start + rise * (i - lo);
                final double high = low + rise;
                mergeable = Math.abs(ctx.lowEdges[ri] - low) <= MERGE_TOLERANCE
                        && Math.abs(ctx.highEdges[ri] - high) <= MERGE_TOLERANCE;
                needed = Math.max(needed, Math.max(low, high) + ctx.look.bodyAboveGround() - ctx.bottoms[ri]);
            }
            if (mergeable) {
                if (rising) {
                    emitRising(out, ctx, panels, lo, hi, chunkTier, fade, start, end, ease, playerY);
                } else {
                    emit(out, ctx, panels, lo, hi, chunkTier, fade, start, end, (int) Math.ceil(needed));
                }
                return;
            }
        }
        if (size > 1) {
            final int mid = lo + size / 2;
            decompose(out, ctx, panels, runIndices, lo, mid, chunkTier, fade, rising, ease, playerY);
            decompose(out, ctx, panels, runIndices, mid, hi, chunkTier, fade, rising, ease, playerY);
        }
    }

    private static void emitRising(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final GroundContext ctx,
            final Panel[] panels,
            final int lo,
            final int hi,
            final int chunkTier,
            final Strips.Fade fade,
            final double start,
            final double end,
            final double ease,
            final double playerY) {
        final int size = hi - lo;
        final Panel first = panels[lo];
        final Panel last = panels[hi - 1];
        final double cx = (first.x() + last.x()) * 0.5;
        final double cz = (first.z() + last.z()) * 0.5;
        final int firstSlot = Math.min(first.slot(), last.slot());
        final double centerTop = (start + end) * 0.5;
        final double startAnchorY = centerTop - risingStartOffset(ctx.look);
        final double endAnchorY = Math.max(centerTop + RISING_CLIMB, playerY + Strips.SKY_ABOVE + 16.0);
        final double anchorY = startAnchorY + (endAnchorY - startAnchorY) * ease;
        final double slope = size == 1 && ctx.zeroSlope.contains(first) ? 0.0 : -(end - start) / (size * first.width());
        final Strips.FallbackKey topKey = new Strips.FallbackKey(
                first.edgeSeed(), first.yaw(), firstSlot, size, Strips.Layer.SKY, Strips.RISING_SEGMENT_Y);
        out.put(
                topKey,
                new Strips.FallbackStrip(
                        topKey,
                        cx,
                        cz,
                        first.yaw(),
                        first.width(),
                        anchorY,
                        slope,
                        ctx.look.fallbackSkyModel(fade, size, lo, true),
                        chunkTier));
        if (ease > 0.02) {
            final Strips.FallbackKey lowerKey = new Strips.FallbackKey(
                    first.edgeSeed(), first.yaw(), firstSlot, size, Strips.Layer.SKY, Strips.RISING_LOWER_SEGMENT_Y);
            out.put(
                    lowerKey,
                    new Strips.FallbackStrip(
                            lowerKey,
                            cx,
                            cz,
                            first.yaw(),
                            first.width(),
                            anchorY - Strips.SKY_SEGMENT_HEIGHT,
                            slope,
                            ctx.look.fallbackSkyModel(fade, size, lo, false),
                            chunkTier));
        }
        emitRisingSnow(out, ctx.look, first, firstSlot, size, lo, cx, cz, anchorY, slope, ease, chunkTier);
    }

    private static void emitRisingSnow(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final Look look,
            final Panel first,
            final int firstSlot,
            final int size,
            final int phase,
            final double cx,
            final double cz,
            final double anchorY,
            final double slope,
            final double ease,
            final int chunkTier) {
        if (look != Look.FIELD || chunkTier > Strips.MAX_PARTICLE_TIER) {
            return;
        }
        final double snowAnchorY = anchorY + RISING_SNOW_OFFSET;
        final Strips.FallbackKey snowTop = new Strips.FallbackKey(
                first.edgeSeed(), first.yaw(), firstSlot, size, Strips.Layer.SKY_SNOW, Strips.RISING_SEGMENT_Y);
        out.put(
                snowTop,
                new Strips.FallbackStrip(
                        snowTop,
                        cx,
                        cz,
                        first.yaw(),
                        first.width(),
                        snowAnchorY,
                        slope,
                        Look.fallbackSkySnowModel(chunkTier, size, phase, true),
                        chunkTier));
        if (ease > 0.01) {
            final Strips.FallbackKey snowLow = new Strips.FallbackKey(
                    first.edgeSeed(),
                    first.yaw(),
                    firstSlot,
                    size,
                    Strips.Layer.SKY_SNOW,
                    Strips.RISING_LOWER_SEGMENT_Y);
            out.put(
                    snowLow,
                    new Strips.FallbackStrip(
                            snowLow,
                            cx,
                            cz,
                            first.yaw(),
                            first.width(),
                            snowAnchorY - Strips.SKY_SNOW_SEGMENT_HEIGHT,
                            slope,
                            Look.fallbackSkySnowModel(chunkTier, size, phase, false),
                            chunkTier));
        }
    }

    private static double risingStartOffset(final Look look) {
        return switch (look) {
            case FIELD -> 27.0;
            case END -> 31.5;
            default -> 32.5;
        };
    }

    private static void emit(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final GroundContext ctx,
            final Panel[] panels,
            final int lo,
            final int hi,
            final int chunkTier,
            final Strips.Fade fade,
            final double start,
            final double end,
            final int needed) {
        final int size = hi - lo;
        final Panel first = panels[lo];
        final Panel last = panels[hi - 1];
        final int depth = switch (ctx.look) {
            case NETHER -> pickDepthClass(Math.max(0, needed - NETHER_BASE_DEPTH), NETHER_EXTENSIONS);
            case END -> pickDepthClass(needed, END_DEPTHS);
            default -> pickDepthClass(needed, OVERWORLD_DEPTHS);
        };
        final Strips.FallbackKey key = new Strips.FallbackKey(
                first.edgeSeed(), first.yaw(), Math.min(first.slot(), last.slot()), size, Strips.Layer.GROUND, 0);
        final double cx = (first.x() + last.x()) * 0.5;
        final double cz = (first.z() + last.z()) * 0.5;
        // Width-gliding 1-column stubs stay unsheared while expanding so SVD rotations never SLERP into a tilted wedge.
        final double slope = size == 1 && ctx.zeroSlope.contains(first) ? 0.0 : -(end - start) / (size * first.width());
        out.put(
                key,
                new Strips.FallbackStrip(
                        key,
                        cx,
                        cz,
                        first.yaw(),
                        first.width(),
                        (start + end) * 0.5 - ctx.look.anchorBelowGround(),
                        slope,
                        ctx.look.fallbackGroundRampModel(depth, fade, size, lo),
                        chunkTier));
        if (ctx.look == Look.FIELD
                && ctx.underground
                && Math.min(start, end) - OVERWORLD_MAX_BELOW > ctx.floorFeet + CAVE_BAND_TOP) {
            final Strips.FallbackKey caveKey = new Strips.FallbackKey(
                    first.edgeSeed(),
                    first.yaw(),
                    Math.min(first.slot(), last.slot()),
                    size,
                    Strips.Layer.GROUND,
                    CAVE_SEGMENT_Y);
            out.put(
                    caveKey,
                    new Strips.FallbackStrip(
                            caveKey,
                            cx,
                            cz,
                            first.yaw(),
                            first.width(),
                            ctx.floorFeet,
                            0.0,
                            ctx.look.fallbackGroundRampModel(OVERWORLD_DEPTHS[0], fade, size, lo),
                            chunkTier));
        }
    }

    private static final class GroundContext {
        final Look look;
        final int floorFeet;
        final boolean underground;
        final Set<Panel> zeroSlope;
        final double[] lowEdges;
        final double[] highEdges;
        final double[] bottoms;
        final boolean[] active;

        GroundContext(
                final Look look,
                final int floorFeet,
                final boolean underground,
                final int size,
                final Set<Panel> zeroSlope) {
            this.look = look;
            this.floorFeet = floorFeet;
            this.underground = underground;
            this.zeroSlope = zeroSlope;
            this.lowEdges = new double[size];
            this.highEdges = new double[size];
            this.bottoms = new double[size];
            this.active = new boolean[size];
        }
    }
}
