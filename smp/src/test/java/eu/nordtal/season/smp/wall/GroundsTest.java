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
    void netherShapeSmoothsLedgeToChasmDropsContinuouslyWhileKeepingFootGrounded() {
        final List<Panel> panels = row();
        // Upper ledge at y 70 for x <= 49, sheer chasm down to lava at y 32 for x >= 50.
        final IntUnaryOperator chasm = x -> x <= 49 ? 70 : 32;
        final Band.Ground ledgeEdge = Grounds.shapeWithSeams(new Panel(49.5, 0.03, 0f), panels, near -> {
            final int s = chasm.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });
        final Band.Ground chasmEdge = Grounds.shapeWithSeams(new Panel(50.5, 0.03, 0f), panels, near -> {
            final int s = chasm.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });

        // Ledge edge reaches full height y 70 while chasm edge curves down smoothly with foot anchored to lava y 32.
        assertEquals(70.0, ledgeEdge.top(), 1e-6);
        assertEquals(32, ledgeEdge.foot());
        assertEquals(32, chasmEdge.foot());
        final Band.Ground chasmSlope = Grounds.shapeWithSeams(new Panel(53.5, 0.03, 0f), panels, near -> {
            final int s = chasm.applyAsInt((int) Math.floor(near.x()));
            return new Grounds.Surface(s, s);
        });
        assertTrue(chasmEdge.top() <= 70.0 && chasmEdge.top() > 68.0, "smooth drop start: " + chasmEdge);
        assertTrue(chasmSlope.top() < 70.0 && chasmSlope.top() > 65.0, "smooth drop slope: " + chasmSlope);
        assertEquals(
                ledgeEdge.top() + 0.125 * ledgeEdge.rightQ(),
                chasmEdge.top() + 0.125 * chasmEdge.leftQ(),
                1e-9,
                "ledge-to-chasm seam must match continuously");
    }

    @Test
    void playerBuiltPillarInsideTheBorderLeavesSurfaceUnchangedWhileOutsideControlsTop() {
        // Panel at z = 0.03 with yaw 0 points inward along +z; outside is z < 0.
        final Panel panel = new Panel(10.5, 0.03, 0f);

        // Building a tall pillar 0.5 and 1.5 blocks inside must not raise high or change low.
        assertEquals(new Grounds.Surface(64, 64), Grounds.surfaceAt(panel, (x, z) -> z >= 0 ? 95 : 64));
        // Digging a pit inside lowers foot for ground penetration while leaving top at outside height.
        assertEquals(new Grounds.Surface(64, 52), Grounds.surfaceAt(panel, (x, z) -> z >= 0 ? 52 : 64));
        // Natural outside hill controls top while low tracks the lowest side for penetration.
        assertEquals(new Grounds.Surface(80, 64), Grounds.surfaceAt(panel, (x, z) -> z < 0 ? 80 : 64));

        // On a diagonal edge, building on every editable block (center inside border) must still leave top unchanged.
        final Wall diag = new Wall(List.of(WallTest.area(0, 0, 20, 0, 20, 20, 0, 10)));
        for (final Panel p : diag.near(10, 5, 20)) {
            final Grounds.Surface surface = Grounds.surfaceAt(p, (x, z) -> {
                final int bx = (int) Math.floor(x);
                final int bz = (int) Math.floor(z);
                return BorderWall.outside(diag, bx, bz) ? 64 : 96;
            });
            assertEquals(64, surface.high(), "editable inside pillar must not raise diagonal panel " + p);
        }
    }

    @Test
    void unloadedOutsideChunkFallsBackToLoadedInsideWhileAllUnloadedReturnsNull() {
        final Panel panel = new Panel(10.5, 0.03, 0f);

        assertEquals(
                new Grounds.Surface(70, 64, false),
                Grounds.surfaceAt(panel, (x, z) -> z < 0 ? Grounds.UNLOADED : z >= 1.0 ? 64 : 70));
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

        // End void panels blend over SPREAD from an island to fixed END_VOID_GROUND regardless of player reach.
        final List<Panel> panels = row();
        final java.util.function.Function<Panel, Grounds.Surface> island =
                p -> p.x() < 20.0 ? new Grounds.Surface(75, 75) : Grounds.Surface.VOID;
        final Band.Ground nearIsland = Grounds.shapeWithSeams(panels.get(25), panels, island, Grounds.END_VOID_GROUND);
        final Band.Ground farVoid = Grounds.shapeWithSeams(panels.get(70), panels, island, Grounds.END_VOID_GROUND);
        assertTrue(nearIsland.top() > Grounds.END_VOID_GROUND && nearIsland.top() < 75.0);
        assertEquals(Grounds.END_VOID_GROUND, farVoid.top(), 1e-6);
    }

    @Test
    void onOpenGroundTheWallStandsOnItWithZeroSlope() {
        assertEquals(Band.Ground.flat(64), shaped(50, x -> 64));
    }

    @Test
    void aTallHillFollowsNaturalTerrainContinuouslyWithoutAPlateauCap() {
        final IntUnaryOperator hill = x -> x >= 50 ? 96 : 64;
        final List<Panel> panels = row();

        // No 20-block MAX_RISE plateau: at x=50 the top reaches the full hilltop height y=96 while foot reaches y=64.
        final Band.Ground topEdge = shaped(50, hill);
        assertEquals(64, topEdge.foot());
        assertEquals(96.0, topEdge.top(), 1e-6);

        // Adjacent panels carry exact matching quarter-block seam deltas across the entire slope.
        for (int x = 32; x < 68; x++) {
            final Band.Ground left = Grounds.shapeWithSeams(new Panel(x + 0.5, 0.03, 0f), panels, near -> {
                final int s = hill.applyAsInt((int) Math.floor(near.x()));
                return new Grounds.Surface(s, s);
            });
            final Band.Ground right = Grounds.shapeWithSeams(new Panel(x + 1.5, 0.03, 0f), panels, near -> {
                final int s = hill.applyAsInt((int) Math.floor(near.x()));
                return new Grounds.Surface(s, s);
            });
            assertEquals(
                    left.top() + 0.125 * left.rightQ(),
                    right.top() + 0.125 * right.leftQ(),
                    1e-9,
                    "seam mismatch between " + x + " and " + (x + 1));
        }
    }

    @Test
    void aSteepRimTransitionsSmoothlyWithoutLargeSteps() {
        final IntUnaryOperator rim = x -> x <= 12 ? 40 : 63;

        double previousTop = shaped(13, rim).top();
        for (int x = 14; x <= 30; x++) {
            final double currentTop = shaped(x, rim).top();
            assertTrue(
                    Math.abs(currentTop - previousTop) <= 2.5,
                    "large step at x=" + x + " from " + previousTop + " to " + currentTop);
            previousTop = currentTop;
        }
        assertEquals(63.0, previousTop, 1e-6);
    }

    @Test
    void fillUnknownBorrowsNearestLoadedEdgeNeighbourAndInterpolatesGaps() {
        final Map<Panel, Band.Ground> map = new HashMap<>();
        final Panel p0 = new Panel(0.5, 0.03, 0f, 0, 1L, false, 1.0);
        final Panel p1 = new Panel(1.5, 0.03, 0f, 1, 1L, false, 1.0);
        final Panel p2 = new Panel(2.5, 0.03, 0f, 2, 1L, false, 1.0);
        final Panel p3 = new Panel(3.5, 0.03, 0f, 3, 1L, false, 1.0);
        map.put(p0, Band.Ground.flat(64));
        map.put(p1, Band.Ground.UNKNOWN);
        map.put(p2, Band.Ground.flat(68));
        map.put(p3, Band.Ground.UNKNOWN);

        Grounds.fillUnknown(map);

        assertEquals(66.0, map.get(p1).top(), 1e-6, "gap between known panels interpolates smoothly");
        assertEquals(64, map.get(p1).foot());
        assertEquals(68.0, map.get(p3).top(), 1e-6, "trailing unloaded panel borrows nearest loaded neighbour");
        assertEquals(68, map.get(p3).foot());
    }

    @Test
    void aPanelWithoutItsSurfaceIsUnknownAndAnUnknownNeighbourIsLeftOut() {
        final Panel panel = new Panel(50.5, 0.03, 0f);

        assertEquals(Band.Ground.UNKNOWN, Grounds.shape(panel, row(), near -> null));
        assertEquals(
                Band.Ground.flat(64),
                Grounds.shape(panel, row(), near -> near.equals(panel) ? new Grounds.Surface(64, 64) : null));
    }

    @Test
    void perpendicularEdgesMeetingAtASlopedCornerSmoothAcrossTheCornerSeam() {
        final Wall square = new Wall(List.of(WallTest.area(0, 0, 20, 0, 20, 20, 0, 20)));
        final List<Panel> nearCorner = square.near(20, 0, 18);
        final List<Panel> atCorner = square.near(20, 0, 0.8);
        assertEquals(2, atCorner.size());
        final Panel pA = atCorner.get(0);
        final Panel pB = atCorner.get(1);
        final java.util.function.Function<Panel, Grounds.Surface> hill = p -> {
            final int h = p.yaw() == pA.yaw() ? 64 : 68;
            return new Grounds.Surface(h, h);
        };
        final Band.Ground gA = Grounds.shapeWithSeams(pA, nearCorner, hill);
        final Band.Ground gB = Grounds.shapeWithSeams(pB, nearCorner, hill);
        assertTrue(gA.top() > 64.0 && gB.top() <= 68.0, "corner panels follow smooth slope across the corner: " + gA);
        final double seamA = cornerSeamHeight(pA, gA, 20.0 - Wall.INSET, Wall.INSET);
        final double seamB = cornerSeamHeight(pB, gB, 20.0 - Wall.INSET, Wall.INSET);
        assertEquals(seamA, seamB, 1e-9, "shared corner endpoint heights must match across perpendicular edges");
    }

    private static double cornerSeamHeight(
            final Panel panel, final Band.Ground ground, final double cornerX, final double cornerZ) {
        final double[] t = Grounds.tangent(panel.yaw());
        final double along = (cornerX - panel.x()) * t[0] + (cornerZ - panel.z()) * t[1];
        return ground.top() + 0.125 * (along < 0 ? ground.leftQ() : ground.rightQ());
    }

    @Test
    void narrowConcaveNotchDoesNotTrustEditablePillarAcrossNotchAsOutsideSurface() {
        // Two 10x10 arms separated by a 1-block-wide outside notch at x in (10, 11).
        final Wall uShape = new Wall(List.of(
                WallTest.area(0, 0, 10, 0, 10, 10, 0, 10),
                WallTest.area(11, 0, 21, 0, 21, 10, 11, 10),
                WallTest.area(0, 10, 21, 10, 21, 20, 0, 20)));
        final Panel notchEdge = uShape.near(10, 5, 0.6).stream()
                .filter(p -> Math.abs(p.x() - (10.0 - Wall.INSET)) < 0.1)
                .findFirst()
                .orElseThrow();
        final Grounds.Surface read = Grounds.surfaceAt(
                notchEdge,
                (x, z) -> BorderWall.outside(uShape, (int) Math.floor(x), (int) Math.floor(z)) ? 64 : 96,
                (x, z) -> BorderWall.outside(uShape, (int) Math.floor(x), (int) Math.floor(z)));
        assertEquals(64, read.high(), "1.25-block probe landing in opposite editable arm must fall back to 0.5 notch");
    }

    @Test
    void fillUnknownAndContinuousSeamsBridgeWidthChangesAndVerticalCliffs() {
        final Map<Panel, Band.Ground> map = new HashMap<>();
        final Panel stub = new Panel(0.25, 0.03, 0f, 0, 1L, false, 0.5);
        final Panel unit1 = new Panel(1.0, 0.03, 0f, 1, 1L, false, 1.0);
        final Panel unit2 = new Panel(2.0, 0.03, 0f, 2, 1L, false, 1.0);
        map.put(stub, Band.Ground.UNKNOWN);
        map.put(unit1, Band.Ground.flat(64));
        map.put(unit2, Band.Ground.flat(68));
        Grounds.fillUnknown(map);
        assertEquals(64.0, map.get(stub).top(), 1e-6, "unloaded corner stub must fill from adjacent unit panel");

        // A 128-block vertical cliff relaxes so every adjacent pair stays within MAX_SEAM_DELTA (15 quarter-blocks).
        final Map<Panel, Band.Ground> cliff = new HashMap<>();
        for (int i = 0; i < 40; i++) {
            final int h = i < 20 ? 0 : 128;
            cliff.put(new Panel(i + 0.5, 0.03, 0f, i, 2L, false, 1.0), Band.Ground.flat(h));
        }
        Grounds.enforceContinuousSeams(cliff);
        for (int i = 0; i < 39; i++) {
            final Band.Ground a = cliff.get(new Panel(i + 0.5, 0.03, 0f, i, 2L, false, 1.0));
            final Band.Ground b = cliff.get(new Panel(i + 1.5, 0.03, 0f, i + 1, 2L, false, 1.0));
            assertTrue(
                    Math.abs(b.topQ() - a.topQ()) <= Band.MAX_SEAM_DELTA,
                    "relaxed cliff delta must fit MAX_SEAM_DELTA at " + i);
            assertEquals(a.top() + 0.125 * a.rightQ(), b.top() + 0.125 * b.leftQ(), 1e-9);
        }
    }

    @Test
    void blockColumnCacheReusesSurfaceReadsAcrossMovingFrontStepsAndEvictsWhenFull() {
        final Map<Grounds.ColumnKey, Grounds.ColumnRead> cols = new HashMap<>();
        final int[] probes = {0};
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

        final int refreshed = Grounds.readCachedColumn(cols, 200, 5, 0, 1_000L + Grounds.FRESH, () -> {
            probes[0]++;
            return 80;
        });
        assertEquals(80, refreshed);
        assertEquals(2, probes[0]);

        final int unloaded = Grounds.readCachedColumn(cols, 201, 5, 0, 1_000L, () -> Grounds.UNLOADED);
        assertEquals(Grounds.UNLOADED, unloaded);
        assertFalse(cols.containsKey(new Grounds.ColumnKey(201, 5, 0)));

        // Filling past the 16384-entry cap evicts expired reads first and clears when all entries remain fresh.
        cols.clear();
        for (int i = 0; i < 16_384; i++) {
            cols.put(new Grounds.ColumnKey(i, 0, 0), new Grounds.ColumnRead(64, 1_000L));
        }
        Grounds.readCachedColumn(cols, 99_999, 0, 0, 1_000L + Grounds.FRESH, () -> 70);
        assertEquals(1, cols.size(), "expired entries must be evicted at capacity");
        for (int i = 0; i < 16_383; i++) {
            cols.put(new Grounds.ColumnKey(i, 1, 0), new Grounds.ColumnRead(64, 1_000L + Grounds.FRESH));
        }
        Grounds.readCachedColumn(cols, 99_998, 1, 0, 1_000L + Grounds.FRESH + 10, () -> 71);
        assertEquals(1, cols.size(), "full fresh cache must clear to stay bounded");
    }

    @Test
    void valleyBetweenHigherRimsBridgesWithoutSaddleDip() {
        // Rim at y=64 (x<=26), deep valley at y=50 (x=46..58), far ridge at y=70 (x>=76).
        final IntUnaryOperator valley = x -> {
            if (x <= 26) {
                return 64;
            }
            if (x <= 45) {
                return 64 - (int) Math.round(14.0 * (x - 26) / 19.0);
            }
            if (x <= 58) {
                return 50;
            }
            if (x <= 75) {
                return 50 + (int) Math.round(20.0 * (x - 58) / 18.0);
            }
            return 70;
        };
        double prev = shaped(26, valley).top();
        assertTrue(prev >= 64.0, "near rim must stay at least at meadow height: " + prev);
        for (int x = 27; x <= 76; x++) {
            final double cur = shaped(x, valley).top();
            assertTrue(cur >= 64.0, "valley floor must bridge above meadow rim without dipping at x=" + x + ": " + cur);
            assertTrue(
                    cur >= prev - 0.5,
                    "bridged valley must not form a saddle dip between x=" + (x - 1) + " and x=" + x);
            prev = cur;
        }
        assertEquals(70.0, shaped(76, valley).top(), 1e-6);
    }

    @Test
    void steppedShelfBesideHigherCliffProducesMonotonicSawtoothFreeContour() {
        // Reproduces the Nether shelf-to-lava drop beside a rising cliff: shelf y=64 at x<=49, lava y=57 at 50..73,
        // cliff y=85 at x>=74.
        final IntUnaryOperator netherShelf = x -> {
            if (x <= 39) {
                return 67;
            }
            if (x <= 49) {
                return 64;
            }
            if (x <= 73) {
                return 57;
            }
            return 85;
        };
        double prev = shaped(45, netherShelf).top();
        for (int x = 46; x <= 74; x++) {
            final double cur = shaped(x, netherShelf).top();
            assertTrue(cur >= prev - 1e-6, "sawtooth dip at x=" + x + " from " + prev + " to " + cur);
            assertTrue(cur - prev <= 1.0, "abrupt jump at x=" + x + " from " + prev + " to " + cur);
            prev = cur;
        }
        assertEquals(85.0, prev, 1e-6);
    }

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
