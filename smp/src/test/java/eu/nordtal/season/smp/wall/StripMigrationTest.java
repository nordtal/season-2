package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class StripMigrationTest {

    private static final Strips.FieldAppearance FIELD_APP =
            new Strips.FieldAppearance("border/field_strip_8", List.of(0));
    private static final Band.Range GROUNDED = new Band.Range(61, 87);
    private static final Band.Range SKY = new Band.Range(61, 320);

    @Test
    void fieldMigrationMatchesAdvancingEdgeAndRejectsYawOrExcessiveTangentialDrift() {
        final Strips.FieldKey oldKey = new Strips.FieldKey(1L, 0f, 0, 8);
        final Viewer.ShownField shown =
                new Viewer.ShownField(10, 4.0, 336.0, 0.03, 0f, 1.0, FIELD_APP, GROUNDED, SKY, false, 0);
        final Map<Strips.FieldKey, Viewer.ShownField> existing = Map.of(oldKey, shown);

        final Strips.FieldKey nextKey = new Strips.FieldKey(2L, 0f, 0, 8);
        final Strips.FieldStrip advanced =
                new Strips.FieldStrip(nextKey, 4.1, 0.33, 0f, 8, 1.0, FIELD_APP, GROUNDED, SKY);
        assertEquals(Map.of(nextKey, oldKey), StripMigration.matchFields(existing, List.of(oldKey), List.of(advanced)));

        final Strips.FieldStrip wrongYaw = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 90f, 0, 8), 4.0, 0.33, 90f, 8, 1.0, FIELD_APP, GROUNDED, SKY);
        assertTrue(StripMigration.matchFields(existing, List.of(oldKey), List.of(wrongYaw))
                .isEmpty());

        final Strips.FieldStrip tooFarTangential =
                new Strips.FieldStrip(nextKey, 5.0, 0.33, 0f, 8, 1.0, FIELD_APP, GROUNDED, SKY);
        assertTrue(StripMigration.matchFields(existing, List.of(oldKey), List.of(tooFarTangential))
                .isEmpty());

        final Strips.FieldStrip tooFarNormal =
                new Strips.FieldStrip(nextKey, 4.0, 3.5, 0f, 8, 1.0, FIELD_APP, GROUNDED, SKY);
        assertTrue(StripMigration.matchFields(existing, List.of(oldKey), List.of(tooFarNormal))
                .isEmpty());
    }

    @Test
    void oneColumnCornerStubAllowsWiderWidthAndTangentialMigrationThanMultiColumnStrips() {
        final Strips.FieldKey stubKey = new Strips.FieldKey(1L, 0f, 10, 1);
        final Viewer.ShownField shownStub =
                new Viewer.ShownField(11, 10.15, 336.0, 0.03, 0f, 0.30, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldKey nextStubKey = new Strips.FieldKey(2L, 0f, 10, 1);
        final Strips.FieldStrip grownStub =
                new Strips.FieldStrip(nextStubKey, 10.45, 0.33, 0f, 1, 0.90, FIELD_APP, GROUNDED, SKY);
        assertEquals(
                Map.of(nextStubKey, stubKey),
                StripMigration.matchFields(Map.of(stubKey, shownStub), List.of(stubKey), List.of(grownStub)));

        final Strips.FieldStrip wrappedStub = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 11, 1), 10.70, 0.33, 0f, 1, 0.40, FIELD_APP, GROUNDED, SKY);
        assertTrue(
                StripMigration.matchFields(Map.of(stubKey, shownStub), List.of(stubKey), List.of(wrappedStub))
                        .isEmpty(),
                "corner stub wrapping to an adjacent slot must respawn instead of sliding across neighbors");

        final Viewer.ShownField unitColumn =
                new Viewer.ShownField(13, 10.50, 336.0, 0.03, 0f, 1.0, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldStrip absorbedStub =
                new Strips.FieldStrip(nextStubKey, 10.54, 0.33, 0f, 1, 1.08, FIELD_APP, GROUNDED, SKY);
        assertTrue(
                StripMigration.matchFields(Map.of(stubKey, unitColumn), List.of(stubKey), List.of(absorbedStub))
                        .isEmpty(),
                "unit column absorbing a vanished outer stub must respawn so shrinkingCornerSpawn stretches to old corner");

        final Strips.FieldKey wideKey = new Strips.FieldKey(1L, 0f, 0, 4);
        final Viewer.ShownField shownWide =
                new Viewer.ShownField(12, 2.0, 336.0, 0.03, 0f, 1.0, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldStrip resizedWide = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 0, 4), 2.0, 0.33, 0f, 4, 0.80, FIELD_APP, GROUNDED, SKY);
        assertTrue(StripMigration.matchFields(Map.of(wideKey, shownWide), List.of(wideKey), List.of(resizedWide))
                .isEmpty());
    }

    @Test
    void fallbackMigrationRequiresMatchingLayerAndSegmentY() {
        final Strips.FallbackKey oldKey = new Strips.FallbackKey(1L, 0f, 0, 8, Strips.Layer.GROUND, 0);
        final Viewer.ShownFallback shown =
                new Viewer.ShownFallback(20, 4.0, 336.0, 0.03, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_8", 0);
        final Map<Strips.FallbackKey, Viewer.ShownFallback> existing = Map.of(oldKey, shown);

        final Strips.FallbackKey sameLayer = new Strips.FallbackKey(2L, 0f, 0, 8, Strips.Layer.GROUND, 0);
        final Strips.FallbackStrip matching =
                new Strips.FallbackStrip(sameLayer, 4.0, 0.33, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_8", 0);
        assertEquals(
                Map.of(sameLayer, oldKey), StripMigration.matchFallbacks(existing, List.of(oldKey), List.of(matching)));

        final Strips.FallbackKey otherLayer = new Strips.FallbackKey(2L, 0f, 0, 8, Strips.Layer.SKY, 0);
        final Strips.FallbackStrip wrongLayer =
                new Strips.FallbackStrip(otherLayer, 4.0, 0.33, 0f, 1.0, 62, 0.0, "border/field_fb_sky_t0_8", 0);
        assertTrue(StripMigration.matchFallbacks(existing, List.of(oldKey), List.of(wrongLayer))
                .isEmpty());

        final Strips.FallbackKey skySeg0 = new Strips.FallbackKey(1L, 0f, 0, 8, Strips.Layer.SKY, 0);
        final Viewer.ShownFallback shownSky =
                new Viewer.ShownFallback(21, 4.0, 336.0, 0.03, 0f, 1.0, 48, 0.0, "border/field_fb_sky_t0_8", 0);
        final Strips.FallbackKey skySeg96 = new Strips.FallbackKey(2L, 0f, 0, 8, Strips.Layer.SKY, 96);
        final Strips.FallbackStrip wrongSegment =
                new Strips.FallbackStrip(skySeg96, 4.0, 0.33, 0f, 1.0, 144, 0.0, "border/field_fb_sky_t0_8", 0);
        assertTrue(StripMigration.matchFallbacks(Map.of(skySeg0, shownSky), List.of(skySeg0), List.of(wrongSegment))
                .isEmpty());
    }

    @Test
    void priorFrontPositionProjectsSplitStripsOntoThePreviousMovingLineOnly() {
        final Strips.FieldKey oldKey = new Strips.FieldKey(1L, 0f, 0, 8);
        final Viewer.ShownField old =
                new Viewer.ShownField(30, 4.0, 336.0, 0.03, 0f, 1.0, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldStrip split = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 8, 2), 9.0, 0.33, 0f, 2, 1.0, FIELD_APP, GROUNDED, SKY);
        final StripMigration.FieldPrior fieldPrior =
                new StripMigration.FieldPrior(Map.of(oldKey, old), Set.of(oldKey), Set.of());
        final StripMigration.SpawnGlide prior = StripMigration.priorFieldSpawn(split, fieldPrior);
        assertNotNull(prior);
        assertEquals(9.0, prior.x(), 1e-9);
        assertEquals(0.03, prior.z(), 1e-9);
        assertEquals(1.0, prior.width(), 1e-9);

        final Strips.FieldStrip stationary = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 8, 2), 9.0, 0.03, 0f, 2, 1.0, FIELD_APP, GROUNDED, SKY);
        assertNull(StripMigration.priorFieldSpawn(stationary, fieldPrior));

        // Kept strip on a parallel stepped edge (z=0.03) must not cause a newly visible strip at z=1.03 to slide.
        final StripMigration.FieldPrior steppedStatic =
                StripMigration.FieldPrior.capture(Map.of(oldKey, old), Set.of(oldKey), Set.of());
        final Strips.FieldStrip steppedNeighbor = new Strips.FieldStrip(
                new Strips.FieldKey(3L, 0f, 10, 4), 10.5, 1.03, 0f, 4, 1.0, FIELD_APP, GROUNDED, SKY);
        assertNull(StripMigration.priorFieldSpawn(steppedNeighbor, steppedStatic));

        final Strips.FallbackKey oldFbKey = new Strips.FallbackKey(1L, 0f, 0, 8, Strips.Layer.GROUND, 0);
        final Viewer.ShownFallback oldFb =
                new Viewer.ShownFallback(31, 4.0, 336.0, 0.03, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_8", 0);
        final Strips.FallbackStrip splitFb = new Strips.FallbackStrip(
                new Strips.FallbackKey(2L, 0f, 8, 2, Strips.Layer.GROUND, 0),
                9.0,
                0.33,
                0f,
                1.0,
                62,
                0.0,
                "border/field_fb_ground_d10_t0_2",
                0);
        final StripMigration.SpawnGlide priorFb = StripMigration.priorFallbackSpawn(
                splitFb, new StripMigration.FallbackPrior(Map.of(oldFbKey, oldFb), Set.of(oldFbKey), Set.of()));
        assertNotNull(priorFb);
        assertEquals(9.0, priorFb.x(), 1e-9);
        assertEquals(0.03, priorFb.z(), 1e-9);
    }

    @Test
    void newlyBornCornerStubStartsCollapsedAtPreviousCornerToMatchAdjacentShrinkingStub() {
        final Strips.FieldKey oldStubKey = new Strips.FieldKey(1L, 0f, 5, 1);
        // Old corner stub spans [4.86, 6.00] (center 5.43, width 1.14) and migrates to [5.00, 6.00].
        final Viewer.ShownField oldStub =
                new Viewer.ShownField(40, 5.43, 336.0, 0.03, 0f, 1.14, FIELD_APP, GROUNDED, SKY, false, 0);
        // New corner stub at slot 4 spans [4.46, 5.00] (center 4.73, width 0.54) on the advanced line z=0.43.
        final Strips.FieldStrip newStub = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 4, 1), 4.73, 0.43, 0f, 1, 0.54, FIELD_APP, GROUNDED, SKY);

        final StripMigration.SpawnGlide migratedNeighbor = StripMigration.priorFieldSpawn(
                newStub,
                new StripMigration.FieldPrior(Map.of(oldStubKey, oldStub), Set.of(oldStubKey), Set.of(oldStubKey)));
        assertNotNull(migratedNeighbor);
        assertEquals(4.86, migratedNeighbor.x(), 1e-6);
        assertEquals(0.03, migratedNeighbor.z(), 1e-6);
        assertEquals(0.01, migratedNeighbor.width(), 1e-6);

        // When the old stub was replaced instead of migrated, the new stub covers the prior [4.86, 5.00] overhang.
        final StripMigration.SpawnGlide replacedNeighbor = StripMigration.priorFieldSpawn(
                newStub, new StripMigration.FieldPrior(Map.of(oldStubKey, oldStub), Set.of(oldStubKey), Set.of()));
        assertNotNull(replacedNeighbor);
        assertEquals(4.93, replacedNeighbor.x(), 1e-6);
        assertEquals(0.03, replacedNeighbor.z(), 1e-6);
        assertEquals(0.14, replacedNeighbor.width(), 1e-6);

        // Stationary edge extending tangentially (same z=0.03) also collapses its new corner stub to [4.86, 4.86].
        final Strips.FieldStrip stationaryGrowth = new Strips.FieldStrip(
                new Strips.FieldKey(1L, 0f, 4, 1), 4.73, 0.03, 0f, 1, 0.54, FIELD_APP, GROUNDED, SKY);
        final StripMigration.SpawnGlide staticGlide = StripMigration.priorFieldSpawn(
                stationaryGrowth,
                new StripMigration.FieldPrior(Map.of(oldStubKey, oldStub), Set.of(), Set.of(oldStubKey)));
        assertNotNull(staticGlide);
        assertEquals(4.86, staticGlide.x(), 1e-6);
        assertEquals(0.03, staticGlide.z(), 1e-6);
        assertEquals(0.01, staticGlide.width(), 1e-6);

        // Shrinking edge: slot 11 glides in normal only while vanishedStub retires over the spread window.
        final Strips.FieldKey vanishedKey = new Strips.FieldKey(1L, 0f, 12, 1);
        final Viewer.ShownField vanishedStub =
                new Viewer.ShownField(41, 12.14, 336.0, 0.03, 0f, 0.28, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldKey oldChunkKey = new Strips.FieldKey(1L, 0f, 8, 4);
        final Viewer.ShownField oldChunk =
                new Viewer.ShownField(42, 10.0, 336.0, 0.03, 0f, 1.0, FIELD_APP, GROUNDED, SKY, false, 0);
        final Strips.FieldStrip shrinkingStub = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 11, 1), 11.54, 0.43, 0f, 1, 1.08, FIELD_APP, GROUNDED, SKY);
        final StripMigration.SpawnGlide shrinkGlide = StripMigration.priorFieldSpawn(
                shrinkingStub,
                new StripMigration.FieldPrior(
                        Map.of(vanishedKey, vanishedStub, oldChunkKey, oldChunk),
                        Set.of(vanishedKey, oldChunkKey),
                        Set.of()));
        assertNotNull(shrinkGlide);
        assertEquals(11.54, shrinkGlide.x(), 1e-6);
        assertEquals(0.03, shrinkGlide.z(), 1e-6);
        assertEquals(1.08, shrinkGlide.width(), 1e-6);
    }
}
