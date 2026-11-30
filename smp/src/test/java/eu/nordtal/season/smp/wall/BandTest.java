package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class BandTest {

    /** A wall along z 0 from x 0 to x 300. */
    private static final Wall LONG = new Wall(List.of(WallTest.area(0, 0, 300, 0, 300, 10, 0, 10)));

    @Test
    void aGroundedPanelKeepsOneHeightBelowItsUpperEndSoTheFallbackKeepsItsScale() {
        final Band.Ground flat = new Band.Ground(64, 0);
        assertEquals(
                new Band.Range(64 + Band.OVERWORLD_ABOVE - Band.depth(Look.FIELD), 64 + Band.OVERWORLD_ABOVE),
                Band.groundedRange(Look.FIELD, flat, 64, 5));
        // Nether panels stop BELOW blocks under the foot so the shader-pack veil does not hang beneath thin shelves.
        assertEquals(new Band.Range(64 - Band.BELOW, 64 + Band.ABOVE), Band.groundedRange(Look.NETHER, flat, 64, 5));

        final Band.Ground risen = new Band.Ground(64, Grounds.MAX_RISE);
        assertEquals(new Band.Range(61, 84 + Band.ABOVE), Band.groundedRange(Look.NETHER, risen, 64, 5));

        final Band.Ground sloped = new Band.Ground(64, 4, 2, 6);
        final Band.Range range = Band.groundedRange(Look.FIELD, sloped, 64, 5);
        assertEquals(64 + 4 + Band.OVERWORLD_ABOVE + 3, range.top());
        assertEquals(range.top() - Band.depth(Look.FIELD), range.bottom());

        final Band.Ground oddStep = new Band.Ground(64, 0, 1, 0);
        assertEquals(
                64 + Band.ABOVE + 1,
                Band.groundedRange(Look.NETHER, oddStep, 64, 5).top());
    }

    @Test
    void netherPanelsStayAnchoredToTerrainOverDropsWhileOverworldSupportsCaveAndFloatBands() {
        final Band.Ground chasmLava = new Band.Ground(32, 0);
        // Standing on a ledge at y 70 over a Nether chasm keeps the chasm panel anchored to lava at y 32.
        assertEquals(
                32 + Band.ABOVE,
                Band.groundedRange(Look.NETHER, chasmLava, 70, 5).top());
        // In the Overworld, a nearby floating player expands the panel to cover their floating band.
        assertEquals(new Band.Range(29, 70 + Band.OVERWORLD_ABOVE), Band.groundedRange(Look.FIELD, chasmLava, 70, 10));
        // In an Overworld cave below surface ground, nearby panels follow the cave height.
        final Band.Ground surface = new Band.Ground(70, 0);
        assertEquals(
                20 + Band.OVERWORLD_ABOVE,
                Band.groundedRange(Look.FIELD, surface, 20, 10).top());
    }

    @Test
    void aStretchRaisesPanelsToBuildLimitAndExtendsUnknownGroundToMinHeight() {
        final Band.Ground flat = new Band.Ground(64, 0);
        final Band.Range grounded = Band.groundedRange(Look.FIELD, flat, 64, 5);
        final Band.Range sky = Band.skyRange(flat, grounded, -64, 320);

        assertEquals(new Band.Range(grounded.bottom(), 320), sky);
        assertEquals(grounded, Band.range(grounded, sky, 0));
        assertEquals(sky, Band.range(grounded, sky, 1));
        assertEquals(new Band.Range(grounded.bottom(), (grounded.top() + 320) / 2), Band.range(grounded, sky, 0.5));

        final Band.Range unknownGrounded = Band.groundedRange(Look.END, Band.Ground.UNKNOWN, 64, 5);
        final Band.Range unknownSky = Band.skyRange(Band.Ground.UNKNOWN, unknownGrounded, 0, 256);
        assertEquals(new Band.Range(0, 256), unknownSky);
    }

    @Test
    void landingKeepsTheSkyFallbackModelUntilContractionFinishes() {
        final Viewer viewer = new Viewer("world");
        assertFalse(viewer.skyModel(10_000));
        viewer.turn(true, 10_000);
        assertTrue(viewer.skyModel(10_000));
        viewer.turn(false, 20_000);
        assertTrue(viewer.skyModel(20_000));
        assertTrue(viewer.skyModel(21_950));
        assertFalse(viewer.skyModel(22_000));
    }

    @Test
    void theWallRisesForAFlyingPlayerAtEveryHeight() {
        assertTrue(Band.skyward(false, true, false, free -> false));
        assertTrue(Band.skyward(false, true, true, free -> false));
    }

    @Test
    void theWallRisesOnceFourBlocksBelowAreFreeAndSinksOnceThreeAreNot() {
        assertFalse(Band.skyward(false, false, false, free -> free <= 3.5));
        assertTrue(Band.skyward(false, false, false, free -> free <= 4));
        assertTrue(Band.skyward(true, false, false, free -> free <= 3.5));
        assertFalse(Band.skyward(true, false, false, free -> free <= 2.5));
    }

    @Test
    void theWallStaysOnTheGroundForAPlayerInWaterOrOnAClimb() {
        assertFalse(Band.skyward(false, false, true, free -> true));
        assertFalse(Band.skyward(true, false, true, free -> true));
    }

    @Test
    void theEntitiesStandAboveTheWorldsBlocksAndAreDrawnFromItsBottom() {
        assertTrue(Band.anchor(320) >= 321);
        final double farthest = Math.hypot(Band.anchor(320) + 64 + Band.CAMERA, Band.FAR + 8);
        assertTrue(Band.viewRange(-64, 320) * 64 * 0.5 >= farthest);
    }

    @Test
    void aPlayerIsSentTheFieldFromAfarAndThePixelLookFromNearOnly() {
        assertTrue(sent(Look.FIELD, 120.5));
        assertFalse(sent(Look.FIELD, 140.5));
        assertTrue(sent(Look.PIXEL, 29.5));
        assertFalse(sent(Look.PIXEL, 30.5));
    }

    /** Whether a player at 150, 0 is sent the panel {@code along} blocks away. */
    private static boolean sent(final Look look, final double along) {
        return Band.seen(LONG, look, 150, 0, false, panel -> new Band.Ground(64, 0)).keySet().stream()
                .anyMatch(panel -> Math.abs(panel.z() - Wall.INSET) < 1e-9 && Math.abs(panel.x() - 150 - along) < 1e-9);
    }

    @Test
    void theTintCarriesTheGroundAndTheShaderReadsItBack() {
        for (final int foot : new int[] {Band.LOWEST, -1, 0, 63, 64, 319, Band.HIGHEST}) {
            for (final int rise : new int[] {0, 1, 15, 20, Band.HIGHEST_RISE}) {
                for (final int left : new int[] {-Band.MAX_SEAM_DELTA, -3, -1, 0, 1, 3, Band.MAX_SEAM_DELTA}) {
                    for (final int right : new int[] {-Band.MAX_SEAM_DELTA, -3, -1, 0, 1, 3, Band.MAX_SEAM_DELTA}) {
                        final Band.Ground ground = new Band.Ground(foot, rise, left, right);
                        final int rgb = Band.tint(ground);
                        assertEquals(ground, decodeGround(rgb), "ground " + ground);
                    }
                }
            }
        }
    }

    @Test
    void aGroundBeyondWhatTheTintCarriesIsSentAsTheNearestItCarries() {
        assertEquals(
                new Band.Ground(Band.HIGHEST, Band.HIGHEST_RISE, Band.MAX_SEAM_DELTA, -Band.MAX_SEAM_DELTA),
                decodeGround(Band.tint(new Band.Ground(2000, 90, 25, -25))));
        assertEquals(new Band.Ground(Band.LOWEST, 0, 0, 0), decodeGround(Band.tint(new Band.Ground(-100, -1, 0, 0))));
    }

    @Test
    void anUnknownGroundEncodesAsWhite() {
        assertEquals(0xFFFFFF, Band.tint(Band.Ground.UNKNOWN));
        assertEquals(Band.Ground.UNKNOWN, decodeGround(Band.tint(Band.Ground.UNKNOWN)));
    }

    /** What item.vsh reads from the tint for the ground. */
    private static Band.Ground decodeGround(final int rgb) {
        final int r = (rgb >> 16) & 255;
        final int g = (rgb >> 8) & 255;
        final int b = rgb & 255;
        if (r == 255 && g == 255 && b == 255) {
            return Band.Ground.UNKNOWN;
        }
        final int value = r << 16 | g << 8 | b;
        return new Band.Ground(
                (value >> 15) + Band.LOWEST,
                (value >> 10) & 31,
                ((value >> 5) & 31) - Band.MAX_SEAM_DELTA,
                (value & 31) - Band.MAX_SEAM_DELTA);
    }
}
