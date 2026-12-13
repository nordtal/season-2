package eu.nordtal.season.smp.wall;

import java.util.List;
import java.util.Map;

/** Decomposes grounded shader-pack fallback strips along aligned 8-slot runs. */
final class GroundFallbacks {

    /** Body depth classes in blocks for Overworld grounded fallbacks. */
    private static final int[] OVERWORLD_DEPTHS = {10, 16, 24, 29};

    /** Body depth classes in blocks for End grounded fallbacks. */
    private static final int[] END_DEPTHS = {8, 14, 20};

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    private static final int[] NETHER_EXTENSIONS = {0, 4, 8, 16, 24, 28};

    private static final int END_SUPPRESS_TOP = -32;
    private static final int END_VOID_FLOOR = -48;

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
            final Map<Strips.ChunkKey, Integer> prevChunkTiers) {
        for (final List<Panel> run : runs) {
            final GroundContext ctx = new GroundContext(look, run.size());
            computeAttributes(ctx, run, grounds, playerY, underground);
            Strips.emitAlignedRun(
                    run,
                    Strips.Layer.GROUND,
                    0,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    true,
                    (p, s, t, fade) -> decompose(out, ctx, p, s, 0, Strips.MAX_WIDTH, t, fade));
        }
    }

    private static void computeAttributes(
            final GroundContext ctx,
            final List<Panel> run,
            final Map<Panel, Band.Ground> grounds,
            final double playerY,
            final boolean underground) {
        final Look look = ctx.look;
        final int floorFeet = (int) Math.floor(playerY);
        for (int i = 0; i < run.size(); i++) {
            final Panel panel = run.get(i);
            final Band.Ground ground = grounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            final double top = ground.equals(Band.Ground.UNKNOWN) ? floorFeet : ground.top();
            final int ownFoot = ground.equals(Band.Ground.UNKNOWN) ? floorFeet : ground.foot();
            final int minFoot = Math.min(ownFoot, neighborMinFoot(run, i, grounds, ownFoot));
            if (look == Look.NETHER) {
                ctx.anchors[i] = top - 11.0;
                final int extNeeded = Math.max(0, (int) Math.ceil(top - minFoot - 1.0));
                ctx.depths[i] = pickDepthClass(extNeeded, NETHER_EXTENSIONS);
                ctx.active[i] = true;
            } else if (look == Look.END) {
                if (top < END_SUPPRESS_TOP) {
                    ctx.active[i] = false;
                    continue;
                }
                ctx.anchors[i] = top - 4.0;
                final double desiredBottom = Math.max(minFoot - 3.0, END_VOID_FLOOR);
                final int needed = Math.max(1, (int) Math.ceil((top + 4.0) - desiredBottom));
                ctx.depths[i] = pickDepthClass(needed, END_DEPTHS);
                ctx.active[i] = true;
            } else {
                ctx.anchors[i] = top - 3.0;
                final double baseFoot = underground ? Math.min(minFoot, floorFeet) : minFoot;
                final double desiredBottom = baseFoot - 6.0;
                final int needed = Math.max(1, (int) Math.ceil((top + 3.0) - desiredBottom));
                ctx.depths[i] = pickDepthClass(needed, OVERWORLD_DEPTHS);
                ctx.active[i] = true;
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

    private static void decompose(
            final Map<Strips.FallbackKey, Strips.FallbackStrip> out,
            final GroundContext ctx,
            final Panel[] panels,
            final int[] runIndices,
            final int lo,
            final int hi,
            final int chunkTier,
            final Strips.Fade fade) {
        final int size = hi - lo;
        boolean allValid = true;
        double anchorY = 0;
        int depth = 0;
        for (int i = lo; i < hi; i++) {
            final int ri = runIndices[i];
            if (ri < 0 || !ctx.active[ri]) {
                allValid = false;
                break;
            }
            if (i == lo) {
                anchorY = ctx.anchors[ri];
                depth = ctx.depths[ri];
            } else if (Math.abs(ctx.anchors[ri] - anchorY) > 1e-6 || ctx.depths[ri] != depth) {
                allValid = false;
                break;
            }
        }
        if (allValid) {
            final Panel first = panels[lo];
            final Panel last = panels[hi - 1];
            final Strips.FallbackKey key = new Strips.FallbackKey(
                    first.edgeSeed(), first.yaw(), Math.min(first.slot(), last.slot()), size, Strips.Layer.GROUND, 0);
            final String model = ctx.look.fallbackGroundRampModel(depth, fade, size, lo);
            out.put(
                    key,
                    new Strips.FallbackStrip(
                            key,
                            (first.x() + last.x()) * 0.5,
                            (first.z() + last.z()) * 0.5,
                            first.yaw(),
                            first.width(),
                            anchorY,
                            model,
                            chunkTier));
            return;
        }
        if (size > 1) {
            final int mid = lo + size / 2;
            decompose(out, ctx, panels, runIndices, lo, mid, chunkTier, fade);
            decompose(out, ctx, panels, runIndices, mid, hi, chunkTier, fade);
        }
    }

    private static final class GroundContext {
        final Look look;
        final double[] anchors;
        final int[] depths;
        final boolean[] active;

        GroundContext(final Look look, final int size) {
            this.look = look;
            this.anchors = new double[size];
            this.depths = new int[size];
            this.active = new boolean[size];
        }
    }
}
