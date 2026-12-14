package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import java.util.List;
import org.junit.jupiter.api.Test;

class PolygonFootprintTest {

    private static final List<Corner> L_SHAPE = List.of(
            new Corner(0, 0),
            new Corner(12, 0),
            new Corner(12, 6),
            new Corner(6, 6),
            new Corner(6, 12),
            new Corner(0, 12));

    @Test
    void theOutlineRunsAroundTheCornerBlocks() {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(L_SHAPE);
        assertEquals(new PolygonFootprint.Point(0, 0), outline.get(0));
        assertEquals(new PolygonFootprint.Point(13, 0), outline.get(1));
        assertEquals(new PolygonFootprint.Point(13, 7), outline.get(2));
        assertEquals(new PolygonFootprint.Point(7, 7), outline.get(3));
    }

    @Test
    void theOutlineHoldsTheCentreOfEveryBoundaryBlockAndLeavesTheCutOut() {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(L_SHAPE);
        assertTrue(PolygonFootprint.contains(outline, 12.5, 6.5));
        assertTrue(PolygonFootprint.contains(outline, 6.5, 11.5));
        assertFalse(PolygonFootprint.contains(outline, 7.5, 7.5));
    }

    @Test
    void theFillOfAConcavePolygonCoversItsAreaOnce() {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(L_SHAPE);
        double area = 0;
        for (final int[] t : PolygonFootprint.triangulate(outline)) {
            final PolygonFootprint.Point a = outline.get(t[0]);
            final PolygonFootprint.Point b = outline.get(t[1]);
            final PolygonFootprint.Point c = outline.get(t[2]);
            area += Math.abs((b.x() - a.x()) * (c.z() - a.z()) - (b.z() - a.z()) * (c.x() - a.x())) / 2;
        }
        // 13 by 7 plus 7 by 6: the blocks the L holds.
        assertEquals(13 * 7 + 7 * 6, area, 1e-3);
    }
}
