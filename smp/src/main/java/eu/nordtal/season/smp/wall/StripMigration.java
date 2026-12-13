package eu.nordtal.season.smp.wall;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Matches disappearing and appearing strips on a moving border front so entities glide smoothly without cracks. */
final class StripMigration {

    /** Maximum distance a strip may glide during a smooth border expansion update to reuse its entity ID. */
    private static final double MIGRATE_MAX_DISTANCE = 2.5;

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
                        // Respawn a unit column absorbing a vanished stub so shrinkingCornerSpawn seals it.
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
                        // Respawn a unit column absorbing a vanished stub so shrinkingCornerSpawn seals it.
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
                grouped.computeIfAbsent(
                                new LayerSegment(k.layer(), k.segmentY()), ignored -> new java.util.ArrayList<>())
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
    record SpawnGlide(double x, double z, double width) {}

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
                    stubCornerSpawn(baseX, baseZ, tx, tz, nx, nz, bestMovingNormal, yaw, colWidth, closestMoving, olds);
            return corner != null ? corner : new SpawnGlide(baseX, baseZ, colWidth);
        }
        // Stationary edges extending tangentially beside an advancing perpendicular front still grow corner stubs.
        if (stripWidth == 1
                && closestStatic != null
                && (Math.abs(colWidth - 1.0) > 0.01 || Math.abs(closestStatic.colWidth() - 1.0) > 0.01)) {
            return stubCornerSpawn(targetX, targetZ, tx, tz, nx, nz, 0.0, yaw, colWidth, closestStatic, olds);
        }
        return null;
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
            final double colWidth,
            final OldEdge closest,
            final List<OldEdge> olds) {
        final double sTarget = baseX * tx + baseZ * tz;
        final double halfTarget = 0.5 * colWidth;
        final double sOld = closest.x() * tx + closest.z() * tz;
        final double halfOld = 0.5 * closest.width() * closest.colWidth();
        if (sTarget < sOld
                && (sTarget - halfTarget) < (sOld - halfOld) - 0.01
                && (sOld - halfOld) <= (sTarget + halfTarget) + 0.15
                && !coveredOnOuterSide(olds, yaw, nx, nz, tx, tz, baseX, baseZ, bestNormal, sTarget - halfTarget, -1)) {
            final double sInner = sTarget + halfTarget;
            final double sOldOuter = sOld - halfOld;
            final boolean fillMerged = !closest.migrated() && sOldOuter < sInner - 0.01;
            final double startS = fillMerged ? 0.5 * (sOldOuter + sInner) : Math.min(sInner, sOldOuter);
            final double startWidth = fillMerged ? Math.max(0.01, sInner - sOldOuter) : 0.01;
            return new SpawnGlide(baseX + (startS - sTarget) * tx, baseZ + (startS - sTarget) * tz, startWidth);
        }
        if (sTarget > sOld
                && (sTarget + halfTarget) > (sOld + halfOld) + 0.01
                && (sOld + halfOld) >= (sTarget - halfTarget) - 0.15
                && !coveredOnOuterSide(olds, yaw, nx, nz, tx, tz, baseX, baseZ, bestNormal, sTarget + halfTarget, 1)) {
            final double sInner = sTarget - halfTarget;
            final double sOldOuter = sOld + halfOld;
            final boolean fillMerged = !closest.migrated() && sOldOuter > sInner + 0.01;
            final double startS = fillMerged ? 0.5 * (sInner + sOldOuter) : Math.max(sInner, sOldOuter);
            final double startWidth = fillMerged ? Math.max(0.01, sOldOuter - sInner) : 0.01;
            return new SpawnGlide(baseX + (startS - sTarget) * tx, baseZ + (startS - sTarget) * tz, startWidth);
        }
        return shrinkingCornerSpawn(baseX, baseZ, tx, tz, nx, nz, bestNormal, yaw, colWidth, olds);
    }

    /** Stretches a split 1-column stub to a vanished outer corner stub so shrinking edges never open a gap. */
    private static @Nullable SpawnGlide shrinkingCornerSpawn(
            final double baseX,
            final double baseZ,
            final double tx,
            final double tz,
            final double nx,
            final double nz,
            final double bestNormal,
            final float yaw,
            final double colWidth,
            final List<OldEdge> olds) {
        final double sTarget = baseX * tx + baseZ * tz;
        final double halfTarget = 0.5 * colWidth;
        final double sLeft = sTarget - halfTarget;
        final double sRight = sTarget + halfTarget;
        final double refX = baseX + bestNormal * nx;
        final double refZ = baseZ + bestNormal * nz;
        double outerLeft = Double.POSITIVE_INFINITY;
        double outerRight = Double.NEGATIVE_INFINITY;
        for (final OldEdge old : olds) {
            if (old.migrated() || Math.abs(old.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (refX - old.x()) * nx + (refZ - old.z()) * nz;
            if (Math.abs(normal - bestNormal) > 0.15) {
                continue;
            }
            final double sOld = old.x() * tx + old.z() * tz;
            final double halfOld = 0.5 * old.width() * old.colWidth();
            final double oLeft = sOld - halfOld;
            final double oRight = sOld + halfOld;
            if (oLeft < sLeft - 0.01 && oLeft >= sLeft - 0.85 && oRight <= sRight + 0.05) {
                outerLeft = Math.min(outerLeft, oLeft);
            }
            if (oRight > sRight + 0.01 && oRight <= sRight + 0.85 && oLeft >= sLeft - 0.05) {
                outerRight = Math.max(outerRight, oRight);
            }
        }
        if (outerLeft < sLeft
                && !coveredOnOuterSide(olds, yaw, nx, nz, tx, tz, baseX, baseZ, bestNormal, outerLeft - 0.05, -1)) {
            final double startS = 0.5 * (outerLeft + sRight);
            final double startWidth = Math.min(1.5, sRight - outerLeft);
            return new SpawnGlide(baseX + (startS - sTarget) * tx, baseZ + (startS - sTarget) * tz, startWidth);
        }
        if (outerRight > sRight
                && !coveredOnOuterSide(olds, yaw, nx, nz, tx, tz, baseX, baseZ, bestNormal, outerRight + 0.05, 1)) {
            final double startS = 0.5 * (sLeft + outerRight);
            final double startWidth = Math.min(1.5, outerRight - sLeft);
            return new SpawnGlide(baseX + (startS - sTarget) * tx, baseZ + (startS - sTarget) * tz, startWidth);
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

    private record OldEdge(
            double x, double z, float yaw, int width, double colWidth, boolean disappearing, boolean migrated) {}
}
