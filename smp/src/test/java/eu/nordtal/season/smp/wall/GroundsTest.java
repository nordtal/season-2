package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.Test;

class GroundsTest {

    @Test
    void aCeilingWorldScansDownwardFromThePlayersHeightAndIgnoresTheRoof() {
        // Bedrock roof at y 127, open cavern below, netherrack floor at y 32.
        final int ground = Grounds.floorFrom(65, 0, 128, y -> y == 127 || y <= 32);

        assertEquals(33, ground);
    }

    @Test
    void aCeilingWorldReturnsTheTopOfASolidBlockAtTheStartingHeight() {
        assertEquals(66, Grounds.floorFrom(65, 0, 128, y -> y <= 70));
    }

    @Test
    void aCeilingWorldFallsBackToTheWorldBottomWhenNothingHoldsBelow() {
        assertEquals(0, Grounds.floorFrom(65, 0, 128, y -> y == 127));
    }

    @Test
    void aCeilingWorldClampsTheStartingHeightIntoTheWorldRange() {
        assertEquals(128, Grounds.floorFrom(200, 0, 128, y -> y == 127));
        assertEquals(0, Grounds.floorFrom(-10, 0, 128, y -> false));
    }

    @Test
    void ceilingFloorAnchorsToActualTerrainLedgesOverhangsAndLavaInsteadOfPlayerHeight() {
        // Open cavern at y 65 above lava at y 31 drops cleanly to lava surface y 32.
        assertEquals(32, Grounds.ceilingFloor(65, 0, 256, y -> y >= 127 || y <= 31));
        // Ledge rising above eye height (solid up to y 68, air at y 69) anchors to ledge top y 69.
        assertEquals(69, Grounds.ceilingFloor(65, 0, 256, y -> y >= 127 || y <= 68));
        // Finite overhang at y 64..70 (air at y 71 above) with cave floor at y 50 anchors to floor y 51, not y 71.
        assertEquals(51, Grounds.ceilingFloor(66, 0, 256, y -> (y >= 64 && y <= 70) || y <= 50));
        // Solid cliff wall extending far above and below eye height returns EMPTY so adjacent open columns win.
        assertEquals(Grounds.EMPTY, Grounds.ceilingFloor(65, 0, 256, y -> true));
        // Standing on the Nether roof (air at y 129 above bedrock at y 127) anchors to y 128.
        assertEquals(128, Grounds.ceilingFloor(129, 0, 256, y -> y <= 127));
    }

    @Test
    void netherShapeAnchorsEachColumnDirectlyAndDropsCleanlyIntoChasms() {
        final List<Panel> panels = row();
        // Upper ledge at y 70 for x <= 49, sheer chasm down to lava at y 32 for x >= 50.
        final IntUnaryOperator chasm = x -> x <= 49 ? 70 : 32;
        final Band.Ground ledgeEdge = Grounds.shapeCeilingWithSeams(new Panel(49.5, 0.03, 0f), panels, near -> {
            final int s = chasm.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });
        final Band.Ground chasmEdge = Grounds.shapeCeilingWithSeams(new Panel(50.5, 0.03, 0f), panels, near -> {
            final int s = chasm.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });

        // Ledge edge stays at y 70 without being pulled down; chasm edge drops straight to y 32 without floating.
        assertEquals(new Band.Ground(70, 0, 0, 0), ledgeEdge);
        assertEquals(new Band.Ground(32, 0, 0, 0), chasmEdge);

        // A small 3-block step still tilts smoothly across the seam.
        final IntUnaryOperator step = x -> x <= 49 ? 70 : 67;
        final Band.Ground stepLeft = Grounds.shapeCeilingWithSeams(new Panel(49.5, 0.03, 0f), panels, near -> {
            final int s = step.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });
        assertEquals(new Band.Ground(70, 0, 0, -3), stepLeft);
    }

    @Test
    void aPillarOneAndAHalfBlocksInsideIsHighAndLeavesTheLowSurface() {
        // Panel at z = 0.03 with yaw 0 points inward along +z.
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(new Grounds.Surface(80, 64), Grounds.surfaceAt(panel, (x, z) -> z >= 1.0 ? 80 : 64));
    }

    @Test
    void aBlockOutsideTheEdgeIsNotHigh() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(new Grounds.Surface(64, 64), Grounds.surfaceAt(panel, (x, z) -> z < 0 ? 80 : 64));
    }

    @Test
    void anUnloadedOutsideChunkKeepsLoadedInsideGroundHeights() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(
                new Grounds.Surface(80, 64, false),
                Grounds.surfaceAt(panel, (x, z) -> z < 0 ? Grounds.UNLOADED : z >= 1.0 ? 80 : 64));
    }

    @Test
    void aSingleLoadedInsideChunkIsUsedWhenTheOtherInsideChunkIsUnloaded() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(
                new Grounds.Surface(80, 80, false),
                Grounds.surfaceAt(panel, (x, z) -> z >= 1.0 ? 80 : Grounds.UNLOADED));
        assertEquals(
                new Grounds.Surface(80, 64, false),
                Grounds.surfaceAt(panel, (x, z) -> z > 0 && z < 1.0 ? Grounds.UNLOADED : z < 0 ? 64 : 80));
        assertEquals(
                new Grounds.Surface(70, 70, false),
                Grounds.surfaceAt(panel, (x, z) -> z > 0 && z < 1.0 ? 70 : Grounds.UNLOADED));
        assertEquals(
                new Grounds.Surface(70, 64, false),
                Grounds.surfaceAt(panel, (x, z) -> z >= 1.0 ? Grounds.UNLOADED : z < 0 ? 64 : 70));
    }

    @Test
    void whenBothInsideChunksAreUnloadedNoSurfaceIsReturned() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertNull(Grounds.surfaceAt(panel, (x, z) -> z < 0 ? 64 : Grounds.UNLOADED));
        assertNull(Grounds.surfaceAt(panel, (x, z) -> Grounds.UNLOADED));
    }

    @Test
    void emptyVoidColumnsKeepIslandHeightsCompleteAndReturnCacheableVoidOverOpenVoid() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(new Grounds.Surface(60, 60, true), Grounds.surfaceAt(panel, (x, z) -> z < 0 ? Grounds.EMPTY : 60));
        assertEquals(
                new Grounds.Surface(60, 60, true), Grounds.surfaceAt(panel, (x, z) -> z >= 1.0 ? 60 : Grounds.EMPTY));
        assertEquals(Grounds.Surface.VOID, Grounds.surfaceAt(panel, (x, z) -> Grounds.EMPTY));
        assertNull(Grounds.surfaceAt(panel, (x, z) -> z >= 1.0 ? Grounds.EMPTY : Grounds.UNLOADED));
    }

    @Test
    void onOpenGroundTheWallStandsOnItAndDoesNotRise() {
        assertEquals(new Band.Ground(64, 0), shaped(50, x -> 64));
    }

    @Test
    void aPillarLeavesTheFootAndRaisesTheWallInABellAroundIt() {
        final IntUnaryOperator pillar = x -> x == 50 ? 74 : 64;

        assertEquals(new Band.Ground(64, 10), shaped(50, pillar));
        int before = 10;
        for (int x = 51; x <= 70; x++) {
            final Band.Ground ground = shaped(x, pillar);
            assertEquals(64, ground.foot(), "foot at " + x);
            assertTrue(ground.rise() <= before, "falls at " + x);
            assertTrue(before - ground.rise() <= 1, "no step at " + x);
            assertEquals(shaped(100 - x, pillar), ground, "the same on both sides at " + x);
            before = ground.rise();
        }
        assertEquals(0, before);
    }

    @Test
    void aLineOfBlocksOverheadWithinTheCapLeavesTheFootOnTheGround() {
        // Six blocks wide, across the edge, so the surface outside is as high as inside.
        final IntUnaryOperator line = x -> x >= 48 && x <= 53 ? 78 : 64;

        assertEquals(new Band.Ground(64, 14), shaped(50, line));
    }

    @Test
    void aHighFloatingBlockLineDoesNotPullTheGroundBandUp() {
        final Panel center = new Panel(50.5, 0.03, 0f);
        final Band.Ground ground = Grounds.shape(
                center,
                row(),
                near -> {
                    final int y = near.x() >= 48 && near.x() <= 54 ? 100 : 64;
                    return new Grounds.Surface(y, y);
                },
                (near, ceiling) -> 64);

        assertEquals(new Band.Ground(64, 0), ground);
    }

    @Test
    void aStoneWallBeforeTheBorderRaisesTheWallAlongItAndLeavesTheFoot() {
        final Panel panel = new Panel(50.5, 0.03, 0f);
        final Grounds.Surface behindStone = new Grounds.Surface(70, 64);

        assertEquals(new Band.Ground(64, 6), Grounds.shape(panel, row(), near -> behindStone));
    }

    @Test
    void highGroundKeepsItsFootWhereNothingNearbyIsLowerAndCapsItsRise() {
        final IntUnaryOperator cliff = x -> x >= 50 ? 100 : 64;

        assertEquals(new Band.Ground(100, 0), shaped(70, cliff));
        assertEquals(new Band.Ground(64, Grounds.MAX_RISE), shaped(50, cliff));
    }

    @Test
    void aSteepIslandRimDropDoesNotCreateAMultiBlockStepAtTheFootRadius() {
        final IntUnaryOperator rim = x -> x <= 12 ? 40 : 63;

        int previousTop = top(shaped(13, rim));
        for (int x = 14; x <= 30; x++) {
            final int currentTop = top(shaped(x, rim));
            assertTrue(
                    Math.abs(currentTop - previousTop) <= 1,
                    "step at x=" + x + " from " + previousTop + " to " + currentTop);
            previousTop = currentTop;
        }
        assertEquals(63, previousTop);
    }

    @Test
    void aDeepDropDoesNotJumpWhenLeavingTheSampleRadius() {
        final IntUnaryOperator drop = x -> x == 50 ? 40 : 90;
        final List<Panel> panels = row();

        assertEquals(90, top(shaped(66, drop)));
        assertEquals(90, top(shaped(67, drop)));
        for (int x = 50; x < 70; x++) {
            final Band.Ground left = Grounds.shapeWithSeams(
                    new Panel(x + 0.5, 0.03, 0f),
                    panels,
                    near -> {
                        final int surface = drop.applyAsInt((int) Math.floor(near.x()));
                        return new Grounds.Surface(surface, surface);
                    },
                    (ignored, ceiling) -> ceiling);
            final Band.Ground right = Grounds.shapeWithSeams(
                    new Panel(x + 1.5, 0.03, 0f),
                    panels,
                    near -> {
                        final int surface = drop.applyAsInt((int) Math.floor(near.x()));
                        return new Grounds.Surface(surface, surface);
                    },
                    (ignored, ceiling) -> ceiling);
            assertEquals(
                    top(left) + 0.5 * left.right(),
                    top(right) + 0.5 * right.left(),
                    1e-9,
                    "deep drop seam mismatch between " + x + " and " + (x + 1));
        }
    }

    @Test
    void adjacentPanelsOnASlopeCarryMatchingSeamDeltas() {
        final IntUnaryOperator rim = x -> x <= 12 ? 40 : 63;
        final List<Panel> panels = row();
        for (int x = 13; x < 30; x++) {
            final Band.Ground left = Grounds.shapeWithSeams(
                    new Panel(x + 0.5, 0.03, 0f),
                    panels,
                    near -> {
                        final int surface = rim.applyAsInt((int) Math.floor(near.x()));
                        return new Grounds.Surface(surface, surface);
                    },
                    (ignored, ceiling) -> ceiling);
            final Band.Ground right = Grounds.shapeWithSeams(
                    new Panel(x + 1.5, 0.03, 0f),
                    panels,
                    near -> {
                        final int surface = rim.applyAsInt((int) Math.floor(near.x()));
                        return new Grounds.Surface(surface, surface);
                    },
                    (ignored, ceiling) -> ceiling);
            assertEquals(
                    top(left) + 0.5 * left.right(),
                    top(right) + 0.5 * right.left(),
                    1e-9,
                    "seam mismatch between " + x + " and " + (x + 1));
        }
    }

    private static int top(final Band.Ground ground) {
        return ground.foot() + ground.rise();
    }

    @Test
    void aTallSolidPillarCapsItsGroundBandRiseAtMaxRise() {
        final Band.Ground ground = shaped(50, x -> x == 50 ? 200 : 64);

        assertEquals(new Band.Ground(64, Grounds.MAX_RISE), ground);
    }

    @Test
    void aPanelWithoutItsSurfaceIsUnknownAndAnUnknownNeighbourIsLeftOut() {
        final Panel panel = new Panel(50.5, 0.03, 0f);

        assertEquals(Band.Ground.UNKNOWN, Grounds.shape(panel, row(), near -> null));
        assertEquals(
                new Band.Ground(64, 0),
                Grounds.shape(panel, row(), near -> near.equals(panel) ? new Grounds.Surface(64, 64) : null));
    }

    @Test
    void perpendicularEdgesMeetingAtASlopedCornerSmoothAcrossTheCornerSeam() {
        final Wall square = new Wall(List.of(WallTest.area(0, 0, 20, 0, 20, 20, 0, 20)));
        final List<Panel> nearCorner = square.near(20, 0, 3);
        final List<Panel> atCorner = square.near(20, 0, 0.8);
        assertEquals(2, atCorner.size());
        final Panel pA = atCorner.get(0);
        final Panel pB = atCorner.get(1);
        final Band.Ground gA = Grounds.shapeCeilingWithSeams(
                pA, nearCorner, p -> new Grounds.Surface(p.yaw() == pA.yaw() ? 64 : 68, p.yaw() == pA.yaw() ? 64 : 68));
        final Band.Ground gB = Grounds.shapeCeilingWithSeams(
                pB, nearCorner, p -> new Grounds.Surface(p.yaw() == pA.yaw() ? 64 : 68, p.yaw() == pA.yaw() ? 64 : 68));
        // Each corner panel must tilt across the corner toward the adjacent perpendicular edge's height.
        assertTrue(gA.left() == 4 || gA.right() == 4, "corner panel A must receive +4 cross-corner seam delta: " + gA);
        assertTrue(
                gB.left() == -4 || gB.right() == -4, "corner panel B must receive -4 cross-corner seam delta: " + gB);
    }

    @Test
    void blockColumnCacheReusesSurfaceReadsAcrossMovingFrontStepsAndEvictsWhenFull() {
        final Map<Grounds.ColumnKey, Grounds.ColumnRead> cols = new HashMap<>();
        final int[] probes = {0};
        // Two consecutive 0.25-block front steps staying inside block (200, 5) must probe Bukkit only once.
        final int first = Grounds.readCachedColumn(cols, 200, 5, 0, 1_000L, () -> {
            probes[0]++;
            return 78;
        });
        final int second = Grounds.readCachedColumn(cols, 200, 5, 0, 1_200L, () -> {
            probes[0]++;
            return 99;
        });
        assertEquals(78, first);
        assertEquals(78, second);
        assertEquals(1, probes[0], "same block column within FRESH window must hit cache");

        // After FRESH expires, a fresh read updates the cached value.
        final int refreshed = Grounds.readCachedColumn(cols, 200, 5, 0, 1_000L + Grounds.FRESH, () -> {
            probes[0]++;
            return 80;
        });
        assertEquals(80, refreshed);
        assertEquals(2, probes[0]);

        // Unloaded chunks are never cached.
        final int unloaded = Grounds.readCachedColumn(cols, 201, 5, 0, 1_000L, () -> Grounds.UNLOADED);
        assertEquals(Grounds.UNLOADED, unloaded);
        assertFalse(cols.containsKey(new Grounds.ColumnKey(201, 5, 0)));
    }

    /** The ground of the panel at block {@code x} on an edge along x whose surface at each block is {@code height}. */
    private static Band.Ground shaped(final int x, final IntUnaryOperator height) {
        return Grounds.shape(new Panel(x + 0.5, 0.03, 0f), row(), near -> {
            final int surface = height.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(surface, surface);
        });
    }

    private static List<Panel> row() {
        return java.util.stream.IntStream.range(0, 100)
                .mapToObj(x -> new Panel(x + 0.5, 0.03, 0f))
                .toList();
    }
}
