package eu.nordtal.season.bridgemod.area;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Lifts area labels on the screen so that no two of them overlap.
 * Labels are placed in the order given, and a label that overlaps a placed one moves up above it. Positions and sizes
 * are in screen tangent space, the view direction's x and y divided by its depth.
 */
final class LabelLayout {

    // Each lift clears one placed label, so this bounds the stack a pile of nested areas can grow.
    private static final int MAX_LIFTS = 8;

    /** A label's bottom centre at {@code x}, {@code y}, with its half width and height, all in tangent space. */
    record Label(double x, double y, double halfWidth, double height) {}

    private LabelLayout() {}

    /** Returns for every label, in the given order, how far it moves up, with {@code gap} kept between labels. */
    static double[] lifts(final List<Label> labels, final double gap) {
        final double[] lifts = new double[labels.size()];
        final List<double[]> placed = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            final Label label = labels.get(i);
            double lift = 0;
            for (int attempt = 0; attempt < MAX_LIFTS; attempt++) {
                final double[] blocking = overlap(placed, label, lift, gap);
                if (blocking == null) {
                    break;
                }
                lift = blocking[3] + gap - label.y();
            }
            lifts[i] = lift;
            placed.add(new double[] {
                label.x() - label.halfWidth(),
                label.y() + lift,
                label.x() + label.halfWidth(),
                label.y() + lift + label.height()
            });
        }
        return lifts;
    }

    private static double @Nullable [] overlap(
            final List<double[]> placed, final Label label, final double lift, final double gap) {
        final double left = label.x() - label.halfWidth();
        final double right = label.x() + label.halfWidth();
        final double bottom = label.y() + lift;
        final double top = bottom + label.height();
        for (final double[] rect : placed) {
            if (left < rect[2] + gap && right > rect[0] - gap && bottom < rect[3] + gap && top > rect[1] - gap) {
                return rect;
            }
        }
        return null;
    }
}
