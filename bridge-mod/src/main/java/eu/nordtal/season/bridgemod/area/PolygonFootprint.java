// Adapted from PolygonFootprint of OneLiteFeatherNET/Ducula under the Apache License 2.0, see NOTICE.
package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import java.util.ArrayList;
import java.util.List;

/**
 * The outline and fill of a polygon whose corners name blocks.
 * The corner blocks belong to the polygon, so the outline runs around the blocks and not through their centres,
 * as the server's block containment counts them.
 */
final class PolygonFootprint {

    private static final float HALF_BLOCK = 0.5f;
    private static final float MIN_MITER = 0.1f;
    // Normals pointing in almost opposite directions belong to the tip of a dead end.
    private static final float DEAD_END_DOT = -0.999f;

    /** A point of the outline in world coordinates. */
    record Point(float x, float z) {}

    private PolygonFootprint() {}

    /**
     * Returns the outline that encloses every block of the polygon, in the order of the corners.
     * The tip of a dead end, where the outline runs back on the same line, gets two points.
     */
    static List<Point> outline(final List<Corner> corners) {
        final int n = corners.size();
        final List<Point> centres = new ArrayList<>(n);
        for (final Corner corner : corners) {
            centres.add(new Point(corner.x() + HALF_BLOCK, corner.z() + HALF_BLOCK));
        }
        if (n < 3) {
            return centres;
        }
        final float orientation = Math.signum(signedArea(centres));
        final List<Point> outline = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            final Point previous = centres.get((i + n - 1) % n);
            final Point current = centres.get(i);
            final Point next = centres.get((i + 1) % n);
            final Point n1 = outwardNormal(previous, current, orientation);
            final Point n2 = outwardNormal(current, next, orientation);
            if (isDeadEndTip(n1, n2)) {
                // The normals cancel each other out, so the tip is closed with a square cap.
                final float dx = -n1.z() * orientation;
                final float dz = n1.x() * orientation;
                outline.add(
                        new Point(current.x() + (n1.x() + dx) * HALF_BLOCK, current.z() + (n1.z() + dz) * HALF_BLOCK));
                outline.add(
                        new Point(current.x() + (n2.x() + dx) * HALF_BLOCK, current.z() + (n2.z() + dz) * HALF_BLOCK));
                continue;
            }
            final float miter = Math.max(1 + n1.x() * n2.x() + n1.z() * n2.z(), MIN_MITER);
            outline.add(new Point(
                    current.x() + (n1.x() + n2.x()) * HALF_BLOCK / miter,
                    current.z() + (n1.z() + n2.z()) * HALF_BLOCK / miter));
        }
        return outline;
    }

    /** Splits the outline into triangles as indices into it, which also fills concave polygons. */
    static List<int[]> triangulate(final List<Point> outline) {
        final List<int[]> triangles = new ArrayList<>();
        if (outline.size() < 3) {
            return triangles;
        }
        final float orientation = Math.signum(signedArea(outline));
        final List<Integer> remaining = new ArrayList<>();
        for (int i = 0; i < outline.size(); i++) {
            remaining.add(i);
        }
        while (remaining.size() > 3) {
            final int ear = findEar(outline, remaining, orientation);
            if (ear < 0) {
                // A self-intersecting outline has no ear left; the rest is filled as a fan.
                break;
            }
            final int size = remaining.size();
            triangles.add(new int[] {
                remaining.get((ear + size - 1) % size), remaining.get(ear), remaining.get((ear + 1) % size)
            });
            remaining.remove(/* index */ ear);
        }
        for (int i = 1; i < remaining.size() - 1; i++) {
            triangles.add(new int[] {remaining.getFirst(), remaining.get(i), remaining.get(i + 1)});
        }
        return triangles;
    }

    /** Whether {@code x}, {@code z} lies inside the closed outline. */
    static boolean contains(final List<Point> outline, final double x, final double z) {
        boolean inside = false;
        for (int i = 0, j = outline.size() - 1; i < outline.size(); j = i++) {
            final Point a = outline.get(j);
            final Point b = outline.get(i);
            if ((a.z() > z) != (b.z() > z) && x < (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x()) {
                inside = !inside;
            }
        }
        return inside;
    }

    private static int findEar(final List<Point> outline, final List<Integer> remaining, final float orientation) {
        final int size = remaining.size();
        for (int i = 0; i < size; i++) {
            final int previous = (i + size - 1) % size;
            final int next = (i + 1) % size;
            final Point a = outline.get(remaining.get(previous));
            final Point b = outline.get(remaining.get(i));
            final Point c = outline.get(remaining.get(next));
            if (cross(a, b, c) * orientation <= 0) {
                continue;
            }
            boolean empty = true;
            for (int j = 0; j < size && empty; j++) {
                if (j == previous || j == i || j == next) {
                    continue;
                }
                empty = !inside(outline.get(remaining.get(j)), a, b, c, orientation);
            }
            if (empty) {
                return i;
            }
        }
        return -1;
    }

    private static boolean inside(final Point p, final Point a, final Point b, final Point c, final float orientation) {
        return cross(a, b, p) * orientation >= 0
                && cross(b, c, p) * orientation >= 0
                && cross(c, a, p) * orientation >= 0;
    }

    private static boolean isDeadEndTip(final Point n1, final Point n2) {
        final boolean bothSet = (n1.x() != 0 || n1.z() != 0) && (n2.x() != 0 || n2.z() != 0);
        return bothSet && n1.x() * n2.x() + n1.z() * n2.z() < DEAD_END_DOT;
    }

    private static Point outwardNormal(final Point from, final Point to, final float orientation) {
        final float dx = to.x() - from.x();
        final float dz = to.z() - from.z();
        final float length = (float) Math.sqrt(dx * dx + dz * dz);
        if (length == 0) {
            return new Point(0, 0);
        }
        return new Point(dz / length * orientation, -dx / length * orientation);
    }

    private static float cross(final Point a, final Point b, final Point c) {
        return (b.x() - a.x()) * (c.z() - a.z()) - (b.z() - a.z()) * (c.x() - a.x());
    }

    private static float signedArea(final List<Point> points) {
        float area = 0;
        for (int i = 0, j = points.size() - 1; i < points.size(); j = i++) {
            area += points.get(j).x() * points.get(i).z()
                    - points.get(i).x() * points.get(j).z();
        }
        return area / 2;
    }
}
