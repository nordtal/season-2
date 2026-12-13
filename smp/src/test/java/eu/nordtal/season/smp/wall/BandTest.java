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
    void aGroundedPanelCoversFromBelowFootToTopAndNeverFollowsPlayerHeight() {
        final Band.Ground flat = Band.Ground.flat(64);
        assertEquals(
                new Band.Range(64 - Band.BELOW, 64 + Band.OVERWORLD_ABOVE),
                Band.groundedRange(Look.FIELD, flat, 64, false));
        assertEquals(
                new Band.Range(64 - Band.BELOW, 64 + Band.ABOVE), Band.groundedRange(Look.NETHER, flat, 64, false));
        assertEquals(
                new Band.Range(64 - Band.END_BELOW, 64 + Band.ABOVE), Band.groundedRange(Look.END, flat, 64, false));

        // Standing 35 blocks above the border terrain (e.g. on a high hill or pillar) must leave the range unchanged.
        assertEquals(Band.groundedRange(Look.FIELD, flat, 64, false), Band.groundedRange(Look.FIELD, flat, 99, false));
        assertEquals(Band.groundedRange(Look.END, flat, 64, false), Band.groundedRange(Look.END, flat, 99, false));

        // Standing in an open-sky valley lower than an adjacent hill leaves the wall strictly anchored to terrain.
        final Band.Ground hill = Band.Ground.flat(80);
        assertEquals(
                new Band.Range(80 - Band.BELOW, 80 + Band.OVERWORLD_ABOVE),
                Band.groundedRange(Look.FIELD, hill, 50, false));

        // Standing truly underground extends only the bottom downward without moving the top.
        final Band.Range cave = Band.groundedRange(Look.FIELD, hill, 20, true);
        assertEquals(80 + Band.OVERWORLD_ABOVE, cave.top());
        assertEquals(20 - Band.BELOW - Band.HYSTERESIS_MARGIN, cave.bottom());

        // Quarter-block seam slope adds half of the positive quarter-block delta (leftQ/rightQ * 0.125).
        final Band.Ground sloped = new Band.Ground(64, 68 * 4, 4, 8);
        final Band.Range range = Band.groundedRange(Look.FIELD, sloped, 64, false);
        assertEquals(68 + Band.OVERWORLD_ABOVE + 1.0, range.top(), 1e-9);
        assertEquals(64 - Band.BELOW, range.bottom());
    }

    @Test
    void aStretchMovesTheUpperEndThroughTheRiseCodeAndExtendsUnknownGroundToMinHeight() {
        final Band.Ground flat = Band.Ground.flat(64);
        final Band.Range grounded = Band.groundedRange(Look.FIELD, flat, 64, false);
        final Band.Range sky = Band.skyRange(flat, grounded, -64);

        assertEquals(new Band.Range(grounded.bottom(), Band.RISE_TOP), sky);
        assertEquals(grounded, Band.range(grounded, sky, 0));
        assertEquals(sky, Band.range(grounded, sky, 1));
        // The shader reads the rise from the upper end alone, so two strips with different grounded tops show the
        // same rise at the same moment, within 0.002 of the stretch.
        final Band.Range higher = Band.groundedRange(Look.FIELD, Band.Ground.flat(200), 200, false);
        for (final double stretched : new double[] {0.1, 0.5, 0.9}) {
            final double low = rise(Band.range(grounded, sky, stretched).top());
            final double high = rise(Band.range(higher, Band.skyRange(flat, higher, -64), stretched).top());
            assertEquals(low, high, 0.002);
            assertEquals(stretched, low, 0.02);
        }

        final Band.Range unknownGrounded = Band.groundedRange(Look.END, Band.Ground.UNKNOWN, 64, false);
        final Band.Range unknownSky = Band.skyRange(Band.Ground.UNKNOWN, unknownGrounded, 0);
        assertEquals(new Band.Range(0, Band.RISE_TOP), unknownSky);
    }

    /** The rise {@code core/item.fsh} decodes from a field strip's upper end. */
    private static double rise(final double upperEnd) {
        return Math.clamp((upperEnd - Band.RISE_FROM) / (Band.RISE_TOP - Band.RISE_FROM), 0, 1);
    }

    @Test
    void theWallRisesForAFlyingPlayerAtEveryHeightAndIgnoresGroundElytraHops() {
        assertTrue(Band.skyward(false, true, false, false, free -> false));
        assertTrue(Band.skyward(false, true, false, true, free -> false));
        assertFalse(Band.skyward(false, false, true, false, free -> free <= 1.5));
        assertFalse(Band.skyward(false, false, true, false, free -> free <= 2.9));
        assertTrue(Band.skyward(false, false, true, false, free -> free <= 3.0));
        assertTrue(Band.skyward(true, false, true, false, free -> false));
    }

    @Test
    void theWallRisesOnceFourBlocksBelowAreFreeAndSinksOnceThreeAreNot() {
        assertFalse(Band.skyward(false, false, false, false, free -> free <= 3.5));
        assertTrue(Band.skyward(false, false, false, false, free -> free <= 4));
        assertTrue(Band.skyward(true, false, false, false, free -> free <= 3.5));
        assertFalse(Band.skyward(true, false, false, false, free -> free <= 2.5));
    }

    @Test
    void theWallStaysOnTheGroundForAPlayerInWaterOrOnAClimb() {
        assertFalse(Band.skyward(false, false, false, true, free -> true));
        assertFalse(Band.skyward(true, false, false, true, free -> true));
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

    private static boolean sent(final Look look, final double along) {
        return Band.seen(LONG, look, 150, 0, false, panel -> Band.Ground.flat(64)).keySet().stream()
                .anyMatch(panel -> Math.abs(panel.z() - Wall.INSET) < 1e-6 && Math.abs(panel.x() - 150 - along) < 0.05);
    }

    @Test
    void theTintCarriesQuarterBlockTopFootDropAndSeamDeltasForTheShader() {
        for (final int topQ : new int[] {Band.LOWEST_Q, -4, 0, 255, 256, 257, 320 * 4, Band.HIGHEST_Q}) {
            for (final int dropSteps : new int[] {0, 1, 3, 6, 7}) {
                final int foot = (int) Math.floor(topQ * 0.25) - dropSteps * 4;
                for (final int leftQ : new int[] {-Band.MAX_SEAM_DELTA, -5, 0, 5, Band.MAX_SEAM_DELTA}) {
                    for (final int rightQ : new int[] {-Band.MAX_SEAM_DELTA, -3, 0, 7, Band.MAX_SEAM_DELTA}) {
                        final Band.Ground ground = new Band.Ground(foot, topQ, leftQ, rightQ);
                        final int rgb = Band.tint(ground);
                        assertFalse(rgb == 0xFFFFFF, "known ground must never collide with UNKNOWN white");
                        final Decoded decoded = decodeGround(rgb);
                        assertEquals(topQ * 0.25, decoded.top(), 1e-9);
                        assertEquals(leftQ, decoded.leftQ());
                        assertEquals(rightQ, decoded.rightQ());
                        if (dropSteps == 7) {
                            assertEquals(7, decoded.footDrop());
                        } else {
                            assertTrue(decoded.top() - decoded.footDrop() * 4.0 <= foot + 1e-9);
                        }
                    }
                }
            }
        }
    }

    @Test
    void anUnknownGroundEncodesAsWhite() {
        assertEquals(0xFFFFFF, Band.tint(Band.Ground.UNKNOWN));
        assertTrue(decodeGround(Band.tint(Band.Ground.UNKNOWN)).unknown());
    }

    private record Decoded(boolean unknown, double top, int footDrop, int leftQ, int rightQ) {}

    /** What item.vsh reads from the 24-bit tint for the ground. */
    private static Decoded decodeGround(final int rgb) {
        if (rgb == 0xFFFFFF) {
            return new Decoded(true, 0, 0, 0, 0);
        }
        final int topQ = ((rgb >> 13) & 2047) + Band.LOWEST_Q;
        final int footDrop = (rgb >> 10) & 7;
        final int leftQ = ((rgb >> 5) & 31) - Band.MAX_SEAM_DELTA;
        final int rightQ = (rgb & 31) - Band.MAX_SEAM_DELTA;
        return new Decoded(false, topQ * 0.25, footDrop, leftQ, rightQ);
    }
}
