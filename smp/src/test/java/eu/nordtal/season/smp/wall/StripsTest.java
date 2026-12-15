package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StripsTest {

    @Test
    void consecutivePanelsMergeIntoEightColumnFieldStripsWithMatchingColumnOrder() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 300, 0, 300, 20, 0, 20)));
        final List<Panel> near = wall.near(150, 5, Band.reach(Look.FIELD));
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (final Panel p : near) {
            grounds.put(p, Band.Ground.flat(64 + (p.slot() & 3)));
        }
        final Map<Strips.FieldKey, Strips.FieldStrip> strips = Strips.fieldStrips(Look.FIELD, grounds, 64, false, -64);

        assertTrue(strips.size() < near.size() / 6, "expected 8-block strip reduction, got " + strips.size());
        int totalColumns = 0;
        for (final Strips.FieldStrip strip : strips.values()) {
            assertTrue(strip.width() >= 1 && strip.width() <= Strips.MAX_WIDTH);
            assertEquals(
                    "border/field_strip_" + strip.width(), strip.appearance().model());
            assertEquals(strip.width(), strip.appearance().tints().size());
            totalColumns += strip.width();
        }
        assertEquals(near.size(), totalColumns);
    }

    @Test
    void fieldStripColumnsOrderAlongItemDisplayLocalPositiveXAndSpanMinMaxRange() {
        final Panel p0 = new Panel(0.5, 0.03, 0f, 0, 42L, false, 1.0);
        final Panel p1 = new Panel(1.5, 0.03, 0f, 1, 42L, false, 1.0);
        final Panel p2 = new Panel(2.5, 0.03, 0f, 2, 42L, false, 1.0);
        final Band.Ground g0 = Band.Ground.flat(60);
        final Band.Ground g1 = Band.Ground.of(64, 68.0);
        final Band.Ground g2 = Band.Ground.flat(70);
        final Map<Panel, Band.Ground> grounds = Map.of(p0, g0, p1, g1, p2, g2);

        final Map<Strips.FieldKey, Strips.FieldStrip> strips = Strips.fieldStrips(Look.FIELD, grounds, 70, false, -64);
        assertEquals(1, strips.size());
        final Strips.FieldStrip strip = strips.values().iterator().next();
        assertEquals(1.5, strip.x(), 1e-9);
        assertEquals(0.03, strip.z(), 1e-9);
        assertEquals(
                List.of(Band.tint(g2), Band.tint(g1), Band.tint(g0)),
                strip.appearance().tints());
        assertEquals(
                Band.groundedRange(Look.FIELD, g0, 70, false).bottom(),
                strip.grounded().bottom());
        assertEquals(
                Band.groundedRange(Look.FIELD, g2, 70, false).top(),
                strip.grounded().top());
    }

    @Test
    void groundFallbackStripsShearAlongStraightGroundAndMeetAtEverySeam() {
        // A ramp rising half a block per column bends into a 6-block step inside the third chunk.
        final double[] tops = new double[24];
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < tops.length; i++) {
            tops[i] = i < 20 ? 64 + 0.5 * i : 80;
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 7L, false, 1.0), Band.Ground.of(60, tops[i]));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 12.0, 68, 5, 0, false, -64, 320, 0, Map.of());

        final Set<Integer> allowedWidths = Set.of(1, 2, 4, 8);
        for (final Strips.FallbackStrip fb : fallbacks.values()) {
            assertTrue(allowedWidths.contains(fb.key().width()));
            assertEquals(Strips.Layer.GROUND, fb.key().layer());
            assertTrue(fb.model().startsWith("border/field_fb_ground_d"), "unexpected model " + fb.model());
        }
        final Strips.FallbackStrip ramp = fallbacks.values().stream()
                .filter(fb -> fb.key().firstSlot() == 8)
                .findFirst()
                .orElseThrow();
        assertEquals(8, ramp.key().width(), "a straight ramp is one strip");
        assertEquals(0.5, ramp.slope(), 1e-9);
        assertEquals(69.75, ramp.anchorY(), 1e-9);
        assertTrue(
                fallbacks.values().stream()
                        .anyMatch(fb -> fb.key().firstSlot() >= 16 && fb.key().width() < 8),
                "the bend splits its chunk: " + fallbacks.values());
        for (int seam = 1; seam < tops.length; seam++) {
            final double expected = (tops[seam - 1] + tops[seam]) * 0.5;
            for (final Strips.FallbackStrip fb : fallbacks.values()) {
                final int first = fb.key().firstSlot();
                final int last = first + fb.key().width();
                if (seam == first || seam == last) {
                    assertEquals(expected, groundTopAt(fb, seam), 1e-9, "strip end at seam " + seam);
                } else if (seam > first && seam < last) {
                    assertEquals(expected, groundTopAt(fb, seam), 0.25, "strip inside seam " + seam);
                }
            }
        }
    }

    /** The ground top a sheared Overworld strip at yaw 0 draws at world {@code x}. */
    private static double groundTopAt(final Strips.FallbackStrip fb, final double x) {
        return fb.anchorY() + Look.FIELD.anchorBelowGround() + fb.slope() * (x - fb.x());
    }

    @Test
    void straightEdgeWalkChangesAtMostTwelveFallbackKeysPerBlockStep() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 400, 0, 400, 400, 0, 400)));
        Set<Strips.FallbackKey> prevKeys = null;
        for (int step = 0; step < 20; step++) {
            final double px = 150.5 + step;
            final double pz = 4.0;
            final Map<Panel, Band.Ground> grounds = new HashMap<>();
            for (final Panel p : wall.near(px, pz, Band.reach(Look.FIELD))) {
                grounds.put(p, Band.Ground.flat(64));
            }
            final Map<Strips.FallbackKey, Strips.FallbackStrip> current =
                    Strips.fallbackStrips(Look.FIELD, grounds, px, 64, pz, 0, false, -64, 320, 0, Map.of());
            if (prevKeys != null) {
                final Set<Strips.FallbackKey> added = new HashSet<>(current.keySet());
                added.removeAll(prevKeys);
                final Set<Strips.FallbackKey> removed = new HashSet<>(prevKeys);
                removed.removeAll(current.keySet());
                assertTrue(
                        added.size() <= 12 && removed.size() <= 12,
                        "step " + step + " added/removed too many strips: +" + added.size() + " -" + removed.size());
                final long interiorAdded = added.stream()
                        .filter(k -> {
                            final Strips.FallbackStrip s = current.get(k);
                            final double d = Math.hypot(s.x() - px, s.z() - pz);
                            return d > 40.0 && d < 85.0;
                        })
                        .count();
                assertEquals(0, interiorAdded, "interior chunks gain no keys on step " + step);
            }
            prevKeys = current.keySet();
        }
    }

    @Test
    void standingHighAboveGroundNeverFollowsPlayerInAnyDimension() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 9L, false, 1.0), Band.Ground.flat(40));
        }
        for (final Look look : List.of(Look.FIELD, Look.NETHER, Look.END)) {
            final var low = Strips.fallbackStrips(look, grounds, 2.0, 40.0, 5.0, 0, false, -64, 320, 0, Map.of());
            final var high = Strips.fallbackStrips(look, grounds, 2.0, 80.0, 5.0, 0, false, -64, 320, 0, Map.of());
            assertEquals(low, high, look + " grounded fallback must be invariant to player elevation");
        }
    }

    @Test
    void netherGroundFallbacksBridgeShelfStepsWithoutLiftingAnchorAndEndSuppressesDeepVoid() {
        final Map<Panel, Band.Ground> netherGrounds = new HashMap<>();
        // Shelf at y=70 beside chasm at y=58 (12-block drop needs 16-block bridging extension, chasm stays at y=58).
        netherGrounds.put(new Panel(0.5, 0.03, 0f, 0, 15L, false, 1.0), Band.Ground.flat(70));
        netherGrounds.put(new Panel(1.5, 0.03, 0f, 1, 15L, false, 1.0), Band.Ground.flat(58));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> nether =
                Strips.fallbackStrips(Look.NETHER, netherGrounds, 1.0, 70.0, 5.0, 0, false, 0, 256, 0, Map.of());
        assertEquals(1, nether.size(), "shelf and chasm share one strip sloping from y=70 down to y=58");
        final Strips.FallbackStrip bridge = nether.values().iterator().next();
        assertEquals(53.0, bridge.anchorY(), 1e-9, "the strip centre sits at the seam y=64, not at player height");
        assertEquals(-6.0, bridge.slope(), 1e-9);
        assertTrue(
                bridge.model().startsWith("border/nether_fb_ground_d16_"),
                "the shelf end must extend down 16 more blocks to reach below the chasm: " + bridge.model());

        final Map<Panel, Band.Ground> endGrounds = new HashMap<>();
        endGrounds.put(new Panel(0.5, 0.03, 0f, 0, 16L, false, 1.0), Band.Ground.flat(-36));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> end =
                Strips.fallbackStrips(Look.END, endGrounds, 0.5, -36.0, 5.0, 0, false, 0, 256, 0, Map.of());
        assertTrue(end.isEmpty(), "End ground fallback below y=-32 must be suppressed");

        endGrounds.put(new Panel(0.5, 0.03, 0f, 0, 16L, false, 1.0), Band.Ground.flat(-20));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> shelf =
                Strips.fallbackStrips(Look.END, endGrounds, 0.5, -20.0, 5.0, 0, false, 0, 256, 0, Map.of());
        assertEquals(1, shelf.size(), "an End island edge down to y=-20 keeps its fallback");
    }

    @Test
    void distanceTierHysteresisPreventsFlickerAndHidesBeyondReach() {
        assertEquals(0, Strips.tierForDistance(10.0, -1));
        assertEquals(0, Strips.tierForDistance(17.0, 0));
        assertEquals(1, Strips.tierForDistance(18.0, 0));
        assertEquals(1, Strips.tierForDistance(15.0, 1));
        assertEquals(0, Strips.tierForDistance(14.0, 1));
        assertEquals(7, Strips.tierForDistance(114.0, -1));
        assertEquals(-1, Strips.tierForDistance(124.0, -1));
    }

    @Test
    void flightFallbackEmitsWorldAnchoredNinetySixBlockSegmentsWithTopFadeAndWorldAnchoredSkySnow() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 11L, false, 1.0), Band.Ground.flat(64));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> full =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, 1.0, false, -64, 320, 2, Map.of());
        final List<Strips.FallbackStrip> skySnowAt260 = full.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY_SNOW)
                .toList();
        assertFalse(skySnowAt260.isEmpty());
        assertTrue(skySnowAt260.stream()
                .allMatch(fb -> Math.abs(fb.anchorY() - (fb.key().segmentY() + 16.0)) < 1e-9));
        assertTrue(skySnowAt260.stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_snow_top_8")));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_top_t0_8")));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_t0_8")));

        final Map<Strips.FallbackKey, Strips.FallbackStrip> higher =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 268.0, 5.0, 1.0, false, -64, 320, 2, Map.of());
        for (final Strips.FallbackStrip snow : skySnowAt260) {
            final Strips.FallbackStrip matching = higher.get(snow.key());
            if (matching != null) {
                assertEquals(
                        snow.anchorY(),
                        matching.anchorY(),
                        1e-9,
                        "flight snow must stay world-anchored across player Y");
            }
        }

        final Map<Strips.FallbackKey, Strips.FallbackStrip> singleSegment =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, 1.0, false, -64, 320, 1, Map.of());
        final List<String> skyModels = singleSegment.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY)
                .map(Strips.FallbackStrip::model)
                .toList();
        assertEquals(List.of("border/field_fb_sky_top_t0_8"), skyModels);
    }

    @Test
    void takeOffGlidesRisingFallbackCurtainFromGroundToSkyWithoutOverlapOrEmptyFrame() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 24, 0, 24, 20, 0, 20)));
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (final Panel panel : wall.near(4.0, 5.0, 12.0)) {
            grounds.put(panel, Band.Ground.flat(64));
        }
        double lastAnchor = Double.NEGATIVE_INFINITY;
        int lastState = -1;
        for (int tick = 0; tick <= Band.STRETCH_TICKS; tick++) {
            final double stretched = tick / (double) Band.STRETCH_TICKS;
            final Map<Strips.FallbackKey, Strips.FallbackStrip> strips =
                    Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 66.0, 5.0, stretched, false, -64, 320, 3, Map.of());
            assertFalse(strips.isEmpty(), "take-off must never produce an empty fallback frame at " + stretched);
            final boolean ground = strips.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.GROUND);
            final boolean sky = strips.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.SKY);
            assertTrue(ground ^ sky, "exactly one fallback layer must show at stretch " + stretched);
            final int state = Strips.fadeState(stretched);
            assertTrue(state >= lastState && state - lastState <= 1, "rise state moves smoothly at " + stretched);
            lastState = state;
            if (tick > 0 && tick < Band.STRETCH_TICKS) {
                final double risingAnchor = strips.values().stream()
                        .filter(s -> s.key().segmentY() == Strips.RISING_SEGMENT_Y)
                        .mapToDouble(Strips.FallbackStrip::anchorY)
                        .findFirst()
                        .orElseThrow();
                assertTrue(risingAnchor >= lastAnchor, "rising anchor must climb monotonically at " + stretched);
                final boolean hasSnow = strips.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.SKY_SNOW);
                assertTrue(hasSnow, "take-off must keep snowfall visible without dropout at stretched=" + stretched);
                if (tick == 1) {
                    assertTrue(
                            risingAnchor + 48.0 <= 64.0 + 22.0,
                            "tick 1 rising top must start near ground top, was " + (risingAnchor + 48.0));
                }
                lastAnchor = risingAnchor;
            }
        }
        assertEquals(0, Strips.fadeState(0));
        assertEquals(Strips.RISE_STEPS, Strips.fadeState(1.0));

        // Mid and far chunks (e.g. 75 blocks away) stay visible on every take-off tick instead of vanishing.
        for (final double dist : new double[] {20.0, 45.0, 75.0}) {
            for (int tick = 0; tick <= Band.STRETCH_TICKS; tick++) {
                final double stretched = tick / (double) Band.STRETCH_TICKS;
                final var farStrips = Strips.fallbackStrips(
                        Look.FIELD, grounds, 4.0, 66.0, dist, stretched, false, -64, 320, 3, Map.of());
                assertFalse(farStrips.isEmpty(), "wall vanished at dist=" + dist + " stretched=" + stretched);
            }
        }
    }

    @Test
    void risingTakeOffFallbackPreservesTerrainSlopeWithoutFlatPlateaus() {
        final Map<Panel, Band.Ground> rampGrounds = new HashMap<>();
        for (int i = 0; i < 24; i++) {
            rampGrounds.put(new Panel(i + 0.5, 0.03, 0f, i, 77L, false, 1.0), Band.Ground.of(60, 64 + 0.5 * i));
        }
        final var risingRamp =
                Strips.fallbackStrips(Look.FIELD, rampGrounds, 12.0, 68.0, 5.0, 0.1, false, -64, 320, 3, Map.of());
        final Strips.FallbackStrip risingTop = risingRamp.values().stream()
                .filter(s -> s.key().layer() == Strips.Layer.SKY
                        && s.key().segmentY() == Strips.RISING_SEGMENT_Y
                        && s.key().firstSlot() == 8)
                .findFirst()
                .orElseThrow();
        assertEquals(8, risingTop.key().width(), "straight ramp rises as one sheared strip");
        assertEquals(0.5, risingTop.slope(), 1e-9, "rising strip keeps exact ground slope");
    }

    @Test
    void groundFallbacksHonorPrecomputedCornerSeamDeltasAtRunEndpoints() {
        final Wall square = new Wall(List.of(WallTest.area(0, 0, 20, 0, 20, 20, 0, 20)));
        final List<Panel> nearCorner = square.near(20, 0, 18);
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        final java.util.function.Function<Panel, Grounds.Surface> hill =
                p -> new Grounds.Surface(Math.abs(p.yaw()) < 45f ? 64 : 68, Math.abs(p.yaw()) < 45f ? 64 : 68);
        for (final Panel panel : nearCorner) {
            grounds.put(panel, Grounds.shapeWithSeams(panel, nearCorner, hill));
        }
        final var fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 15.0, 66.0, 5.0, 0.0, false, -64, 320, 0, Map.of());
        final List<Strips.FallbackStrip> atCorner = fallbacks.values().stream()
                .filter(fb -> Math.hypot(fb.x() - 20.0, fb.z() - 0.0) < 0.8)
                .toList();
        assertEquals(2, atCorner.size(), "expected two orthogonal corner strips: " + atCorner);
        final double h0 = topAt(atCorner.get(0), 20.0 - Wall.INSET, Wall.INSET);
        final double h1 = topAt(atCorner.get(1), 20.0 - Wall.INSET, Wall.INSET);
        assertEquals(h0, h1, 0.26, "orthogonal fallback strips must meet continuously at the corner vertex");
    }

    private static double topAt(final Strips.FallbackStrip fb, final double x, final double z) {
        final double rad = Math.toRadians(fb.yaw());
        final double dx = -Math.cos(rad);
        final double dz = -Math.sin(rad);
        final double along = (x - fb.x()) * dx + (z - fb.z()) * dz;
        return fb.anchorY() + Look.FIELD.anchorBelowGround() - fb.slope() * along;
    }

    @Test
    void cornerStubSharesEightBlockFadeBoundariesAndDeepCaveEmitsNonOverlappingBand() {
        // Narrow corner stub at slot 8 (width 0.25) next to unit panels at slots 9..15 must use 1-block slot spacing.
        final Panel stub = new Panel(8.125, 0.03, 0f, 8, 91L, false, 0.25);
        final Panel unit = new Panel(8.5, 0.03, 0f, 8, 91L, false, 1.0);
        final var stubFb = Strips.fallbackStrips(
                        Look.FIELD, Map.of(stub, Band.Ground.flat(64)), 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        final var unitFb = Strips.fallbackStrips(
                        Look.FIELD, Map.of(unit, Band.Ground.flat(64)), 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        assertEquals(unitFb.model(), stubFb.model(), "narrow corner stub must share the adjacent chunk fade ramp");

        // Deep underground player at y=0 under y=80 surface gets a separate non-overlapping cave band at segment 1.
        final Map<Panel, Band.Ground> surface = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            surface.put(new Panel(i + 0.5, 0.03, 0f, i, 92L, false, 1.0), Band.Ground.flat(80));
        }
        final var deep = Strips.fallbackStrips(Look.FIELD, surface, 4.0, 0.0, 5.0, 0, true, -64, 320, 0, Map.of());
        assertEquals(2, deep.size(), "deep cave emits surface band plus non-overlapping cave band");
        assertTrue(deep.keySet().stream().anyMatch(k -> k.segmentY() == 0));
        assertTrue(deep.keySet().stream().anyMatch(k -> k.segmentY() == GroundFallbacks.CAVE_SEGMENT_Y));
    }

    @Test
    void isolatedPanelUsesThePhaseAndRampOfItsWallChunk() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 24, 0, 24, 20, 0, 20)));
        final Band.Ground ground = Band.Ground.flat(64);
        final Map<Panel, Band.Ground> chunk = new HashMap<>();
        for (final Panel panel : wall.near(12.0, 0.0, 4.0)) {
            chunk.put(panel, ground);
        }
        final Panel panel =
                chunk.keySet().stream().filter(p -> p.slot() == 8).findFirst().orElseThrow();

        final var full = Strips.fallbackStrips(Look.FIELD, chunk, 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of());
        final var isolated = Strips.fallbackStrips(
                Look.FIELD, Map.of(panel, ground), 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of());
        assertEquals(1, full.size());
        assertEquals(
                "border/field_fb_ground_d10_r0_1_8_m",
                full.values().iterator().next().model());
        assertEquals(1, isolated.size());
        assertEquals(
                "border/field_fb_ground_d10_r0_1_1_p7_m",
                isolated.values().iterator().next().model());
    }

    @Test
    void uvPhaseDirectionMatchesWorldTangentOnSplitChunks() {
        final Map<Panel, Band.Ground> yaw0 = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            yaw0.put(new Panel(i + 0.5, 0.03, 0f, i, 31L, false, 1.0), Band.Ground.flat(64));
        }
        for (int i = 4; i < 8; i++) {
            yaw0.put(new Panel(i + 0.5, 0.03, 0f, i, 31L, false, 1.0), Band.Ground.flat(70));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> split0 =
                Strips.fallbackStrips(Look.FIELD, yaw0, 4.0, 65.0, 5.0, 0, false, -64, 320, 0, Map.of());
        assertTrue(split0.size() > 1, "the step splits the chunk");
        // At yaw 0 the display's +X runs towards lower slots, so the last slot of a piece sets its phase.
        for (final Strips.FallbackStrip fb : split0.values()) {
            assertPhase(fb, Strips.MAX_WIDTH - fb.key().firstSlot() - fb.key().width());
        }

        final Map<Panel, Band.Ground> yaw180 = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            yaw180.put(new Panel(i + 0.5, 0.03, 180f, i, 32L, true, 1.0), Band.Ground.flat(64));
        }
        for (int i = 4; i < 8; i++) {
            yaw180.put(new Panel(i + 0.5, 0.03, 180f, i, 32L, true, 1.0), Band.Ground.flat(70));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> split180 =
                Strips.fallbackStrips(Look.FIELD, yaw180, 4.0, 65.0, 5.0, 0, false, -64, 320, 0, Map.of());
        assertTrue(split180.size() > 1, "the step splits the chunk");
        for (final Strips.FallbackStrip fb : split180.values()) {
            assertPhase(fb, fb.key().firstSlot());
        }
    }

    private static void assertPhase(final Strips.FallbackStrip fb, final int phase) {
        final String suffix = "_" + fb.key().width() + (phase > 0 ? "_p" + phase : "");
        assertTrue(
                fb.model().endsWith(suffix) || fb.model().endsWith(suffix + "_m"),
                "slots " + fb.key().firstSlot() + " width " + fb.key().width() + " need phase " + phase + ": "
                        + fb.model());
    }

    @Test
    void allThreeDimensionsRampSmoothlyToOuterBoundaryWithoutSkippingTiers() {
        for (final Look look : List.of(Look.FIELD, Look.NETHER, Look.END)) {
            final Map<Panel, Band.Ground> grounds = new HashMap<>();
            for (int i = 0; i < 128; i++) {
                grounds.put(new Panel(i + 0.5, 0.03, 180f, i, 55L, true, 1.0), Band.Ground.flat(64));
            }
            final var ground = Strips.fallbackStrips(look, grounds, 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of());
            assertTrue(
                    ground.values().stream().anyMatch(fb -> fb.model().contains("_r7_8_")),
                    look + " outer chunk must ramp cleanly to zero via r7_8");
            assertTrue(
                    ground.values().stream()
                            .noneMatch(fb -> fb.model().matches(".*_r(\\d+)_(\\d+)_.*")
                                    && Math.abs(Integer.parseInt(fb.model().replaceAll(".*_r(\\d+)_(\\d+)_.*", "$2"))
                                                    - Integer.parseInt(
                                                            fb.model().replaceAll(".*_r(\\d+)_(\\d+)_.*", "$1")))
                                            > 1),
                    look + " 8-block chunks must never skip a tier");
        }
    }

    @Test
    void overworldWidthEightChunksSelectAlphaRampsSlopingDownAwayFromPlayer() {
        final Map<Panel, Band.Ground> yaw0Right = new HashMap<>();
        for (int i = 8; i < 16; i++) {
            yaw0Right.put(new Panel(i + 0.5, 0.03, 0f, i, 41L, false, 1.0), Band.Ground.flat(64));
        }
        final Strips.FallbackStrip rightGround = Strips.fallbackStrips(
                        Look.FIELD, yaw0Right, 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        assertEquals("border/field_fb_ground_d10_r0_1_8_m", rightGround.model());

        final Strips.FallbackStrip rightSky = Strips.fallbackStrips(
                        Look.FIELD, yaw0Right, 0.0, 260.0, 5.0, 1.0, false, -64, 320, 2, Map.of())
                .values()
                .stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY && fb.model().contains("_sky_top_"))
                .findFirst()
                .orElseThrow();
        assertEquals("border/field_fb_sky_top_r0_1_8_m", rightSky.model());

        final Map<Panel, Band.Ground> yaw180Right = new HashMap<>();
        for (int i = 8; i < 16; i++) {
            yaw180Right.put(new Panel(i + 0.5, 0.03, 180f, i, 42L, true, 1.0), Band.Ground.flat(64));
        }
        final Strips.FallbackStrip yaw180Ground = Strips.fallbackStrips(
                        Look.FIELD, yaw180Right, 0.0, 64.0, 5.0, 0, false, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        assertEquals("border/field_fb_ground_d10_r0_1_8", yaw180Ground.model());
    }

    @Test
    void skySnowKeepsItsHeightUntilTheParticleReachEndsAndSoftensAtOuterTiers() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 72; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 44L, false, 1.0), Band.Ground.flat(64));
        }
        final List<Strips.FallbackStrip> snow = Strips.fallbackStrips(
                        Look.FIELD, grounds, 0.0, 200.0, 5.0, 1.0, false, -64, 320, 2, Map.of())
                .values()
                .stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY_SNOW)
                .toList();
        assertTrue(snow.stream().anyMatch(fb -> fb.tier() == 0 && fb.model().equals("border/field_fb_sky_snow_8")));
        assertTrue(
                snow.stream().anyMatch(fb -> fb.tier() >= 3 && fb.model().equals("border/field_fb_sky_snow_far_8")),
                "outer sky snow tiers must soften via sky_snow_far: " + snow);
        assertTrue(snow.stream().noneMatch(fb -> fb.tier() > 4), "no sky snow beyond tier 4");
    }

    @Test
    void chunkLevelTierHysteresisKeepsOneUniformTierAcrossSplitSubStrips() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            grounds.put(new Panel(13.5 + i, 0.03, 0f, i, 34L, false, 1.0), Band.Ground.flat(64));
        }
        for (int i = 4; i < 8; i++) {
            grounds.put(new Panel(13.5 + i, 0.03, 0f, i, 34L, false, 1.0), Band.Ground.flat(70));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fresh =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 65.0, 0.0, 0, false, -64, 320, 0, Map.of());
        assertTrue(fresh.size() > 1, "the step splits the chunk");
        assertTrue(fresh.values().stream().allMatch(fb -> fb.tier() == 1));

        final Map<Strips.FallbackKey, Integer> prev =
                Map.of(fresh.keySet().iterator().next(), 0);
        final Map<Strips.FallbackKey, Strips.FallbackStrip> held =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 65.0, 0.0, 0, false, -64, 320, 0, prev);
        assertEquals(fresh.keySet(), held.keySet());
        assertTrue(held.values().stream().allMatch(fb -> fb.tier() == 0));
    }
}
