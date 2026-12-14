package eu.nordtal.season.bridgemod.area;

import java.util.ArrayList;
import java.util.List;

/**
 * One polygon of an area as the editor holds it: corners name blocks, as the server's areas do.
 *
 * @param heights whether the area has a bottom and a top, which a flat border region has not
 * @param bottom the lowest block of the area, used only with heights
 * @param top the highest block of the area, used only with heights
 */
public record AreaPolygon(String label, List<Corner> corners, boolean heights, int bottom, int top) {

    /** The block column of one corner. */
    public record Corner(int x, int z) {}

    public AreaPolygon {
        corners = List.copyOf(corners);
    }

    /** Returns a copy with {@code corner} at {@code index}. */
    public AreaPolygon withCorner(final int index, final Corner corner) {
        final List<Corner> moved = new ArrayList<>(corners);
        moved.set(index, corner);
        return new AreaPolygon(label, moved, heights, bottom, top);
    }

    /** Returns a copy with {@code corner} inserted at {@code index}. */
    public AreaPolygon withInserted(final int index, final Corner corner) {
        final List<Corner> grown = new ArrayList<>(corners);
        grown.add(index, corner);
        return new AreaPolygon(label, grown, heights, bottom, top);
    }

    /** Returns a copy without the corner at {@code index}. */
    public AreaPolygon withoutCorner(final int index) {
        final List<Corner> shrunk = new ArrayList<>(corners);
        shrunk.remove(index);
        return new AreaPolygon(label, shrunk, heights, bottom, top);
    }

    /** Returns a copy with the given bottom and top. */
    public AreaPolygon withHeights(final int newBottom, final int newTop) {
        return new AreaPolygon(label, corners, heights, newBottom, newTop);
    }
}
