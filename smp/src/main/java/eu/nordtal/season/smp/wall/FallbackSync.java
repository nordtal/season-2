package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Synchronises live and double-buffered staged shader-pack fallback strips for one viewer.
 * Slope changes and overlapping swaps always warm up hidden and commit atomically to avoid SVD rotation SLERP wedges.
 */
final class FallbackSync {

    private static final double START_MATCH_EPS = 0.02;
    private static final double SWAP_OVERLAP_DIST = 16.0;

    private FallbackSync() {}

    /** Pre-warms replacement fallback strips hidden at their exact start pose while leaving live strips untouched. */
    static void stage(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double anchorY,
            final float viewRange,
            final int brightness,
            final int glideTicks,
            final boolean expansionStep,
            final Viewer.@Nullable FallbackPhase plannedPhase,
            final Map<Strips.FallbackKey, Double> startAnchorYs,
            final List<ExpansionPlan.TargetFallback> targets) {
        cancelStaged(packets, id, viewer);
        final Match match = match(viewer.liveFallbacks(), targets, expansionStep);
        final List<Viewer.StagedFallback> staged =
                new ArrayList<>(match.unmatched().size());
        if (!match.unmatched().isEmpty()) {
            packets.bundle(id, () -> {
                for (final ExpansionPlan.TargetFallback target : match.unmatched()) {
                    final int entity = packets.newId();
                    final Strips.FallbackStrip strip = target.strip();
                    final double spawnAnchorY = startAnchorYs.getOrDefault(strip.key(), strip.anchorY());
                    packets.spawnFallbackStrip(
                            id,
                            entity,
                            target.startX(),
                            anchorY,
                            target.startZ(),
                            target.startX(),
                            target.startZ(),
                            strip.key().layer(),
                            strip.yaw(),
                            spawnAnchorY,
                            strip.slope(),
                            target.startColWidth(),
                            viewRange,
                            brightness,
                            null);
                    staged.add(new Viewer.StagedFallback(
                            entity, target.startX(), anchorY, target.startZ(), target, brightness));
                }
            });
        }
        final int pingToken = !expansionStep && !staged.isEmpty() ? packets.ping(id) : 0;
        viewer.setStagedFallbacks(new Viewer.StagedFallbacks(
                List.copyOf(staged),
                match.reused(),
                match.retireIds(),
                viewer.tick(),
                expansionStep,
                glideTicks,
                anchorY,
                plannedPhase,
                pingToken));
    }

    /** Synchronises fallback strips outside an expansion step, staging overlapping swaps hidden for 2 ticks. */
    static void syncImmediateOrStage(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double anchorY,
            final float viewRange,
            final int brightness,
            final int ticks,
            final Viewer.FallbackPhase phase,
            final List<ExpansionPlan.TargetFallback> targets) {
        final Match match = match(viewer.liveFallbacks(), targets, false);
        if (needsSwap(viewer.liveFallbacks(), match.retireIds(), match.unmatched())) {
            stage(packets, id, viewer, anchorY, viewRange, brightness, ticks, false, phase, Map.of(), targets);
            return;
        }
        cancelStaged(packets, id, viewer);
        final boolean bundle = !match.unmatched().isEmpty()
                || !match.retireIds().isEmpty()
                || anyNeedsUpdate(viewer.liveFallbacks(), match.reused());
        FieldSync.runBatch(
                packets,
                id,
                bundle,
                () -> applyImmediate(packets, id, viewer, anchorY, viewRange, brightness, ticks, match));
    }

    /** Commits a warmed-up staged fallback batch in one atomic bundle: reveal staged, update reused, hide retired. */
    static void commit(
            final WallSink packets, final UUID id, final Viewer viewer, final int currentBrightness, final int ticks) {
        final Viewer.StagedFallbacks batch = viewer.stagedFallbacks();
        if (batch == null) {
            return;
        }
        viewer.setStagedFallbacks(null);
        packets.bundle(id, () -> {
            final Map<Integer, Viewer.LiveFallback> nextLive = new LinkedHashMap<>();
            for (final Map.Entry<Integer, ExpansionPlan.TargetFallback> entry :
                    batch.reused().entrySet()) {
                final Viewer.LiveFallback live = viewer.liveFallbacks().get(entry.getKey());
                if (live != null) {
                    nextLive.put(live.id(), updateLive(packets, id, live, entry.getValue(), ticks, null));
                }
            }
            for (final Viewer.StagedFallback staged : batch.staged()) {
                nextLive.put(
                        staged.id(),
                        revealStaged(packets, id, staged, currentBrightness, ticks, batch.expansionStep()));
            }
            final int[] toHide = FieldSync.liveSubset(viewer.liveFallbacks(), batch.retireIds());
            if (toHide.length > 0) {
                packets.hideStrips(id, toHide);
                viewer.scheduleRetire(toHide);
            }
            viewer.liveFallbacks().clear();
            viewer.liveFallbacks().putAll(nextLive);
        });
    }

    private static Viewer.LiveFallback revealStaged(
            final WallSink packets,
            final UUID id,
            final Viewer.StagedFallback staged,
            final int currentBrightness,
            final int ticks,
            final boolean expansionStep) {
        final Strips.FallbackStrip strip = staged.target().strip();
        final int moveTicks = staged.target().moves() || expansionStep ? ticks : 0;
        packets.updateFallbackStrip(
                id,
                staged.id(),
                staged.anchorX(),
                staged.anchorY(),
                staged.anchorZ(),
                strip.x(),
                strip.z(),
                strip.key().layer(),
                strip.yaw(),
                strip.anchorY(),
                strip.slope(),
                strip.columnWidth(),
                moveTicks,
                currentBrightness == staged.brightness() ? null : currentBrightness,
                strip.model());
        return new Viewer.LiveFallback(
                staged.id(),
                strip.key(),
                staged.anchorX(),
                staged.anchorY(),
                staged.anchorZ(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.columnWidth(),
                strip.anchorY(),
                strip.slope(),
                strip.model(),
                strip.tier(),
                staged.target().vanishes(),
                moveTicks > 0);
    }

    /** Destroys any pending never-revealed staged fallback entities without touching visible live strips. */
    static void cancelStaged(final WallSink packets, final UUID id, final Viewer viewer) {
        final Viewer.StagedFallbacks staged = viewer.stagedFallbacks();
        if (staged != null) {
            viewer.setStagedFallbacks(null);
            final int[] ids = staged.stagedIds();
            if (ids.length > 0) {
                packets.remove(id, ids);
            }
        }
    }

    private static void applyImmediate(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double anchorY,
            final float viewRange,
            final int brightness,
            final int ticks,
            final Match match) {
        final Map<Integer, Viewer.LiveFallback> nextLive = new LinkedHashMap<>();
        for (final Map.Entry<Integer, ExpansionPlan.TargetFallback> entry :
                match.reused().entrySet()) {
            final Viewer.LiveFallback live = viewer.liveFallbacks().get(entry.getKey());
            if (live != null) {
                nextLive.put(live.id(), updateLive(packets, id, live, entry.getValue(), ticks, null));
            }
        }
        for (final ExpansionPlan.TargetFallback target : match.unmatched()) {
            final int entity = packets.newId();
            final Strips.FallbackStrip strip = target.strip();
            packets.spawnFallbackStrip(
                    id,
                    entity,
                    strip.x(),
                    anchorY,
                    strip.z(),
                    strip.x(),
                    strip.z(),
                    strip.key().layer(),
                    strip.yaw(),
                    strip.anchorY(),
                    strip.slope(),
                    strip.columnWidth(),
                    viewRange,
                    brightness,
                    strip.model());
            nextLive.put(
                    entity,
                    new Viewer.LiveFallback(
                            entity,
                            strip.key(),
                            strip.x(),
                            anchorY,
                            strip.z(),
                            strip.x(),
                            strip.z(),
                            strip.yaw(),
                            strip.columnWidth(),
                            strip.anchorY(),
                            strip.slope(),
                            strip.model(),
                            strip.tier(),
                            target.vanishes(),
                            false));
        }
        if (!match.retireIds().isEmpty()) {
            packets.remove(
                    id, match.retireIds().stream().mapToInt(Integer::intValue).toArray());
        }
        viewer.liveFallbacks().clear();
        viewer.liveFallbacks().putAll(nextLive);
    }

    private static Viewer.LiveFallback updateLive(
            final WallSink packets,
            final UUID id,
            final Viewer.LiveFallback live,
            final ExpansionPlan.TargetFallback target,
            final int ticks,
            final @Nullable Integer brightness) {
        final Strips.FallbackStrip strip = target.strip();
        final boolean posChanged = Math.abs(live.x() - strip.x()) > 1e-4 || Math.abs(live.z() - strip.z()) > 1e-4;
        final boolean shapeChanged = Math.abs(live.stripAnchorY() - strip.anchorY()) > 1e-4
                || Math.abs(live.columnWidth() - strip.columnWidth()) > 1e-4
                || Math.abs(live.slope() - strip.slope()) > 1e-4;
        final boolean modelChanged = !live.model().equals(strip.model());
        final boolean sentUpdate = posChanged || shapeChanged || modelChanged || brightness != null;
        if (sentUpdate) {
            packets.updateFallbackStrip(
                    id,
                    live.id(),
                    live.anchorX(),
                    live.anchorY(),
                    live.anchorZ(),
                    strip.x(),
                    strip.z(),
                    strip.key().layer(),
                    strip.yaw(),
                    strip.anchorY(),
                    strip.slope(),
                    strip.columnWidth(),
                    ticks,
                    brightness,
                    modelChanged ? strip.model() : null);
        }
        final boolean moving = sentUpdate ? ticks > 0 : live.moving();
        return new Viewer.LiveFallback(
                live.id(),
                strip.key(),
                live.anchorX(),
                live.anchorY(),
                live.anchorZ(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.columnWidth(),
                strip.anchorY(),
                strip.slope(),
                strip.model(),
                strip.tier(),
                target.vanishes(),
                moving);
    }

    private static Match match(
            final Map<Integer, Viewer.LiveFallback> liveFallbacks,
            final List<ExpansionPlan.TargetFallback> targets,
            final boolean replaceMoving) {
        final Map<Integer, ExpansionPlan.TargetFallback> reused = new LinkedHashMap<>();
        final List<ExpansionPlan.TargetFallback> unmatched = new ArrayList<>();
        final Set<Integer> claimed = new HashSet<>();
        for (final ExpansionPlan.TargetFallback target : targets) {
            // Fresh staged entities start from a constant renderState, avoiding Minecraft Display.lastProgress skew.
            if (replaceMoving && target.moves()) {
                unmatched.add(target);
                continue;
            }
            final Strips.FallbackStrip strip = target.strip();
            Viewer.LiveFallback best = null;
            double bestErr = Double.POSITIVE_INFINITY;
            for (final Viewer.LiveFallback live : liveFallbacks.values()) {
                if (live.vanishes() || (replaceMoving && live.moving()) || claimed.contains(live.id())) {
                    continue;
                }
                if (live.key().layer() != strip.key().layer()
                        || live.key().segmentY() != strip.key().segmentY()
                        || live.key().width() != strip.key().width()
                        || Math.abs(live.yaw() - strip.yaw()) > 0.05f) {
                    continue;
                }
                final double dx = Math.abs(live.x() - target.startX());
                final double dz = Math.abs(live.z() - target.startZ());
                final double dw = Math.abs(live.columnWidth() - target.startColWidth());
                if (dx > START_MATCH_EPS || dz > START_MATCH_EPS || dw > START_MATCH_EPS) {
                    continue;
                }
                if (Math.abs(strip.x() - live.anchorX()) > FieldSync.MAX_ANCHOR_DRIFT
                        || Math.abs(strip.z() - live.anchorZ()) > FieldSync.MAX_ANCHOR_DRIFT) {
                    continue;
                }
                if (!WallPackets.canGlideFallbackTransform(
                        strip.yaw(),
                        strip.key().layer(),
                        live.columnWidth(),
                        live.slope(),
                        strip.columnWidth(),
                        strip.slope())) {
                    continue;
                }
                final double err = dx + dz + dw;
                if (err < bestErr) {
                    bestErr = err;
                    best = live;
                }
            }
            if (best != null) {
                claimed.add(best.id());
                reused.put(best.id(), target);
            } else {
                unmatched.add(target);
            }
        }
        final List<Integer> retire = liveFallbacks.keySet().stream()
                .filter(entity -> !claimed.contains(entity))
                .toList();
        return new Match(reused, unmatched, retire);
    }

    private static boolean needsSwap(
            final Map<Integer, Viewer.LiveFallback> liveFallbacks,
            final List<Integer> retireIds,
            final List<ExpansionPlan.TargetFallback> unmatched) {
        if (retireIds.isEmpty() || unmatched.isEmpty()) {
            return false;
        }
        for (final int oldId : retireIds) {
            final Viewer.LiveFallback old = liveFallbacks.get(oldId);
            if (old == null) {
                continue;
            }
            for (final ExpansionPlan.TargetFallback target : unmatched) {
                if (Math.hypot(
                                old.x() - target.strip().x(),
                                old.z() - target.strip().z())
                        <= SWAP_OVERLAP_DIST) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean anyNeedsUpdate(
            final Map<Integer, Viewer.LiveFallback> liveFallbacks,
            final Map<Integer, ExpansionPlan.TargetFallback> reused) {
        for (final Map.Entry<Integer, ExpansionPlan.TargetFallback> entry : reused.entrySet()) {
            final Viewer.LiveFallback live = liveFallbacks.get(entry.getKey());
            if (live == null) {
                continue;
            }
            final Strips.FallbackStrip strip = entry.getValue().strip();
            if (Math.abs(live.x() - strip.x()) > 1e-4
                    || Math.abs(live.z() - strip.z()) > 1e-4
                    || Math.abs(live.stripAnchorY() - strip.anchorY()) > 1e-4
                    || Math.abs(live.columnWidth() - strip.columnWidth()) > 1e-4
                    || Math.abs(live.slope() - strip.slope()) > 1e-4
                    || !live.model().equals(strip.model())) {
                return true;
            }
        }
        return false;
    }

    private record Match(
            Map<Integer, ExpansionPlan.TargetFallback> reused,
            List<ExpansionPlan.TargetFallback> unmatched,
            List<Integer> retireIds) {}
}
