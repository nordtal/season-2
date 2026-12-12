package eu.nordtal.season.smp.rail;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packrendering.ui.Letters;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Tests map viewport panning, zooming, full-area coverage, rail interpolation, and destination label clamping. */
class RideMapViewTest {

    @Test
    void pansAndZoomsAcrossAllFiveScalesAndDisablesOutOfBoundsEdges() {
        final RideMapView.Viewport close = new RideMapView.Viewport(RideMapView.SCALE_MIN, 0, 0);
        assertFalse(close.canPanLeft());
        assertFalse(close.canPanUp());
        assertTrue(close.canPanRight());
        assertTrue(close.canPanDown());
        assertFalse(close.canZoomIn());
        assertTrue(close.canZoomOut());
        assertEquals(8, close.zoomOutScale());
        assertEquals("nordtal:terrain_v6_4", close.mapFont());
        assertEquals(Character.toString(0xF0000), close.tileGlyph(0, 0, 0));
        assertEquals(Character.toString(0xF0000 + 3 * 0x2000 + 90 + 1), close.tileGlyph(1, 1, 3));

        final RideMapView.Viewport mid = close.zoomed(16);
        assertEquals(16, mid.scale());
        assertTrue(mid.canZoomIn());
        assertTrue(mid.canZoomOut());
        assertEquals(8, mid.zoomInScale());
        assertEquals(32, mid.zoomOutScale());
        assertEquals("nordtal:terrain_v6_16", mid.mapFont());

        final RideMapView.Viewport full = mid.zoomed(RideMapView.SCALE_MAX);
        assertEquals(RideMapView.SCALE_MAX, full.scale());
        assertTrue(full.canZoomIn());
        assertFalse(full.canZoomOut());
        assertFalse(full.canPanLeft());
        assertFalse(full.canPanRight());
        assertEquals(2, full.maxTileY(), "the whole world is one pan step taller than the view");
        assertEquals(62, full.offsetX());
        assertEquals(0, full.offsetY());

        final RideMapView.Viewport regional = new RideMapView.Viewport(32, 0, 0);
        assertEquals(0, regional.offsetX());
        assertEquals(0, regional.offsetY());

        final RideMapView.Viewport max = new RideMapView.Viewport(16, 99, 99);
        assertEquals(13, max.tileX());
        assertEquals(19, max.tileY());
        assertFalse(max.canPanRight());
        assertFalse(max.canPanDown());
    }

    @Test
    void everyCoordinateInThePlayAreaIsReachableWithZeroVerticalOrHorizontalDeadZones() {
        for (final int scale : RideMapView.SCALES) {
            for (int z = 0; z < RideMapView.PLAY_SIZE; z += scale) {
                final RideMapView.Viewport view = RideMapView.centredOn(scale, 5000, z);
                assertTrue(
                        view.visible(view.pixelX(5000), view.pixelY(z)),
                        "z=" + z + " at scale=" + scale + " must be visible");
            }
            for (int x = 0; x < RideMapView.PLAY_SIZE; x += scale) {
                final RideMapView.Viewport view = RideMapView.centredOn(scale, x, 5000);
                assertTrue(
                        view.visible(view.pixelX(x), view.pixelY(5000)),
                        "x=" + x + " at scale=" + scale + " must be visible");
            }
        }
    }

    @Test
    void initialViewportFramesNearbyStationsAtDefaultScaleAndDistantStationsAtWiderScales() {
        final RailPos origin = new RailPos(400, 64, 400);
        final RailPos nearby = new RailPos(800, 64, 560);
        final RideMapView.Viewport close = RideMapView.initial(origin, nearby, false);
        assertEquals(RideMapView.SCALE_DEFAULT, close.scale());
        assertTrue(close.visible(close.pixelX(origin.x()), close.pixelY(origin.z())));
        assertTrue(close.visible(close.pixelX(nearby.x()), close.pixelY(nearby.z())));

        final RailPos regional = new RailPos(4000, 64, 1600);
        final RideMapView.Viewport mid = RideMapView.initial(origin, regional, false);
        assertEquals(16, mid.scale());
        assertTrue(mid.visible(mid.pixelX(origin.x()), mid.pixelY(origin.z())));
        assertTrue(mid.visible(mid.pixelX(regional.x()), mid.pixelY(regional.z())));

        final RailPos acrossWorld = new RailPos(9000, 64, 5000);
        final RideMapView.Viewport world = RideMapView.initial(origin, acrossWorld, false);
        assertEquals(64, world.scale());
        assertTrue(world.visible(world.pixelX(origin.x()), world.pixelY(origin.z())));
        assertTrue(world.visible(world.pixelX(acrossWorld.x()), world.pixelY(acrossWorld.z())));

        final RideMapView.Viewport hiddenDest = RideMapView.initial(origin, acrossWorld, true);
        assertEquals(RideMapView.SCALE_DEFAULT, hiddenDest.scale());
        assertTrue(hiddenDest.visible(hiddenDest.pixelX(origin.x()), hiddenDest.pixelY(origin.z())));
    }

    @Test
    void rasterizesSparseEdgesAsContinuousClippedSegments() {
        final RailPos a = new RailPos(160, 64, 160);
        final RailPos b = new RailPos(320, 64, 160);
        final RailPos off = new RailPos(9000, 64, 9000);
        final RailGraph graph = new RailGraph(
                List.of(a, b, off), List.of(), List.of(RailEdge.of(a, b, List.of()), RailEdge.of(b, off, List.of())));
        final RideMapView.Viewport view = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0);

        final List<RideMapView.Run> runs = RideMapView.rasterize(graph, List.of(a, b), view);

        final int routePixels = runs.stream()
                .filter(run -> run.layer() == RideMapView.Layer.ROUTE)
                .mapToInt(RideMapView.Run::width)
                .sum();
        assertTrue(routePixels >= 40, "sparse endpoints must interpolate into a continuous route line");
        assertTrue(runs.stream()
                .allMatch(run -> run.x() >= 0
                        && run.x() + run.width() <= RideMapView.VIEW_WIDTH
                        && run.y() >= 0
                        && run.y() < RideMapView.VIEW_HEIGHT));
    }

    @Test
    void zoomingKeepsTheViewsCentreWithinHalfAGlyph() {
        for (int tileX = 6; tileX <= 18; tileX += 3) {
            final RideMapView.Viewport close = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, tileX, tileX);
            final int centre =
                    close.tileX() * RideMapView.TILE_PX * close.scale() + RideMapView.VIEW_WIDTH / 2 * close.scale();
            final RideMapView.Viewport far = close.zoomed(16);
            final int farCentre =
                    far.tileX() * RideMapView.TILE_PX * far.scale() + RideMapView.VIEW_WIDTH / 2 * far.scale();
            assertTrue(
                    Math.abs(farCentre - centre) <= RideMapView.TILE_PX / 2 * far.scale(),
                    "tile " + tileX + ": centre " + centre + " became " + farCentre);
        }
    }

    @Test
    void theDestinationAlwaysGetsALabelAndNoLabelCoversAnotherOrLeavesTheView() {
        final List<RideMapView.Marker> markers = List.of(
                new RideMapView.Marker(170, 105, "Bernsteinbucht am Nordfjordhafen"),
                new RideMapView.Marker(40, 40, "Mill"),
                new RideMapView.Marker(52, 40, "North Gate"),
                new RideMapView.Marker(46, 50, "Quarry"),
                new RideMapView.Marker(46, 30, "Market"),
                new RideMapView.Marker(100, 60, ""));

        final List<RideMapView.LabelBox> boxes =
                RideMapView.labels(markers, true, List.of(new int[] {0, 0, 17, 13}), List.of());

        assertTrue(
                boxes.getFirst().text().startsWith("Bernstein"),
                boxes.getFirst().text());
        assertTrue(boxes.getFirst().text().endsWith("…"), boxes.getFirst().text());
        for (final RideMapView.LabelBox box : boxes) {
            assertTrue(box.x() >= 0 && box.y() >= 0, box.toString());
            assertTrue(box.x() + box.width() <= RideMapView.VIEW_WIDTH, box.toString());
            assertTrue(box.y() + RideMapView.LabelBox.HEIGHT <= RideMapView.VIEW_HEIGHT, box.toString());
            for (final RideMapView.LabelBox other : boxes) {
                if (!other.equals(box)) {
                    assertFalse(
                            box.overlaps(other.x(), other.y(), other.width(), RideMapView.LabelBox.HEIGHT),
                            box + " covers " + other);
                }
            }
        }
        assertTrue(boxes.size() < markers.size(), "a crowded or unnamed station shows no label");
    }

    @Test
    void aLabelInACornerMovesInsideTheViewAndNeverCoversItsOwnMarker() {
        final List<RideMapView.LabelBox> corner =
                RideMapView.labels(List.of(new RideMapView.Marker(175, 109, "Harbour")), true, List.of(), List.of());
        final RideMapView.LabelBox destination = corner.getFirst();
        assertFalse(destination.overlaps(
                RideMapView.markerX(175), RideMapView.markerY(109), RideMapView.MARKER, RideMapView.MARKER));

        final List<RideMapView.LabelBox> origin = RideMapView.labels(
                List.of(new RideMapView.Marker(100, 60, "Market"), new RideMapView.Marker(0, 0, "Mill")),
                true,
                List.of(),
                List.of());
        assertEquals(2, origin.size(), "a lone station in the corner keeps its name");
        assertEquals(RideMapView.MARKER + 1, origin.get(1).x());
        assertEquals(0, origin.get(1).y());
    }

    @Test
    void labelWidthCapMatchesReferenceAndLabelsKeepClearanceFromCartBadge() {
        assertEquals(97, RideMapView.LABEL_TEXT);
        final int[] badge = {60, 44, 17, 13};
        final List<RideMapView.LabelBox> boxes =
                RideMapView.labels(List.of(new RideMapView.Marker(55, 50, "Spawn")), true, List.of(badge), List.of());
        final RideMapView.LabelBox box = boxes.getFirst();
        assertFalse(
                box.overlaps(badge[0] - 1, badge[1] - 1, badge[2] + 2, badge[3] + 2),
                box + " must keep 1 px clearance from cart badge");
    }

    @Test
    void aCrowdedDestinationLabelShortensToClearRailsAndMarkersAtBothZooms() {
        for (final int scale : List.of(8, 16)) {
            final RideMapView.Viewport view = new RideMapView.Viewport(scale, 0, 0);
            final RailPos destination = new RailPos(40 * scale, 64, 20 * scale);
            final RailPos origin = new RailPos(40 * scale, 64, 65 * scale);
            final RailPos railStart = new RailPos(0, 64, 20 * scale);
            final RailPos railEnd = new RailPos(175 * scale, 64, 20 * scale);
            final RailGraph graph = new RailGraph(
                    List.of(origin, destination, railStart, railEnd),
                    List.of(),
                    List.of(RailEdge.of(origin, destination, List.of()), RailEdge.of(railStart, railEnd, List.of())));
            final List<RideMapView.Run> runs = RideMapView.rasterize(graph, List.of(origin, destination), view);
            final List<RideMapView.Marker> markers = List.of(
                    new RideMapView.Marker(
                            view.pixelX(destination.x()),
                            view.pixelY(destination.z()),
                            "Ferry Landing at Saltmarsh Point"),
                    new RideMapView.Marker(90, 10, ""),
                    new RideMapView.Marker(93, 25, "Quarry"));

            final List<RideMapView.LabelBox> labels = RideMapView.labels(markers, true, List.of(), runs);

            assertEquals(2, labels.size(), "both named stations keep labels at scale " + scale);
            final RideMapView.LabelBox selected = labels.getFirst();
            assertTrue(selected.destination());
            assertTrue(selected.text().startsWith("Ferry"));
            assertTrue(selected.width()
                    < Letters.visibleWidth(Letters.cut(markers.getFirst().name(), RideMapView.LABEL_TEXT)) + 2);
            for (final RideMapView.LabelBox label : labels) {
                for (final RideMapView.Marker marker : markers) {
                    assertFalse(
                            label.overlaps(
                                    RideMapView.markerX(marker.px()),
                                    RideMapView.markerY(marker.py()),
                                    RideMapView.MARKER,
                                    RideMapView.MARKER),
                            label + " covers " + marker + " at scale " + scale);
                }
                for (final RideMapView.Run run : runs) {
                    assertFalse(
                            label.overlaps(run.x(), run.y(), run.width(), 1),
                            label + " covers " + run + " at scale " + scale);
                }
            }
        }
    }

    @Test
    void aLabelUsesOrdinaryRailBeforeMovingCloserToAnotherStationsMarker() {
        final String name = "Mill";
        final int clearX = 57;
        final int clearY = 37;
        final int clearWidth = Letters.visibleWidth(name) + 2;
        final List<RideMapView.Run> rails = railsOutsideBox(RideMapView.Layer.RAIL, clearX, clearY, clearWidth);
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(50, 40, name), new RideMapView.Marker(65, 31, ""));

        final List<RideMapView.LabelBox> labels = RideMapView.labels(markers, false, List.of(), rails);

        assertEquals(1, labels.size());
        final RideMapView.LabelBox label = labels.getFirst();
        assertFalse(label.x() == clearX && label.y() == clearY, "the rail-free box is closer to the unnamed marker");
    }

    @Test
    void neighbouringStationLabelsLeaveOnePixelBetweenTheirBoxes() {
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(50, 40, "Mill"), new RideMapView.Marker(50, 49, "Quarry"));

        final List<RideMapView.LabelBox> labels = RideMapView.labels(markers, true, List.of(), List.of());

        assertEquals(2, labels.size());
        final RideMapView.LabelBox first = labels.getFirst();
        final RideMapView.LabelBox second = labels.getLast();
        assertFalse(
                second.overlaps(first.x() - 1, first.y() - 1, first.width() + 2, RideMapView.LabelBox.HEIGHT + 2),
                second + " touches " + first);
    }

    @Test
    void aLabelUsesOrdinaryRailBeforeTyingWithAnotherStationsMarker() {
        final String name = "Mill";
        final int clearX = 56;
        final int clearY = 36;
        final int clearWidth = Letters.visibleWidth(name) + 2;
        final List<RideMapView.Run> rails = railsOutsideBox(RideMapView.Layer.RAIL, clearX, clearY, clearWidth);
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(50, 40, name), new RideMapView.Marker(62, 30, ""));

        final List<RideMapView.LabelBox> labels = RideMapView.labels(markers, false, List.of(), rails);

        assertEquals(1, labels.size());
        final RideMapView.LabelBox label = labels.getFirst();
        assertFalse(label.x() == clearX && label.y() == clearY, "the rail-free box is six pixels from both markers");
    }

    @Test
    void aLabelRejectsANearTieEvenWhenItsOwnMarkerIsCloser() {
        final String name = "Mill";
        final int clearX = 56;
        final int clearY = 36;
        final int clearWidth = Letters.visibleWidth(name) + 2;
        final List<RideMapView.Run> rails = railsOutsideBox(RideMapView.Layer.RAIL, clearX, clearY, clearWidth);
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(50, 40, name), new RideMapView.Marker(62, 29, ""));

        final RideMapView.LabelBox label =
                RideMapView.labels(markers, false, List.of(), rails).getFirst();

        assertFalse(label.x() == clearX && label.y() == clearY, "six versus seven pixels is ambiguous");
    }

    @Test
    void aLabelAcceptsATwoPixelDistanceAdvantage() {
        final String name = "Mill";
        final int clearX = 56;
        final int clearY = 36;
        final int clearWidth = Letters.visibleWidth(name) + 2;
        final List<RideMapView.Run> rails = railsOutsideBox(RideMapView.Layer.RAIL, clearX, clearY, clearWidth);
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(50, 40, name), new RideMapView.Marker(62, 28, ""));

        final RideMapView.LabelBox label =
                RideMapView.labels(markers, false, List.of(), rails).getFirst();

        assertEquals(clearX, label.x());
        assertEquals(clearY, label.y());
    }

    @Test
    void theCartBadgeMatchesTheReferenceOffsetAtAnUncrowdedStation() {
        final RideMapView.Viewport view = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0);
        final RailPos origin = new RailPos(80 * view.scale(), 64, 50 * view.scale());
        final List<RideMapView.Marker> markers = List.of(new RideMapView.Marker(80, 50, "Spawn"));

        assertArrayEquals(new int[] {59, 31, 17, 13}, RideMapView.badgeBox(origin, true, view, markers));
    }

    @Test
    void theCartBadgeClearsNearbyMarkersAndClampedViewportEdges() {
        final RideMapView.Viewport view = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0);
        for (final int[] point : new int[][] {{80, 50}, {5, 50}, {80, 2}, {0, 0}}) {
            final int x = point[0];
            final int y = point[1];
            final RailPos origin = new RailPos(x * view.scale(), 64, y * view.scale());
            final List<RideMapView.Marker> markers = List.of(
                    new RideMapView.Marker(x, y, "Spawn"),
                    new RideMapView.Marker(
                            Math.clamp(x - 17, 0, RideMapView.VIEW_WIDTH - 1),
                            Math.clamp(y - 10, 0, RideMapView.VIEW_HEIGHT - 1),
                            ""));
            final int[] badge = RideMapView.badgeBox(origin, true, view, markers);

            assertNotNull(badge);
            assertTrue(badge[0] >= 0 && badge[0] + badge[2] <= RideMapView.VIEW_WIDTH);
            assertTrue(badge[1] >= 0 && badge[1] + badge[3] <= RideMapView.VIEW_HEIGHT);
            for (final RideMapView.Marker marker : markers) {
                final int left = RideMapView.markerX(marker.px(), marker.size());
                final int top = RideMapView.markerY(marker.py(), marker.size());
                assertTrue(
                        badge[0] + badge[2] < left
                                || left + marker.size() < badge[0]
                                || badge[1] + badge[3] < top
                                || top + marker.size() < badge[1],
                        "badge must leave a pixel clear of " + marker);
            }
        }
        final int right = RideMapView.VIEW_WIDTH - 1;
        final int bottom = RideMapView.VIEW_HEIGHT - 1;
        final RailPos corner = new RailPos(right * view.scale(), 64, bottom * view.scale());
        assertTrue(view.visible(view.pixelX(corner.x()), view.pixelY(corner.z())), "the corner lies inside the view");
        final List<RideMapView.Marker> walledCorner = List.of(
                new RideMapView.Marker(right, bottom, "Spawn"),
                new RideMapView.Marker(right - 17, bottom - 10, "Harbour"));
        assertEquals(null, RideMapView.badgeBox(corner, true, view, walledCorner));
    }

    @Test
    void theCartBadgeIsOmittedWhenCrowdedClusterLeavesNoClearPositionNearOrigin() {
        final RideMapView.Viewport view = new RideMapView.Viewport(64, 0, 0);
        final RailPos origin = new RailPos(4700, 64, 3500);
        final int ox = view.pixelX(origin.x());
        final int oy = view.pixelY(origin.z());
        final List<RideMapView.Marker> markers = List.of(
                new RideMapView.Marker(ox, oy, "Spawn", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox - 5, oy - 5, "Quarry", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox + 5, oy - 5, "Mill", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox - 5, oy + 5, "Harbour", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox + 5, oy + 5, "Lighthouse", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox, oy - 9, "North Gate", RideMapView.MARKER_SMALL),
                new RideMapView.Marker(ox, oy + 9, "South Gate", RideMapView.MARKER_SMALL));

        assertEquals(null, RideMapView.badgeBox(origin, true, view, markers));

        final List<RideMapView.Marker> samePixelStation =
                List.of(new RideMapView.Marker(ox, oy, "Unrelated", RideMapView.MARKER_SMALL));
        assertEquals(null, RideMapView.badgeBox(origin, false, view, samePixelStation));
    }

    @Test
    void theRidersMarkCentresOnTheOriginStaysInsideTheViewAndIsOmittedOutsideIt() {
        final RideMapView.Viewport view = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0);
        final int half = RideMapView.ORIGIN_MARK / 2;
        final RailPos inside =
                new RailPos(RideMapView.PLAY_MIN_X + 80 * view.scale(), 64, RideMapView.PLAY_MIN_Z + 50 * view.scale());
        final int ox = view.pixelX(inside.x());
        final int oy = view.pixelY(inside.z());

        assertArrayEquals(
                new int[] {ox - half, oy - half, RideMapView.ORIGIN_MARK, RideMapView.ORIGIN_MARK},
                RideMapView.originMarkBox(inside, view));

        final RailPos corner = new RailPos(RideMapView.PLAY_MIN_X, 64, RideMapView.PLAY_MIN_Z);
        assertTrue(view.visible(view.pixelX(corner.x()), view.pixelY(corner.z())));
        assertArrayEquals(
                new int[] {0, 0, RideMapView.ORIGIN_MARK, RideMapView.ORIGIN_MARK},
                RideMapView.originMarkBox(corner, view));

        final RailPos outside =
                new RailPos(RideMapView.PLAY_MIN_X + (RideMapView.VIEW_WIDTH + 40) * view.scale(), 64, inside.z());
        assertEquals(null, RideMapView.originMarkBox(outside, view));
    }

    @Test
    void farZoomsUseSmallerMarkersForUnselectedStationsAndFullSizeForDestination() {
        assertEquals(RideMapView.MARKER, RideMapView.markerSize(4, false));
        assertEquals(RideMapView.MARKER, RideMapView.markerSize(8, false));
        assertEquals(RideMapView.MARKER, RideMapView.markerSize(16, false));
        assertEquals(RideMapView.MARKER_SMALL, RideMapView.markerSize(32, false));
        assertEquals(RideMapView.MARKER_SMALL, RideMapView.markerSize(64, false));
        assertEquals(RideMapView.MARKER, RideMapView.markerSize(32, true));
        assertEquals(RideMapView.MARKER, RideMapView.markerSize(64, true));
    }

    @Test
    void aShorterDestinationLabelKeepsTheChosenRouteVisible() {
        final int clearWidth = Letters.visibleWidth("Ferry" + Letters.ELLIPSIS) + 2;
        final List<RideMapView.Run> route = railsOutsideBox(RideMapView.Layer.ROUTE, 46, 51, clearWidth);
        final List<RideMapView.Marker> markers =
                List.of(new RideMapView.Marker(40, 55, "Ferry Landing at Saltmarsh Point"));

        final RideMapView.LabelBox label =
                RideMapView.labels(markers, true, List.of(), route).getFirst();

        assertTrue(label.destination());
        assertTrue(label.text().startsWith("Ferry"));
        for (final RideMapView.Run run : route) {
            assertFalse(label.overlaps(run.x(), run.y(), run.width(), 1), label + " covers " + run);
        }
    }

    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void anEllipsisStationNameCanFallBackToRouteOverlap() {
        final List<RideMapView.Run> route = railsOutsideBox(RideMapView.Layer.ROUTE, 46, 51, 1);
        final List<RideMapView.Marker> markers = List.of(new RideMapView.Marker(40, 55, Letters.ELLIPSIS));

        final RideMapView.LabelBox label =
                RideMapView.labels(markers, true, List.of(), route).getFirst();

        assertTrue(label.destination());
        assertEquals(Letters.ELLIPSIS, label.text());
    }

    private static List<RideMapView.Run> railsOutsideBox(
            final RideMapView.Layer layer, final int left, final int top, final int width) {
        final List<RideMapView.Run> rails = new ArrayList<>();
        final int right = left + width;
        for (int y = 0; y < RideMapView.VIEW_HEIGHT; y++) {
            if (y >= top && y < top + RideMapView.LabelBox.HEIGHT) {
                rails.add(new RideMapView.Run(0, y, left, layer));
                rails.add(new RideMapView.Run(right, y, RideMapView.VIEW_WIDTH - right, layer));
            } else {
                rails.add(new RideMapView.Run(0, y, RideMapView.VIEW_WIDTH, layer));
            }
        }
        return rails;
    }

    @Test
    void labelsAvoidChosenRouteAndRailsAtBothZoomScalesAndKeepDenseStationLabels() {
        final RailPos origin = new RailPos(320, 64, 480);
        final RailPos elbow = new RailPos(640, 64, 480);
        final RailPos dest = new RailPos(640, 64, 320);
        final RailPos north = new RailPos(320, 64, 240);
        final RailGraph graph = new RailGraph(
                List.of(origin, dest, north),
                List.of(),
                List.of(RailEdge.of(origin, dest, List.of(elbow)), RailEdge.of(origin, north, List.of())));
        for (final int scale : List.of(8, 16)) {
            final RideMapView.Viewport view = RideMapView.centredOn(scale, 480, 400);
            final List<RideMapView.Run> runs = RideMapView.rasterize(graph, List.of(origin, elbow, dest), view);
            final List<RideMapView.Marker> markers = List.of(
                    new RideMapView.Marker(
                            view.pixelX(dest.x()), view.pixelY(dest.z()), "Ferry Landing at Saltmarsh Point"),
                    new RideMapView.Marker(view.pixelX(origin.x()), view.pixelY(origin.z()), "Spawn"),
                    new RideMapView.Marker(view.pixelX(north.x()), view.pixelY(north.z()), "North Gate"));
            final int[] badge = {view.pixelX(origin.x()) - 17, view.pixelY(origin.z()) - 15, 17, 13};

            final List<RideMapView.LabelBox> boxes = RideMapView.labels(markers, true, List.of(badge), runs);

            assertEquals(3, boxes.size(), "all stations keep labels at scale " + scale);
            for (final RideMapView.LabelBox box : boxes) {
                assertFalse(
                        box.overlaps(badge[0] - 1, badge[1] - 1, badge[2] + 2, badge[3] + 2),
                        box + " must stay clear of cart badge at scale " + scale);
                for (final RideMapView.Run run : runs) {
                    if (run.layer() == RideMapView.Layer.ROUTE || run.layer() == RideMapView.Layer.ROUTE_EDGE) {
                        assertFalse(
                                box.overlaps(run.x(), run.y(), run.width(), 1),
                                box + " must not cover chosen route " + run + " at scale " + scale);
                    }
                }
            }
        }

        final List<RideMapView.Run> denseRails = new ArrayList<>();
        for (int y = 0; y < RideMapView.VIEW_HEIGHT; y += 3) {
            denseRails.add(new RideMapView.Run(0, y, RideMapView.VIEW_WIDTH, RideMapView.Layer.RAIL));
        }
        final List<RideMapView.LabelBox> dense = RideMapView.labels(
                List.of(new RideMapView.Marker(120, 80, "Dest"), new RideMapView.Marker(40, 40, "Junction")),
                true,
                List.of(),
                denseRails);
        assertEquals(2, dense.size(), "a station on dense non-route rails still keeps a label");
    }
}
