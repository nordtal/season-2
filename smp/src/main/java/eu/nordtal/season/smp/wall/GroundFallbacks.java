package eu.nordtal.season.smp.wall;

import java.util.List;
import java.util.Map;

/** Decomposes grounded shader-pack fallback strips along aligned 8-slot runs. */
final class GroundFallbacks {

    /** Body depth classes in blocks for Overworld and End grounded fallbacks. */
    private static final int[] GROUND_DEPTHS = {6, 12, 18, 24};

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    private static final int[] NETHER_EXTENSIONS = {0, 2, 4, 8, 16};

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
            final Map<Strips.ChunkKey, Integer> prevChunkTiers) {
        for (final List<Panel> run : runs) {
            final GroundContext ctx = new GroundContext(look, run.size(), playerX, playerZ);
            computeAttributes(ctx, run, grounds, playerY);
            Strips.emitAlignedRun(
                    run,
                    Strips.Layer.GROUND,
                    0,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    look != Look.NETHER,
                    (p, s, t, fade) -> decompose(out, ctx, p, s, 0, Strips.MAX_WIDTH, t, fade));
        }
    }

    private static void computeAttributes(
            final GroundContext ctx,
            final List<Panel> run,
            final Map<Panel, Band.Ground> grounds,
            final double playerY) {
        final Look look = ctx.look;
        final int floorFeet = (int) Math.floor(playerY);
        for (int i = 0; i < run.size(); i++) {
            final Panel panel = run.get(i);
            final Band.Ground ground = grounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            final double dist = panel.distance(ctx.playerX, ctx.playerZ);
            if (look == Look.NETHER) {
                final int rawFoot = quantize(
                        ground.equals(Band.Ground.UNKNOWN) ? floorFeet : ground.foot() + ground.rise() + seamUp(ground),
                        dist);
                final int topFoot = rawFoot < floorFeet && dist <= Band.FLOAT_FAR && (floorFeet - rawFoot) <= 16
                        ? floorFeet
                        : rawFoot;
                ctx.anchors[i] = topFoot - 11;
                final int bottomFoot = Math.min(rawFoot, netherNeighborMinFoot(run, i, grounds, rawFoot));
                ctx.depths[i] = pickDepthClass(Math.max(0, topFoot - bottomFoot), NETHER_EXTENSIONS);
                ctx.active[i] = true;
            } else {
                final int bodyTop = openBodyTop(ground, dist, playerY, floorFeet);
                if (look == Look.END && bodyTop < END_SUPPRESS_TOP) {
                    ctx.active[i] = false;
                    continue;
                }
                ctx.anchors[i] = bodyTop - 4;
                if (look == Look.END && ground.equals(Band.Ground.UNKNOWN)) {
                    ctx.depths[i] = GROUND_DEPTHS[GROUND_DEPTHS.length - 1];
                } else {
                    final int foot = ground.equals(Band.Ground.UNKNOWN)
                                    || (playerY < ground.foot() - 2.0 && dist <= Band.CAVE_FAR)
                            ? floorFeet
                            : ground.foot();
                    final int desiredBottom = look == Look.END ? Math.max(foot - 3, END_VOID_FLOOR) : foot - 3;
                    ctx.depths[i] = pickDepthClass(Math.max(1, bodyTop - desiredBottom), GROUND_DEPTHS);
                }
                ctx.active[i] = true;
            }
        }
    }

    private static int seamUp(final Band.Ground ground) {
        return (int) Math.ceil(Math.max(0, Math.max(ground.left(), ground.right())) * 0.5);
    }

    private static int quantize(final int raw, final double dist) {
        return dist > Strips.FAR_QUANTIZE_DISTANCE ? Math.floorDiv(raw, 2) * 2 : raw;
    }

    private static int netherNeighborMinFoot(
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

    private static int openBodyTop(
            final Band.Ground ground, final double dist, final double playerY, final int floorFeet) {
        final int raw = ground.equals(Band.Ground.UNKNOWN) || (playerY < ground.foot() - 2.0 && dist <= Band.CAVE_FAR)
                ? floorFeet + 2
                : ground.foot() + ground.rise() + seamUp(ground) + 2;
        return quantize(raw, dist);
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
        int anchorY = 0;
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
            } else if (ctx.anchors[ri] != anchorY || ctx.depths[ri] != depth) {
                allValid = false;
                break;
            }
        }
        if (allValid) {
            final Panel first = panels[lo];
            final Panel last = panels[hi - 1];
            final Strips.FallbackKey key = new Strips.FallbackKey(
                    first.edgeSeed(), first.yaw(), Math.min(first.slot(), last.slot()), size, Strips.Layer.GROUND, 0);
            final String model = ctx.look != Look.NETHER
                    ? ctx.look.fallbackGroundRampModel(depth, fade, size, lo)
                    : ctx.look.fallbackGroundModel(depth, chunkTier, size, lo, false);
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
        final int[] anchors;
        final int[] depths;
        final boolean[] active;
        final double playerX;
        final double playerZ;

        GroundContext(final Look look, final int size, final double playerX, final double playerZ) {
            this.look = look;
            this.anchors = new int[size];
            this.depths = new int[size];
            this.active = new boolean[size];
            this.playerX = playerX;
            this.playerZ = playerZ;
        }
    }
}
