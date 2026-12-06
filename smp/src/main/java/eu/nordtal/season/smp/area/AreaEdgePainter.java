package eu.nordtal.season.smp.area;

import eu.nordtal.season.smp.feedback.WorldEffects;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Draws the visible part of an area boundary edge as dust particles within {@code sight} blocks of {@code admin}. */
final class AreaEdgePainter {

    private AreaEdgePainter() {}

    static void trace(
            final WorldEffects effects,
            final Player admin,
            final boolean valid,
            final Location at,
            final double sight,
            final double x1,
            final double y1,
            final double z1,
            final double x2,
            final double y2,
            final double z2) {
        final double length = Math.sqrt((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1) + (z2 - z1) * (z2 - z1));
        if (length == 0) {
            return;
        }
        final double nearest = Math.clamp(
                ((at.getX() - x1) * (x2 - x1) + (at.getY() - y1) * (y2 - y1) + (at.getZ() - z1) * (z2 - z1)) / length,
                0,
                length);
        final double gap = Math.sqrt(Math.pow(x1 + (x2 - x1) * nearest / length - at.getX(), 2)
                + Math.pow(y1 + (y2 - y1) * nearest / length - at.getY(), 2)
                + Math.pow(z1 + (z2 - z1) * nearest / length - at.getZ(), 2));
        if (gap > sight) {
            return;
        }
        final double half = Math.sqrt(sight * sight - gap * gap);
        for (double s = Math.max(0, nearest - half); s <= Math.min(length, nearest + half); s += 0.5) {
            effects.areaEdgePoint(
                    admin,
                    x1 + (x2 - x1) * s / length,
                    y1 + (y2 - y1) * s / length,
                    z1 + (z2 - z1) * s / length,
                    valid);
        }
    }
}
