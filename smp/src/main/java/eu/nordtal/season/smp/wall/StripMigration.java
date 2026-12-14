package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Matches disappearing and appearing strips on a moving border front so entities glide smoothly without cracks. */
final class StripMigration {

    /** Maximum distance a strip may glide during a smooth border expansion update to reuse its entity ID. */
    static final double MIGRATE_MAX_DISTANCE = 2.5;

    /** Maximum tangential slide along an edge when matching a migrating multi-column strip entity. */
    private static final double MIGRATE_MAX_TANGENTIAL = 0.35;

    /** Maximum tangential slide for a 1-column corner stub whose width grows as an adjacent edge advances. */
    private static final double MIGRATE_STUB_TANGENTIAL = 0.75;

    /** Maximum column-width change allowed for in-place multi-column migration before clean respawn. */
    private static final double MIGRATE_MAX_WIDTH_DELTA = 0.05;

    /** Maximum column-width change allowed for an in-place 1-column corner stub stretching along a moving corner. */
    private static final double MIGRATE_STUB_WIDTH_DELTA = 0.95;

    private StripMigration() {}

    static Map<Strips.FieldKey, Strips.FieldKey> matchFields(
            final Map<Strips.FieldKey, Viewer.ShownField> existing,
            final List<Strips.FieldKey> disappearing,
            final List<Strips.FieldStrip> appearing) {
        if (disappearing.isEmpty() || appearing.isEmpty()) {
            return Map.of();
        }
        final Map<Strips.FieldKey, Strips.FieldKey> matched = new HashMap<>();
        final Set<Strips.FieldKey> used = new HashSet<>();
        for (final Strips.FieldStrip next : appearing) {
            final double[] tangent = Grounds.tangent(next.yaw());
            final double maxWidthDelta = next.width() == 1 ? MIGRATE_STUB_WIDTH_DELTA : MIGRATE_MAX_WIDTH_DELTA;
            final double maxTangential = next.width() == 1 ? MIGRATE_STUB_TANGENTIAL : MIGRATE_MAX_TANGENTIAL;
            Strips.FieldKey bestKey = null;
            double bestDist = MIGRATE_MAX_DISTANCE;
            for (final Strips.FieldKey oldKey : disappearing) {
                if (used.contains(oldKey)
                        || oldKey.width() != next.width()
                        || oldKey.firstSlot() != next.key().firstSlot()) {
                    continue;
                }
                final Viewer.ShownField old = existing.get(oldKey);
                if (old == null
                        || Math.abs(old.yaw() - next.yaw()) > 0.5f
                        || Math.abs(old.columnWidth() - next.columnWidth()) > maxWidthDelta
                        // Respawn a unit column absorbing a vanished stub so the old stub retires cleanly beside it.
                        || (Math.abs(old.columnWidth() - 1.0) <= 1e-4 && next.columnWidth() > 1.001)) {
                    continue;
                }
                final double dx = next.x() - old.x();
                final double dz = next.z() - old.z();
                if (Math.abs(dx * tangent[0] + dz * tangent[1]) > maxTangential) {
                    continue;
                }
                final double dist = Math.hypot(dx, dz);
                if (dist <= bestDist) {
                    bestDist = dist;
                    bestKey = oldKey;
                }
            }
            if (bestKey != null) {
                matched.put(next.key(), bestKey);
                used.add(bestKey);
            }
        }
        return matched;
    }

    static Map<Strips.FallbackKey, Strips.FallbackKey> matchFallbacks(
            final Map<Strips.FallbackKey, Viewer.ShownFallback> existing,
            final List<Strips.FallbackKey> disappearing,
            final List<Strips.FallbackStrip> appearing) {
        if (disappearing.isEmpty() || appearing.isEmpty()) {
            return Map.of();
        }
        final Map<Strips.FallbackKey, Strips.FallbackKey> matched = new HashMap<>();
        final Set<Strips.FallbackKey> used = new HashSet<>();
        for (final Strips.FallbackStrip next : appearing) {
            final double[] tangent = Grounds.tangent(next.yaw());
            final int nextWidth = next.key().width();
            final double maxWidthDelta = nextWidth == 1 ? MIGRATE_STUB_WIDTH_DELTA : MIGRATE_MAX_WIDTH_DELTA;
            final double maxTangential = nextWidth == 1 ? MIGRATE_STUB_TANGENTIAL : MIGRATE_MAX_TANGENTIAL;
            Strips.FallbackKey bestKey = null;
            double bestDist = MIGRATE_MAX_DISTANCE;
            for (final Strips.FallbackKey oldKey : disappearing) {
                if (used.contains(oldKey)
                        || oldKey.width() != nextWidth
                        || oldKey.firstSlot() != next.key().firstSlot()
                        || oldKey.layer() != next.key().layer()
                        || oldKey.segmentY() != next.key().segmentY()) {
                    continue;
                }
                final Viewer.ShownFallback old = existing.get(oldKey);
                if (old == null
                        || Math.abs(old.yaw() - next.yaw()) > 0.5f
                        || Math.abs(old.columnWidth() - next.columnWidth()) > maxWidthDelta
                        // Respawn a unit column absorbing a vanished stub so the old stub retires cleanly beside it.
                        || (Math.abs(old.columnWidth() - 1.0) <= 1e-4 && next.columnWidth() > 1.001)) {
                    continue;
                }
                final double dx = next.x() - old.x();
                final double dz = next.z() - old.z();
                if (Math.abs(dx * tangent[0] + dz * tangent[1]) > maxTangential) {
                    continue;
                }
                final double dist = Math.hypot(dx, dz);
                if (dist <= bestDist) {
                    bestDist = dist;
                    bestKey = oldKey;
                }
            }
            if (bestKey != null) {
                matched.put(next.key(), bestKey);
                used.add(bestKey);
            }
        }
        return matched;
    }

    /** Pre-built snapshot of existing field strips taken before viewer mutations for spawn glide alignment. */
    record FieldPrior(List<OldEdge> olds) {

        FieldPrior(
                final Map<Strips.FieldKey, Viewer.ShownField> existing,
                final Set<Strips.FieldKey> disappearing,
                final Set<Strips.FieldKey> keptOld) {
            this(existing.entrySet().stream()
                    .map(e -> toOldEdge(
                            e.getKey(), e.getValue(), disappearing.contains(e.getKey()), keptOld.contains(e.getKey())))
                    .toList());
        }

        static FieldPrior capture(
                final Map<Strips.FieldKey, Viewer.ShownField> current,
                final Set<Strips.FieldKey> targetKeys,
                final Set<Strips.FieldKey> migratedOld) {
            final Set<Strips.FieldKey> disappearing = new HashSet<>();
            final Set<Strips.FieldKey> kept = new HashSet<>(migratedOld);
            for (final Strips.FieldKey key : current.keySet()) {
                if (targetKeys.contains(key)) {
                    kept.add(key);
                } else {
                    disappearing.add(key);
                }
            }
            return new FieldPrior(current, disappearing, kept);
        }
    }

    /** Pre-built snapshot of existing fallback strips grouped by layer and segment for spawn glide alignment. */
    record FallbackPrior(Map<LayerSegment, List<OldEdge>> byLayer) {

        FallbackPrior(
                final Map<Strips.FallbackKey, Viewer.ShownFallback> existing,
                final Set<Strips.FallbackKey> disappearing,
                final Set<Strips.FallbackKey> keptOld) {
            this(groupFallbacks(existing, disappearing, keptOld));
        }

        private static Map<LayerSegment, List<OldEdge>> groupFallbacks(
                final Map<Strips.FallbackKey, Viewer.ShownFallback> existing,
                final Set<Strips.FallbackKey> disappearing,
                final Set<Strips.FallbackKey> keptOld) {
            final Map<LayerSegment, List<OldEdge>> grouped = new HashMap<>();
            for (final Map.Entry<Strips.FallbackKey, Viewer.ShownFallback> e : existing.entrySet()) {
                final Strips.FallbackKey k = e.getKey();
                grouped.computeIfAbsent(new LayerSegment(k.layer(), k.segmentY()), ignored -> new ArrayList<>())
                        .add(toOldEdge(k, e.getValue(), disappearing.contains(k), keptOld.contains(k)));
            }
            return grouped;
        }

        static FallbackPrior capture(
                final Map<Strips.FallbackKey, Viewer.ShownFallback> current,
                final Set<Strips.FallbackKey> targetKeys,
                final Set<Strips.FallbackKey> migratedOld) {
            final Set<Strips.FallbackKey> disappearing = new HashSet<>();
            final Set<Strips.FallbackKey> kept = new HashSet<>(migratedOld);
            for (final Strips.FallbackKey key : current.keySet()) {
                if (targetKeys.contains(key)) {
                    kept.add(key);
                } else {
                    disappearing.add(key);
                }
            }
            return new FallbackPrior(current, disappearing, kept);
        }
    }

    private record LayerSegment(Strips.Layer layer, int segmentY) {}

    /** Initial pose for a strip appearing on a moving or growing edge so it glides cleanly into place. */
    record SpawnGlide(double x, double z, double width, boolean tip) {
        SpawnGlide(final double x, final double z, final double width) {
            this(x, z, width, false);
        }
    }

    /** Previous front line pose of a newly appearing field strip on a moving or growing edge, or null if static. */
    static @Nullable SpawnGlide priorFieldSpawn(final Strips.FieldStrip next, final FieldPrior prior) {
        return priorEdgeSpawn(next.x(), next.z(), next.yaw(), next.width(), next.columnWidth(), prior.olds());
    }

    /** Previous front line pose of a newly appearing fallback strip on a moving or growing edge, or null if static. */
    static @Nullable SpawnGlide priorFallbackSpawn(final Strips.FallbackStrip next, final FallbackPrior prior) {
        final List<OldEdge> olds = prior.byLayer()
                .getOrDefault(new LayerSegment(next.key().layer(), next.key().segmentY()), List.of());
        return priorEdgeSpawn(next.x(), next.z(), next.yaw(), next.key().width(), next.columnWidth(), olds);
    }

    private static OldEdge toOldEdge(
            final Strips.FieldKey key, final Viewer.ShownField old, final boolean disappearing, final boolean kept) {
        return new OldEdge(old.x(), old.z(), old.yaw(), key.width(), old.columnWidth(), disappearing, kept);
    }

    private static OldEdge toOldEdge(
            final Strips.FallbackKey key,
            final Viewer.ShownFallback old,
            final boolean disappearing,
            final boolean kept) {
        return new OldEdge(old.x(), old.z(), old.yaw(), key.width(), old.columnWidth(), disappearing, kept);
    }

    private static @Nullable SpawnGlide priorEdgeSpawn(
            final double targetX,
            final double targetZ,
            final float yaw,
            final int stripWidth,
            final double colWidth,
            final List<OldEdge> olds) {
        if (olds.isEmpty()) {
            return null;
        }
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        double bestMovingTang = 9.0;
        double bestMovingNormal = 0.0;
        OldEdge closestMoving = null;
        double bestStaticTang = 9.0;
        OldEdge closestStatic = null;
        for (final OldEdge old : olds) {
            if (Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (targetX - old.x()) * nx + (targetZ - old.z()) * nz;
            final double tang = Math.abs((targetX - old.x()) * tx + (targetZ - old.z()) * tz);
            // Only disappearing strips indicate a moving front; kept strips on a stepped wall stay static.
            if (old.disappearing()
                    && Math.abs(normal) > 0.01
                    && Math.abs(normal) <= MIGRATE_MAX_DISTANCE
                    && tang < bestMovingTang) {
                bestMovingTang = tang;
                bestMovingNormal = normal;
                closestMoving = old;
            } else if (Math.abs(normal) <= 0.01 && tang < bestStaticTang) {
                bestStaticTang = tang;
                closestStatic = old;
            }
        }
        if (closestMoving != null) {
            final double baseX = targetX - bestMovingNormal * nx;
            final double baseZ = targetZ - bestMovingNormal * nz;
            if (stripWidth > 1) {
                return new SpawnGlide(baseX, baseZ, colWidth);
            }
            final SpawnGlide corner =
                    stubCornerSpawn(baseX, baseZ, tx, tz, nx, nz, bestMovingNormal, yaw, stripWidth, colWidth, olds);
            return corner != null ? corner : new SpawnGlide(baseX, baseZ, colWidth);
        }
        // Stationary edges extending tangentially beside an advancing perpendicular front still grow corner strips.
        if (closestStatic != null
                && (hasNearbyDisappearingStatic(olds, yaw, nx, nz, tx, tz, targetX, targetZ, stripWidth * colWidth)
                        || (stripWidth == 1
                                && (Math.abs(colWidth - 1.0) > 0.01
                                        || Math.abs(closestStatic.colWidth() - 1.0) > 0.01)))) {
            return stubCornerSpawn(targetX, targetZ, tx, tz, nx, nz, 0.0, yaw, stripWidth, colWidth, olds);
        }
        return null;
    }

    private static boolean hasNearbyDisappearingStatic(
            final List<OldEdge> olds,
            final float yaw,
            final double nx,
            final double nz,
            final double tx,
            final double tz,
            final double targetX,
            final double targetZ,
            final double totalWidth) {
        final double sTarget = targetX * tx + targetZ * tz;
        final double reach = 0.5 * totalWidth + 1.5;
        for (final OldEdge old : olds) {
            if (old.kept() || Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (targetX - old.x()) * nx + (targetZ - old.z()) * nz;
            if (Math.abs(normal) > 0.15) {
                continue;
            }
            final double sOld = old.x() * tx + old.z() * tz;
            final double halfOld = 0.5 * old.width() * old.colWidth();
            if (Math.abs(sOld - sTarget) <= reach + halfOld) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable SpawnGlide stubCornerSpawn(
            final double baseX,
            final double baseZ,
            final double tx,
            final double tz,
            final double nx,
            final double nz,
            final double bestNormal,
            final float yaw,
            final int stripWidth,
            final double colWidth,
            final List<OldEdge> olds) {
        final double sTarget = baseX * tx + baseZ * tz;
        final double halfTarget = 0.5 * stripWidth * colWidth;
        final double sLeft = sTarget - halfTarget;
        final double sRight = sTarget + halfTarget;
        final double maxReach = Math.abs(bestNormal) <= 0.01 ? 1.25 : 0.15;
        final SpawnGlide leftGlide = growingSideSpawn(
                baseX, baseZ, tx, tz, nx, nz, bestNormal, yaw, stripWidth, sTarget, sLeft, sRight, maxReach, -1, olds);
        if (leftGlide != null) {
            return leftGlide;
        }
        return growingSideSpawn(
                baseX, baseZ, tx, tz, nx, nz, bestNormal, yaw, stripWidth, sTarget, sLeft, sRight, maxReach, 1, olds);
    }

    private static @Nullable SpawnGlide growingSideSpawn(
            final double baseX,
            final double baseZ,
            final double tx,
            final double tz,
            final double nx,
            final double nz,
            final double bestNormal,
            final float yaw,
            final int stripWidth,
            final double sTarget,
            final double sLeft,
            final double sRight,
            final double maxReach,
            final int side,
            final List<OldEdge> olds) {
        final double sOuter = side < 0 ? sLeft : sRight;
        final double sInner = side < 0 ? sRight : sLeft;
        if (coveredOnOuterSide(olds, yaw, nx, nz, tx, tz, baseX, baseZ, bestNormal, sOuter, side)) {
            return null;
        }
        final double refX = baseX + bestNormal * nx;
        final double refZ = baseZ + bestNormal * nz;
        double extreme = side < 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        boolean outerKept = false;
        for (final OldEdge old : olds) {
            if (Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (refX - old.x()) * nx + (refZ - old.z()) * nz;
            if (Math.abs(normal - bestNormal) > 0.15) {
                continue;
            }
            final double edge = old.x() * tx + old.z() * tz + side * 0.5 * old.width() * old.colWidth();
            final boolean inRange = side < 0
                    ? (edge > sOuter + 0.01 && edge <= sInner + maxReach)
                    : (edge < sOuter - 0.01 && edge >= sInner - maxReach);
            if (!inRange) {
                continue;
            }
            if ((side < 0 && edge < extreme - 0.01) || (side > 0 && edge > extreme + 0.01)) {
                extreme = edge;
                outerKept = old.kept();
            } else if (Math.abs(edge - extreme) <= 0.01 && old.kept()) {
                outerKept = true;
            }
        }
        if (!Double.isFinite(extreme)) {
            return null;
        }
        final boolean fillMerged = !outerKept && (side < 0 ? extreme < sInner - 0.10 : extreme > sInner + 0.10);
        if (fillMerged) {
            final double startS = 0.5 * (extreme + sInner);
            final double startWidth = Math.max(0.01, Math.abs(extreme - sInner) / stripWidth);
            return new SpawnGlide(baseX + (startS - sTarget) * tx, baseZ + (startS - sTarget) * tz, startWidth, false);
        }
        if (stripWidth == 1) {
            return new SpawnGlide(baseX + (extreme - sTarget) * tx, baseZ + (extreme - sTarget) * tz, 0.01, true);
        }
        return null;
    }

    private static boolean coveredOnOuterSide(
            final List<OldEdge> olds,
            final float yaw,
            final double nx,
            final double nz,
            final double tx,
            final double tz,
            final double baseX,
            final double baseZ,
            final double bestNormal,
            final double targetOuter,
            final int side) {
        final double refX = baseX + bestNormal * nx;
        final double refZ = baseZ + bestNormal * nz;
        for (final OldEdge old : olds) {
            if (Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (refX - old.x()) * nx + (refZ - old.z()) * nz;
            if (Math.abs(normal - bestNormal) > 0.15) {
                continue;
            }
            final double sOld = old.x() * tx + old.z() * tz;
            final double halfOld = 0.5 * old.width() * old.colWidth();
            if (side < 0 && sOld - halfOld <= targetOuter + 0.01) {
                return true;
            }
            if (side > 0 && sOld + halfOld >= targetOuter - 0.01) {
                return true;
            }
        }
        return false;
    }

    /** Whether deferred removed field strips already cover {@code strip}'s T+0 span. */
    static boolean fieldCoveredByRemoved(
            final Strips.FieldStrip strip, final @Nullable SpawnGlide glide, final FieldPrior prior) {
        if (glide != null) {
            if (glide.tip()) {
                return false;
            }
            return coveredByRemoved(glide.x(), glide.z(), strip.yaw(), strip.width() * glide.width(), prior.olds());
        }
        return coveredByRemoved(strip.x(), strip.z(), strip.yaw(), strip.width() * strip.columnWidth(), prior.olds());
    }

    /** Whether deferred removed fallback strips (including rising layers) cover {@code strip}'s T+0 span. */
    static boolean fallbackCoveredByRemoved(
            final Strips.FallbackStrip strip, final @Nullable SpawnGlide glide, final FallbackPrior prior) {
        if (glide != null && glide.tip()) {
            return false;
        }
        final List<OldEdge> all = new ArrayList<>();
        for (final List<OldEdge> group : prior.byLayer().values()) {
            all.addAll(group);
        }
        if (glide != null) {
            return coveredByRemoved(
                    glide.x(), glide.z(), strip.yaw(), strip.key().width() * glide.width(), all);
        }
        return coveredByRemoved(strip.x(), strip.z(), strip.yaw(), strip.key().width() * strip.columnWidth(), all);
    }

    private static boolean coveredByRemoved(
            final double targetX,
            final double targetZ,
            final float yaw,
            final double totalWidth,
            final List<OldEdge> olds) {
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        final double sTarget = targetX * tx + targetZ * tz;
        final double needLeft = sTarget - 0.5 * totalWidth;
        final double needRight = sTarget + 0.5 * totalWidth;
        final List<double[]> intervals = new ArrayList<>();
        for (final OldEdge old : olds) {
            if (!old.disappearing() || old.kept() || Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (targetX - old.x()) * nx + (targetZ - old.z()) * nz;
            if (Math.abs(normal) > MIGRATE_MAX_DISTANCE) {
                continue;
            }
            final double sOld = old.x() * tx + old.z() * tz;
            final double halfOld = 0.5 * old.width() * old.colWidth();
            if (sOld + halfOld >= needLeft - 0.05 && sOld - halfOld <= needRight + 0.05) {
                intervals.add(new double[] {sOld - halfOld - 0.05, sOld + halfOld + 0.05});
            }
        }
        if (intervals.isEmpty()) {
            return false;
        }
        intervals.sort(Comparator.comparingDouble(a -> a[0]));
        double covered = needLeft;
        for (final double[] span : intervals) {
            if (span[0] > covered) {
                return false;
            }
            covered = Math.max(covered, span[1]);
            if (covered >= needRight) {
                return true;
            }
        }
        return covered >= needRight;
    }

    /** World-space horizontal pose and tangential span of a strip for overlap and corner retirement checks. */
    record Pose(double x, double z, float yaw, double span) {}

    /** Computes the tangential stretch of a removed 1-column tip strip on a stationary growing face. */
    static double @Nullable [] growingTipShift(
            final double x, final double z, final float yaw, final double width, final List<Pose> targets) {
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        final double sOld = x * tx + z * tz;
        final double oLeft = sOld - 0.5 * width;
        final double oRight = sOld + 0.5 * width;
        double extendLeft = 0.0;
        double extendRight = 0.0;
        for (final Pose target : targets) {
            if (Math.abs(target.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (target.x() - x) * nx + (target.z() - z) * nz;
            if (Math.abs(normal) > 0.05) {
                continue;
            }
            final double sT = target.x() * tx + target.z() * tz;
            final double tLeft = sT - 0.5 * target.span();
            final double tRight = sT + 0.5 * target.span();
            if (tLeft <= oRight + 0.05 && tRight >= oLeft - 0.05) {
                if (tLeft < oLeft - 0.02) {
                    extendLeft = Math.max(extendLeft, oLeft - tLeft);
                }
                if (tRight > oRight + 0.02) {
                    extendRight = Math.max(extendRight, tRight - oRight);
                }
            }
        }
        if (extendRight > 0.02 && extendRight <= 0.85 && extendLeft <= 0.02) {
            return new double[] {0.5 * extendRight * tx, 0.5 * extendRight * tz, extendRight};
        }
        if (extendLeft > 0.02 && extendLeft <= 0.85 && extendRight <= 0.02) {
            return new double[] {-0.5 * extendLeft * tx, -0.5 * extendLeft * tz, extendLeft};
        }
        return null;
    }

    /** Returns whether poses on the same advancing face cover the entire tangential span of the given strip. */
    static boolean coveredByPose(
            final double x, final double z, final float yaw, final double width, final List<Pose> poses) {
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        final double sOld = x * tx + z * tz;
        final double needLeft = sOld - 0.5 * width + 0.05;
        final double needRight = sOld + 0.5 * width - 0.05;
        if (needLeft >= needRight) {
            return true;
        }
        final List<double[]> intervals = new ArrayList<>();
        for (final Pose pose : poses) {
            if (Math.abs(pose.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (pose.x() - x) * nx + (pose.z() - z) * nz;
            if (Math.abs(normal) > MIGRATE_MAX_DISTANCE) {
                continue;
            }
            final double sP = pose.x() * tx + pose.z() * tz;
            final double pLeft = sP - 0.5 * pose.span();
            final double pRight = sP + 0.5 * pose.span();
            if (pRight >= needLeft && pLeft <= needRight) {
                intervals.add(new double[] {pLeft, pRight});
            }
        }
        if (intervals.isEmpty()) {
            return false;
        }
        intervals.sort(Comparator.comparingDouble(a -> a[0]));
        double covered = needLeft;
        for (final double[] span : intervals) {
            if (span[0] > covered) {
                return false;
            }
            covered = Math.max(covered, span[1]);
            if (covered >= needRight) {
                return true;
            }
        }
        return covered >= needRight;
    }

    /** Computes the glide target where a disappearing 1-column shrinking stub collapses onto its kept neighbor. */
    static double @Nullable [] shrinkingStubRetireTarget(
            final double x, final double z, final float yaw, final double width, final List<Pose> targets) {
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        final double sOld = x * tx + z * tz;
        final double oLeft = sOld - 0.5 * width;
        final double oRight = sOld + 0.5 * width;
        double bestGap = 0.60;
        double bestNormal = 0.0;
        double anchorS = Double.NaN;
        for (final Pose target : targets) {
            if (Math.abs(target.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (target.x() - x) * nx + (target.z() - z) * nz;
            if (Math.abs(normal) <= 0.01 || Math.abs(normal) > MIGRATE_MAX_DISTANCE) {
                continue;
            }
            final double sT = target.x() * tx + target.z() * tz;
            final double tLeft = sT - 0.5 * target.span();
            final double tRight = sT + 0.5 * target.span();
            final double gapLeft = Math.abs(tLeft - oRight);
            final double gapRight = Math.abs(tRight - oLeft);
            if (gapLeft <= bestGap) {
                bestGap = gapLeft;
                bestNormal = normal;
                anchorS = tLeft;
            }
            if (gapRight <= bestGap) {
                bestGap = gapRight;
                bestNormal = normal;
                anchorS = tRight;
            }
        }
        if (!Double.isFinite(anchorS)) {
            return null;
        }
        final double ds = anchorS - sOld;
        return new double[] {x + bestNormal * nx + ds * tx, z + bestNormal * nz + ds * tz};
    }

    private record OldEdge(
            double x, double z, float yaw, int width, double colWidth, boolean disappearing, boolean kept) {}
}
