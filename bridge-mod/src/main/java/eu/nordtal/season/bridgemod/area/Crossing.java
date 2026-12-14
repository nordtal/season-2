package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import java.util.List;

/**
 * Whether a polygon's edges cross or touch, which the server refuses to save.
 * shortcut: copies the rule of the smp plugin's Polygons, until the client protocol shares one geometry module.
 */
final class Crossing {

    private Crossing() {}

    /** Whether any two edges of the closed polygon cross or touch, other than neighbours at their shared corner. */
    static boolean selfIntersects(final List<Corner> corners) {
        final int n = corners.size();
        for (int i = 0; i < n; i++) {
            final Corner a = corners.get(i);
            final Corner b = corners.get((i + 1) % n);
            if (a.equals(b)) {
                return true;
            }
            for (int j = i + 1; j < n; j++) {
                final Corner c = corners.get(j);
                final Corner d = corners.get((j + 1) % n);
                final boolean next = j == i + 1;
                final boolean previous = i == 0 && j == n - 1;
                if (next || previous) {
                    // Neighbours share one corner; they overlap only when one folds back along the other.
                    final Corner shared = next ? b : a;
                    final Corner own = next ? a : b;
                    final Corner other = next ? d : c;
                    if (cross(shared, own, other) == 0 && dot(shared, own, other) > 0) {
                        return true;
                    }
                } else if (touch(a, b, c, d)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static long cross(final Corner origin, final Corner a, final Corner b) {
        return (long) (a.x() - origin.x()) * (b.z() - origin.z()) - (long) (a.z() - origin.z()) * (b.x() - origin.x());
    }

    private static long dot(final Corner origin, final Corner a, final Corner b) {
        return (long) (a.x() - origin.x()) * (b.x() - origin.x()) + (long) (a.z() - origin.z()) * (b.z() - origin.z());
    }

    private static boolean touch(final Corner a, final Corner b, final Corner c, final Corner d) {
        final long d1 = Long.signum(cross(c, d, a));
        final long d2 = Long.signum(cross(c, d, b));
        final long d3 = Long.signum(cross(a, b, c));
        final long d4 = Long.signum(cross(a, b, d));
        if (d1 * d2 < 0 && d3 * d4 < 0) {
            return true;
        }
        return (d1 == 0 && within(c, d, a))
                || (d2 == 0 && within(c, d, b))
                || (d3 == 0 && within(a, b, c))
                || (d4 == 0 && within(a, b, d));
    }

    private static boolean within(final Corner a, final Corner b, final Corner p) {
        return Math.min(a.x(), b.x()) <= p.x()
                && p.x() <= Math.max(a.x(), b.x())
                && Math.min(a.z(), b.z()) <= p.z()
                && p.z() <= Math.max(a.z(), b.z());
    }
}
