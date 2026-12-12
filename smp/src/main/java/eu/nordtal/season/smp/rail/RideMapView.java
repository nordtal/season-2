package eu.nordtal.season.smp.rail;

import eu.nordtal.season.packbuilder.map.MapArea;
import eu.nordtal.season.packbuilder.map.MapPack;
import eu.nordtal.season.packrendering.ui.Letters;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Computes the ride map's tile viewport, panning, zooming and clipped rail pixel runs.
 * Supports 4 to 64 blocks per pixel over the play area inside the 280 by 112 viewport, and places station labels.
 */
final class RideMapView {

    /** The play area origin and side in blocks, from {@link MapArea#PLAY}. */
    static final int PLAY_MIN_X = MapArea.PLAY.minX();

    static final int PLAY_MIN_Z = MapArea.PLAY.minZ();
    static final int PLAY_SIZE = MapArea.PLAY.size();

    /** The five zoom steps in blocks per pixel, from {@link MapPack#SCALES}. */
    static final List<Integer> SCALES = MapPack.SCALES;

    static final int SCALE_MIN = SCALES.getFirst();
    static final int SCALE_DEFAULT = 8;
    static final int SCALE_MAX = SCALES.getLast();

    /** Pixels along one side of a map pack glyph, from {@link MapPack#GLYPH}. */
    static final int TILE_PX = MapPack.GLYPH;

    /** The glyph rows one text line draws, each lowered by {@link #TILE_PX}, from {@link MapPack#ROWS}. */
    static final int TILE_ROWS = MapPack.ROWS;

    /** The glyph columns drawn across the viewport. */
    static final int TILE_COLUMNS = 10;

    /** The glyphs one pan moves the view. */
    static final int PAN_TILES = 2;

    /** The map fonts' name before the blocks per pixel, from {@link MapPack#FONT}. */
    static final String FONT = MapPack.FONT;

    /** Inner terrain viewport dimensions inside the dark frame, 1 px wider on each side. */
    static final int VIEW_WIDTH = TILE_COLUMNS * TILE_PX;

    static final int VIEW_HEIGHT = MapPack.VIEW_HEIGHT;

    /** The widest name a map label shows before it is cut with an ellipsis. */
    static final int LABEL_TEXT = 97;

    private static final int BADGE_W = 17;
    private static final int BADGE_H = 13;
    private static final int MAX_BADGE_SHIFT = 10;
    private static final int BADGE_MARKER_ADVANTAGE = 2;

    /** The side of the rider's own mark, drawn where the cart badge finds no clear place. */
    static final int ORIGIN_MARK = 9;

    private static final int MAX_LABEL_SHIFT = 4;
    private static final int LABEL_MARKER_ADVANTAGE = 2;
    private static final int ROUTE_PIXEL_COST = (LABEL_TEXT + 2) * LabelBox.HEIGHT + 1;

    /** A station marker's side in pixels at close/mid zooms, centred on its station. */
    static final int MARKER = 9;

    /** A smaller station marker's side in pixels for unselected stations at far zooms (32 and 64 bpp). */
    static final int MARKER_SMALL = 5;

    private static final int FAR_ZOOM_SCALE = 32;

    /** Rasterized layer priority, painted in ascending order. */
    enum Layer {
        RAIL_EDGE((byte) 1),
        RAIL((byte) 2),
        ROUTE_EDGE((byte) 3),
        ROUTE((byte) 4);

        final byte priority;

        Layer(final byte priority) {
            this.priority = priority;
        }

        static Layer ofPriority(final byte priority) {
            return switch (priority) {
                case 1 -> RAIL_EDGE;
                case 2 -> RAIL;
                case 3 -> ROUTE_EDGE;
                case 4 -> ROUTE;
                default -> throw new IllegalArgumentException("unknown layer priority: " + priority);
            };
        }
    }

    /** One contiguous horizontal pixel run inside the viewport, in viewport coordinates. */
    record Run(int x, int y, int width, Layer layer) {}

    /** A station name's box inside the viewport, its text 1 px in from the top left corner. */
    record LabelBox(int x, int y, int width, String text, boolean destination) {

        /** The box's height: a 7 px line of capitals with 1 px above and below. */
        static final int HEIGHT = 9;

        boolean overlaps(final int ox, final int oy, final int ow, final int oh) {
            return x < ox + ow && ox < x + width && y < oy + oh && oy < y + HEIGHT;
        }
    }

    /** A station on the map at viewport pixel ({@code px}, {@code py}) with its label name and rendered side. */
    record Marker(int px, int py, String name, int size) {

        Marker(final int px, final int py, final String name) {
            this(px, py, name, MARKER);
        }
    }

    /** One viewport state: zoom scale (4 to 64 blocks/px) and top-left terrain tile indices. */
    record Viewport(int scale, int tileX, int tileY) {

        Viewport {
            if (!SCALES.contains(scale)) {
                throw new IllegalArgumentException("unsupported map scale: " + scale);
            }
            final int totalPx = PLAY_SIZE / scale;
            final int maxX = Math.max(0, Math.ceilDiv(totalPx - VIEW_WIDTH, TILE_PX));
            final int maxY = Math.max(0, Math.ceilDiv(totalPx - VIEW_HEIGHT, TILE_PX));
            tileX = Math.clamp(tileX, 0, maxX);
            tileY = Math.clamp(tileY, 0, maxY);
        }

        int columns() {
            return Math.ceilDiv(PLAY_SIZE / scale, TILE_PX);
        }

        int rows() {
            return columns();
        }

        /** Horizontal pixel offset centring the play area when it is narrower than the viewport. */
        int offsetX() {
            return Math.max(0, (VIEW_WIDTH - PLAY_SIZE / scale) / 2);
        }

        /** Vertical pixel offset centring the play area when it is shorter than the viewport. */
        int offsetY() {
            return MapPack.verticalOffset(PLAY_SIZE / scale);
        }

        int maxTileX() {
            return Math.max(0, Math.ceilDiv(PLAY_SIZE / scale - VIEW_WIDTH, TILE_PX));
        }

        int maxTileY() {
            return Math.max(0, Math.ceilDiv(PLAY_SIZE / scale - VIEW_HEIGHT, TILE_PX));
        }

        boolean canPanLeft() {
            return tileX > 0;
        }

        boolean canPanRight() {
            return tileX < maxTileX();
        }

        boolean canPanUp() {
            return tileY > 0;
        }

        boolean canPanDown() {
            return tileY < maxTileY();
        }

        boolean canZoomIn() {
            return scale > SCALE_MIN;
        }

        boolean canZoomOut() {
            return scale < SCALE_MAX;
        }

        int zoomInScale() {
            final int index = SCALES.indexOf(scale);
            return index > 0 ? SCALES.get(index - 1) : scale;
        }

        int zoomOutScale() {
            final int index = SCALES.indexOf(scale);
            return index >= 0 && index + 1 < SCALES.size() ? SCALES.get(index + 1) : scale;
        }

        Viewport pan(final int dx, final int dy) {
            return new Viewport(scale, tileX + dx * PAN_TILES, tileY + dy * PAN_TILES);
        }

        /** Switches to {@code nextScale}, keeping the current viewport centre inside the new view. */
        Viewport zoomed(final int nextScale) {
            if (nextScale == scale) {
                return this;
            }
            final int centreBlockX = PLAY_MIN_X + (tileX * TILE_PX + VIEW_WIDTH / 2 - offsetX()) * scale;
            final int centreBlockZ = PLAY_MIN_Z + (tileY * TILE_PX + VIEW_HEIGHT / 2 - offsetY()) * scale;
            return centredOn(nextScale, centreBlockX, centreBlockZ);
        }

        int pixelX(final int blockX) {
            return Math.floorDiv(blockX - PLAY_MIN_X, scale) - tileX * TILE_PX + offsetX();
        }

        int pixelY(final int blockZ) {
            return Math.floorDiv(blockZ - PLAY_MIN_Z, scale) - tileY * TILE_PX + offsetY();
        }

        boolean visible(final int px, final int py) {
            return px >= 0 && px < VIEW_WIDTH && py >= 0 && py < VIEW_HEIGHT;
        }

        /** Returns the glyph for tile ({@code tx}, {@code ty}) drawn {@code row} glyph rows below the text line. */
        String tileGlyph(final int tx, final int ty, final int row) {
            return Character.toString(MapPack.tileCodepoint(columns(), tx, ty, row));
        }

        String mapFont() {
            return FONT + scale;
        }
    }

    private RideMapView() {}

    /** Picks the initial viewport framing {@code origin} and {@code destination}, preferring 8 blocks/px. */
    static Viewport initial(
            final RailPos origin, final @Nullable RailPos destination, final boolean destinationHidden) {
        if (destination == null || destinationHidden) {
            return centredOn(SCALE_DEFAULT, origin.x(), origin.z());
        }
        final int midX = (origin.x() + destination.x()) / 2;
        final int midZ = (origin.z() + destination.z()) / 2;
        for (final int scale : SCALES) {
            if (scale < SCALE_DEFAULT) {
                continue;
            }
            final Viewport candidate = centredOn(scale, midX, midZ);
            if (candidate.visible(candidate.pixelX(origin.x()), candidate.pixelY(origin.z()))
                    && candidate.visible(candidate.pixelX(destination.x()), candidate.pixelY(destination.z()))) {
                return candidate;
            }
        }
        return centredOn(SCALE_MAX, midX, midZ);
    }

    /** Returns a viewport at {@code scale} framing ({@code blockX}, {@code blockZ}) near its centre. */
    static Viewport centredOn(final int scale, final int blockX, final int blockZ) {
        final int worldPx = Math.floorDiv(blockX - PLAY_MIN_X, scale);
        final int worldPy = Math.floorDiv(blockZ - PLAY_MIN_Z, scale);
        final int tx = Math.floorDiv(worldPx - VIEW_WIDTH / 2 + TILE_PX / 2, TILE_PX);
        final int ty = Math.floorDiv(worldPy - VIEW_HEIGHT / 2 + TILE_PX / 2, TILE_PX);
        return new Viewport(scale, tx, ty);
    }

    /** Rasterizes all edges of {@code graph} and {@code routeRails} into merged horizontal runs inside {@code view}. */
    static List<Run> rasterize(final RailGraph graph, final List<RailPos> routeRails, final Viewport view) {
        final byte[][] grid = new byte[VIEW_HEIGHT][VIEW_WIDTH];
        for (final RailEdge edge : graph.edges()) {
            plotEdge(grid, edge, view);
        }
        plotRoute(grid, routeRails, view);
        addCasing(grid, Layer.RAIL.priority, Layer.RAIL_EDGE.priority);
        addCasing(grid, Layer.ROUTE.priority, Layer.ROUTE_EDGE.priority);
        return encodeRuns(grid);
    }

    private static void plotEdge(final byte[][] grid, final RailEdge edge, final Viewport view) {
        int prevX = view.pixelX(edge.from().x());
        int prevY = view.pixelY(edge.from().z());
        paintSquare(grid, prevX, prevY, 2, Layer.RAIL.priority);
        for (final RailPos pos : edge.rails()) {
            final int px = view.pixelX(pos.x());
            final int py = view.pixelY(pos.z());
            plotSegment(grid, prevX, prevY, px, py, 2, Layer.RAIL.priority);
            prevX = px;
            prevY = py;
        }
        plotSegment(
                grid,
                prevX,
                prevY,
                view.pixelX(edge.to().x()),
                view.pixelY(edge.to().z()),
                2,
                Layer.RAIL.priority);
    }

    private static void plotRoute(final byte[][] grid, final List<RailPos> routeRails, final Viewport view) {
        if (routeRails.isEmpty()) {
            return;
        }
        int prevX = view.pixelX(routeRails.getFirst().x());
        int prevY = view.pixelY(routeRails.getFirst().z());
        paintSquare(grid, prevX, prevY, 2, Layer.ROUTE.priority);
        for (int i = 1; i < routeRails.size(); i++) {
            final int px = view.pixelX(routeRails.get(i).x());
            final int py = view.pixelY(routeRails.get(i).z());
            plotSegment(grid, prevX, prevY, px, py, 2, Layer.ROUTE.priority);
            prevX = px;
            prevY = py;
        }
    }

    private static void plotSegment(
            final byte[][] grid,
            final int x0,
            final int y0,
            final int x1,
            final int y1,
            final int size,
            final byte value) {
        final int dx = Math.abs(x1 - x0);
        final int dy = Math.abs(y1 - y0);
        final int sx = x0 < x1 ? 1 : -1;
        final int sy = y0 < y1 ? 1 : -1;
        int x = x0;
        int y = y0;
        int err = dx - dy;
        while (true) {
            if (size == 1) {
                paintPoint(grid, x, y, value);
            } else {
                paintSquare(grid, x, y, size, value);
            }
            if (x == x1 && y == y1) {
                break;
            }
            final int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                y += sy;
            }
        }
    }

    private static void paintPoint(final byte[][] grid, final int px, final int py, final byte value) {
        if (px >= 0 && px < VIEW_WIDTH && py >= 0 && py < VIEW_HEIGHT && grid[py][px] < value) {
            grid[py][px] = value;
        }
    }

    private static void paintSquare(final byte[][] grid, final int cx, final int cy, final int size, final byte value) {
        for (int dy = 0; dy < size; dy++) {
            for (int dx = 0; dx < size; dx++) {
                paintPoint(grid, cx + dx, cy + dy, value);
            }
        }
    }

    private static void addCasing(final byte[][] grid, final byte target, final byte edge) {
        for (int y = 0; y < VIEW_HEIGHT; y++) {
            for (int x = 0; x < VIEW_WIDTH; x++) {
                if (grid[y][x] != target) {
                    continue;
                }
                paintPoint(grid, x - 1, y, edge);
                paintPoint(grid, x + 1, y, edge);
                paintPoint(grid, x, y - 1, edge);
                paintPoint(grid, x, y + 1, edge);
            }
        }
    }

    private static List<Run> encodeRuns(final byte[][] grid) {
        final List<Run> runs = new ArrayList<>();
        for (int y = 0; y < VIEW_HEIGHT; y++) {
            final byte[] row = grid[y];
            int x = 0;
            while (x < VIEW_WIDTH) {
                final byte cell = row[x];
                if (cell == 0) {
                    x++;
                    continue;
                }
                int end = x + 1;
                while (end < VIEW_WIDTH && row[end] == cell) {
                    end++;
                }
                runs.add(new Run(x, y, end - x, Layer.ofPriority(cell)));
                x = end;
            }
        }
        return runs;
    }

    /**
     * Places station labels near their markers, preferring boxes clear of all rail pixels.
     * A destination can cover route pixels if none of its candidates clears the route.
     */
    static List<LabelBox> labels(
            final List<Marker> markers, final boolean destinationShown, final List<int[]> avoid, final List<Run> runs) {
        final List<LabelBox> placed = new ArrayList<>();
        final List<Integer> deferred = new ArrayList<>();
        final int[][] railCosts = railCosts(runs);
        for (int index = 0; index < markers.size(); index++) {
            final Marker marker = markers.get(index);
            if (marker.name().isEmpty()) {
                continue;
            }
            final boolean destination = index == 0 && destinationShown;
            final LabelBox label = destination
                    ? destinationLabel(markers, avoid, placed, railCosts)
                    : pickLabel(
                            index, Letters.cut(marker.name(), LABEL_TEXT), false, markers, avoid, placed, railCosts);
            if (label == null) {
                continue;
            }
            if (!destination && boxCost(railCosts, label.x(), label.y(), label.width()) > 0) {
                deferred.add(index);
            } else {
                placed.add(label);
            }
        }
        // Place rail-free labels before allowing crowded stations to cover ordinary rails.
        for (final int index : deferred) {
            final Marker marker = markers.get(index);
            final LabelBox label =
                    pickLabel(index, Letters.cut(marker.name(), LABEL_TEXT), false, markers, avoid, placed, railCosts);
            if (label != null) {
                placed.add(label);
            }
        }
        return placed;
    }

    /** Shortens the destination when its normal label cannot clear the route. */
    private static @Nullable LabelBox destinationLabel(
            final List<Marker> markers, final List<int[]> avoid, final List<LabelBox> placed, final int[][] railCosts) {
        LabelBox best = null;
        int bestCost = Integer.MAX_VALUE;
        final String name = markers.getFirst().name();
        int room = LABEL_TEXT;
        while (room > 0) {
            final String text = Letters.cut(name, room);
            final int width = Letters.visibleWidth(text);
            if (width > room || (text.equals(Letters.ELLIPSIS) && !text.equals(name))) {
                break;
            }
            final LabelBox box = pickLabel(0, text, true, markers, avoid, placed, railCosts);
            if (box != null) {
                final int cost = boxCost(railCosts, box.x(), box.y(), box.width());
                if (cost < ROUTE_PIXEL_COST) {
                    return box;
                }
                if (cost < bestCost) {
                    best = box;
                    bestCost = cost;
                }
            }
            room = width - 1;
        }
        return best;
    }

    private static @Nullable LabelBox pickLabel(
            final int markerIndex,
            final String text,
            final boolean destination,
            final List<Marker> markers,
            final List<int[]> avoid,
            final List<LabelBox> placed,
            final int[][] railCosts) {
        final int width = Letters.visibleWidth(text) + 2;
        final int maxX = VIEW_WIDTH - width;
        final int maxY = VIEW_HEIGHT - LabelBox.HEIGHT;
        final int[][] anchors = sides(markers.get(markerIndex), width);
        for (final int[] anchor : anchors) {
            anchor[0] = Math.clamp(anchor[0], 0, maxX);
            anchor[1] = Math.clamp(anchor[1], 0, maxY);
        }
        final boolean[][] tried = new boolean[maxY + 1][maxX + 1];
        LabelBox best = null;
        int bestCost = destination ? Integer.MAX_VALUE : ROUTE_PIXEL_COST;
        // Search the anchors first, then increasing Manhattan shifts from each anchor.
        for (int distance = 0; distance <= MAX_LABEL_SHIFT; distance++) {
            for (final int[] anchor : anchors) {
                for (int dx = -distance; dx <= distance; dx++) {
                    final int dy = distance - Math.abs(dx);
                    for (int offsetY = -dy; offsetY <= dy; offsetY += Math.max(1, 2 * dy)) {
                        final int x = Math.clamp(anchor[0] + dx, 0, maxX);
                        final int y = Math.clamp(anchor[1] + offsetY, 0, maxY);
                        if (tried[y][x]) {
                            continue;
                        }
                        tried[y][x] = true;
                        final int cost = boxCost(railCosts, x, y, width);
                        if (cost >= bestCost) {
                            continue;
                        }
                        final LabelBox box = new LabelBox(x, y, width, text, destination);
                        if (blocked(box, markerIndex, markers, avoid, placed)) {
                            continue;
                        }
                        if (cost == 0) {
                            return box;
                        }
                        best = box;
                        bestCost = cost;
                    }
                }
            }
        }
        return best;
    }

    /** Returns the rendered marker side for a station at {@code scale}: smaller for unselected far-zoom markers. */
    static int markerSize(final int scale, final boolean destination) {
        return !destination && scale >= FAR_ZOOM_SCALE ? MARKER_SMALL : MARKER;
    }

    /** Returns the left edge of a {@code size}-px marker centred on viewport x {@code px}, inside the viewport. */
    static int markerX(final int px, final int size) {
        return Math.clamp(px - size / 2, 0, VIEW_WIDTH - size);
    }

    /** Returns the top edge of a {@code size}-px marker centred on viewport y {@code py}, inside the viewport. */
    static int markerY(final int py, final int size) {
        return Math.clamp(py - size / 2, 0, VIEW_HEIGHT - size);
    }

    /** Returns the left edge of a standard marker centred on viewport x {@code px}, kept inside the viewport. */
    static int markerX(final int px) {
        return markerX(px, MARKER);
    }

    /** Returns the top edge of a standard marker centred on viewport y {@code py}, kept inside the viewport. */
    static int markerY(final int py) {
        return markerY(py, MARKER);
    }

    /**
     * Finds a clear box for the cart badge near {@code origin}, or {@code null} when crowded.
     * Limits the shift so the badge never drifts closer to another station than to the rider's own position.
     */
    static int @Nullable [] badgeBox(
            final RailPos origin, final boolean atStation, final Viewport view, final List<Marker> markers) {
        final int ox = view.pixelX(origin.x());
        final int oy = view.pixelY(origin.z());
        if (!view.visible(ox, oy)) {
            return null;
        }
        final int maxX = VIEW_WIDTH - BADGE_W;
        final int maxY = VIEW_HEIGHT - BADGE_H;
        final int[][] anchors = badgeAnchors(ox, oy, atStation, originMarkerSize(ox, oy, view, markers), maxX, maxY);
        for (int distance = 0; distance <= MAX_BADGE_SHIFT; distance++) {
            for (final int[] anchor : anchors) {
                final int[] found =
                        searchBadgeRing(anchor[0], anchor[1], distance, maxX, maxY, ox, oy, atStation, markers);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Returns the box of the rider's own mark centred on {@code origin}, or {@code null} outside {@code view}. */
    static int @Nullable [] originMarkBox(final RailPos origin, final Viewport view) {
        final int ox = view.pixelX(origin.x());
        final int oy = view.pixelY(origin.z());
        if (!view.visible(ox, oy)) {
            return null;
        }
        return new int[] {markerX(ox, ORIGIN_MARK), markerY(oy, ORIGIN_MARK), ORIGIN_MARK, ORIGIN_MARK};
    }

    private static int originMarkerSize(final int ox, final int oy, final Viewport view, final List<Marker> markers) {
        for (final Marker marker : markers) {
            if (marker.px() == ox && marker.py() == oy) {
                return marker.size();
            }
        }
        return markerSize(view.scale(), false);
    }

    private static int[][] badgeAnchors(
            final int ox, final int oy, final boolean atStation, final int size, final int maxX, final int maxY) {
        if (!atStation) {
            return new int[][] {{Math.clamp(ox - BADGE_W / 2, 0, maxX), Math.clamp(oy - BADGE_H / 2, 0, maxY)}};
        }
        final int left = markerX(ox, size);
        final int top = markerY(oy, size);
        final int above = top - BADGE_H - 2;
        final int below = top + size + 2;
        final int west = left - BADGE_W;
        final int east = left + size;
        return new int[][] {
            {Math.clamp(west, 0, maxX), Math.clamp(above, 0, maxY)},
            {Math.clamp(east, 0, maxX), Math.clamp(above, 0, maxY)},
            {Math.clamp(west, 0, maxX), Math.clamp(below, 0, maxY)},
            {Math.clamp(east, 0, maxX), Math.clamp(below, 0, maxY)}
        };
    }

    private static int @Nullable [] searchBadgeRing(
            final int anchorX,
            final int anchorY,
            final int distance,
            final int maxX,
            final int maxY,
            final int ox,
            final int oy,
            final boolean atStation,
            final List<Marker> markers) {
        final int left = Math.max(0, anchorX - distance);
        final int right = Math.min(maxX, anchorX + distance);
        for (int x = left; x <= right; x++) {
            final int dy = distance - Math.abs(x - anchorX);
            final int top = anchorY - dy;
            if (top >= 0 && badgeFits(x, top, ox, oy, atStation, markers)) {
                return new int[] {x, top, BADGE_W, BADGE_H};
            }
            final int bottom = anchorY + dy;
            if (dy > 0 && bottom <= maxY && badgeFits(x, bottom, ox, oy, atStation, markers)) {
                return new int[] {x, bottom, BADGE_W, BADGE_H};
            }
        }
        return null;
    }

    private static boolean badgeFits(
            final int x, final int y, final int ox, final int oy, final boolean atStation, final List<Marker> markers) {
        final double minOtherDistance = rectPointDistance(x, y, BADGE_W, BADGE_H, ox, oy) + BADGE_MARKER_ADVANTAGE;
        for (final Marker marker : markers) {
            final int size = marker.size();
            final int left = markerX(marker.px(), size);
            final int top = markerY(marker.py(), size);
            if (x + BADGE_W >= left && left + size >= x && y + BADGE_H >= top && top + size >= y) {
                return false;
            }
            final boolean isOriginStation = atStation && marker.px() == ox && marker.py() == oy;
            if (!isOriginStation
                    && rectPointDistance(x, y, BADGE_W, BADGE_H, left + size / 2, top + size / 2) < minOtherDistance) {
                return false;
            }
        }
        return true;
    }

    /** Candidate positions around a marker: sides, aligned above and below, and diagonal corners, 1 px clear. */
    private static int[][] sides(final Marker marker, final int width) {
        final int size = marker.size();
        final int x = markerX(marker.px(), size);
        final int y = markerY(marker.py(), size);
        final int top = y + size / 2 - LabelBox.HEIGHT / 2;
        final int centre = x + size / 2 - width / 2;
        final int above = y - 1 - LabelBox.HEIGHT;
        final int below = y + size + 1;
        final int right = x + size + 1;
        final int left = x - 1 - width;
        return new int[][] {
            {right, top},
            {left, top},
            {centre, above},
            {centre, below},
            {x, above},
            {x + size - width, above},
            {x, below},
            {x + size - width, below},
            {right, above},
            {left, above},
            {right, below},
            {left, below}
        };
    }

    private static boolean blocked(
            final LabelBox box,
            final int markerIndex,
            final List<Marker> markers,
            final List<int[]> avoid,
            final List<LabelBox> placed) {
        final Marker marker = markers.get(markerIndex);
        final double minOtherDistance = markerDistance(
                        box, markerX(marker.px(), marker.size()), markerY(marker.py(), marker.size()), marker.size())
                + LABEL_MARKER_ADVANTAGE;
        for (int index = 0; index < markers.size(); index++) {
            final Marker other = markers.get(index);
            final int size = other.size();
            final int x = markerX(other.px(), size);
            final int y = markerY(other.py(), size);
            if (box.overlaps(x - 1, y - 1, size + 2, size + 2)
                    || (index != markerIndex && markerDistance(box, x, y, size) < minOtherDistance)) {
                return true;
            }
        }
        for (final int[] rect : avoid) {
            if (box.overlaps(rect[0] - 1, rect[1] - 1, rect[2] + 2, rect[3] + 2)) {
                return true;
            }
        }
        for (final LabelBox other : placed) {
            if (box.overlaps(other.x() - 1, other.y() - 1, other.width() + 2, LabelBox.HEIGHT + 2)) {
                return true;
            }
        }
        return false;
    }

    /** Measures from the rendered marker centre to the nearest pixel of the label box. */
    private static double markerDistance(final LabelBox box, final int markerX, final int markerY, final int size) {
        return rectPointDistance(
                box.x(), box.y(), box.width(), LabelBox.HEIGHT, markerX + size / 2, markerY + size / 2);
    }

    private static double rectPointDistance(
            final int rx, final int ry, final int rw, final int rh, final int px, final int py) {
        final int dx = px - Math.clamp(px, rx, rx + rw - 1);
        final int dy = py - Math.clamp(py, ry, ry + rh - 1);
        return Math.sqrt(dx * dx + dy * dy);
    }

    /** Sums the visible rail costs so a label can measure any rectangle with four lookups. */
    private static int[][] railCosts(final List<Run> runs) {
        final int[][] summed = new int[VIEW_HEIGHT + 1][VIEW_WIDTH + 1];
        for (final Run run : runs) {
            final boolean route = run.layer() == Layer.ROUTE || run.layer() == Layer.ROUTE_EDGE;
            final int cost = route ? ROUTE_PIXEL_COST : 1;
            for (int x = run.x(); x < run.x() + run.width(); x++) {
                summed[run.y() + 1][x + 1] = cost;
            }
        }
        for (int y = 1; y <= VIEW_HEIGHT; y++) {
            int row = 0;
            for (int x = 1; x <= VIEW_WIDTH; x++) {
                row += summed[y][x];
                summed[y][x] = row + summed[y - 1][x];
            }
        }
        return summed;
    }

    private static int boxCost(final int[][] summed, final int x, final int y, final int width) {
        final int right = x + width;
        final int bottom = y + LabelBox.HEIGHT;
        return summed[bottom][right] - summed[bottom][x] - summed[y][right] + summed[y][x];
    }
}
