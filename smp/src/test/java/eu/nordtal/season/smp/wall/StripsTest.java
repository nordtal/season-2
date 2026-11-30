package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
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
        final Panel p0 = new Panel(0.5, 0.03, 0f, 0, 42L);
        final Panel p1 = new Panel(1.5, 0.03, 0f, 1, 42L);
        final Panel p2 = new Panel(2.5, 0.03, 0f, 2, 42L);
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
    void groundFallbackStripsDecomposeIntoPowersOfTwoAndSplitOnHeightChanges() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        // 10 consecutive panels at ground 64 -> decomposed into 8 + 2.
        for (int i = 0; i < 10; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 7L), new Band.Ground(64, 0));
        }
        // 3 consecutive panels at ground 68 -> decomposed into 2 + 1.
        for (int i = 10; i < 13; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 7L), new Band.Ground(68, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 6.5, 68, 5, false, 0, -64, 320);

        final Set<Integer> allowedWidths = Set.of(1, 2, 4, 8);
        assertEquals(4, fallbacks.size());
        for (final Strips.FallbackStrip fb : fallbacks.values()) {
            assertTrue(allowedWidths.contains(fb.key().width()));
            assertEquals(Strips.Layer.GROUND, fb.key().layer());
            assertEquals("border/field_fb_ground_" + fb.key().width(), fb.model());
        }
    }

    @Test
    void hillsSpawnUnstretchedFloatingFallbackWhileNetherHasNoFloatingLayer() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 4; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 9L), new Band.Ground(40, 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> overworld =
                Strips.fallbackStrips(Look.FIELD, grounds, 2.0, 70.0, 5.0, false, 0, -64, 320);
        assertTrue(overworld.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.GROUND));
        assertTrue(overworld.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.FLOAT));

        final Map<Strips.FallbackKey, Strips.FallbackStrip> nether =
                Strips.fallbackStrips(Look.NETHER, grounds, 2.0, 70.0, 5.0, false, 0, 0, 256);
        assertTrue(nether.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.GROUND));
        assertFalse(nether.keySet().stream().anyMatch(k -> k.layer() == Strips.Layer.FLOAT));
        assertEquals(41, nether.values().iterator().next().anchorY());
    }

    @Test
    void distantGroundFallbackStripsQuantizeHeightAndDropParticlesBeyondFortyEightBlocks() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        // 8 panels at x=50..57 (all > 48 blocks from player at x=0) with alternating 1-block ground height 64/65.
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(50.5 + i, 0.03, 0f, i, 13L), new Band.Ground(64 + (i & 1), 0));
        }
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks =
                Strips.fallbackStrips(Look.FIELD, grounds, 0.0, 66.0, 0.0, false, 0, -64, 320);

        // 2-block quantization merges alternating 64/65 heights into one single 8-block far strip.
        assertEquals(1, fallbacks.size());
        final Strips.FallbackStrip fb = fallbacks.values().iterator().next();
        assertEquals(8, fb.key().width());
        assertEquals("border/field_fb_ground_far_8", fb.model());
    }

    @Test
    void flightFallbackEmitsWorldAnchoredNinetySixBlockSegmentsWithTopFadeAndProgressiveReveal() {
        final Map<Panel, Band.Ground> grounds = new HashMap<>();
        for (int i = 0; i < 8; i++) {
            grounds.put(new Panel(i + 0.5, 0.03, 0f, i, 11L), new Band.Ground(64, 0));
        }
        // High flight near Overworld build limit (y=260, range [-64, 320]) includes [128, 224] and top [224, 320].
        final Map<Strips.FallbackKey, Strips.FallbackStrip> full =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, true, 1.0, -64, 320);
        assertEquals(2, full.size());
        assertTrue(full.values().stream().allMatch(fb -> fb.key().layer() == Strips.Layer.SKY));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_top_8")));
        assertTrue(full.values().stream().anyMatch(fb -> fb.model().equals("border/field_fb_sky_8")));

        // Partial takeoff reveals fewer segments than full flight.
        final Map<Strips.FallbackKey, Strips.FallbackStrip> partial =
                Strips.fallbackStrips(Look.FIELD, grounds, 4.0, 260.0, 5.0, true, 0.25, -64, 320);
        assertTrue(partial.size() < full.size());
        assertEquals(1, partial.size());
    }
}
