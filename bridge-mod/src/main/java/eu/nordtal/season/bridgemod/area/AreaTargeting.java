// Extends the idea of RegionTargeting of OneLiteFeatherNET/Ducula under the Apache License 2.0, see NOTICE.
package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.Corner;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Finds the part of a polygon the player looks at: a corner, an edge or a height face.
 * Blocks between the player and the polygon are ignored, so a polygon is reached through walls. A corner wins over
 * a face or wall up to {@link #CORNER_LEAD} blocks in front of it.
 */
public final class AreaTargeting {

    /** The farthest a corner, an edge or a face is reached. */
    public static final double REACH = 64;

    // A corner's column is this much wider than its block on each side, so it is easy to hit.
    private static final double CORNER_MARGIN = 0.15;

    /** How far behind the nearest face or wall a corner may lie and still win, as corners are thin. */
    static final double CORNER_LEAD = 1.5;

    private AreaTargeting() {}

    /** A part of polygon {@code polygon} that a click acts on. */
    public sealed interface Target {
        int polygon();
    }

    /** The corner {@code corner} of the polygon. */
    public record CornerTarget(int polygon, int corner) implements Target {}

    /** The edge from corner {@code edge} to the next, where a click inserts {@code ghost}, aimed at {@code point}. */
    public record EdgeTarget(int polygon, int edge, Corner ghost, Vec3 point) implements Target {}

    /** The top or bottom face of a polygon with heights, aimed at {@code point}. */
    public record FaceTarget(int polygon, boolean top, Vec3 point) implements Target {}

    /** Returns the part the look from {@code eye} along {@code direction} hits first, within {@link #REACH}. */
    public static Optional<Target> target(final List<AreaPolygon> polygons, final Vec3 eye, final Vec3 direction) {
        final Vec3 look = direction.normalize();
        final Vec3 end = eye.add(look.scale(REACH));
        Target corner = null;
        double cornerDistance = Double.MAX_VALUE;
        Target surface = null;
        double surfaceDistance = Double.MAX_VALUE;
        for (int p = 0; p < polygons.size(); p++) {
            final AreaPolygon polygon = polygons.get(p);
            final List<Corner> corners = polygon.corners();
            for (int c = 0; c < corners.size(); c++) {
                final double distance = cornerDistance(polygon, corners.get(c), eye, end);
                if (distance < cornerDistance) {
                    cornerDistance = distance;
                    corner = new CornerTarget(p, c);
                }
            }
            final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(corners);
            if (polygon.heights()) {
                for (final boolean top : new boolean[] {false, true}) {
                    final double t = faceDistance(polygon, outline, top, eye, look);
                    if (t < surfaceDistance) {
                        surfaceDistance = t;
                        surface = new FaceTarget(p, top, eye.add(look.scale(t)));
                    }
                }
            }
            for (int e = 0; e < corners.size(); e++) {
                final EdgeHit hit = edgeHit(polygon, outline, e, eye, look);
                if (hit != null && hit.distance() < surfaceDistance) {
                    surfaceDistance = hit.distance();
                    surface = new EdgeTarget(p, e, hit.ghost(), eye.add(look.scale(hit.distance())));
                }
            }
        }
        return Optional.ofNullable(
                corner != null && cornerDistance <= surfaceDistance + CORNER_LEAD ? corner : surface);
    }

    /** Returns the index of the nearest box hit by the look from {@code eye} along {@code direction}, or empty. */
    public static Optional<Integer> boxTarget(
            final List<AreaProtocol.BoxRegion> boxes, final Vec3 eye, final Vec3 direction) {
        final Vec3 look = direction.normalize();
        final Vec3 end = eye.add(look.scale(REACH));
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < boxes.size(); i++) {
            final AreaProtocol.BoxRegion box = boxes.get(i);
            final AABB bounds = new AABB(
                    box.minX() - CORNER_MARGIN,
                    box.minY() - CORNER_MARGIN,
                    box.minZ() - CORNER_MARGIN,
                    box.maxX() + 1 + CORNER_MARGIN,
                    box.maxY() + 1 + CORNER_MARGIN,
                    box.maxZ() + 1 + CORNER_MARGIN);
            final double distance = bounds.contains(eye)
                    ? 0
                    : bounds.clip(eye, end).map(eye::distanceTo).orElse(Double.MAX_VALUE);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best >= 0 ? Optional.of(best) : Optional.empty();
    }

    /** Returns the lowest height the walls of {@code polygon} cover. */
    static double wallBottom(final AreaPolygon polygon) {
        return polygon.bottom();
    }

    /** Returns the highest height the walls of {@code polygon} cover, above its top block. */
    static double wallTop(final AreaPolygon polygon) {
        return polygon.top() + 1.0;
    }

    private static double cornerDistance(
            final AreaPolygon polygon, final Corner corner, final Vec3 eye, final Vec3 end) {
        final AABB column = new AABB(
                corner.x() - CORNER_MARGIN,
                wallBottom(polygon),
                corner.z() - CORNER_MARGIN,
                corner.x() + 1 + CORNER_MARGIN,
                wallTop(polygon),
                corner.z() + 1 + CORNER_MARGIN);
        if (column.contains(eye)) {
            return 0;
        }
        return column.clip(eye, end).map(eye::distanceTo).orElse(Double.MAX_VALUE);
    }

    private static double faceDistance(
            final AreaPolygon polygon,
            final List<PolygonFootprint.Point> outline,
            final boolean top,
            final Vec3 eye,
            final Vec3 look) {
        if (Math.abs(look.y) < 1e-9) {
            return Double.MAX_VALUE;
        }
        final double y = top ? wallTop(polygon) : wallBottom(polygon);
        final double t = (y - eye.y) / look.y;
        if (t <= 0 || t > REACH) {
            return Double.MAX_VALUE;
        }
        final Vec3 at = eye.add(look.scale(t));
        return PolygonFootprint.contains(outline, at.x, at.z) ? t : Double.MAX_VALUE;
    }

    private record EdgeHit(double distance, Corner ghost) {}

    /** Where the look hits the wall of edge {@code edge}, and the block a corner inserted there names. */
    private static @Nullable EdgeHit edgeHit(
            final AreaPolygon polygon,
            final List<PolygonFootprint.Point> outline,
            final int edge,
            final Vec3 eye,
            final Vec3 look) {
        final List<Corner> corners = polygon.corners();
        final int n = corners.size();
        final Corner from = corners.get(edge);
        final Corner to = corners.get((edge + 1) % n);
        // A dead end gives the outline more points than corners; its walls are then taken through the block centres.
        final boolean matching = outline.size() == n;
        final double ax = matching ? outline.get(edge).x() : from.x() + 0.5;
        final double az = matching ? outline.get(edge).z() : from.z() + 0.5;
        final double bx = matching ? outline.get((edge + 1) % n).x() : to.x() + 0.5;
        final double bz = matching ? outline.get((edge + 1) % n).z() : to.z() + 0.5;
        final double sx = bx - ax;
        final double sz = bz - az;
        final double denominator = look.x * sz - look.z * sx;
        if (Math.abs(denominator) < 1e-9) {
            return null;
        }
        final double t = ((ax - eye.x) * sz - (az - eye.z) * sx) / denominator;
        final double s = ((ax - eye.x) * look.z - (az - eye.z) * look.x) / denominator;
        if (t <= 0 || t > REACH || s < 0 || s > 1) {
            return null;
        }
        final double y = eye.y + look.y * t;
        if (y < wallBottom(polygon) || y > wallTop(polygon)) {
            return null;
        }
        final Corner ghost = new Corner((int) Math.floor(from.x() + 0.5 + s * (to.x() - from.x())), (int)
                Math.floor(from.z() + 0.5 + s * (to.z() - from.z())));
        if (ghost.equals(from) || ghost.equals(to)) {
            return null;
        }
        return new EdgeHit(t, ghost);
    }
}
