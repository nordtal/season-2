package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Groups consecutive edge panels into multi-block field strips and unscaled shader-pack fallback strips.
 * Column order follows the item display's local +X axis along {@code (-cos(yaw), -sin(yaw))}.
 */
final class Strips {

    /** Maximum columns in one field strip or fallback strip. */
    static final int MAX_WIDTH = 8;

    /** Height in blocks of one world-anchored flight fallback segment (3 stacked 32-block tiles). */
    static final int SKY_SEGMENT_HEIGHT = 96;

    /** Vertical reach below the player's feet for flight fallback segments, in blocks. */
    static final int SKY_BELOW = 64;

    /** Vertical reach above the player's feet for flight fallback segments, in blocks. */
    static final int SKY_ABOVE = 64;

    /** Height in blocks of one world-anchored Overworld flight snowfall segment. */
    static final int SKY_SNOW_SEGMENT_HEIGHT = 32;

    /** Vertical reach above and below the player's feet for flight snowfall segments, in blocks. */
    static final int SKY_SNOW_REACH = 32;

    /** Height in blocks of one world-anchored Overworld floating-band snowfall segment. */
    static final int FLOAT_SNOW_SEGMENT_HEIGHT = 16;

    /** Horizontal distance beyond which ground fallback strips quantize height to 2-block steps. */
    static final double FAR_QUANTIZE_DISTANCE = 32.0;

    /** Horizontal distance beyond which ground and sky-snow fallback strips drop particle overlays. */
    static final double FAR_PARTICLE_DISTANCE = 48.0;

    /** Maximum horizontal distance for shader-pack fallback strips before hiding completely. */
    static final double FALLBACK_MAX_DISTANCE = 110.0 + Band.LEAD;

    /** Chunk-level horizontal hysteresis in blocks to prevent tier flicker while walking. */
    static final double TIER_HYSTERESIS = 1.5;

    /** Highest alpha tier carrying particle overlays (tier 4 ends at {@link #FAR_PARTICLE_DISTANCE}). */
    private static final int MAX_PARTICLE_TIER = 4;

    /** Upper distance bounds for the 8 baked fallback alpha tiers (gaps >= 8.5 so 8-block chunks never skip a tier). */
    private static final double[] TIER_BOUNDS = {
        13.0, 21.5, 30.0, 39.0, FAR_PARTICLE_DISTANCE, 70.0, 92.0, FALLBACK_MAX_DISTANCE
    };

    /** Body depth classes in blocks for Overworld and End grounded fallbacks. */
    private static final int[] GROUND_DEPTHS = {6, 12, 18, 24};

    /** Below-foot bridging depth extensions in blocks for Nether grounded fallbacks. */
    private static final int[] NETHER_EXTENSIONS = {0, 2, 4, 8, 16};

    private static final double MIN_SPACING = 0.99;
    private static final double MAX_SPACING = 1.01;
    private static final int END_SUPPRESS_TOP = -32;
    private static final int END_VOID_FLOOR = -48;

    private static final double FLOAT_LATERAL_EDGE = 24.0;

    private Strips() {}

    /** Groups visible panels into 1 to 8 block field strips aligned to 8-slot chunks along each edge. */
    static Map<FieldKey, FieldStrip> fieldStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerX,
            final double playerY,
            final double playerZ,
            final int minHeight,
            final int maxHeight) {
        final Map<FieldKey, FieldStrip> result = new LinkedHashMap<>();
        for (final List<Panel> run : contiguousRuns(panels.keySet())) {
            int start = 0;
            while (start < run.size()) {
                final int chunk = Math.floorDiv(run.get(start).slot(), MAX_WIDTH);
                int end = start + 1;
                while (end < run.size()
                        && end - start < MAX_WIDTH
                        && Math.floorDiv(run.get(end).slot(), MAX_WIDTH) == chunk) {
                    end++;
                }
                final List<Panel> slice = run.subList(start, end);
                final FieldStrip strip =
                        buildFieldStrip(look, slice, panels, playerX, playerY, playerZ, minHeight, maxHeight);
                result.put(strip.key(), strip);
                start = end;
            }
        }
        return result;
    }

    /** Builds aligned fallback strips using an explicit sky segment reveal count and previous tiers for hysteresis. */
    static Map<FallbackKey, FallbackStrip> fallbackStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerX,
            final double playerY,
            final double playerZ,
            final boolean skyward,
            final double stretched,
            final int minHeight,
            final int maxHeight,
            final int revealCount,
            final Map<FallbackKey, Integer> prevTiers) {
        final Map<FallbackKey, FallbackStrip> result = new LinkedHashMap<>();
        final List<List<Panel>> runs = contiguousRuns(panels.keySet());
        final Map<ChunkKey, Integer> prevChunkTiers = chunkTiersOf(prevTiers);
        if (skyward || stretched > 0.05) {
            addSkyFallbacks(
                    result, look, runs, playerX, playerY, playerZ, revealCount, minHeight, maxHeight, prevChunkTiers);
            return result;
        }
        addGroundFallbacks(result, look, runs, panels, playerX, playerY, playerZ, prevChunkTiers);
        if (look != Look.NETHER) {
            addFloatFallbacks(result, look, runs, panels, playerX, playerY, playerZ, prevChunkTiers);
        }
        return result;
    }

    private static Map<ChunkKey, Integer> chunkTiersOf(final Map<FallbackKey, Integer> prevTiers) {
        if (prevTiers.isEmpty()) {
            return Map.of();
        }
        final Map<ChunkKey, Integer> byChunk = new HashMap<>();
        prevTiers.forEach((k, t) -> byChunk.putIfAbsent(
                new ChunkKey(k.edgeSeed(), k.yaw(), Math.floorDiv(k.firstSlot(), MAX_WIDTH), k.layer(), k.segmentY()),
                t));
        return byChunk;
    }

    /** Maps horizontal chunk center distance to alpha tier 0..7, or -1 beyond reach, with 1.5-block hysteresis. */
    static int tierForDistance(final double dist, final int prevTier) {
        if (prevTier >= 0 && prevTier < TIER_BOUNDS.length) {
            final double lo = prevTier == 0 ? Double.NEGATIVE_INFINITY : TIER_BOUNDS[prevTier - 1] - TIER_HYSTERESIS;
            final double hi = TIER_BOUNDS[prevTier] + TIER_HYSTERESIS;
            if (dist >= lo && dist <= hi) {
                return prevTier;
            }
        }
        for (int t = 0; t < TIER_BOUNDS.length; t++) {
            if (dist <= TIER_BOUNDS[t]) {
                return t;
            }
        }
        return -1;
    }

    private static FieldStrip buildFieldStrip(
            final Look look,
            final List<Panel> slice,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final int minHeight,
            final int maxHeight) {
        final int width = slice.size();
        final Panel first = slice.getFirst();
        final Panel last = slice.getLast();
        final List<Integer> tints = new ArrayList<>(width);
        double groundMin = Double.POSITIVE_INFINITY;
        double groundMax = Double.NEGATIVE_INFINITY;
        double skyMin = Double.POSITIVE_INFINITY;
        double skyMax = Double.NEGATIVE_INFINITY;
        for (final Panel panel : slice) {
            final Band.Ground ground = grounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            tints.add(Band.tint(ground));
            final Band.Range grounded = Band.groundedRange(look, ground, playerY, panel.distance(playerX, playerZ));
            final Band.Range sky = Band.skyRange(ground, grounded, minHeight, maxHeight);
            groundMin = Math.min(groundMin, grounded.bottom());
            groundMax = Math.max(groundMax, grounded.top());
            skyMin = Math.min(skyMin, sky.bottom());
            skyMax = Math.max(skyMax, sky.top());
        }
        final FieldKey key = new FieldKey(first.edgeSeed(), first.yaw(), first.slot(), width);
        return new FieldStrip(
                key,
                (first.x() + last.x()) * 0.5,
                (first.z() + last.z()) * 0.5,
                first.yaw(),
                width,
                new FieldAppearance(look.stripModel(width), List.copyOf(tints)),
                new Band.Range(groundMin, groundMax),
                new Band.Range(skyMin, skyMax));
    }

    private static void addGroundFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final Map<ChunkKey, Integer> prevChunkTiers) {
        for (final List<Panel> run : runs) {
            final GroundContext ctx = new GroundContext(look, run.size(), playerX, playerZ);
            computeGroundAttributes(ctx, run, grounds, playerY);
            emitAlignedRun(
                    run,
                    Layer.GROUND,
                    0,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    look != Look.NETHER,
                    (p, s, t, fade) -> decomposeGround(out, ctx, p, s, 0, MAX_WIDTH, t, fade));
        }
    }

    private static void computeGroundAttributes(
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
        return dist > FAR_QUANTIZE_DISTANCE ? Math.floorDiv(raw, 2) * 2 : raw;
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

    private static void decomposeGround(
            final Map<FallbackKey, FallbackStrip> out,
            final GroundContext ctx,
            final Panel[] panels,
            final int[] runIndices,
            final int lo,
            final int hi,
            final int chunkTier,
            final Fade fade) {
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
            final FallbackKey key = new FallbackKey(
                    first.edgeSeed(), first.yaw(), Math.min(first.slot(), last.slot()), size, Layer.GROUND, 0);
            final String model = ctx.look != Look.NETHER
                    ? ctx.look.fallbackGroundRampModel(depth, fade, size, lo)
                    : ctx.look.fallbackGroundModel(depth, chunkTier, size, lo, false);
            out.put(
                    key,
                    new FallbackStrip(
                            key,
                            (first.x() + last.x()) * 0.5,
                            (first.z() + last.z()) * 0.5,
                            first.yaw(),
                            anchorY,
                            model,
                            chunkTier));
            return;
        }
        if (size > 1) {
            final int mid = lo + size / 2;
            decomposeGround(out, ctx, panels, runIndices, lo, mid, chunkTier, fade);
            decomposeGround(out, ctx, panels, runIndices, mid, hi, chunkTier, fade);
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

    private static void addFloatFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final Map<ChunkKey, Integer> prevChunkTiers) {
        for (final List<Panel> run : runs) {
            final Panel edge = run.getFirst();
            final double angle = Math.toRadians(edge.yaw());
            final double perpendicular =
                    Math.abs((edge.x() - playerX) * Math.sin(angle) - (edge.z() - playerZ) * Math.cos(angle));
            final int tier = tierForDistance(perpendicular, -1);
            final SimpleSpec spec = new SimpleSpec(
                    Layer.FLOAT,
                    0,
                    (int) Math.floor(playerY) + 2,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    false,
                    (fade, width, phase, left, right) -> look.fallbackFloatModel(tier, width, phase, left, right));
            final boolean[] active = new boolean[run.size()];
            for (int i = 0; i < run.size(); i++) {
                final Panel p = run.get(i);
                active[i] = Math.abs(signedLateral(p.yaw(), p.x() - playerX, p.z() - playerZ)) <= FLOAT_LATERAL_EDGE
                        && needsFloat(grounds.getOrDefault(p, Band.Ground.UNKNOWN), p, playerX, playerY, playerZ);
            }
            emitSimpleRun(out, run, active, spec);
            if (look == Look.FIELD && tier >= 0 && tier <= MAX_PARTICLE_TIER) {
                emitFloatSnow(out, run, active, playerX, playerY, playerZ, prevChunkTiers);
            }
        }
    }

    private static void emitFloatSnow(
            final Map<FallbackKey, FallbackStrip> out,
            final List<Panel> run,
            final boolean[] active,
            final double playerX,
            final double playerY,
            final double playerZ,
            final Map<ChunkKey, Integer> prevChunkTiers) {
        final int feet = (int) Math.floor(playerY);
        final int minSeg = Math.floorDiv(feet, FLOAT_SNOW_SEGMENT_HEIGHT) * FLOAT_SNOW_SEGMENT_HEIGHT;
        final int maxSeg = Math.floorDiv(feet + FLOAT_SNOW_SEGMENT_HEIGHT - 1, FLOAT_SNOW_SEGMENT_HEIGHT)
                * FLOAT_SNOW_SEGMENT_HEIGHT;
        for (int seg = minSeg; seg <= maxSeg; seg += FLOAT_SNOW_SEGMENT_HEIGHT) {
            final boolean top = seg == maxSeg;
            emitSimpleRun(
                    out,
                    run,
                    active,
                    new SimpleSpec(
                            Layer.SKY_SNOW,
                            seg,
                            seg + FLOAT_SNOW_SEGMENT_HEIGHT / 2,
                            playerX,
                            playerZ,
                            prevChunkTiers,
                            false,
                            (fade, width, phase, left, right) -> Look.fallbackFloatSnowModel(width, phase, top)));
        }
    }

    private static void addSkyFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final double playerX,
            final double playerY,
            final double playerZ,
            final int revealCount,
            final int minHeight,
            final int maxHeight,
            final Map<ChunkKey, Integer> prevChunkTiers) {
        final List<Integer> segments = skySegments(playerY, minHeight, maxHeight);
        if (segments.isEmpty() || revealCount <= 0) {
            return;
        }
        final int reveal = Math.min(revealCount, segments.size());
        for (int i = 0; i < reveal; i++) {
            final int segBottom = segments.get(i);
            final boolean top = segBottom + SKY_SEGMENT_HEIGHT >= maxHeight;
            final SimpleSpec spec = new SimpleSpec(
                    Layer.SKY,
                    segBottom,
                    segBottom + SKY_SEGMENT_HEIGHT / 2,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    look != Look.NETHER,
                    (fade, width, phase, left, right) -> look.fallbackSkyModel(fade, width, phase, top));
            emitUniformRuns(out, runs, spec);
        }
        if (look == Look.FIELD) {
            for (final int segBottom : skySnowSegments(playerY, minHeight, maxHeight)) {
                final boolean top = segBottom + SKY_SNOW_SEGMENT_HEIGHT >= maxHeight;
                final SimpleSpec snowSpec = new SimpleSpec(
                        Layer.SKY_SNOW,
                        segBottom,
                        segBottom + SKY_SNOW_SEGMENT_HEIGHT / 2,
                        playerX,
                        playerZ,
                        prevChunkTiers,
                        false,
                        (fade, width, phase, left, right) ->
                                Look.fallbackSkySnowModel(fade.start(), width, phase, top));
                emitUniformRuns(out, runs, snowSpec);
            }
        }
    }

    private static void emitUniformRuns(
            final Map<FallbackKey, FallbackStrip> out, final List<List<Panel>> runs, final SimpleSpec spec) {
        for (final List<Panel> run : runs) {
            emitSimpleRun(out, run, null, spec);
        }
    }

    private static void emitSimpleRun(
            final Map<FallbackKey, FallbackStrip> out,
            final List<Panel> run,
            final boolean @Nullable [] active,
            final SimpleSpec spec) {
        emitAlignedRun(
                run,
                spec.layer(),
                spec.segmentY(),
                spec.playerX(),
                spec.playerZ(),
                spec.prevChunkTiers(),
                spec.ramped(),
                (p, s, t, fade) -> decomposeSimple(out, p, s, 0, MAX_WIDTH, active, t, fade, spec));
    }

    private static void decomposeSimple(
            final Map<FallbackKey, FallbackStrip> out,
            final Panel[] panels,
            final int[] runIndices,
            final int lo,
            final int hi,
            final boolean @Nullable [] active,
            final int chunkTier,
            final Fade fade,
            final SimpleSpec spec) {
        final int size = hi - lo;
        boolean allValid = true;
        for (int i = lo; i < hi; i++) {
            final int ri = runIndices[i];
            if (ri < 0 || (active != null && !active[ri])) {
                allValid = false;
                break;
            }
        }
        if (allValid) {
            if (spec.layer() == Layer.SKY_SNOW && chunkTier > MAX_PARTICLE_TIER) {
                return;
            }
            final Panel first = panels[lo];
            final Panel last = panels[hi - 1];
            final double cx = (first.x() + last.x()) * 0.5;
            final double cz = (first.z() + last.z()) * 0.5;
            final boolean leftEdge = active != null && !floatActive(active, runIndices[lo] - 1);
            final boolean rightEdge = active != null && !floatActive(active, runIndices[hi - 1] + 1);
            final FallbackKey key = new FallbackKey(
                    first.edgeSeed(),
                    first.yaw(),
                    Math.min(first.slot(), last.slot()),
                    size,
                    spec.layer(),
                    spec.segmentY());
            final String model = spec.modelFactory().model(fade, size, lo, leftEdge, rightEdge);
            out.put(key, new FallbackStrip(key, cx, cz, first.yaw(), spec.anchorY(), model, chunkTier));
            return;
        }
        if (size > 1) {
            final int mid = lo + size / 2;
            decomposeSimple(out, panels, runIndices, lo, mid, active, chunkTier, fade, spec);
            decomposeSimple(out, panels, runIndices, mid, hi, active, chunkTier, fade, spec);
        }
    }

    /** Signed offset along display local +X from the player to a strip {@code dx}, {@code dz} away. */
    private static double signedLateral(final float yaw, final double dx, final double dz) {
        final double rad = Math.toRadians(yaw);
        return -Math.cos(rad) * dx - Math.sin(rad) * dz;
    }

    private static boolean floatActive(final boolean[] active, final int index) {
        return index >= 0 && index < active.length && active[index];
    }

    private record SimpleSpec(
            Layer layer,
            int segmentY,
            int anchorY,
            double playerX,
            double playerZ,
            Map<ChunkKey, Integer> prevChunkTiers,
            boolean ramped,
            TierModelFactory modelFactory) {}

    /** Alpha tiers sampled at the world-space boundaries shared by adjacent chunks. */
    record Fade(int start, int end) {
        String suffix() {
            return start == end ? "t" + start : "r" + Math.min(start, end) + "_" + Math.max(start, end);
        }

        boolean mirrored() {
            return start > end;
        }

        boolean visible() {
            return Math.min(start, end) < TIER_BOUNDS.length;
        }
    }

    private static Fade chunkFade(
            final Panel first, final boolean ascending, final double playerX, final double playerZ) {
        final int slot = Math.floorMod(first.slot(), MAX_WIDTH);
        final int offset = ascending ? slot : MAX_WIDTH - 1 - slot;
        final double angle = Math.toRadians(first.yaw());
        final double dx = -Math.cos(angle);
        final double dz = -Math.sin(angle);
        final double from = -offset - 0.5;
        return new Fade(
                boundaryTier(first, dx * from, dz * from, playerX, playerZ),
                boundaryTier(first, dx * (from + MAX_WIDTH), dz * (from + MAX_WIDTH), playerX, playerZ));
    }

    private static int boundaryTier(
            final Panel panel, final double dx, final double dz, final double playerX, final double playerZ) {
        // Equivalent shared boundaries can differ by roundoff when reached from opposite sides.
        final double distance = Math.rint(panel.distance(playerX - dx, playerZ - dz) * 1.0e9) / 1.0e9;
        final int tier = tierForDistance(distance, -1);
        return tier >= 0 ? tier : TIER_BOUNDS.length;
    }

    private static void emitAlignedRun(
            final List<Panel> run,
            final Layer layer,
            final int segmentY,
            final double playerX,
            final double playerZ,
            final Map<ChunkKey, Integer> prevChunkTiers,
            final boolean ramped,
            final ChunkEmitter emitter) {
        final boolean slotAscending = run.getFirst().slotsAscend();
        int start = 0;
        while (start < run.size()) {
            final int chunk8 = Math.floorDiv(run.get(start).slot(), MAX_WIDTH);
            int end = start + 1;
            while (end < run.size() && Math.floorDiv(run.get(end).slot(), MAX_WIDTH) == chunk8) {
                end++;
            }
            final Panel first = run.get(start);
            final Panel last = run.get(end - 1);
            final double midDist =
                    Math.hypot((first.x() + last.x()) * 0.5 - playerX, (first.z() + last.z()) * 0.5 - playerZ);
            final int prevTier = prevChunkTiers.getOrDefault(
                    new ChunkKey(first.edgeSeed(), first.yaw(), chunk8, layer, segmentY), -1);
            final int chunkTier = tierForDistance(midDist, prevTier);
            final Fade fade =
                    ramped ? chunkFade(first, slotAscending, playerX, playerZ) : new Fade(chunkTier, chunkTier);
            if (ramped ? fade.visible() : chunkTier >= 0) {
                final int tier = chunkTier >= 0 ? chunkTier : TIER_BOUNDS.length - 1;
                dispatchChunk(run, start, end, chunk8 * MAX_WIDTH, slotAscending, tier, fade, emitter);
            }
            start = end;
        }
    }

    private static void dispatchChunk(
            final List<Panel> run,
            final int start,
            final int end,
            final int baseSlot,
            final boolean slotAscending,
            final int chunkTier,
            final Fade fade,
            final ChunkEmitter emitter) {
        final Panel[] panels = new Panel[MAX_WIDTH];
        final int[] runIndices = new int[MAX_WIDTH];
        java.util.Arrays.fill(runIndices, -1);
        boolean any = false;
        for (int i = start; i < end; i++) {
            final Panel panel = run.get(i);
            final int rawOffset = panel.slot() - baseSlot;
            if (rawOffset >= 0 && rawOffset < MAX_WIDTH) {
                // Index along display local +X (-cos(yaw), -sin(yaw)) so UV phase matches the uncut 8-block tile.
                final int offset = slotAscending ? rawOffset : (MAX_WIDTH - 1) - rawOffset;
                panels[offset] = panel;
                runIndices[offset] = i;
                any = true;
            }
        }
        if (any) {
            emitter.emit(panels, runIndices, chunkTier, fade);
        }
    }

    /** World-anchored 96-block segment bottoms intersecting {@code [playerY - SKY_BELOW, playerY + SKY_ABOVE]}. */
    static List<Integer> skySegments(final double playerY, final int minHeight, final int maxHeight) {
        return heightSegments(playerY, minHeight, maxHeight, SKY_SEGMENT_HEIGHT, SKY_BELOW, SKY_ABOVE);
    }

    /** World-anchored 32-block snowfall segment bottoms within {@link #SKY_SNOW_REACH} of {@code playerY}. */
    static List<Integer> skySnowSegments(final double playerY, final int minHeight, final int maxHeight) {
        return heightSegments(playerY, minHeight, maxHeight, SKY_SNOW_SEGMENT_HEIGHT, SKY_SNOW_REACH, SKY_SNOW_REACH);
    }

    private static List<Integer> heightSegments(
            final double playerY,
            final int minHeight,
            final int maxHeight,
            final int segmentHeight,
            final int below,
            final int above) {
        final List<Integer> segments = new ArrayList<>();
        for (int b = minHeight; b < maxHeight; b += segmentHeight) {
            if (b + segmentHeight >= playerY - below && b <= playerY + above) {
                segments.add(b);
            }
        }
        segments.sort(Comparator.comparingDouble(b -> Math.abs((b + segmentHeight * 0.5) - playerY)));
        return segments;
    }

    private static boolean needsFloat(
            final Band.Ground g, final Panel p, final double px, final double py, final double pz) {
        return !g.equals(Band.Ground.UNKNOWN)
                && py > g.foot() + Band.FLOAT_START
                && p.distance(px, pz) <= Band.FLOAT_FAR;
    }

    /** Splits panels into contiguous unit-spaced runs ordered along each display's local +X axis. */
    static List<List<Panel>> contiguousRuns(final Iterable<Panel> panels) {
        final Map<EdgeKey, List<Panel>> byEdge = new HashMap<>();
        for (final Panel panel : panels) {
            byEdge.computeIfAbsent(new EdgeKey(panel.edgeSeed(), panel.yaw()), ignored -> new ArrayList<>())
                    .add(panel);
        }
        final List<List<Panel>> runs = new ArrayList<>();
        for (final Map.Entry<EdgeKey, List<Panel>> entry : byEdge.entrySet()) {
            final double rad = Math.toRadians(entry.getKey().yaw());
            final double dirX = -Math.cos(rad);
            final double dirZ = -Math.sin(rad);
            final List<Panel> sorted = entry.getValue();
            sorted.sort(Comparator.comparingDouble(p -> p.x() * dirX + p.z() * dirZ));
            List<Panel> current = new ArrayList<>();
            for (final Panel panel : sorted) {
                if (!current.isEmpty()) {
                    final Panel prev = current.getLast();
                    final double dist = panel.distance(prev.x(), prev.z());
                    if (Math.abs(panel.slot() - prev.slot()) != 1 || dist < MIN_SPACING || dist > MAX_SPACING) {
                        runs.add(current);
                        current = new ArrayList<>();
                    }
                }
                current.add(panel);
            }
            if (!current.isEmpty()) {
                runs.add(current);
            }
        }
        return runs;
    }

    @FunctionalInterface
    private interface ChunkEmitter {

        void emit(Panel[] panels, int[] runIndices, int chunkTier, Fade fade);
    }

    @FunctionalInterface
    private interface TierModelFactory {

        String model(Fade fade, int width, int phase, boolean leftEdge, boolean rightEdge);
    }

    /** Which fallback layer a strip belongs to. */
    enum Layer {
        GROUND,
        FLOAT,
        SKY,
        SKY_SNOW
    }

    private record EdgeKey(long edgeSeed, float yaw) {}

    private record ChunkKey(long edgeSeed, float yaw, int chunk, Layer layer, int segmentY) {}

    /** Stable identity of a field strip along an edge. */
    record FieldKey(long edgeSeed, float yaw, int firstSlot, int width) {}

    /** Item model and per-column ground tints of a field strip. */
    record FieldAppearance(String model, List<Integer> tints) {}

    /** One field strip covering 1 to 8 consecutive panels on an edge. */
    record FieldStrip(
            FieldKey key,
            double x,
            double z,
            float yaw,
            int width,
            FieldAppearance appearance,
            Band.Range grounded,
            Band.Range sky) {}

    /** Stable identity of an unscaled shader-pack fallback strip. */
    record FallbackKey(long edgeSeed, float yaw, int firstSlot, int width, Layer layer, int segmentY) {}

    /** Unscaled shader-pack fallback strip: model centre height, model and chunk distance tier for hysteresis. */
    record FallbackStrip(FallbackKey key, double x, double z, float yaw, int anchorY, String model, int tier) {}
}
