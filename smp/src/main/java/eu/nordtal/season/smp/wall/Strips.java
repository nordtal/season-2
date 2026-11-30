package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Groups consecutive edge panels into multi-block field strips and unscaled shader-pack fallback strips.
 * Column order follows the item display's local +X axis along {@code (-cos(yaw), -sin(yaw))}.
 */
final class Strips {

    /** Maximum columns in one field strip or fallback strip. */
    static final int MAX_WIDTH = 8;

    /** Height in blocks of one world-anchored flight fallback segment (3 stacked 32-block tiles at scale 32). */
    static final int SKY_SEGMENT_HEIGHT = 96;

    /** Vertical reach below the player's feet for flight fallback segments, in blocks. */
    static final int SKY_BELOW = 64;

    /** Vertical reach above the player's feet for flight fallback segments, in blocks. */
    static final int SKY_ABOVE = 64;

    /** Horizontal distance beyond which ground fallback strips quantize height to 2-block steps. */
    static final double FAR_QUANTIZE_DISTANCE = 32.0;

    /** Horizontal distance beyond which ground fallback strips drop particle overlays. */
    static final double FAR_PARTICLE_DISTANCE = 48.0;

    private static final double MIN_SPACING = 0.99;
    private static final double MAX_SPACING = 1.01;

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

    /** Builds unscaled fallback strips for walking, floating bands and world-anchored 96-block flight segments. */
    static Map<FallbackKey, FallbackStrip> fallbackStrips(
            final Look look,
            final Map<Panel, Band.Ground> panels,
            final double playerX,
            final double playerY,
            final double playerZ,
            final boolean skyward,
            final double stretched,
            final int minHeight,
            final int maxHeight) {
        final Map<FallbackKey, FallbackStrip> result = new LinkedHashMap<>();
        final List<List<Panel>> runs = contiguousRuns(panels.keySet());
        if (skyward || stretched > 0.05) {
            addSkyFallbacks(result, look, runs, playerY, stretched, minHeight, maxHeight);
            return result;
        }
        addGroundFallbacks(result, look, runs, panels, playerX, playerY, playerZ);
        if (look != Look.NETHER) {
            addFloatFallbacks(result, look, runs, panels, playerX, playerY, playerZ);
        }
        return result;
    }

    /** Number of flight segments revealed at {@code stretched} in {@code [0, 1]} for a player at {@code playerY}. */
    static int skyRevealCount(final double playerY, final double stretched, final int minHeight, final int maxHeight) {
        final List<Integer> segments = skySegments(playerY, minHeight, maxHeight);
        if (segments.isEmpty() || stretched <= 0.05) {
            return 0;
        }
        return Math.clamp((int) Math.ceil(segments.size() * stretched), 1, segments.size());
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
        final double cx = (first.x() + last.x()) * 0.5;
        final double cz = (first.z() + last.z()) * 0.5;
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
        final FieldAppearance appearance = new FieldAppearance(look.stripModel(width), List.copyOf(tints));
        return new FieldStrip(
                key,
                cx,
                cz,
                first.yaw(),
                width,
                appearance,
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
            final double playerZ) {
        for (final List<Panel> run : runs) {
            int start = 0;
            while (start < run.size()) {
                final Panel first = run.get(start);
                final boolean far = first.distance(playerX, playerZ) > FAR_PARTICLE_DISTANCE;
                final int anchorY = groundAnchorY(
                        look, grounds.getOrDefault(first, Band.Ground.UNKNOWN), first, playerX, playerY, playerZ);
                int end = start + 1;
                while (end < run.size()) {
                    final Panel next = run.get(end);
                    if ((next.distance(playerX, playerZ) > FAR_PARTICLE_DISTANCE) != far
                            || groundAnchorY(
                                            look,
                                            grounds.getOrDefault(next, Band.Ground.UNKNOWN),
                                            next,
                                            playerX,
                                            playerY,
                                            playerZ)
                                    != anchorY) {
                        break;
                    }
                    end++;
                }
                emitPowerOfTwo(
                        out,
                        run.subList(start, end),
                        Layer.GROUND,
                        0,
                        anchorY,
                        width -> look.fallbackGroundModel(width, far));
                start = end;
            }
        }
    }

    private static void addFloatFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final Map<Panel, Band.Ground> grounds,
            final double playerX,
            final double playerY,
            final double playerZ) {
        final int anchorY = (int) Math.floor(playerY) + 2;
        for (final List<Panel> run : runs) {
            int start = 0;
            while (start < run.size()) {
                if (!needsFloat(
                        grounds.getOrDefault(run.get(start), Band.Ground.UNKNOWN),
                        run.get(start),
                        playerX,
                        playerY,
                        playerZ)) {
                    start++;
                    continue;
                }
                int end = start + 1;
                while (end < run.size()
                        && needsFloat(
                                grounds.getOrDefault(run.get(end), Band.Ground.UNKNOWN),
                                run.get(end),
                                playerX,
                                playerY,
                                playerZ)) {
                    end++;
                }
                emitPowerOfTwo(out, run.subList(start, end), Layer.FLOAT, 0, anchorY, look::fallbackFloatModel);
                start = end;
            }
        }
    }

    private static void addSkyFallbacks(
            final Map<FallbackKey, FallbackStrip> out,
            final Look look,
            final List<List<Panel>> runs,
            final double playerY,
            final double stretched,
            final int minHeight,
            final int maxHeight) {
        final List<Integer> segments = skySegments(playerY, minHeight, maxHeight);
        if (segments.isEmpty()) {
            return;
        }
        final int reveal = Math.clamp((int) Math.ceil(segments.size() * Math.max(0.01, stretched)), 1, segments.size());
        for (int i = 0; i < reveal; i++) {
            final int segBottom = segments.get(i);
            final boolean top = segBottom + SKY_SEGMENT_HEIGHT >= maxHeight;
            final int anchorY = segBottom + SKY_SEGMENT_HEIGHT / 2;
            for (final List<Panel> run : runs) {
                emitPowerOfTwo(out, run, Layer.SKY, segBottom, anchorY, width -> look.fallbackSkyModel(width, top));
            }
        }
    }

    /** World-anchored 96-block segment bottoms intersecting {@code [playerY - SKY_BELOW, playerY + SKY_ABOVE]}. */
    static List<Integer> skySegments(final double playerY, final int minHeight, final int maxHeight) {
        final List<Integer> segments = new ArrayList<>();
        final double lo = playerY - SKY_BELOW;
        final double hi = playerY + SKY_ABOVE;
        for (int segBottom = minHeight; segBottom < maxHeight; segBottom += SKY_SEGMENT_HEIGHT) {
            final int segTop = segBottom + SKY_SEGMENT_HEIGHT;
            if (segTop >= lo && segBottom <= hi) {
                segments.add(segBottom);
            }
        }
        return segments;
    }

    private static void emitPowerOfTwo(
            final Map<FallbackKey, FallbackStrip> out,
            final List<Panel> run,
            final Layer layer,
            final int segmentY,
            final int anchorY,
            final IntFunction<String> modelForWidth) {
        int idx = 0;
        while (idx < run.size()) {
            final int rem = run.size() - idx;
            final int width = rem >= 8 ? 8 : rem >= 4 ? 4 : rem >= 2 ? 2 : 1;
            final List<Panel> slice = run.subList(idx, idx + width);
            final Panel first = slice.getFirst();
            final Panel last = slice.getLast();
            final double cx = (first.x() + last.x()) * 0.5;
            final double cz = (first.z() + last.z()) * 0.5;
            final FallbackKey key =
                    new FallbackKey(first.edgeSeed(), first.yaw(), first.slot(), width, layer, segmentY);
            out.put(key, new FallbackStrip(key, cx, cz, first.yaw(), anchorY, modelForWidth.apply(width)));
            idx += width;
        }
    }

    private static int groundAnchorY(
            final Look look,
            final Band.Ground ground,
            final Panel panel,
            final double playerX,
            final double playerY,
            final double playerZ) {
        final double dist = panel.distance(playerX, playerZ);
        final int floorFeet = (int) Math.floor(playerY);
        int raw;
        if (ground.equals(Band.Ground.UNKNOWN)) {
            raw = look == Look.NETHER ? floorFeet + 1 : floorFeet + 2;
        } else if (look == Look.NETHER) {
            raw = ground.foot() + 1;
        } else if (playerY < ground.foot() - 2.0 && dist <= Band.CAVE_FAR) {
            raw = floorFeet + 2;
        } else {
            final int seamUp = (int) Math.ceil(Math.max(0, Math.max(ground.left(), ground.right())) * 0.5);
            raw = ground.foot() + ground.rise() + seamUp + 2;
        }
        if (dist > FAR_QUANTIZE_DISTANCE) {
            raw = Math.floorDiv(raw, 2) * 2;
        }
        // Overworld and End ground models place their 32-block body top at model y=16 (+8 above entity center).
        return look == Look.NETHER ? raw : raw - 8;
    }

    private static boolean needsFloat(
            final Band.Ground ground,
            final Panel panel,
            final double playerX,
            final double playerY,
            final double playerZ) {
        return !ground.equals(Band.Ground.UNKNOWN)
                && playerY > ground.foot() + Band.FLOAT_START
                && panel.distance(playerX, playerZ) <= Band.FLOAT_FAR;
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
            final float yaw = entry.getKey().yaw();
            final double rad = Math.toRadians(yaw);
            final double dirX = -Math.cos(rad);
            final double dirZ = -Math.sin(rad);
            final List<Panel> sorted = entry.getValue();
            sorted.sort(Comparator.comparingDouble(p -> p.x() * dirX + p.z() * dirZ));
            List<Panel> current = new ArrayList<>();
            for (final Panel panel : sorted) {
                if (current.isEmpty()) {
                    current.add(panel);
                    continue;
                }
                final Panel prev = current.getLast();
                final double dist = panel.distance(prev.x(), prev.z());
                if (Math.abs(panel.slot() - prev.slot()) == 1 && dist >= MIN_SPACING && dist <= MAX_SPACING) {
                    current.add(panel);
                } else {
                    runs.add(current);
                    current = new ArrayList<>();
                    current.add(panel);
                }
            }
            if (!current.isEmpty()) {
                runs.add(current);
            }
        }
        return runs;
    }

    /** Which fallback layer a strip belongs to. */
    enum Layer {
        GROUND,
        FLOAT,
        SKY
    }

    private record EdgeKey(long edgeSeed, float yaw) {}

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

    /** One unscaled shader-pack fallback strip (constant scale 16x16x1). */
    record FallbackStrip(FallbackKey key, double x, double z, float yaw, int anchorY, String model) {}
}
