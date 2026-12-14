package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Groups consecutive edge panels into multi-block field strips and unscaled shader-pack fallback strips.
 * Column order follows the item display's local +X axis along {@code (-cos(yaw), -sin(yaw))}.
 */
final class Strips {

    /** Maximum columns in one field strip or fallback strip. */
    static final int MAX_WIDTH = 8;

    /** Discrete vertical rise steps emitted across {@link Band#STRETCH_TICKS} during fallback take-off and landing. */
    static final int RISE_STEPS = 20;

    /** Segment key of the upper rising fallback strip during take-off and landing. */
    static final int RISING_SEGMENT_Y = Integer.MIN_VALUE;

    /** Segment key of the lower extension strip keeping the rising fallback rooted in terrain. */
    static final int RISING_LOWER_SEGMENT_Y = Integer.MIN_VALUE + 1;

    /** Anchor offset placing a {@code sky_top} strip's upper fade at the grounded wall top. */
    private static final double RISING_START_OFFSET = 34.0;

    /** Minimum vertical climb of a rising fallback strip above the chunk's ground top, in blocks. */
    private static final double RISING_CLIMB = 82.0;

    /** Largest ground-height spread in blocks kept inside one rising fallback strip before splitting along a slope. */
    private static final double RISING_SLOPE_TOLERANCE = 1.0;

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

    /** Horizontal distance beyond which ground and sky-snow fallback strips drop particle overlays. */
    static final double FAR_PARTICLE_DISTANCE = 72.0;

    /** Maximum horizontal distance for shader-pack fallback strips before hiding completely. */
    static final double FALLBACK_MAX_DISTANCE = 114.0 + Band.LEAD;

    /** Chunk-level horizontal hysteresis in blocks to prevent tier flicker while walking. */
    static final double TIER_HYSTERESIS = 1.5;

    /** Highest alpha tier carrying particle overlays (tier 4 ends at {@link #FAR_PARTICLE_DISTANCE}). */
    private static final int MAX_PARTICLE_TIER = 4;

    /** Upper distance bounds for the 8 baked fallback alpha tiers (gaps >= 12 so 8-block chunks never skip a tier). */
    private static final double[] TIER_BOUNDS = {
        16.0, 30.0, 44.0, 58.0, FAR_PARTICLE_DISTANCE, 86.0, 102.0, FALLBACK_MAX_DISTANCE
    };

    private static final double MIN_SPACING = 0.99;
    private static final double MAX_SPACING = 1.01;

    private Strips() {}

    /** Groups visible panels into 1 to 8 block field strips aligned to 8-slot chunks along each edge. */
    static Map<FieldKey, FieldStrip> fieldStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerY,
            final boolean underground,
            final int minHeight) {
        return fieldStrips(look, panels, playerY, underground, minHeight, Set.of());
    }

    /** Groups visible panels into field strips, keeping every panel in {@code isolated} as a 1-column dynamic strip. */
    static Map<FieldKey, FieldStrip> fieldStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerY,
            final boolean underground,
            final int minHeight,
            final Set<Panel> isolated) {
        final Map<FieldKey, FieldStrip> result = new LinkedHashMap<>();
        for (final List<Panel> run : contiguousRuns(panels.keySet(), isolated)) {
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
                final FieldStrip strip = buildFieldStrip(look, slice, panels, playerY, underground, minHeight);
                result.put(strip.key(), strip);
                start = end;
            }
        }
        return result;
    }

    /**
     * Builds aligned shader-pack fallback strips anchored strictly to terrain or flight height.
     * At take-off and landing a sky-top curtain glides vertically from the ground top into the sky and back.
     */
    static Map<FallbackKey, FallbackStrip> fallbackStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerX,
            final double playerY,
            final double playerZ,
            final double stretched,
            final boolean underground,
            final int minHeight,
            final int maxHeight,
            final int revealCount,
            final Map<FallbackKey, Integer> prevTiers) {
        return fallbackStrips(
                look,
                panels,
                playerX,
                playerY,
                playerZ,
                stretched,
                underground,
                minHeight,
                maxHeight,
                revealCount,
                prevTiers,
                Set.of());
    }

    /** Builds fallback strips, keeping panels in {@code isolated} single-column and flat-sloped while width glides. */
    static Map<FallbackKey, FallbackStrip> fallbackStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerX,
            final double playerY,
            final double playerZ,
            final double stretched,
            final boolean underground,
            final int minHeight,
            final int maxHeight,
            final int revealCount,
            final Map<FallbackKey, Integer> prevTiers,
            final Set<Panel> isolated) {
        final Map<FallbackKey, FallbackStrip> result = new LinkedHashMap<>();
        final List<List<Panel>> runs = contiguousRuns(panels.keySet(), isolated);
        final Map<ChunkKey, Integer> prevChunkTiers = chunkTiersOf(prevTiers);
        if (stretched <= 1e-9) {
            GroundFallbacks.add(
                    result, look, runs, panels, playerX, playerY, playerZ, underground, prevChunkTiers, isolated);
            return result;
        }
        if (stretched >= 1.0 - 1e-9) {
            addSkyFallbacks(
                    result, look, runs, playerX, playerY, playerZ, revealCount, minHeight, maxHeight, prevChunkTiers);
            return result;
        }
        addRisingSkyFallbacks(result, look, runs, panels, playerX, playerY, playerZ, stretched, prevChunkTiers);
        return result;
    }

    /** Discrete fallback rise state at {@code stretched}, changing every 2 ticks across take-off and landing. */
    static int fadeState(final double stretched) {
        if (stretched <= 1e-9) {
            return 0;
        }
        if (stretched >= 1.0 - 1e-9) {
            return RISE_STEPS;
        }
        return Math.clamp((int) Math.floor(stretched * RISE_STEPS + 1e-9) + 1, 1, RISE_STEPS - 1);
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
            final double playerY,
            final boolean underground,
            final int minHeight) {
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
            final Band.Range grounded = Band.groundedRange(look, ground, playerY, underground);
            final Band.Range sky = Band.skyRange(ground, grounded, minHeight);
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
                first.width(),
                new FieldAppearance(look.stripModel(width), List.copyOf(tints)),
                new Band.Range(groundMin, groundMax),
                new Band.Range(skyMin, skyMax));
    }

    private static void addRisingSkyFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ,
            final double stretched,
            final Map<ChunkKey, Integer> prevChunkTiers) {
        final double ease = stretched * stretched;
        for (final List<Panel> run : runs) {
            emitAlignedRun(
                    run,
                    Layer.SKY,
                    RISING_SEGMENT_Y,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    true,
                    (p, s, t, fade) -> decomposeRising(out, look, grounds, playerY, ease, p, s, 0, MAX_WIDTH, t, fade));
        }
    }

    private static void decomposeRising(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final Map<Panel, Band.Ground> grounds,
            final double playerY,
            final double ease,
            final Panel[] panels,
            final int[] runIndices,
            final int lo,
            final int hi,
            final int chunkTier,
            final Fade fade) {
        final int size = hi - lo;
        double minTop = Double.POSITIVE_INFINITY;
        double maxTop = Double.NEGATIVE_INFINITY;
        boolean split = false;
        for (int i = lo; i < hi; i++) {
            if (runIndices[i] < 0) {
                split = true;
                break;
            }
            final Band.Ground g = grounds.getOrDefault(panels[i], Band.Ground.UNKNOWN);
            if (!g.equals(Band.Ground.UNKNOWN)) {
                minTop = Math.min(minTop, g.top());
                maxTop = Math.max(maxTop, g.top());
            }
        }
        if (split || (size > 1 && maxTop - minTop > RISING_SLOPE_TOLERANCE)) {
            if (size > 1) {
                final int mid = lo + size / 2;
                decomposeRising(out, look, grounds, playerY, ease, panels, runIndices, lo, mid, chunkTier, fade);
                decomposeRising(out, look, grounds, playerY, ease, panels, runIndices, mid, hi, chunkTier, fade);
            }
            return;
        }
        emitRisingChunk(out, look, grounds, playerY, ease, panels, lo, hi, chunkTier, fade);
    }

    private static void emitRisingChunk(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final Map<Panel, Band.Ground> grounds,
            final double playerY,
            final double ease,
            final Panel[] panels,
            final int lo,
            final int hi,
            final int chunkTier,
            final Fade fade) {
        final int size = hi - lo;
        double topSum = 0.0;
        int known = 0;
        int minFoot = Integer.MAX_VALUE;
        for (int i = lo; i < hi; i++) {
            final Band.Ground g = grounds.getOrDefault(panels[i], Band.Ground.UNKNOWN);
            if (!g.equals(Band.Ground.UNKNOWN)) {
                topSum += g.top();
                minFoot = Math.min(minFoot, g.foot());
                known++;
            }
        }
        final double chunkTop = known > 0 ? topSum / known : playerY;
        final double chunkFoot = known > 0 ? minFoot : Math.floor(playerY) - 8.0;
        final double startAnchorY = chunkTop - RISING_START_OFFSET;
        final double endAnchorY = Math.max(chunkTop + RISING_CLIMB, playerY + SKY_ABOVE + 16.0);
        final double anchorY = startAnchorY + (endAnchorY - startAnchorY) * ease;
        final Panel first = panels[lo];
        final Panel last = panels[hi - 1];
        final double cx = (first.x() + last.x()) * 0.5;
        final double cz = (first.z() + last.z()) * 0.5;
        final int firstSlot = Math.min(first.slot(), last.slot());
        final FallbackKey topKey =
                new FallbackKey(first.edgeSeed(), first.yaw(), firstSlot, size, Layer.SKY, RISING_SEGMENT_Y);
        out.put(
                topKey,
                new FallbackStrip(
                        topKey,
                        cx,
                        cz,
                        first.yaw(),
                        first.width(),
                        anchorY,
                        0.0,
                        look.fallbackSkyModel(fade, size, lo, true),
                        chunkTier));
        if (anchorY - SKY_SEGMENT_HEIGHT / 2.0 > chunkFoot - 48.0) {
            final FallbackKey lowerKey =
                    new FallbackKey(first.edgeSeed(), first.yaw(), firstSlot, size, Layer.SKY, RISING_LOWER_SEGMENT_Y);
            out.put(
                    lowerKey,
                    new FallbackStrip(
                            lowerKey,
                            cx,
                            cz,
                            first.yaw(),
                            first.width(),
                            anchorY - SKY_SEGMENT_HEIGHT,
                            0.0,
                            look.fallbackSkyModel(fade, size, lo, false),
                            chunkTier));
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
                    segBottom + SKY_SEGMENT_HEIGHT / 2.0,
                    playerX,
                    playerZ,
                    prevChunkTiers,
                    true,
                    (fade, width, phase) -> look.fallbackSkyModel(fade, width, phase, top));
            emitUniformRuns(out, runs, spec);
        }
        if (look == Look.FIELD) {
            for (final int segBottom : skySnowSegments(playerY, minHeight, maxHeight)) {
                final boolean top = segBottom + SKY_SNOW_SEGMENT_HEIGHT >= maxHeight;
                final SimpleSpec snowSpec = new SimpleSpec(
                        Layer.SKY_SNOW,
                        segBottom,
                        segBottom + SKY_SNOW_SEGMENT_HEIGHT / 2.0,
                        playerX,
                        playerZ,
                        prevChunkTiers,
                        false,
                        (fade, width, phase) -> Look.fallbackSkySnowModel(fade.start(), width, phase, top));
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
            final FallbackKey key = new FallbackKey(
                    first.edgeSeed(),
                    first.yaw(),
                    Math.min(first.slot(), last.slot()),
                    size,
                    spec.layer(),
                    spec.segmentY());
            final String model = spec.modelFactory().model(fade, size, lo);
            out.put(
                    key,
                    new FallbackStrip(key, cx, cz, first.yaw(), first.width(), spec.anchorY(), 0.0, model, chunkTier));
            return;
        }
        if (size > 1) {
            final int mid = lo + size / 2;
            decomposeSimple(out, panels, runIndices, lo, mid, active, chunkTier, fade, spec);
            decomposeSimple(out, panels, runIndices, mid, hi, active, chunkTier, fade, spec);
        }
    }

    private record SimpleSpec(
            Layer layer,
            int segmentY,
            double anchorY,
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
        // Step in unit 1-block slots so corner stubs share the 8-block fade boundaries of adjacent full chunks.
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

    static void emitAlignedRun(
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
            if (ramped ? fade.visible() : chunkTier >= 0 && fade.visible()) {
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

    /** Splits panels into contiguous unit-spaced runs ordered along each display's local +X axis. */
    static List<List<Panel>> contiguousRuns(final Iterable<Panel> panels) {
        return contiguousRuns(panels, Set.of());
    }

    /** Splits panels into contiguous unit runs, keeping every non-unit or {@code isolated} panel in its own run. */
    static List<List<Panel>> contiguousRuns(final Iterable<Panel> panels, final Set<Panel> isolated) {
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
                final boolean single = Math.abs(panel.width() - 1.0) > 1e-4 || isolated.contains(panel);
                if (single) {
                    if (!current.isEmpty()) {
                        runs.add(current);
                        current = new ArrayList<>();
                    }
                    runs.add(List.of(panel));
                    continue;
                }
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
    interface ChunkEmitter {

        void emit(Panel[] panels, int[] runIndices, int chunkTier, Fade fade);
    }

    @FunctionalInterface
    private interface TierModelFactory {

        String model(Fade fade, int width, int phase);
    }

    /** Which fallback layer a strip belongs to. */
    enum Layer {
        GROUND,
        SKY,
        SKY_SNOW
    }

    private record EdgeKey(long edgeSeed, float yaw) {}

    record ChunkKey(long edgeSeed, float yaw, int chunk, Layer layer, int segmentY) {}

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
            double columnWidth,
            FieldAppearance appearance,
            Band.Range grounded,
            Band.Range sky) {}

    /** Stable identity of an unscaled shader-pack fallback strip. */
    record FallbackKey(long edgeSeed, float yaw, int firstSlot, int width, Layer layer, int segmentY) {}

    /**
     * An unscaled shader-pack fallback strip with its model centre height and slope, model and distance tier.
     * The slope is the blocks its edges rise per block along the display's transformation +X axis.
     */
    record FallbackStrip(
            FallbackKey key,
            double x,
            double z,
            float yaw,
            double columnWidth,
            double anchorY,
            double slope,
            String model,
            int tier) {}
}
