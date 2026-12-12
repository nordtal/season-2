package eu.nordtal.season.packrendering.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Lays out the milestone rail across its available width, packing as many milestones as fit around the current one.
 * Always keeps the first and last milestone and represents elided ranges with a single compact mark.
 */
public final class MilestoneRail {

    /** The width of a completed milestone node in pixels. */
    public static final int DONE_WIDTH = 9;

    /** The minimum solid connector width between consecutive visible milestones. */
    public static final int MIN_GAP = 4;

    /** The ink width of the compact three-dot ellipsis mark. */
    public static final int ELLIPSIS_WIDTH = 8;

    /** The compact gap reserved for one elided range around the centered three-dot mark. */
    public static final int ELLIPSIS_GAP = 14;

    /** The state of one milestone node relative to the active milestone. */
    public enum State {
        DONE,
        CURRENT,
        FUTURE
    }

    /** One visible node on the rail. */
    public record Node(int index, int x, int width, State state, boolean faded) {

        /** The digit tier (1, 2 or 3) of this node's 1-based milestone number. */
        public int digits() {
            return MilestoneRail.digits(index + 1);
        }
    }

    /** A connector segment between two adjacent visible nodes on the rail. */
    public record Segment(int startX, int endX, boolean elided, boolean done, boolean faded) {}

    private MilestoneRail() {}

    /** Returns the pixel width of milestone {@code index} when {@code current} is active. */
    public static int nodeWidth(final int index, final int current) {
        if (index < current) {
            return DONE_WIDTH;
        }
        final int digits = digits(index + 1);
        if (index == current) {
            return digits == 1 ? 11 : (digits == 2 ? 15 : 19);
        }
        return digits == 1 ? 9 : (digits == 2 ? 13 : 17);
    }

    /**
     * Computes the visible nodes for {@code total} milestones with 0-based {@code current} across {@code width} px.
     * Shows every milestone when all fit; otherwise packs a balanced window around {@code current} with anchors.
     */
    public static List<Node> nodes(final int total, final int current, final int width) {
        if (total <= 0) {
            return List.of();
        }
        final int cur = Math.max(0, Math.min(current, total - 1));
        if (total == 1) {
            return List.of(new Node(0, 0, nodeWidth(0, 0), State.CURRENT, false));
        }
        final List<Integer> visible = selectVisible(total, cur, width);
        final boolean elided = visible.size() < total;
        final int[] positions = place(visible, cur, width);
        final List<Node> out = new ArrayList<>(visible.size());
        for (int i = 0; i < visible.size(); i++) {
            final int index = visible.get(i);
            final State state = index < cur ? State.DONE : (index == cur ? State.CURRENT : State.FUTURE);
            final boolean far = elided && index > cur + 2 && index != total - 1;
            final boolean faded = index < cur || far;
            out.add(new Node(index, positions[i], nodeWidth(index, cur), state, faded));
        }
        return List.copyOf(out);
    }

    /** Computes the connector segments between consecutive visible {@code nodes}. */
    public static List<Segment> segments(final List<Node> nodes, final int total, final int current) {
        if (nodes.size() < 2) {
            return List.of();
        }
        final int cur = Math.max(0, Math.min(current, Math.max(0, total - 1)));
        final List<Segment> out = new ArrayList<>(nodes.size() - 1);
        for (int i = 0; i < nodes.size() - 1; i++) {
            final Node left = nodes.get(i);
            final Node right = nodes.get(i + 1);
            final boolean elided = right.index() - left.index() > 1;
            final boolean done = elided ? right.index() <= cur : left.index() < cur;
            final boolean faded = left.index() < cur || (left.faded() && right.index() != total - 1);
            out.add(new Segment(left.x() + left.width(), right.x(), elided, done, faded));
        }
        return List.copyOf(out);
    }

    private static List<Integer> selectVisible(final int total, final int cur, final int width) {
        final List<Integer> all = buildIndices(0, total - 1, total);
        if (minRequired(all, cur) <= width) {
            return all;
        }
        int lo = cur;
        int hi = cur;
        List<Integer> best = buildIndices(lo, hi, total);
        while (true) {
            final boolean preferAhead = (hi - cur) <= (cur - lo);
            final int firstLo = preferAhead ? lo : lo - 1;
            final int firstHi = preferAhead ? hi + 1 : hi;
            final int secondLo = preferAhead ? lo - 1 : lo;
            final int secondHi = preferAhead ? hi : hi + 1;
            if (canExpand(firstLo, firstHi, total, cur, width)) {
                lo = firstLo;
                hi = firstHi;
                best = buildIndices(lo, hi, total);
            } else if (canExpand(secondLo, secondHi, total, cur, width)) {
                lo = secondLo;
                hi = secondHi;
                best = buildIndices(lo, hi, total);
            } else {
                break;
            }
        }
        return best;
    }

    private static boolean canExpand(final int lo, final int hi, final int total, final int cur, final int width) {
        if (lo < 0 || hi >= total) {
            return false;
        }
        return minRequired(buildIndices(lo, hi, total), cur) <= width;
    }

    private static List<Integer> buildIndices(final int lo, final int hi, final int total) {
        final List<Integer> out = new ArrayList<>();
        if (lo > 0) {
            out.add(0);
        }
        for (int i = lo; i <= hi; i++) {
            out.add(i);
        }
        if (hi < total - 1) {
            out.add(total - 1);
        }
        return out;
    }

    private static int minRequired(final List<Integer> indices, final int cur) {
        int required = 0;
        for (int i = 0; i < indices.size(); i++) {
            required += nodeWidth(indices.get(i), cur);
            if (i > 0) {
                final boolean elided = indices.get(i) - indices.get(i - 1) > 1;
                required += elided ? ELLIPSIS_GAP : MIN_GAP;
            }
        }
        return required;
    }

    private static int[] place(final List<Integer> indices, final int cur, final int width) {
        final int count = indices.size();
        final int[] x = new int[count];
        final int gaps = count - 1;
        int solidCount = 0;
        for (int i = 0; i < gaps; i++) {
            if (indices.get(i + 1) - indices.get(i) == 1) {
                solidCount++;
            }
        }
        final int slack = Math.max(0, width - minRequired(indices, cur));
        final boolean spreadSolidOnly = solidCount > 0;
        final int buckets = spreadSolidOnly ? solidCount : gaps;
        int bucket = 0;
        int cursor = 0;
        for (int i = 0; i < count; i++) {
            x[i] = cursor;
            cursor += nodeWidth(indices.get(i), cur);
            if (i < gaps) {
                final boolean elided = indices.get(i + 1) - indices.get(i) > 1;
                int gap = elided ? ELLIPSIS_GAP : MIN_GAP;
                if (!spreadSolidOnly || !elided) {
                    final int extra = (slack * (bucket + 1)) / buckets - (slack * bucket) / buckets;
                    gap += extra;
                    bucket++;
                }
                cursor += gap;
            }
        }
        return x;
    }

    private static int digits(final int number) {
        if (number >= 100) {
            return 3;
        }
        return number >= 10 ? 2 : 1;
    }
}
