package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ViewerTest {

    private static final long WHOLE = Band.STRETCH_TICKS * 50L;

    @Test
    void aNewViewersPanelsAreTheBandOnTheGround() {
        final Viewer viewer = new Viewer("nordtal");

        assertEquals(0, viewer.stretched(1_000_000));
        assertEquals(0, viewer.left(1_000_000));
    }

    @Test
    void aTurnStretchesThePanelsEvenlyOverTheWholeTime() {
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 1_000_000);

        assertEquals(0, viewer.stretched(1_000_000));
        assertEquals(Band.STRETCH_TICKS, viewer.left(1_000_000));
        assertEquals(0.5, viewer.stretched(1_000_000 + WHOLE / 2));
        assertEquals(Band.STRETCH_TICKS / 2, viewer.left(1_000_000 + WHOLE / 2));
        assertEquals(1, viewer.stretched(1_000_000 + 2 * WHOLE));
        assertEquals(0, viewer.left(1_000_000 + 2 * WHOLE));
    }

    @Test
    void aTurnHalfWayStartsFromWhereThePanelsAreAndTakesTheWholeTimeAgain() {
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 1_000_000);
        viewer.turn(false, 1_000_000 + WHOLE / 2);

        assertEquals(0.5, viewer.stretched(1_000_000 + WHOLE / 2));
        assertEquals(0.25, viewer.stretched(1_000_000 + WHOLE));
        assertEquals(0, viewer.stretched(1_000_000 + 3 * WHOLE / 2));
    }

    @Test
    void feetAnchorUpdatesOnlyWhenPlayerLeavesOneBlockBand() {
        final Viewer viewer = new Viewer("nordtal");
        assertEquals(64, viewer.anchorFeet(64.2));
        assertEquals(64, viewer.anchorFeet(65.9));
        assertEquals(64, viewer.anchorFeet(63.0));
        assertEquals(66, viewer.anchorFeet(66.1));
        assertEquals(66, viewer.anchorFeet(65.0));
        assertEquals(64, viewer.anchorFeet(64.9));
    }

    @Test
    void landingKeepsTheShownFlightSegmentsUntilTheWallHasSunk() {
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 1_000_000);
        viewer.markSkyReveal(3);
        viewer.turn(false, 1_000_000 + 2 * WHOLE);

        assertEquals(3, viewer.lastSkyReveal());
        assertEquals(3, WallDisplay.skyReveal(viewer, 96, viewer.stretched(1_000_000 + 2 * WHOLE), -64, 320, true));
        assertEquals(0, WallDisplay.skyReveal(viewer, 96, viewer.stretched(1_000_000 + 4 * WHOLE), -64, 320, true));
    }

    @Test
    void flightRevealsOneMoreSegmentPerTickAndARedrawAddsNone() {
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 1_000_000);

        assertEquals(1, WallDisplay.skyReveal(viewer, 200, 0, -64, 320, true));
        viewer.markSkyReveal(1);
        assertEquals(1, WallDisplay.skyReveal(viewer, 200, 0.1, -64, 320, false));
        assertEquals(2, WallDisplay.skyReveal(viewer, 200, 0.1, -64, 320, true));
    }
}
