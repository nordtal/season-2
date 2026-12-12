package eu.nordtal.season.smp.wall;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The playable area of a world whose regions open with milestones.
 * A newly opened region becomes playable where its distance to the area before it is no more than the front has
 * travelled since the opening.
 */
final class Front {

    /** Maximum miter-to-distance ratio before beveling an acute corner on an expanding front. */
    private static final double MITER_LIMIT = 2.0;

    /** A front closer than this to the area it spreads from has not reached anything yet, in blocks. */
    static final double FIRST = 0.05;

    private Front() {}

    /**
     * One opening of regions.
     *
     * @param start when the front set out, in milliseconds
     */
    record Stage(Set<String> regions, long start) {

        Stage {
            regions = Set.copyOf(regions);
        }
    }

    /**
     * The playable area at one moment.
     *
     * @param region what a player may stand on
     * @param spreading the stages whose front has not reached the whole of their regions yet, in their order
     */
    record Shape(java.awt.geom.Area region, List<Stage> spreading) {

        Shape {
            spreading = List.copyOf(spreading);
        }
    }

    /**
     * Returns the playable area of {@code regions} at {@code now}.
     * Each stage spreads from everything playable before it; a stage onto an empty area opens at once.
     *
     * @param regions the polygons of the world by their name, where one name may hold several
     * @param open the names that are fully playable
     * @param speed how far a front travels, in blocks per second
     */
    static Shape at(
            final Map<String, List<Area>> regions,
            final Set<String> open,
            final List<Stage> stages,
            final long now,
            final double speed) {
        final java.awt.geom.Area playable = new java.awt.geom.Area();
        for (final String name : open) {
            for (final Area area : regions.getOrDefault(name, List.of())) {
                playable.add(region(area));
            }
        }
        final List<Stage> spreading = new ArrayList<>();
        for (final Stage stage : stages) {
            final java.awt.geom.Area opened = new java.awt.geom.Area();
            for (final String name : stage.regions()) {
                for (final Area area : regions.getOrDefault(name, List.of())) {
                    opened.add(region(area));
                }
            }
            final java.awt.geom.Area pending = new java.awt.geom.Area(opened);
            pending.subtract(playable);
            if (playable.isEmpty() || pending.isEmpty()) {
                playable.add(opened);
                continue;
            }
            final double travelled = speed * Math.max(0, now - stage.start()) / 1000.0;
            if (travelled < FIRST) {
                spreading.add(stage);
                continue;
            }
            final java.awt.geom.Area grown = grown(playable, travelled);
            pending.subtract(grown);
            final java.awt.geom.Area reach = new java.awt.geom.Area(grown);
            reach.intersect(opened);
            playable.add(reach);
            if (pending.isEmpty()) {
                continue;
            }
            spreading.add(stage);
        }
        return new Shape(playable, spreading);
    }

    /**
     * Offsets {@code area} outward by {@code distance} using mitered corners beveled on sharp spikes.
     * Keeps squares four-cornered and avoids arc sliver fragmentation on expanding polygons.
     */
    static java.awt.geom.Area grown(final java.awt.geom.Area area, final double distance) {
        final java.awt.geom.Area grown = new java.awt.geom.Area(area);
        for (final Area raw : outlines(area)) {
            final List<Area.Point> corners = simplify(raw.corners());
            final int n = corners.size();
            if (n < 3) {
                continue;
            }
            final double[][] normals = new double[n][];
            for (int i = 0; i < n; i++) {
                final Area.Point from = corners.get(i);
                final Area.Point to = corners.get((i + 1) % n);
                normals[i] = outwardNormal(from, to, area);
                if (normals[i] != null) {
                    final double nx = normals[i][0] * distance;
                    final double nz = normals[i][1] * distance;
                    grown.add(region(new Area(List.of(
                            new Area.Point(from.x() + nx, from.z() + nz),
                            new Area.Point(to.x() + nx, to.z() + nz),
                            new Area.Point(to.x() - nx, to.z() - nz),
                            new Area.Point(from.x() - nx, from.z() - nz)))));
                }
            }
            for (int i = 0; i < n; i++) {
                final double[] n1 = normals[(i - 1 + n) % n];
                final double[] n2 = normals[i];
                if (n1 != null && n2 != null) {
                    addCornerWedge(
                            grown,
                            corners.get((i - 1 + n) % n),
                            corners.get(i),
                            corners.get((i + 1) % n),
                            n1,
                            n2,
                            distance);
                }
            }
        }
        return grown;
    }

    private static void addCornerWedge(
            final java.awt.geom.Area grown,
            final Area.Point prev,
            final Area.Point curr,
            final Area.Point next,
            final double[] n1,
            final double[] n2,
            final double distance) {
        final double[] t2 = unit(next.x() - curr.x(), next.z() - curr.z());
        // Only convex corners need an exterior wedge because concave corners are covered by edge bands.
        if (n1[0] * t2[0] + n1[1] * t2[1] >= -1e-6) {
            return;
        }
        final Area.Point p1 = new Area.Point(curr.x() + n1[0] * distance, curr.z() + n1[1] * distance);
        final Area.Point p2 = new Area.Point(curr.x() + n2[0] * distance, curr.z() + n2[1] * distance);
        final double denom = 1.0 + n1[0] * n2[0] + n1[1] * n2[1];
        if (denom > 1e-6) {
            final double mx = (n1[0] + n2[0]) / denom;
            final double mz = (n1[1] + n2[1]) / denom;
            if (Math.hypot(mx, mz) <= MITER_LIMIT) {
                final Area.Point miter = new Area.Point(curr.x() + mx * distance, curr.z() + mz * distance);
                grown.add(region(new Area(List.of(curr, p1, miter, p2))));
                return;
            }
        }
        // Bevel acute spikes exceeding MITER_LIMIT tangent to the offset circle so the front never lags.
        final double[] t1 = unit(curr.x() - prev.x(), curr.z() - prev.z());
        final double bisLen = Math.hypot(n1[0] + n2[0], n1[1] + n2[1]);
        final double bevel;
        if (bisLen > 1e-6) {
            final double ux = (n1[0] + n2[0]) / bisLen;
            final double uz = (n1[1] + n2[1]) / bisLen;
            final double tu = Math.max(1e-3, t1[0] * ux + t1[1] * uz);
            bevel = distance * (1.0 - (n1[0] * ux + n1[1] * uz)) / tu;
        } else {
            bevel = distance;
        }
        final Area.Point b1 = new Area.Point(p1.x() + t1[0] * bevel, p1.z() + t1[1] * bevel);
        final Area.Point b2 = new Area.Point(p2.x() - t2[0] * bevel, p2.z() - t2[1] * bevel);
        grown.add(region(new Area(List.of(curr, p1, b1, b2, p2))));
    }

    private static double @org.jspecify.annotations.Nullable [] outwardNormal(
            final Area.Point from, final Area.Point to, final java.awt.geom.Area area) {
        final double dx = to.x() - from.x();
        final double dz = to.z() - from.z();
        final double len = Math.hypot(dx, dz);
        if (len < 1e-6) {
            return null;
        }
        final double lx = -dz / len;
        final double lz = dx / len;
        final double mx = (from.x() + to.x()) * 0.5;
        final double mz = (from.z() + to.z()) * 0.5;
        final double probe = Math.min(0.1, len * 0.25);
        final boolean leftInside = area.contains(mx + lx * probe, mz + lz * probe);
        final boolean rightInside = area.contains(mx - lx * probe, mz - lz * probe);
        if (leftInside != rightInside) {
            return leftInside ? new double[] {-lx, -lz} : new double[] {lx, lz};
        }
        // PathIterator outlines keep the interior on the right, so the left normal points outward.
        return new double[] {lx, lz};
    }

    private static double[] unit(final double dx, final double dz) {
        final double len = Math.hypot(dx, dz);
        return len < 1e-9 ? new double[] {1, 0} : new double[] {dx / len, dz / len};
    }

    /** Removes duplicate and collinear vertices from a closed polygon loop. */
    static List<Area.Point> simplify(final List<Area.Point> raw) {
        final List<Area.Point> dedup = new ArrayList<>(raw.size());
        for (final Area.Point p : raw) {
            if (dedup.isEmpty()
                    || Math.hypot(
                                    p.x() - dedup.getLast().x(),
                                    p.z() - dedup.getLast().z())
                            > 1e-4) {
                dedup.add(p);
            }
        }
        while (dedup.size() > 1
                && Math.hypot(
                                dedup.getFirst().x() - dedup.getLast().x(),
                                dedup.getFirst().z() - dedup.getLast().z())
                        <= 1e-4) {
            dedup.removeLast();
        }
        if (dedup.size() < 3) {
            return dedup;
        }
        final List<Area.Point> clean = new ArrayList<>(dedup.size());
        final int n = dedup.size();
        for (int i = 0; i < n; i++) {
            final Area.Point a = dedup.get((i - 1 + n) % n);
            final Area.Point b = dedup.get(i);
            final Area.Point c = dedup.get((i + 1) % n);
            final double dx1 = b.x() - a.x();
            final double dz1 = b.z() - a.z();
            final double dx2 = c.x() - b.x();
            final double dz2 = c.z() - b.z();
            final double l1 = Math.hypot(dx1, dz1);
            final double l2 = Math.hypot(dx2, dz2);
            if (l1 > 1e-6 && l2 > 1e-6) {
                final double cross = Math.abs(dx1 * dz2 - dz1 * dx2) / (l1 * l2);
                final double dot = (dx1 * dx2 + dz1 * dz2) / (l1 * l2);
                if (cross < 1e-4 && dot > 0) {
                    continue;
                }
            }
            clean.add(b);
        }
        return clean;
    }

    /** Signed shoelace area (positive for clockwise in screen/MC x-right z-down coordinates). */
    static double signedArea(final List<Area.Point> corners) {
        double sum = 0;
        final int n = corners.size();
        for (int i = 0; i < n; i++) {
            final Area.Point a = corners.get(i);
            final Area.Point b = corners.get((i + 1) % n);
            sum += a.x() * b.z() - b.x() * a.z();
        }
        return sum * 0.5;
    }

    /** Each closed outline of {@code area} as a polygon. */
    static List<Area> outlines(final java.awt.geom.Area area) {
        final List<Area> found = new ArrayList<>();
        final PathIterator path = area.getPathIterator(null);
        final double[] coords = new double[6];
        List<Area.Point> corners = new ArrayList<>();
        while (!path.isDone()) {
            final int segment = path.currentSegment(coords);
            if (segment == PathIterator.SEG_MOVETO) {
                corners = new ArrayList<>();
                corners.add(new Area.Point(coords[0], coords[1]));
            } else if (segment == PathIterator.SEG_LINETO) {
                final Area.Point point = new Area.Point(coords[0], coords[1]);
                if (!point.equals(corners.getLast())) {
                    corners.add(point);
                }
            } else if (segment == PathIterator.SEG_CLOSE) {
                if (corners.size() > 1 && corners.getFirst().equals(corners.getLast())) {
                    corners.removeLast();
                }
                if (corners.size() >= 3) {
                    found.add(new Area(corners));
                }
            }
            path.next();
        }
        return found;
    }

    static java.awt.geom.Area region(final Area area) {
        final Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        final Area.Point first = area.corners().getFirst();
        path.moveTo(first.x(), first.z());
        area.corners().forEach(point -> path.lineTo(point.x(), point.z()));
        path.closePath();
        return new java.awt.geom.Area(path);
    }
}
