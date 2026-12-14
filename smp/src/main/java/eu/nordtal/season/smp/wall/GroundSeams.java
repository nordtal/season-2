package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Fills unloaded ground bands along contiguous edge runs and relaxes vertical cliff seams for C0 continuity. */
final class GroundSeams {

    private GroundSeams() {}

    static void fillUnknown(final Map<Panel, Band.Ground> panelGrounds, final @Nullable Integer fallbackHeight) {
        boolean anyUnknown = false;
        for (final Band.Ground ground : panelGrounds.values()) {
            if (ground.equals(Band.Ground.UNKNOWN)) {
                anyUnknown = true;
                break;
            }
        }
        if (!anyUnknown) {
            return;
        }
        final List<Panel> allKnown = panelGrounds.entrySet().stream()
                .filter(e -> !e.getValue().equals(Band.Ground.UNKNOWN))
                .map(Map.Entry::getKey)
                .toList();
        if (allKnown.isEmpty()) {
            if (fallbackHeight != null) {
                final Band.Ground fixed = Band.Ground.flat(fallbackHeight);
                panelGrounds.replaceAll((ignored, ignoredGround) -> fixed);
            }
            return;
        }
        for (final List<Panel> run : physicalRuns(panelGrounds.keySet())) {
            fillRun(run, panelGrounds, allKnown);
        }
    }

    static void enforceContinuousSeams(final Map<Panel, Band.Ground> panelGrounds) {
        for (final List<Panel> run : physicalRuns(panelGrounds.keySet())) {
            relaxRun(run, panelGrounds);
        }
    }

    private static void relaxRun(final List<Panel> run, final Map<Panel, Band.Ground> panelGrounds) {
        final int n = run.size();
        if (n < 2) {
            return;
        }
        final int[] tops = new int[n];
        boolean needsRelax = false;
        for (int i = 0; i < n; i++) {
            final Band.Ground g = panelGrounds.getOrDefault(run.get(i), Band.Ground.UNKNOWN);
            if (g.equals(Band.Ground.UNKNOWN)) {
                return;
            }
            tops[i] = g.topQ();
            if (i > 0 && Math.abs(tops[i] - tops[i - 1]) > Band.MAX_SEAM_DELTA) {
                needsRelax = true;
            }
        }
        if (!needsRelax) {
            return;
        }
        final int[] relaxed = tops.clone();
        for (int i = 1; i < n; i++) {
            relaxed[i] = Math.max(relaxed[i], relaxed[i - 1] - Band.MAX_SEAM_DELTA);
        }
        for (int i = n - 2; i >= 0; i--) {
            relaxed[i] = Math.max(relaxed[i], relaxed[i + 1] - Band.MAX_SEAM_DELTA);
        }
        final boolean[] touched = new boolean[n];
        for (int i = 0; i < n; i++) {
            if (relaxed[i] != tops[i]) {
                touched[i] = true;
                final Band.Ground own = panelGrounds.getOrDefault(run.get(i), Band.Ground.UNKNOWN);
                panelGrounds.put(run.get(i), new Band.Ground(own.foot(), relaxed[i], own.leftQ(), own.rightQ()));
            }
        }
        refreshFilledSeams(run, panelGrounds, touched);
    }

    /** Groups touching panels along each edge without breaking at corner stub width changes. */
    private static List<List<Panel>> physicalRuns(final Collection<Panel> panels) {
        final Map<EdgeKey, List<Panel>> byEdge = new HashMap<>();
        for (final Panel panel : panels) {
            byEdge.computeIfAbsent(new EdgeKey(panel.edgeSeed(), panel.yaw()), ignored -> new ArrayList<>())
                    .add(panel);
        }
        final List<List<Panel>> runs = new ArrayList<>();
        for (final Map.Entry<EdgeKey, List<Panel>> entry : byEdge.entrySet()) {
            final double rad = Math.toRadians(entry.getKey().yaw());
            final double dirX = -Math.cos(rad);
            final double dirZ = -Math.sin(rad);
            final List<Panel> sorted = entry.getValue();
            sorted.sort(Comparator.comparingDouble(p -> p.x() * dirX + p.z() * dirZ));
            List<Panel> current = new ArrayList<>();
            for (final Panel panel : sorted) {
                if (!current.isEmpty()) {
                    final Panel prev = current.getLast();
                    final double expected = (panel.width() + prev.width()) * 0.5;
                    final double dist = panel.distance(prev.x(), prev.z());
                    if (Math.abs(panel.slot() - prev.slot()) != 1 || Math.abs(dist - expected) > 0.05) {
                        runs.add(current);
                        current = new ArrayList<>();
                    }
                }
                current.add(panel);
            }
            if (!current.isEmpty()) {
                runs.add(current);
            }
        }
        return runs;
    }

    private record EdgeKey(long edgeSeed, float yaw) {}

    private static void fillRun(
            final List<Panel> run, final Map<Panel, Band.Ground> panelGrounds, final List<Panel> allKnown) {
        final int n = run.size();
        final boolean[] filled = new boolean[n];
        final int[] leftIdx = new int[n];
        int last = -1;
        for (int i = 0; i < n; i++) {
            if (!panelGrounds.getOrDefault(run.get(i), Band.Ground.UNKNOWN).equals(Band.Ground.UNKNOWN)) {
                last = i;
            }
            leftIdx[i] = last;
        }
        int next = -1;
        for (int i = n - 1; i >= 0; i--) {
            final Panel panel = run.get(i);
            final Band.Ground current = panelGrounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            if (!current.equals(Band.Ground.UNKNOWN)) {
                next = i;
                continue;
            }
            filled[i] = true;
            final int li = leftIdx[i];
            final Band.Ground chosen;
            if (li >= 0 && next >= 0) {
                final Band.Ground lg = panelGrounds.getOrDefault(run.get(li), Band.Ground.UNKNOWN);
                final Band.Ground rg = panelGrounds.getOrDefault(run.get(next), Band.Ground.UNKNOWN);
                final double t = (double) (i - li) / (next - li);
                final int foot = Math.min(lg.foot(), rg.foot());
                final int topQ = (int) Math.round(lg.topQ() + (rg.topQ() - lg.topQ()) * t);
                chosen = new Band.Ground(foot, topQ, 0, 0);
            } else if (li >= 0 || next >= 0) {
                final Band.Ground ref = panelGrounds.getOrDefault(run.get(li >= 0 ? li : next), Band.Ground.UNKNOWN);
                chosen = new Band.Ground(ref.foot(), ref.topQ(), 0, 0);
            } else {
                final Band.Ground ref = nearestKnown(panel, panelGrounds, allKnown);
                chosen = new Band.Ground(ref.foot(), ref.topQ(), 0, 0);
            }
            panelGrounds.put(panel, chosen);
        }
        refreshFilledSeams(run, panelGrounds, filled);
    }

    private static void refreshFilledSeams(
            final List<Panel> run, final Map<Panel, Band.Ground> panelGrounds, final boolean[] filled) {
        final int n = run.size();
        // Refresh seam deltas across filled spans so interpolated voids and unloaded seams remain C0 continuous.
        final double[] tangent = Grounds.tangent(run.getFirst().yaw());
        for (int i = 0; i < n; i++) {
            if (!filled[i] && (i == 0 || !filled[i - 1]) && (i == n - 1 || !filled[i + 1])) {
                continue;
            }
            final Panel panel = run.get(i);
            final Band.Ground own = panelGrounds.getOrDefault(panel, Band.Ground.UNKNOWN);
            int leftQ = own.leftQ();
            int rightQ = own.rightQ();
            for (final int j : new int[] {i - 1, i + 1}) {
                if (j < 0 || j >= n) {
                    continue;
                }
                final Panel neighbor = run.get(j);
                final Band.Ground other = panelGrounds.getOrDefault(neighbor, Band.Ground.UNKNOWN);
                final int delta = Math.clamp(other.topQ() - own.topQ(), -Band.MAX_SEAM_DELTA, Band.MAX_SEAM_DELTA);
                final double along = (neighbor.x() - panel.x()) * tangent[0] + (neighbor.z() - panel.z()) * tangent[1];
                if (along < 0) {
                    leftQ = delta;
                } else {
                    rightQ = delta;
                }
            }
            panelGrounds.put(panel, new Band.Ground(own.foot(), own.topQ(), leftQ, rightQ));
        }
    }

    private static Band.Ground nearestKnown(
            final Panel panel, final Map<Panel, Band.Ground> panelGrounds, final List<Panel> allKnown) {
        Panel best = allKnown.getFirst();
        double bestDist = panel.distance(best.x(), best.z());
        for (int i = 1; i < allKnown.size(); i++) {
            final Panel candidate = allKnown.get(i);
            final double dist = panel.distance(candidate.x(), candidate.z());
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }
        return panelGrounds.getOrDefault(best, Band.Ground.UNKNOWN);
    }
}
