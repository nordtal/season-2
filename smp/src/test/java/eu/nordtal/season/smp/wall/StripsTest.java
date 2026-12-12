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
            grounds.put(p, new Band.Ground(64 + (p.slot() & 3), 0));
        }
        final Map<Strips.FieldKey, Strips.FieldStrip> strips =
                Strips.fieldStrips(Look.FIELD, grounds, 150, 64, 5, -64, 320);

        // Two long edges (z=0 and z=20) around 273 panels each collapse to ~35 strips per edge.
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
        // Yaw 0: display local +X points along (-1, 0), so column 0 is at highest X.
        final Panel p0 = new Panel(0.5, 0.03, 0f, 0, 42L, false, 1.0);
        final Panel p1 = new Panel(1.5, 0.03, 0f, 1, 42L, false, 1.0);
        final Panel p2 = new Panel(2.5, 0.03, 0f, 2, 42L, false, 1.0);
        final Band.Ground g0 = new Band.Ground(60, 0);
        final Band.Ground g1 = new Band.Ground(64, 4);
        final Band.Ground g2 = new Band.Ground(70, 0);
        final Map<Panel, Band.Ground> grounds = Map.of(p0, g0, p1, g1, p2, g2);

        final Map<Strips.FieldKey, Strips.FieldStrip> strips =
                Strips.fieldStrips(Look.FIELD, grounds, 1.5, 70, 5, -64, 320);
        assertEquals(1, strips.size());
        final Strips.FieldStrip strip = strips.values().iterator().next();
        assertEquals(1.5, strip.x(), 1e-9);
        assertEquals(0.03, strip.z(), 1e-9);
        assertEquals(
                List.of(Band.tint(g2), Band.tint(g1), Band.tint(g0)),
                strip.appearance().tints());
        assertEquals(
                Band.groundedRange(Look.FIELD, g0, 70, p0.distance(1.5, 5)).bottom(),
                strip.grounded().bottom());
        assertEquals(
                Band.groundedRange(Look.FIELD, g2, 70, p2.distance(1.5, 5)).top(),
                strip.grounded().top());
    }

    @Test
    void groundFallbackStripsDecomposeIntoAlignedWidthsAndSplitOnHeightChanges() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 10; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 7L, false, 1.0), new Band.Ground(64, 0));
        }
        for (int i = 10; i < 13; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 7L, false, 1.0), new Band.Ground(68, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 6.5, 68, 5, false, 0, true, -64, 320, 0, Map.of());

        final Set<Integer> allowedWidths = Set.of(1, 2, 4, 8);
        assertEquals(4, fallbacks.size());
        for (final Strips.FallbackStrip fb : fallbacks.values()) {
            assertTrue(allowedWidths.contains(fb.key().width()));
            assertEquals(Strips.Layer.GROUND, fb.key().layer());
            assertTrue(fb.model().startsWith("border/field_fb_ground_d6_t"), "unexpected model " + fb.model());
        }
    }

    @Test
    void straightEdgeWalkChangesAtMostFourFallbackKeysPerBlockStep() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 400, 0, 400, 400, 0, 400)));
        Set<Strips.FallbackKey> prevKeys = null;
        for (int step = 0; step < 20; step++) {
            final double px = 150.5 + step;
            final double pz = 4.0;
            final Map<Panel, Band.Ground> grounds = new HashMap<>();
            for (final Panel p : wall.near(px, pz, Band.reach(Look.FIELD))) {
                grounds.put(p, new Band.Ground(64, 0));
            }
            final Map<Strips.FallbackKey, Strips.FallbackStrip> current =
                    Strips.fallbackStrips(Look.FIELD, grounds, px, 64, pz, false, 0, true, -64, 320, 0, Map.of());
            if (prevKeys != null) {
                final Set<Strips.FallbackKey> added = new HashSet<>(current.keySet());
                added.removeAll(prevKeys);
                final Set<Strips.FallbackKey> removed = new HashSet<>(prevKeys);
                removed.removeAll(current.keySet());
                // Interior chunks beyond the steep zone keep their keys while the viewer walks.
                assertTrue(
                        added.size() <= 12 && removed.size() <= 12,
                        "step " + step + " added too many strips or removed too many strips: +" + added.size() + " -"
                                + removed.size());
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
    void hillsSpawnUnstretchedFloatingFallbackWhileNetherHasNoFloatingLayer() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 9L, false, 1.0), new Band.Ground(40, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> overworld =
                Strips.fallbackStrips(Look.FIELD, grounds, 2.0, 70.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        assertTrue(overworld.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.GROUND));
        assertTrue(overworld.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.FLOAT));

        final Map<Strips.FallbackKey, Strips.FallbackStrip> nether =
                Strips.fallbackStrips(Look.NETHER, grounds, 2.0, 70.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertTrue(nether.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.GROUND));
        assertFalse(nether.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.FLOAT));
        assertEquals(29, nether.values().iterator().next().anchorY());
    }

    @Test
    void netherGroundFallbacksBridgeShelfStepsAndEndSuppressesDeepVoid() {
        final Map<Panel, Band.Ground> netherGrounds = new HashMap<>();
        // The 12-block drop falls in the 16-block extension class.
        netherGrounds.put(new Panel(0.5, 0.03, 0f, 0, 15L, false, 1.0), new Band.Ground(70, 0));
        netherGrounds.put(new Panel(1.5, 0.03, 0f, 1, 15L, false, 1.0), new Band.Ground(58, 0));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> nether =
                Strips.fallbackStrips(Look.NETHER, netherGrounds, 1.0, 70.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertTrue(
                nether.values().stream().anyMatch(fb -> fb.model().startsWith("border/nether_fb_ground_d16_")),
                "expected 16-block bridging extension on shelf edge");

        final Map<Panel, Band.Ground> endGrounds = new HashMap<>();
        endGrounds.put(new Panel(0.5, 0.03, 0f, 0, 16L, false, 1.0), new Band.Ground(-36, 0));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> end =
                Strips.fallbackStrips(Look.END, endGrounds, 0.5, -36.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertTrue(end.isEmpty(), "End ground fallback with its body top below y=-32 must be suppressed");

        endGrounds.put(new Panel(0.5, 0.03, 0f, 0, 16L, false, 1.0), new Band.Ground(-20, 0));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> shelf =
                Strips.fallbackStrips(Look.END, endGrounds, 0.5, -20.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertEquals(1, shelf.size(), "an End island edge down to y=-20 keeps its fallback");
    }

    @Test
    void distantGroundFallbackStripsQuantizeHeightAndUseHigherAlphaTier() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(56.5 + i, 0.03, 0f, i, 13L, false, 1.0), new Band.Ground(64 + (i & 1), 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 66.0, 0.0, false, 0, true, -64, 320, 0, Map.of());

        assertEquals(1, fallbacks.size());
        final Strips.FallbackStrip fb = fallbacks.values().iterator().next();
        assertEquals(8, fb.key().width());
        assertEquals(5, fb.tier());
        assertEquals("border/field_fb_ground_d6_t5_8", fb.model());
    }

    @Test
    void distanceTierHysteresisPreventsFlickerAndHidesBeyondReach() {
        assertEquals(0, Strips.tierForDistance(10.0, -1));
        assertEquals(0, Strips.tierForDistance(14.0, 0));
        assertEquals(1, Strips.tierForDistance(15.0, 0));
        assertEquals(1, Strips.tierForDistance(12.0, 1));
        assertEquals(0, Strips.tierForDistance(11.0, 1));
        assertEquals(7, Strips.tierForDistance(110.0, -1));
        assertEquals(-1, Strips.tierForDistance(120.0, -1));
    }

    @Test
    void flightFallbackEmitsWorldAnchoredNinetySixBlockSegmentsWithTopFadeAndWorldAnchoredSkySnow() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 11L, false, 1.0), new Band.Ground(64, 0));
        }
        // High flight near Overworld build limit (y=260, range [-64, 320]) includes [224, 320] (top) and [128, 224].
        final Map<Strips.FallbackKey, Strips.FallbackStrip> full =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, true, 1.0, true, -64, 320, 2, Map.of());
        final List<Strips.FallbackStrip> skySnowAt260 = full.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY_SNOW)
                .toList();
        assertFalse(skySnowAt260.isEmpty());
        assertTrue(skySnowAt260.stream().allMatch(fb -> fb.anchorY() == fb.key().segmentY() + 16));
        assertTrue(skySnowAt260.stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_snow_top_8")));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_top_t0_8")));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_t0_8")));

        // Rising player Y keeps shared world-anchored snow segments at the exact same world anchorY.
        final Map<Strips.FallbackKey, Strips.FallbackStrip> higher =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 268.0, 5.0, true, 1.0, true, -64, 320, 2, Map.of());
        for (final Strips.FallbackStrip snow : skySnowAt260) {
            final Strips.FallbackStrip matching = higher.get(snow.key());
            if (matching != null) {
                assertEquals(
                        snow.anchorY(), matching.anchorY(), "flight snow must stay world-anchored across player Y");
            }
        }

        // Partial takeoff reveals closest segment first (the one containing playerY=260, which is top).
        final Map<Strips.FallbackKey, Strips.FallbackStrip> partial =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, true, 0.25, true, -64, 320, 1, Map.of());
        final List<String> skyModels = partial.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY)
                .map(Strips.FallbackStrip::model)
                .toList();
        assertEquals(List.of("border/field_fb_sky_top_t0_8"), skyModels);
    }

    @Test
    void floatingFallbacksFadeAlongTheEdgeLikeTheShaderAndHideBeyondTwentyFourBlocks() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 48; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 21L, false, 1.0), new Band.Ground(40, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 70.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        final List<Strips.FallbackStrip> floats = fallbacks.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.FLOAT)
                .toList();
        assertFalse(floats.isEmpty());
        assertTrue(floats.stream().allMatch(fb -> Math.abs(fb.x()) <= 24.0), "no floating strip past 24 blocks");
        assertTrue(
                fallbacks.values().stream().anyMatch(fb -> fb.key().layer() == Strips.Layer.GROUND && fb.x() > 30.0));
    }

    @Test
    void isolatedPanelUsesThePhaseAndRampOfItsWallChunk() {
        final Wall wall = new Wall(List.of(WallTest.area(0, 0, 24, 0, 24, 20, 0, 20)));
        final Band.Ground ground = new Band.Ground(64, 0);
        final Map<Panel, Band.Ground> chunk = new HashMap<>();
        for (final Panel panel : wall.near(12.0, 0.0, 4.0)) {
            chunk.put(panel, ground);
        }
        final Panel panel =
                chunk.keySet().stream().filter(p -> p.slot() == 8).findFirst().orElseThrow();

        final var full =
                Strips.fallbackStrips(Look.FIELD, chunk, 0.0, 64.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        final var isolated = Strips.fallbackStrips(
                Look.FIELD, Map.of(panel, ground), 0.0, 64.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        assertEquals(1, full.size());
        assertEquals(
                "border/field_fb_ground_d6_r0_1_8_m",
                full.values().iterator().next().model());
        assertEquals(1, isolated.size());
        assertEquals(
                "border/field_fb_ground_d6_r0_1_1_p7_m",
                isolated.values().iterator().next().model());
    }

    @Test
    void uvPhaseDirectionMatchesWorldTangentOnSplitChunks() {
        // Yaw 0: local +X is (-1, 0), so slots 4..7 have phase 0 and slots 0..3 have phase 4.
        final Map<Panel, Band.Ground> yaw0 = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            yaw0.put(new Panel(i + 0.5, 0.03, 0f, i, 31L, false, 1.0), new Band.Ground(64, 0));
        }
        for (int i = 4; i < 8; i++) {
            yaw0.put(new Panel(i + 0.5, 0.03, 0f, i, 31L, false, 1.0), new Band.Ground(68, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> split0 =
                Strips.fallbackStrips(Look.FIELD, yaw0, 4.0, 68.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        assertEquals(2, split0.size());
        final Strips.FallbackStrip lowSlots0 = split0.values().stream()
                .filter(fb -> fb.key().firstSlot() == 0)
                .findFirst()
                .orElseThrow();
        final Strips.FallbackStrip highSlots0 = split0.values().stream()
                .filter(fb -> fb.key().firstSlot() == 4)
                .findFirst()
                .orElseThrow();
        assertTrue(highSlots0.model().endsWith("_4"), "slots 4..7 at yaw 0 must have phase 0: " + highSlots0.model());
        assertTrue(lowSlots0.model().endsWith("_4_p4"), "slots 0..3 at yaw 0 must have phase 4: " + lowSlots0.model());

        // Yaw 180: display local +X is (+1, 0), so slots 0..3 sit at phase 0 and slots 4..7 at phase 4.
        final Map<Panel, Band.Ground> yaw180 = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            yaw180.put(new Panel(i + 0.5, 0.03, 180f, i, 32L, true, 1.0), new Band.Ground(64, 0));
        }
        for (int i = 4; i < 8; i++) {
            yaw180.put(new Panel(i + 0.5, 0.03, 180f, i, 32L, true, 1.0), new Band.Ground(68, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> split180 =
                Strips.fallbackStrips(Look.FIELD, yaw180, 4.0, 68.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        assertEquals(2, split180.size());
        final Strips.FallbackStrip lowSlots180 = split180.values().stream()
                .filter(fb -> fb.key().firstSlot() == 0)
                .findFirst()
                .orElseThrow();
        final Strips.FallbackStrip highSlots180 = split180.values().stream()
                .filter(fb -> fb.key().firstSlot() == 4)
                .findFirst()
                .orElseThrow();
        assertTrue(
                lowSlots180.model().endsWith("_4"), "slots 0..3 at yaw 180 must have phase 0: " + lowSlots180.model());
        assertTrue(
                highSlots180.model().endsWith("_4_p4"),
                "slots 4..7 at yaw 180 must have phase 4: " + highSlots180.model());
    }

    @Test
    void endVoidPanelsUseMaxDepthAndKeepTheCrestOrientedTheSameWay() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 16; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 33L, false, 1.0), Band.Ground.UNKNOWN);
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.END, grounds, 8.0, 60.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertEquals(2, fallbacks.size());
        final Strips.FallbackStrip even = fallbacks.values().stream()
                .filter(fb -> fb.key().firstSlot() == 0)
                .findFirst()
                .orElseThrow();
        final Strips.FallbackStrip odd = fallbacks.values().stream()
                .filter(fb -> fb.key().firstSlot() == 8)
                .findFirst()
                .orElseThrow();
        assertTrue(even.model().startsWith("border/end_fb_ground_d24_"), "void must use depth 24: " + even.model());
        assertEquals("border/end_fb_ground_d24_t0_8", even.model());
        assertEquals("border/end_fb_ground_d24_t0_8", odd.model());
    }

    @Test
    void overworldAndEndChunksRampSmoothlyToOuterBoundaryWithoutSkippingTiers() {
        for (final Look look : List.of(Look.FIELD, Look.END)) {
            final Map<Panel, Band.Ground> grounds = new HashMap<>();
            for (int i = 0; i < 128; i++) {
                grounds.put(new Panel(i + 0.5, 0.03, 180f, i, 55L, true, 1.0), new Band.Ground(64, 0));
            }
            final var ground =
                    Strips.fallbackStrips(look, grounds, 0.0, 64.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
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
    void netherShelfToChasmBridgingLiftsNearbyChasmAnchorAndExtendsDownward() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        // Player on shelf at y=70, chasm at y=58 (12 blocks down, within 16-block bridge limit).
        grounds.put(new Panel(0.5, 0.03, 0f, 0, 35L, false, 1.0), new Band.Ground(70, 0));
        grounds.put(new Panel(1.5, 0.03, 0f, 1, 35L, false, 1.0), new Band.Ground(58, 0));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> bridged =
                Strips.fallbackStrips(Look.NETHER, grounds, 1.0, 70.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertEquals(1, bridged.size(), "shelf and 12-block chasm should merge at lifted anchor");
        final Strips.FallbackStrip strip = bridged.values().iterator().next();
        assertEquals(59, strip.anchorY(), "chasm anchor must lift to floorFeet minus 11");
        assertTrue(strip.model().startsWith("border/nether_fb_ground_d16_"), "must extend down to chasm floor");

        // The 20-block drop exceeds the bridge limit.
        final Map<Panel, Band.Ground> deep =
                Map.of(new Panel(1.5, 0.03, 0f, 1, 36L, false, 1.0), new Band.Ground(50, 0));
        final Map<Strips.FallbackKey, Strips.FallbackStrip> unlifted =
                Strips.fallbackStrips(Look.NETHER, deep, 1.0, 70.0, 5.0, false, 0, true, 0, 256, 0, Map.of());
        assertEquals(39, unlifted.values().iterator().next().anchorY());
    }

    @Test
    void overworldWidthEightChunksSelectAlphaRampsSlopingDownAwayFromPlayer() {
        // Yaw 0 has local +X along (-1, 0), so slots 8..15 decrease in distance and need mirrored ramp r0.
        final Map<Panel, Band.Ground> yaw0Right = new HashMap<>();
        for (int i = 8; i < 16; i++) {
            yaw0Right.put(new Panel(i + 0.5, 0.03, 0f, i, 41L, false, 1.0), new Band.Ground(64, 0));
        }
        final Strips.FallbackStrip rightGround = Strips.fallbackStrips(
                        Look.FIELD, yaw0Right, 0.0, 64.0, 5.0, false, 0, true, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        assertEquals("border/field_fb_ground_d6_r0_1_8_m", rightGround.model());

        final Strips.FallbackStrip rightSky = Strips.fallbackStrips(
                        Look.FIELD, yaw0Right, 0.0, 260.0, 5.0, true, 1.0, true, -64, 320, 2, Map.of())
                .values()
                .stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY && fb.model().contains("_sky_top_"))
                .findFirst()
                .orElseThrow();
        assertEquals("border/field_fb_sky_top_r0_1_8_m", rightSky.model());

        // Yaw 180 has local +X along (+1, 0), so slots 8..15 increase in distance and need unmirrored ramp r0.
        final Map<Panel, Band.Ground> yaw180Right = new HashMap<>();
        for (int i = 8; i < 16; i++) {
            yaw180Right.put(new Panel(i + 0.5, 0.03, 180f, i, 42L, true, 1.0), new Band.Ground(64, 0));
        }
        final Strips.FallbackStrip yaw180Ground = Strips.fallbackStrips(
                        Look.FIELD, yaw180Right, 0.0, 64.0, 5.0, false, 0, true, -64, 320, 0, Map.of())
                .values()
                .iterator()
                .next();
        assertEquals("border/field_fb_ground_d6_r0_1_8", yaw180Ground.model());
    }

    @Test
    void groundAndSkyUseSharedBoundaryTiersForBothAxesEvenWhenSplittingAChunk() {
        for (final float yaw : new float[] {0, 90, 180, 270}) {
            final double angle = Math.toRadians(yaw);
            final Map<Panel, Band.Ground> grounds = new HashMap<>();
            for (int i = 0; i < 24; i++) {
                final double along = i + 4.0;
                grounds.put(
                        new Panel(-Math.cos(angle) * along, -Math.sin(angle) * along, yaw, i, 42L, true, 1.0),
                        new Band.Ground(i == 17 ? 61 : 64, 0));
            }
            final var ground =
                    Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 64.0, 0.0, false, 0, true, -64, 320, 0, Map.of());
            final var sky =
                    Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 260.0, 0.0, true, 1, true, -64, 320, 2, Map.of());
            assertTrue(ground.values().stream()
                    .anyMatch(
                            fb -> fb.key().firstSlot() == 8 && fb.model().equals("border/field_fb_ground_d6_r0_1_8")));
            assertTrue(ground.values().stream()
                    .anyMatch(fb -> fb.key().firstSlot() == 18 && fb.model().endsWith("_r1_2_2_p2")));
            assertTrue(sky.values().stream()
                    .anyMatch(fb -> fb.key().firstSlot() == 16 && fb.model().equals("border/field_fb_sky_top_r1_2_8")));
        }
    }

    @Test
    void partialFloatingChunksKeepTheInteriorTierAndTaperTowardTheActualEnds() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = -32; i < 32; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 43L, false, 1.0), new Band.Ground(40, 0));
        }
        final List<Strips.FallbackStrip> floats = Strips.fallbackStrips(
                        Look.FIELD, grounds, 2.0, 70.0, 5.0, false, 0, true, -64, 320, 0, Map.of())
                .values()
                .stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.FLOAT)
                .sorted(java.util.Comparator.comparingDouble(Strips.FallbackStrip::x))
                .toList();
        assertEquals("border/field_fb_float_right_t0_2_p4", floats.getFirst().model());
        assertEquals("border/field_fb_float_left_t0_2_p6", floats.getLast().model());
        assertTrue(floats.subList(1, floats.size() - 1).stream()
                .allMatch(fb -> fb.model().startsWith("border/field_fb_float_t0_")));
    }

    @Test
    void skySnowKeepsItsHeightUntilTheParticleReachEndsAndSoftensAtOuterTier() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 64; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 44L, false, 1.0), new Band.Ground(64, 0));
        }
        final List<Strips.FallbackStrip> snow = Strips.fallbackStrips(
                        Look.FIELD, grounds, 0.0, 200.0, 5.0, true, 1.0, true, -64, 320, 2, Map.of())
                .values()
                .stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY_SNOW)
                .toList();
        assertTrue(snow.stream().anyMatch(fb -> fb.tier() == 0 && fb.model().equals("border/field_fb_sky_snow_8")));
        assertTrue(
                snow.stream().anyMatch(fb -> fb.tier() == 4 && fb.model().equals("border/field_fb_sky_snow_far_8")),
                "tier 4 sky snow must soften via sky_snow_far: " + snow);
        assertTrue(snow.stream().noneMatch(fb -> fb.tier() > 4), "no sky snow beyond tier 4");
    }

    @Test
    void floatingBandSnowStaysWorldAnchoredAcrossPlayerElevationChanges() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 45L, false, 1.0), new Band.Ground(40, 0));
        }
        final var at70 =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 70.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        final var at74 =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 74.0, 5.0, false, 0, true, -64, 320, 0, Map.of());
        final List<Strips.FallbackStrip> snow70 = at70.values().stream()
                .filter(fb -> fb.key().layer() == Strips.Layer.SKY_SNOW)
                .toList();
        assertFalse(snow70.isEmpty());
        for (final Strips.FallbackStrip strip : snow70) {
            final Strips.FallbackStrip moved = at74.get(strip.key());
            assertTrue(moved != null, "floating snow segment must persist across elevation changes");
            assertEquals(strip.anchorY(), moved.anchorY(), "floating snow must stay world-anchored");
        }
    }

    @Test
    void chunkLevelTierHysteresisKeepsOneUniformTierAcrossSplitSubStrips() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            grounds.put(new Panel(10.5 + i, 0.03, 0f, i, 34L, false, 1.0), new Band.Ground(64, 0));
        }
        for (int i = 4; i < 8; i++) {
            grounds.put(new Panel(10.5 + i, 0.03, 0f, i, 34L, false, 1.0), new Band.Ground(68, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fresh =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 68.0, 0.0, false, 0, true, -64, 320, 0, Map.of());
        assertEquals(2, fresh.size());
        assertTrue(fresh.values().stream().allMatch(fb -> fb.tier() == 1));

        final Map<Strips.FallbackKey, Integer> prev =
                Map.of(fresh.keySet().iterator().next(), 0);
        final Map<Strips.FallbackKey, Strips.FallbackStrip> held =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 68.0, 0.0, false, 0, true, -64, 320, 0, prev);
        assertEquals(2, held.size());
        assertTrue(held.values().stream().allMatch(fb -> fb.tier() == 0));
    }

    @Test
    void pillarBellAlreadyCoveringPlayerHeightSuppressesOverlappingFloatingFallback() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        // Flat meadow at y=78 beside player (rise=20) with a lower valley (y=72) 20 blocks away.
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 61L, false, 1.0), new Band.Ground(78, 20));
        }
        for (int i = 16; i < 24; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 61L, false, 1.0), new Band.Ground(72, 0));
        }
        assertFalse(
                Strips.floatAllowed(Look.FIELD, grounds, 4.0, 100.0, 1.0),
                "distant valley dip must not enable a detached floating needle when player stands at <= 22 above meadow");
        assertTrue(
                Strips.floatAllowed(Look.FIELD, grounds, 4.0, 106.0, 1.0),
                "standing > 22 blocks above nearest meadow ground enables continuous floating band");
        final var strips =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 100.0, 1.0, false, 0, false, -64, 320, 0, Map.of());
        assertFalse(
                strips.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.FLOAT),
                "floating fallback must stay off when floatAllowed is false");
    }
}
