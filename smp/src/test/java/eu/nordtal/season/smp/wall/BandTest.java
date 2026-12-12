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
    void aGroundedPanelCoversFromBelowFootToTopWithoutOvershoot() {
        final Band.Ground flat = new Band.Ground(64, 0);
        assertEquals(
                new Band.Range(64 - Band.BELOW, 64 + Band.OVERWORLD_ABOVE),
                Band.groundedRange(Look.FIELD, flat, 64, 5));
        assertEquals(new Band.Range(64 - Band.BELOW, 64 + Band.ABOVE), Band.groundedRange(Look.NETHER, flat, 64, 5));

        final Band.Ground risen = new Band.Ground(64, Grounds.MAX_RISE);
        assertEquals(new Band.Range(61, 84 + Band.ABOVE), Band.groundedRange(Look.NETHER, risen, 64, 5));

        final Band.Ground sloped = new Band.Ground(64, 4, 2, 6);
        final Band.Range range = Band.groundedRange(Look.FIELD, sloped, 64, 5);
        assertEquals(64 + 4 + Band.OVERWORLD_ABOVE + 3, range.top());
        assertEquals(64 - Band.BELOW, range.bottom());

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
        // In the Overworld, a nearby floating player expands the panel to cover their floating band plus margin.
        assertEquals(
                new Band.Range(29, 70 + Band.OVERWORLD_ABOVE + Band.HYSTERESIS_MARGIN),
                Band.groundedRange(Look.FIELD, chasmLava, 70, 10));
        // In an Overworld cave below surface ground, nearby panels follow the cave height plus margin.
        final Band.Ground surface = new Band.Ground(70, 0);
        assertEquals(
                20 + Band.OVERWORLD_ABOVE + Band.HYSTERESIS_MARGIN,
                Band.groundedRange(Look.FIELD, surface, 20, 10).top());
    }

    @Test
    void heightHysteresisMarginKeepsSkyZeroBitIdentical() {
        final int anchorF = 64;
        for (final Look look : new Look[] {Look.FIELD, Look.END}) {
            final double above = Band.above(look);
            for (final double playerY :
                    new double[] {anchorF - 1.0, anchorF - 0.1, anchorF, anchorF + 0.9, anchorF + 1.9}) {
                final Band.Range unknown = Band.groundedRange(look, Band.Ground.UNKNOWN, anchorF, 10);
                final double unknownBaseTop = playerY + above;
                assertTrue(unknown.top() - unknownBaseTop < 8.0, "unknown sky must stay 0");
                assertTrue(unknown.bottom() <= playerY - Band.BELOW);
                assertTrue(unknown.top() >= playerY + above);

                final Band.Ground caveGround = new Band.Ground(anchorF + 20, 0);
                final Band.Range cave = Band.groundedRange(look, caveGround, anchorF, 10);
                final double caveBaseTop = caveGround.foot() + above;
                assertTrue(cave.top() - caveBaseTop < 8.0, "cave sky must stay 0");

                final Band.Ground lowGround = new Band.Ground(anchorF - 30, 0);
                final Band.Range floating = Band.groundedRange(look, lowGround, anchorF, 10);
                final double floatBaseTop = Math.max(lowGround.foot() + above, playerY + above);
                assertTrue(floating.top() - floatBaseTop < 8.0, "float sky must stay 0");
                assertTrue(floating.top() >= playerY + above);
            }
        }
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
    void theWallRisesForAFlyingPlayerAtEveryHeightAndIgnoresGroundElytraHops() {
        assertTrue(Band.skyward(false, true, false, false, free -> false));
        assertTrue(Band.skyward(false, true, false, true, free -> false));
        // Brief ground elytra double-space hop (< 3 blocks free below) must not trigger skyward rise.
        assertFalse(Band.skyward(false, false, true, false, free -> free <= 1.5));
        assertFalse(Band.skyward(false, false, true, false, free -> free <= 2.9));
        // Actual elytra takeoff (>= 3 blocks free below) triggers skyward rise.
        assertTrue(Band.skyward(false, false, true, false, free -> free <= 3.0));
        // Once risen, low swooping while still gliding keeps the skyward wall up until landing.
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

    /** Whether a player at 150, 0 is sent a panel near {@code along} blocks away. */
    private static boolean sent(final Look look, final double along) {
        return Band.seen(LONG, look, 150, 0, false, panel -> new Band.Ground(64, 0)).keySet().stream()
                .anyMatch(panel -> Math.abs(panel.z() - Wall.INSET) < 1e-6 && Math.abs(panel.x() - 150 - along) < 0.05);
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
