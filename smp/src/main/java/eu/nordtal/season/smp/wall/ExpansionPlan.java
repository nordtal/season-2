package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Plans one linear-partition expansion step between two consecutive mitered wall shapes.
 * Every panel moves linearly from its exact start span to its exact end span without gaps or overlaps.
 */
final class ExpansionPlan {

    /** Maximum perpendicular travel matched across one 4-tick expansion step, in blocks. */
    static final double MAX_STEP_MOVE = 4.0;

    /** Maximum width of one dynamic end-stub, strictly below the 4.0-block shader clip limit. */
    static final double MAX_STUB_WIDTH = 3.96;

    /** Minimum width of an interior-bounded end-stub so it never degenerates to zero. */
    private static final double MIN_STUB_WIDTH = 0.04;

    /** Hairline width used when an edge emerges from or collapses into a single corner point. */
    private static final double HAIRLINE_WIDTH = 0.005;

    private static final double STATIONARY_EPS = 1e-6;
    private static final double DIRECTION_COS = 0.9999;

    private final List<StepPanel> panels;
    private final Map<EdgeKey, Shift> shifts;
    private final Map<PanelKey, StepPanel> bySlot;

    private ExpansionPlan(
            final List<StepPanel> panels, final Map<EdgeKey, Shift> shifts, final Map<PanelKey, StepPanel> bySlot) {
        this.panels = panels;
        this.shifts = shifts;
        this.bySlot = bySlot;
    }

    /** Matches edges from {@code fromWall} to {@code toWall} and builds exact linear-partition step panels. */
    static ExpansionPlan between(final Wall fromWall, final Wall toWall) {
        final List<Wall.MiterEdge> fromEdges = flatten(fromWall.loops());
        final List<EdgeTransition> transitions = matchLoops(fromEdges, toWall.loops());
        final List<StepPanel> panels = new ArrayList<>();
        final Map<EdgeKey, Shift> shifts = new HashMap<>();
        final Map<PanelKey, StepPanel> bySlot = new HashMap<>();
        for (final EdgeTransition transition : transitions) {
            final double shiftX = transition.pxAxis() * (transition.perp0() - transition.perp1());
            final double shiftZ = transition.pzAxis() * (transition.perp0() - transition.perp1());
            shifts.put(new EdgeKey(transition.edgeSeed(), transition.yaw()), new Shift(shiftX, shiftZ));
            for (final StepPanel panel : partition(transition)) {
                panels.add(panel);
                final Panel end = panel.endPanel();
                bySlot.put(new PanelKey(end.edgeSeed(), end.yaw(), end.slot()), panel);
            }
        }
        return new ExpansionPlan(panels, shifts, bySlot);
    }

    /** Returns every step panel whose start or end centre lies within {@code radius} of {@code (x, z)}. */
    List<StepPanel> near(final double x, final double z, final double radius) {
        final List<StepPanel> found = new ArrayList<>();
        for (final StepPanel step : panels) {
            if (step.endPanel().distance(x, z) <= radius
                    || Math.hypot(step.startX() - x, step.startZ() - z) <= radius) {
                found.add(step);
            }
        }
        return found;
    }

    /** Wraps a planned field strip with its exact start pose and vanishing flag for this expansion step. */
    TargetField targetField(final Strips.FieldStrip strip) {
        if (strip.width() == 1) {
            final StepPanel step = bySlot.get(new PanelKey(
                    strip.key().edgeSeed(), strip.yaw(), strip.key().firstSlot()));
            if (step != null) {
                return new TargetField(strip, step.startX(), step.startZ(), step.startWidth(), step.vanishes());
            }
        }
        final Shift shift = shifts.getOrDefault(new EdgeKey(strip.key().edgeSeed(), strip.yaw()), Shift.ZERO);
        return new TargetField(strip, strip.x() + shift.dx(), strip.z() + shift.dz(), strip.columnWidth(), false);
    }

    /** Wraps a planned fallback strip with its exact start pose and vanishing flag for this expansion step. */
    TargetFallback targetFallback(final Strips.FallbackStrip strip) {
        if (strip.key().width() == 1) {
            final StepPanel step = bySlot.get(new PanelKey(
                    strip.key().edgeSeed(), strip.yaw(), strip.key().firstSlot()));
            if (step != null) {
                return new TargetFallback(strip, step.startX(), step.startZ(), step.startWidth(), step.vanishes());
            }
        }
        final Shift shift = shifts.getOrDefault(new EdgeKey(strip.key().edgeSeed(), strip.yaw()), Shift.ZERO);
        return new TargetFallback(strip, strip.x() + shift.dx(), strip.z() + shift.dz(), strip.columnWidth(), false);
    }

    /** Wraps a static field strip as a stationary target (start pose equals end pose). */
    static TargetField stationaryField(final Strips.FieldStrip strip) {
        return new TargetField(strip, strip.x(), strip.z(), strip.columnWidth(), false);
    }

    /** Wraps a static fallback strip as a stationary target (start pose equals end pose). */
    static TargetFallback stationaryFallback(final Strips.FallbackStrip strip) {
        return new TargetFallback(strip, strip.x(), strip.z(), strip.columnWidth(), false);
    }

    private static List<Wall.MiterEdge> flatten(final List<List<Wall.MiterEdge>> loops) {
        final List<Wall.MiterEdge> out = new ArrayList<>();
        for (final List<Wall.MiterEdge> loop : loops) {
            out.addAll(loop);
        }
        return out;
    }

    private static List<EdgeTransition> matchLoops(
            final List<Wall.MiterEdge> fromEdges, final List<List<Wall.MiterEdge>> toLoops) {
        final List<Wall.MiterEdge> toEdges = flatten(toLoops);
        final Map<Wall.MiterEdge, Wall.MiterEdge> bestFrom = new HashMap<>();
        final Map<Wall.MiterEdge, List<Wall.MiterEdge>> fromClaimants = new HashMap<>();
        for (final Wall.MiterEdge e1 : toEdges) {
            final Wall.MiterEdge match = findBestMatch(e1, fromEdges);
            if (match != null) {
                bestFrom.put(e1, match);
                fromClaimants
                        .computeIfAbsent(match, ignored -> new ArrayList<>())
                        .add(e1);
            }
        }
        final Map<Wall.MiterEdge, EdgeTransition> matched = new HashMap<>();
        final Set<Wall.MiterEdge> usedFrom = new HashSet<>();
        for (final Wall.MiterEdge e1 : toEdges) {
            final Wall.MiterEdge e0 = bestFrom.get(e1);
            if (e0 == null) {
                continue;
            }
            usedFrom.add(e0);
            final List<Wall.MiterEdge> claimants = fromClaimants.get(e0);
            final boolean splitFrom = claimants != null && claimants.size() > 1;
            final double sFrom0 = splitFrom ? Math.clamp(e1.sFrom(), e0.sFrom(), e0.sTo()) : e0.sFrom();
            final double sTo0 = splitFrom ? Math.clamp(e1.sTo(), e0.sFrom(), e0.sTo()) : e0.sTo();
            matched.put(
                    e1,
                    new EdgeTransition(
                            e1,
                            e0.perp(),
                            e1.perp(),
                            Math.min(sFrom0, sTo0),
                            Math.max(sFrom0, sTo0),
                            e1.sFrom(),
                            e1.sTo(),
                            e1.edgeSeed(),
                            false));
        }
        final List<EdgeTransition> transitions = new ArrayList<>(toEdges.size() + 4);
        appendLoopTransitions(toLoops, matched, fromEdges, transitions);
        appendVanishingTransitions(fromEdges, usedFrom, toEdges, transitions);
        return transitions;
    }

    private static void appendLoopTransitions(
            final List<List<Wall.MiterEdge>> toLoops,
            final Map<Wall.MiterEdge, EdgeTransition> matched,
            final List<Wall.MiterEdge> fromEdges,
            final List<EdgeTransition> out) {
        for (final List<Wall.MiterEdge> loop : toLoops) {
            final int n = loop.size();
            for (int i = 0; i < n; i++) {
                final Wall.MiterEdge e1 = loop.get(i);
                final EdgeTransition existing = matched.get(e1);
                if (existing != null) {
                    out.add(existing);
                } else {
                    final EdgeTransition prev = matched.get(loop.get((i - 1 + n) % n));
                    final EdgeTransition next = matched.get(loop.get((i + 1) % n));
                    out.add(emergingTransition(e1, prev, next, fromEdges));
                }
            }
        }
    }

    private static void appendVanishingTransitions(
            final List<Wall.MiterEdge> fromEdges,
            final Set<Wall.MiterEdge> usedFrom,
            final List<Wall.MiterEdge> toEdges,
            final List<EdgeTransition> out) {
        int extraIdx = 0;
        for (final Wall.MiterEdge e0 : fromEdges) {
            if (!usedFrom.contains(e0)) {
                final EdgeTransition vanishing = vanishingTransition(e0, toEdges, ++extraIdx);
                if (vanishing != null) {
                    out.add(vanishing);
                }
            }
        }
    }

    private static Wall.@Nullable MiterEdge findBestMatch(
            final Wall.MiterEdge e1, final List<Wall.MiterEdge> fromEdges) {
        Wall.MiterEdge best = null;
        double bestPerp = Double.POSITIVE_INFINITY;
        double bestOverlap = Double.NEGATIVE_INFINITY;
        for (final Wall.MiterEdge e0 : fromEdges) {
            if (e0.slotsAscend() != e1.slotsAscend()) {
                continue;
            }
            if (e0.ux() * e1.ux() + e0.uz() * e1.uz() < DIRECTION_COS) {
                continue;
            }
            final double perpDiff = Math.abs(e1.perp() - e0.perp());
            if (perpDiff > MAX_STEP_MOVE) {
                continue;
            }
            final double overlap = Math.min(e0.sTo(), e1.sTo()) - Math.max(e0.sFrom(), e1.sFrom());
            if (overlap < -MAX_STEP_MOVE) {
                continue;
            }
            if (perpDiff < bestPerp - 1e-6 || (Math.abs(perpDiff - bestPerp) <= 1e-6 && overlap > bestOverlap)) {
                bestPerp = perpDiff;
                bestOverlap = overlap;
                best = e0;
            }
        }
        return best;
    }

    private static EdgeTransition emergingTransition(
            final Wall.MiterEdge e1,
            final @Nullable EdgeTransition prev,
            final @Nullable EdgeTransition next,
            final List<Wall.MiterEdge> fromEdges) {
        final Area.Point a0 = prev != null ? prev.startTo() : closestPoint(fromEdges, e1.from());
        final Area.Point b0 = next != null ? next.startFrom() : closestPoint(fromEdges, e1.to());
        if (a0 != null && b0 != null) {
            final double span0 = Math.hypot(b0.x() - a0.x(), b0.z() - a0.z());
            final double midX = (a0.x() + b0.x()) * 0.5;
            final double midZ = (a0.z() + b0.z()) * 0.5;
            final double e1MidX = (e1.from().x() + e1.to().x()) * 0.5;
            final double e1MidZ = (e1.from().z() + e1.to().z()) * 0.5;
            if (span0 <= 0.25 && Math.hypot(midX - e1MidX, midZ - e1MidZ) <= MAX_STEP_MOVE) {
                final double s0 = midX * e1.ux() + midZ * e1.uz();
                final double perp0 = midX * e1.pxAxis() + midZ * e1.pzAxis();
                return new EdgeTransition(
                        e1,
                        perp0,
                        e1.perp(),
                        s0 - HAIRLINE_WIDTH * 0.5,
                        s0 + HAIRLINE_WIDTH * 0.5,
                        e1.sFrom(),
                        e1.sTo(),
                        e1.edgeSeed(),
                        false);
            }
        }
        return new EdgeTransition(
                e1, e1.perp(), e1.perp(), e1.sFrom(), e1.sTo(), e1.sFrom(), e1.sTo(), e1.edgeSeed(), false);
    }

    private static @Nullable EdgeTransition vanishingTransition(
            final Wall.MiterEdge e0, final List<Wall.MiterEdge> toEdges, final int index) {
        if (e0.length() > MAX_STUB_WIDTH) {
            return null;
        }
        final double midX = (e0.from().x() + e0.to().x()) * 0.5;
        final double midZ = (e0.from().z() + e0.to().z()) * 0.5;
        final Area.Point p1 = closestPoint(toEdges, new Area.Point(midX, midZ));
        if (p1 == null || Math.hypot(p1.x() - midX, p1.z() - midZ) > MAX_STEP_MOVE) {
            return null;
        }
        final double s1 = p1.x() * e0.ux() + p1.z() * e0.uz();
        final double perp1 = p1.x() * e0.pxAxis() + p1.z() * e0.pzAxis();
        final long seed = e0.edgeSeed() ^ (0x9E3779B97F4A7C15L * index);
        return new EdgeTransition(
                e0,
                e0.perp(),
                perp1,
                e0.sFrom(),
                e0.sTo(),
                s1 - HAIRLINE_WIDTH * 0.5,
                s1 + HAIRLINE_WIDTH * 0.5,
                seed,
                true);
    }

    private static Area.@Nullable Point closestPoint(final List<Wall.MiterEdge> edges, final Area.Point target) {
        Area.Point best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (final Wall.MiterEdge edge : edges) {
            final double dx = edge.to().x() - edge.from().x();
            final double dz = edge.to().z() - edge.from().z();
            final double lenSq = dx * dx + dz * dz;
            final double t = lenSq < 1e-12
                    ? 0.0
                    : Math.clamp(
                            ((target.x() - edge.from().x()) * dx
                                            + (target.z() - edge.from().z()) * dz)
                                    / lenSq,
                            0.0,
                            1.0);
            final double cx = edge.from().x() + dx * t;
            final double cz = edge.from().z() + dz * t;
            final double d = Math.hypot(cx - target.x(), cz - target.z());
            if (d < bestDist) {
                bestDist = d;
                best = new Area.Point(cx, cz);
            }
        }
        return best;
    }

    private static List<StepPanel> partition(final EdgeTransition tr) {
        if (!tr.vanishes() && tr.isStationary()) {
            final List<Panel> staticPanels = Wall.panelsForStaticEdge(tr.edge());
            final List<StepPanel> out = new ArrayList<>(staticPanels.size());
            for (final Panel panel : staticPanels) {
                out.add(new StepPanel(panel, panel.x(), panel.z(), panel.width(), false, false));
            }
            return out;
        }
        final List<StepPanel> out = new ArrayList<>();
        final int kMin = (int) Math.ceil(Math.max(tr.sFrom0(), tr.sFrom1()) + MIN_STUB_WIDTH - 1e-9);
        final int kMax = (int) Math.floor(Math.min(tr.sTo0(), tr.sTo1()) - MIN_STUB_WIDTH + 1e-9);
        final double wLeftMax = Math.max(kMin - tr.sFrom0(), kMin - tr.sFrom1());
        final double wRightMax = Math.max(tr.sTo0() - kMax, tr.sTo1() - kMax);
        if (!tr.vanishes() && kMin <= kMax && wLeftMax <= MAX_STUB_WIDTH && wRightMax <= MAX_STUB_WIDTH) {
            out.add(stepPanel(tr, tr.sFrom0(), kMin, tr.sFrom1(), kMin, kMin - 1));
            for (int k = kMin; k < kMax; k++) {
                out.add(stepPanel(tr, k, k + 1.0, k, k + 1.0, k));
            }
            out.add(stepPanel(tr, kMax, tr.sTo0(), kMax, tr.sTo1(), kMax));
            return out;
        }
        final double len0 = Math.max(HAIRLINE_WIDTH, tr.sTo0() - tr.sFrom0());
        final double len1 = Math.max(HAIRLINE_WIDTH, tr.sTo1() - tr.sFrom1());
        final int count = Math.max(1, (int) Math.ceil(Math.max(len0, len1) / MAX_STUB_WIDTH));
        final int baseSlot = kMin - 1;
        for (int i = 0; i < count; i++) {
            final double f0 = i / (double) count;
            final double f1 = (i + 1) / (double) count;
            out.add(stepPanel(
                    tr,
                    tr.sFrom0() + len0 * f0,
                    tr.sFrom0() + len0 * f1,
                    tr.sFrom1() + len1 * f0,
                    tr.sFrom1() + len1 * f1,
                    baseSlot + i));
        }
        return out;
    }

    private static StepPanel stepPanel(
            final EdgeTransition tr,
            final double a0,
            final double b0,
            final double a1,
            final double b1,
            final int slot) {
        final double w0 = Math.max(HAIRLINE_WIDTH, b0 - a0);
        final double w1 = Math.max(HAIRLINE_WIDTH, b1 - a1);
        final double m0 = (a0 + b0) * 0.5;
        final double m1 = (a1 + b1) * 0.5;
        final double startX = tr.ux() * m0 + tr.pxAxis() * tr.perp0();
        final double startZ = tr.uz() * m0 + tr.pzAxis() * tr.perp0();
        final double endX = tr.ux() * m1 + tr.pxAxis() * tr.perp1();
        final double endZ = tr.uz() * m1 + tr.pzAxis() * tr.perp1();
        final boolean widthChanges = Math.abs(w0 - w1) > 1e-4;
        final Panel endPanel = new Panel(endX, endZ, tr.yaw(), slot, tr.edgeSeed(), tr.slotsAscend(), w1);
        return new StepPanel(endPanel, startX, startZ, w0, widthChanges, tr.vanishes());
    }

    private record EdgeKey(long edgeSeed, float yaw) {}

    private record PanelKey(long edgeSeed, float yaw, int slot) {}

    private record Shift(double dx, double dz) {
        static final Shift ZERO = new Shift(0.0, 0.0);
    }

    private record EdgeTransition(
            Wall.MiterEdge edge,
            double perp0,
            double perp1,
            double sFrom0,
            double sTo0,
            double sFrom1,
            double sTo1,
            long edgeSeed,
            boolean vanishes) {

        float yaw() {
            return edge.yaw();
        }

        double ux() {
            return edge.ux();
        }

        double uz() {
            return edge.uz();
        }

        double pxAxis() {
            return edge.pxAxis();
        }

        double pzAxis() {
            return edge.pzAxis();
        }

        boolean slotsAscend() {
            return edge.slotsAscend();
        }

        boolean isStationary() {
            return Math.abs(perp1 - perp0) < STATIONARY_EPS
                    && Math.abs(sFrom1 - sFrom0) < STATIONARY_EPS
                    && Math.abs(sTo1 - sTo0) < STATIONARY_EPS;
        }

        Area.Point startFrom() {
            return new Area.Point(ux() * sFrom0 + pxAxis() * perp0, uz() * sFrom0 + pzAxis() * perp0);
        }

        Area.Point startTo() {
            return new Area.Point(ux() * sTo0 + pxAxis() * perp0, uz() * sTo0 + pzAxis() * perp0);
        }
    }

    /** One planned panel with its end pose, exact start pose, width-change flag and vanishing flag. */
    record StepPanel(
            Panel endPanel, double startX, double startZ, double startWidth, boolean widthChanges, boolean vanishes) {

        /** Whether this panel must stay a single-column dynamic strip during the step. */
        boolean isolated() {
            return widthChanges
                    || vanishes
                    || Math.abs(startWidth - 1.0) > 1e-4
                    || Math.abs(endPanel.width() - 1.0) > 1e-4;
        }
    }

    /** A field strip paired with its exact p=0 start pose and vanishing flag. */
    record TargetField(Strips.FieldStrip strip, double startX, double startZ, double startColWidth, boolean vanishes) {

        boolean moves() {
            return Math.abs(startX - strip.x()) > 1e-4
                    || Math.abs(startZ - strip.z()) > 1e-4
                    || Math.abs(startColWidth - strip.columnWidth()) > 1e-4;
        }
    }

    /** A fallback strip paired with its exact p=0 start pose and vanishing flag. */
    record TargetFallback(
            Strips.FallbackStrip strip, double startX, double startZ, double startColWidth, boolean vanishes) {

        boolean moves() {
            return Math.abs(startX - strip.x()) > 1e-4
                    || Math.abs(startZ - strip.z()) > 1e-4
                    || Math.abs(startColWidth - strip.columnWidth()) > 1e-4;
        }
    }
}
