package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.Corner;
import java.util.ArrayList;
import java.util.List;

/**
 * One polygon of an area as the editor holds it: corners name blocks, as the server's areas do.
 *
 * @param id the server's identifier for this polygon
 * @param color the RGB tint used when the polygon is valid
 * @param heights whether the area has a bottom and a top, which a flat border region has not
 */
public record AreaPolygon(
        String id, String label, int color, List<Corner> corners, boolean heights, int bottom, int top) {

    public AreaPolygon {
        corners = List.copyOf(corners);
    }

    /** Builds a client polygon from a wire {@link AreaProtocol.PolygonRegion}. */
    public static AreaPolygon from(final AreaProtocol.PolygonRegion region) {
        return new AreaPolygon(
                region.id(),
                region.label(),
                region.color(),
                region.corners(),
                region.heights(),
                region.bottom(),
                region.top());
    }

    /** Returns a copy with {@code corner} at {@code index}. */
    public AreaPolygon withCorner(final int index, final Corner corner) {
        final List<Corner> moved = new ArrayList<>(corners);
        moved.set(index, corner);
        return new AreaPolygon(id, label, color, moved, heights, bottom, top);
    }

    /** Returns a copy with {@code corner} inserted at {@code index}. */
    public AreaPolygon withInserted(final int index, final Corner corner) {
        final List<Corner> grown = new ArrayList<>(corners);
        grown.add(index, corner);
        return new AreaPolygon(id, label, color, grown, heights, bottom, top);
    }

    /** Returns a copy without the corner at {@code index}. */
    public AreaPolygon withoutCorner(final int index) {
        final List<Corner> shrunk = new ArrayList<>(corners);
        shrunk.remove(index);
        return new AreaPolygon(id, label, color, shrunk, heights, bottom, top);
    }

    /** Returns a copy with the given bottom and top. */
    public AreaPolygon withHeights(final int newBottom, final int newTop) {
        return new AreaPolygon(id, label, color, corners, heights, newBottom, newTop);
    }
}
