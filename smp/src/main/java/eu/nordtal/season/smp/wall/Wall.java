package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * The wall of one world: the areas a player stays inside and the panels along their outline.
 * Where two areas touch, the edge between them has inside on both sides and gets no panel.
 * Every outline loop is inset by mitered corners so adjacent edges meet edge-to-edge without gaps or overlaps.
 */
final class Wall {

    /** How far inside the border line each panel is drawn, in blocks, so it never coincides with a block face. */
    static final double INSET = 0.03;

    /** Maximum miter offset at sharp corners, in blocks, preventing extreme spikes on razor angles. */
    private static final double MAX_MITER = 0.20;

    private static final int CELL = 16;

    private final java.awt.geom.Area region = new java.awt.geom.Area();
    private final List<Edge> edges = new ArrayList<>();
    private final List<Edge> exactEdges = new ArrayList<>();
    private final Map<Long, List<Panel>> cells = new HashMap<>();
    private int panelCount;

    Wall(final List<Area> areas) {
        this(union(areas));
    }

    /** A wall around {@code region}, with panels placed along its miter-inset outline loops. */
    Wall(final java.awt.geom.Area region) {
        this.region.add(region);
        for (final Area loop : Front.outlines(region)) {
            // PathIterator outlines keep the interior on the right of every loop, outer or hole.
            addLoop(exactEdges, loop.corners(), false);
            List<Area.Point> corners = Front.simplify(loop.corners());
            final int n = corners.size();
            if (n < 3) {
                continue;
            }
            // Normalise winding to positive signed area (clockwise in x-right, z-down) so slot order is deterministic.
            final boolean reversed = Front.signedArea(corners) < 0;
            if (reversed) {
                corners = corners.reversed();
            }
            final int first = edges.size();
            addLoop(edges, corners, reversed);
            placeLoop(corners, edges.subList(first, edges.size()));
        }
    }

    private static void addLoop(final List<Edge> out, final List<Area.Point> corners, final boolean interiorLeft) {
        final int n = corners.size();
        for (int i = 0; i < n; i++) {
            final Area.Point a = corners.get(i);
            final Area.Point b = corners.get((i + 1) % n);
            if (!a.equals(b)) {
                out.add(new Edge(a, b, interiorLeft));
            }
        }
    }

    private static java.awt.geom.Area union(final List<Area> areas) {
        final java.awt.geom.Area union = new java.awt.geom.Area();
        for (final Area area : areas) {
            if (!area.corners().isEmpty()) {
                union.add(Front.region(area));
            }
        }
        return union;
    }

    boolean inside(final double x, final double z) {
        return region.contains(x, z);
    }

    /** Fraction of the movement at the first exit from the union, including an exit followed by re-entry. */
    double exit(final double x, final double z, final double toX, final double toZ) {
        final double dx = toX - x;
        final double dz = toZ - z;
        final TreeSet<Double> cuts = new TreeSet<>();
        cuts.add(0.0);
        cuts.add(1.0);
        for (final Edge edge : exactEdges) {
            final double det = dx * edge.dz() - dz * edge.dx();
            if (det == 0) {
                continue;
            }
            final double ax = edge.from().x() - x;
            final double az = edge.from().z() - z;
            final double t = (ax * edge.dz() - az * edge.dx()) / det;
            final double u = (ax * dz - az * dx) / det;
            if (t > 0 && t < 1 && u >= 0 && u <= 1) {
                cuts.add(t);
            }
        }
        double last = 0;
        for (final double t : cuts.tailSet(0.0, false)) {
            final double mid = (t + last) / 2;
            if (!inside(x + mid * dx, z + mid * dz)) {
                return last;
            }
            last = t;
        }
        return inside(toX, toZ) ? Double.POSITIVE_INFINITY : 1;
    }

    /** Inward normal of the closest outline edge within the clearance of the predicted position. */
    double @Nullable [] nearbyNormal(final double x, final double z, final double clearance) {
        double best = clearance;
        double[] normal = null;
        for (final Edge edge : exactEdges) {
            final double[] point = edge.closest(x, z);
            final double distance = Math.hypot(point[0] - x, point[1] - z);
            if (distance <= best) {
                best = distance;
                normal = inwardNormal(edge);
            }
        }
        return normal;
    }

    double distance(final double x, final double z) {
        double best = Double.POSITIVE_INFINITY;
        for (final Edge edge : exactEdges) {
            final double[] point = edge.closest(x, z);
            best = Math.min(best, Math.hypot(x - point[0], z - point[1]));
        }
        return best;
    }

    double @Nullable [] reflect(final double x, final double z, final double dx, final double dz) {
        if (!inside(x, z)) {
            return null;
        }
        final double hit = exit(x, z, x + dx, z + dz);
        if (!Double.isFinite(hit)) {
            return null;
        }
        final double hx = x + dx * hit;
        final double hz = z + dz * hit;
        final double[] normal = inward(hx, hz);
        final double dot = dx * normal[0] + dz * normal[1];
        final double rx = dx - 2 * dot * normal[0];
        final double rz = dz - 2 * dot * normal[1];
        // At a corner the reflection in one edge can still leave through the other.
        if (Double.isFinite(exit(x, z, x + rx, z + rz))) {
            return new double[] {-dx, -dz};
        }
        return new double[] {rx, rz};
    }

    Area.Point returnPoint(final double x, final double z) {
        Area.Point nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (final Edge edge : exactEdges) {
            final double[] point = edge.closest(x, z);
            final double distance = Math.hypot(point[0] - x, point[1] - z);
            if (distance >= best) {
                continue;
            }
            final double[] normal = inwardNormal(edge);
            // Move toward the edge midpoint first so a projection onto a corner also moves inside.
            final double mx = (edge.from().x() + edge.to().x()) / 2;
            final double mz = (edge.from().z() + edge.to().z()) / 2;
            final double along = Math.min(1, 0.025 / Math.max(0.025, Math.hypot(mx - point[0], mz - point[1])));
            final double px = point[0] + along * (mx - point[0]);
            final double pz = point[1] + along * (mz - point[1]);
            for (double inset = 0.025; inset > 1e-12; inset /= 2) {
                if (inside(px + normal[0] * inset, pz + normal[1] * inset)) {
                    nearest = new Area.Point(px + normal[0] * inset, pz + normal[1] * inset);
                    best = distance;
                    break;
                }
            }
        }
        return Objects.requireNonNull(nearest);
    }

    int panelCount() {
        return panelCount;
    }

    /** Every panel whose centre lies within {@code radius} of the point. */
    List<Panel> near(final double x, final double z, final double radius) {
        final List<Panel> found = new ArrayList<>();
        final int fromX = Math.floorDiv((int) Math.floor(x - radius), CELL);
        final int toX = Math.floorDiv((int) Math.floor(x + radius), CELL);
        final int fromZ = Math.floorDiv((int) Math.floor(z - radius), CELL);
        final int toZ = Math.floorDiv((int) Math.floor(z + radius), CELL);
        for (int cellX = fromX; cellX <= toX; cellX++) {
            for (int cellZ = fromZ; cellZ <= toZ; cellZ++) {
                for (final Panel panel : cells.getOrDefault(key(cellX, cellZ), List.of())) {
                    if (panel.distance(x, z) <= radius) {
                        found.add(panel);
                    }
                }
            }
        }
        return found;
    }

    /**
     * The direction back inside from a point outside, as a unit vector {x, z}.
     *
     * Towards the nearest point of the outline, or along that edge's inward normal when the point lies on it.
     */
    double[] inward(final double x, final double z) {
        Edge nearest = exactEdges.getFirst();
        double best = Double.MAX_VALUE;
        double[] point = {0, 0};
        for (final Edge edge : exactEdges) {
            final double[] candidate = edge.closest(x, z);
            final double distance = Math.hypot(candidate[0] - x, candidate[1] - z);
            if (distance < best) {
                best = distance;
                nearest = edge;
                point = candidate;
            }
        }
        if (best > 0.05) {
            return new double[] {(point[0] - x) / best, (point[1] - z) / best};
        }
        return inwardNormal(nearest);
    }

    boolean hasOutline() {
        return !edges.isEmpty();
    }

    /** The inward unit normal of an outline edge, from the side its loop's winding keeps the interior on. */
    private static double[] inwardNormal(final Edge edge) {
        final double[] left = edge.normal();
        return edge.interiorLeft() ? left : new double[] {-left[0], -left[1]};
    }

    /**
     * Places non-overlapping panels along each miter-inset edge of {@code corners}.
     * Adjacent edges meet edge-to-edge at convex and concave corners with zero gaps and zero overlaps.
     */
    private void placeLoop(final List<Area.Point> corners, final List<Edge> loopEdges) {
        final int n = corners.size();
        final double[][] normals = new double[n][];
        final boolean interiorLeft = loopEdges.getFirst().interiorLeft();
        for (int i = 0; i < n; i++) {
            final Edge e = new Edge(corners.get(i), corners.get((i + 1) % n), interiorLeft);
            normals[i] = e.length() > 1e-6 ? inwardNormal(e) : new double[] {0, 0};
        }
        final Area.Point[] miter = new Area.Point[n];
        for (int i = 0; i < n; i++) {
            final Area.Point v = corners.get(i);
            final double[] nPrev = normals[(i - 1 + n) % n];
            final double[] nCurr = normals[i];
            final double denom = 1.0 + nPrev[0] * nCurr[0] + nPrev[1] * nCurr[1];
            double ox;
            double oz;
            if (denom > 0.08) {
                ox = INSET * (nPrev[0] + nCurr[0]) / denom;
                oz = INSET * (nPrev[1] + nCurr[1]) / denom;
                final double mag = Math.hypot(ox, oz);
                if (mag > MAX_MITER) {
                    ox *= MAX_MITER / mag;
                    oz *= MAX_MITER / mag;
                }
            } else {
                ox = INSET * nCurr[0];
                oz = INSET * nCurr[1];
            }
            miter[i] = new Area.Point(v.x() + ox, v.z() + oz);
        }
        for (int i = 0; i < n; i++) {
            placeMiteredEdge(miter[i], miter[(i + 1) % n], normals[i]);
        }
    }

    private void placeMiteredEdge(final Area.Point from, final Area.Point to, final double[] inward) {
        final double dx = to.x() - from.x();
        final double dz = to.z() - from.z();
        final double length = Math.hypot(dx, dz);
        if (length < 0.04) {
            return;
        }
        final float rawYaw = (float) Math.toDegrees(Math.atan2(dz, dx));
        final boolean leftIsInward = (-dz / length) * inward[0] + (dx / length) * inward[1] > 0;
        // Orient yaw so (-sin(yaw), cos(yaw)) always points inward.
        final float orientedYaw = normalizeYaw(leftIsInward ? rawYaw : rawYaw + 180f);
        final boolean slotsAscend = !leftIsInward;
        final double ux = dx / length;
        final double uz = dz / length;
        final double pxAxis = -uz;
        final double pzAxis = ux;
        final double sFrom = from.x() * ux + from.z() * uz;
        final double sTo = to.x() * ux + to.z() * uz;
        final double perp = from.x() * pxAxis + from.z() * pzAxis;
        final long edgeSeed = Double.doubleToLongBits(Math.rint(perp * 100.0) / 100.0) * 0x9E3779B97F4A7C15L
                ^ Float.floatToIntBits(orientedYaw);
        placeEdgePanels(ux, uz, pxAxis, pzAxis, perp, sFrom, sTo, length, orientedYaw, edgeSeed, slotsAscend);
    }

    private void placeEdgePanels(
            final double ux,
            final double uz,
            final double pxAxis,
            final double pzAxis,
            final double perp,
            final double sFrom,
            final double sTo,
            final double length,
            final float yaw,
            final long edgeSeed,
            final boolean slotsAscend) {
        final int kStart = (int) Math.ceil(sFrom + 0.15 - 1e-9);
        final int kEnd = (int) Math.floor(sTo - 0.15 + 1e-9);
        if (length <= 1.24 || kStart >= kEnd) {
            final int count = panelCountForLength(length);
            final double panelWidth = length / count;
            final int baseSlot = (int) Math.floor(sFrom);
            for (int i = 0; i < count; i++) {
                final double sMid = sFrom + (i + 0.5) * panelWidth;
                addPanel(
                        ux * sMid + pxAxis * perp,
                        uz * sMid + pzAxis * perp,
                        yaw,
                        baseSlot + i,
                        edgeSeed,
                        slotsAscend,
                        panelWidth);
            }
            return;
        }
        final double wStart = kStart - sFrom;
        if (wStart >= 0.04) {
            final double sMid = (sFrom + kStart) * 0.5;
            addPanel(
                    ux * sMid + pxAxis * perp,
                    uz * sMid + pzAxis * perp,
                    yaw,
                    kStart - 1,
                    edgeSeed,
                    slotsAscend,
                    wStart);
        }
        for (int k = kStart; k < kEnd; k++) {
            final double sMid = k + 0.5;
            addPanel(ux * sMid + pxAxis * perp, uz * sMid + pzAxis * perp, yaw, k, edgeSeed, slotsAscend, 1.0);
        }
        final double wEnd = sTo - kEnd;
        if (wEnd >= 0.04) {
            final double sMid = (kEnd + sTo) * 0.5;
            addPanel(ux * sMid + pxAxis * perp, uz * sMid + pzAxis * perp, yaw, kEnd, edgeSeed, slotsAscend, wEnd);
        }
    }

    private void addPanel(
            final double px,
            final double pz,
            final float yaw,
            final int slot,
            final long edgeSeed,
            final boolean slotsAscend,
            final double width) {
        final Panel panel = new Panel(px, pz, yaw, slot, edgeSeed, slotsAscend, width);
        cells.computeIfAbsent(
                        key(Math.floorDiv((int) Math.floor(px), CELL), Math.floorDiv((int) Math.floor(pz), CELL)),
                        ignored -> new ArrayList<>())
                .add(panel);
        panelCount++;
    }

    /** Chooses panel count so every panel width stays within {@code [0.04, 1.20]} blocks without overlap. */
    static int panelCountForLength(final double length) {
        if (length <= 1.20) {
            return 1;
        }
        if (length < 1.50) {
            return 2;
        }
        return (int) Math.round(length);
    }

    private static float normalizeYaw(final float yaw) {
        float y = yaw % 360f;
        if (y < 0f) {
            y += 360f;
        }
        return y == 360f ? 0f : y;
    }

    private static long key(final int cellX, final int cellZ) {
        return ((long) cellX << 32) ^ (cellZ & 0xffffffffL);
    }

    /** One straight piece of an outline loop, with the side of it the loop's interior lies on. */
    private record Edge(Area.Point from, Area.Point to, boolean interiorLeft) {

        double dx() {
            return to.x() - from.x();
        }

        double dz() {
            return to.z() - from.z();
        }

        double length() {
            return Math.hypot(dx(), dz());
        }

        double[] normal() {
            final double length = length();
            return new double[] {-dz() / length, dx() / length};
        }

        double[] closest(final double x, final double z) {
            final double length = length();
            final double t = Math.clamp(((x - from.x()) * dx() + (z - from.z()) * dz()) / (length * length), 0, 1);
            return new double[] {from.x() + dx() * t, from.z() + dz() * t};
        }
    }
}
