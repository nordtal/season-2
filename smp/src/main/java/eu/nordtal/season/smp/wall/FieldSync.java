package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Synchronises live and double-buffered staged field strips for one viewer.
 * Replacement entities warm up hidden at their exact start pose before one atomic commit bundle reveals them.
 */
final class FieldSync {

    /** Maximum horizontal translation distance from an entity's spawn anchor before re-anchoring atomically. */
    static final double MAX_ANCHOR_DRIFT = 16.0;

    private static final double START_MATCH_EPS = 0.02;
    private static final double SWAP_OVERLAP_DIST = 16.0;

    private FieldSync() {}

    /** Pre-warms replacement field strips hidden at their start pose while leaving live strips untouched. */
    static void stage(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double anchorY,
            final float viewRange,
            final double startStretched,
            final int glideTicks,
            final boolean expansionStep,
            final List<ExpansionPlan.TargetField> targets) {
        cancelStaged(packets, id, viewer);
        final Match match = match(viewer.liveFields(), targets, expansionStep);
        final List<Viewer.StagedField> staged =
                new ArrayList<>(match.unmatched().size());
        final boolean underground = viewer.underground();
        if (!match.unmatched().isEmpty()) {
            packets.bundle(id, () -> {
                for (final ExpansionPlan.TargetField target : match.unmatched()) {
                    final int entity = packets.newId();
                    final Strips.FieldStrip strip = target.strip();
                    final boolean dynamic = strip.width() == 1;
                    final int bright =
                            WallPackets.fieldBright(underground, dynamic, realBottom(strip, viewer.skyward()));
                    final Band.Range range = WallPackets.fieldVisualRange(
                            dynamic, strip.grounded(), strip.sky(), startStretched, target.startColWidth());
                    packets.spawnFieldStrip(
                            id,
                            entity,
                            target.startX(),
                            anchorY,
                            target.startZ(),
                            target.startX(),
                            target.startZ(),
                            strip.yaw(),
                            strip.width(),
                            target.startColWidth(),
                            viewRange,
                            range,
                            bright,
                            null);
                    staged.add(
                            new Viewer.StagedField(entity, target.startX(), anchorY, target.startZ(), target, bright));
                }
            });
        }
        final int pingToken = !expansionStep && !staged.isEmpty() ? packets.ping(id) : 0;
        viewer.setStagedFields(new Viewer.StagedFields(
                List.copyOf(staged),
                match.reused(),
                match.retireIds(),
                viewer.tick(),
                expansionStep,
                glideTicks,
                anchorY,
                pingToken));
    }

    /** Synchronises field strips outside an expansion step, staging overlapping replacements hidden for 2 ticks. */
    static void syncImmediateOrStage(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double anchorY,
            final float viewRange,
            final double currentStretched,
            final double targetStretched,
            final int ticks,
            final List<ExpansionPlan.TargetField> targets) {
        final Match match = match(viewer.liveFields(), targets, false);
        if (needsSwap(viewer.liveFields(), match.retireIds(), match.unmatched())) {
            stage(packets, id, viewer, anchorY, viewRange, currentStretched, ticks, false, targets);
            return;
        }
        cancelStaged(packets, id, viewer);
        final boolean skyward = viewer.skyward();
        final boolean underground = viewer.underground();
        final boolean bundle = !match.unmatched().isEmpty()
                || !match.retireIds().isEmpty()
                || anyNeedsUpdate(viewer.liveFields(), match.reused(), skyward, targetStretched, underground);
        runBatch(
                packets,
                id,
                bundle,
                () -> applyImmediate(
                        packets, id, viewer, anchorY, viewRange, currentStretched, targetStretched, ticks, match));
    }

    /** Commits a warmed-up staged field batch inside one atomic bundle: reveal staged, update reused, hide retired. */
    static void commit(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final double endStretched,
            final int ticks,
            final boolean stretchActive) {
        final Viewer.StagedFields batch = viewer.stagedFields();
        if (batch == null) {
            return;
        }
        viewer.setStagedFields(null);
        final boolean skyward = viewer.skyward();
        final boolean underground = viewer.underground();
        packets.bundle(id, () -> {
            final Map<Integer, Viewer.LiveField> nextLive = new LinkedHashMap<>();
            for (final Map.Entry<Integer, ExpansionPlan.TargetField> entry :
                    batch.reused().entrySet()) {
                final Viewer.LiveField live = viewer.liveFields().get(entry.getKey());
                if (live != null) {
                    nextLive.put(
                            live.id(),
                            updateLive(packets, id, live, entry.getValue(), skyward, endStretched, underground, ticks));
                }
            }
            for (final Viewer.StagedField staged : batch.staged()) {
                nextLive.put(
                        staged.id(),
                        revealStaged(packets, id, staged, skyward, underground, endStretched, ticks, stretchActive));
            }
            final int[] toHide = liveSubset(viewer.liveFields(), batch.retireIds());
            if (toHide.length > 0) {
                packets.hideStrips(id, toHide);
                viewer.scheduleRetire(toHide);
            }
            viewer.liveFields().clear();
            viewer.liveFields().putAll(nextLive);
        });
    }

    private static Viewer.LiveField revealStaged(
            final WallSink packets,
            final UUID id,
            final Viewer.StagedField staged,
            final boolean skyward,
            final boolean underground,
            final double endStretched,
            final int ticks,
            final boolean stretchActive) {
        final Strips.FieldStrip strip = staged.target().strip();
        final boolean dynamic = strip.width() == 1;
        final int bright = WallPackets.fieldBright(underground, dynamic, realBottom(strip, skyward));
        final Band.Range range =
                WallPackets.fieldVisualRange(dynamic, strip.grounded(), strip.sky(), endStretched, strip.columnWidth());
        final int glide = staged.target().moves() || stretchActive ? ticks : 0;
        packets.updateFieldStrip(
                id,
                staged.id(),
                staged.anchorX(),
                staged.anchorY(),
                staged.anchorZ(),
                strip.x(),
                strip.z(),
                strip.width(),
                strip.columnWidth(),
                range,
                glide,
                bright == staged.brightness() ? null : bright,
                strip.appearance());
        return new Viewer.LiveField(
                staged.id(),
                strip.key(),
                staged.anchorX(),
                staged.anchorY(),
                staged.anchorZ(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.width(),
                strip.columnWidth(),
                strip.appearance(),
                strip.grounded(),
                strip.sky(),
                skyward,
                endStretched,
                bright,
                staged.target().vanishes(),
                glide > 0);
    }

    /** Updates vertical flight stretch on live field strips without touching any staged hidden strips. */
    static void stretchLive(
            final WallSink packets, final UUID id, final Viewer viewer, final double targetStretched, final int ticks) {
        if (viewer.liveFields().isEmpty()) {
            return;
        }
        final boolean skyward = viewer.skyward();
        final boolean underground = viewer.underground();
        packets.bundle(id, () -> {
            final Map<Integer, Viewer.LiveField> updated =
                    new LinkedHashMap<>(viewer.liveFields().size());
            for (final Viewer.LiveField live : viewer.liveFields().values()) {
                final boolean dynamic = live.width() == 1;
                final Band.Range range = WallPackets.fieldVisualRange(
                        dynamic, live.grounded(), live.sky(), targetStretched, live.columnWidth());
                final double realBot = skyward
                        ? Math.min(live.grounded().bottom(), live.sky().bottom())
                        : live.grounded().bottom();
                final int bright = WallPackets.fieldBright(underground, dynamic, realBot);
                packets.updateFieldStrip(
                        id,
                        live.id(),
                        live.anchorX(),
                        live.anchorY(),
                        live.anchorZ(),
                        live.x(),
                        live.z(),
                        live.width(),
                        live.columnWidth(),
                        range,
                        ticks,
                        bright == live.brightness() ? null : bright,
                        null);
                updated.put(
                        live.id(),
                        new Viewer.LiveField(
                                live.id(),
                                live.key(),
                                live.anchorX(),
                                live.anchorY(),
                                live.anchorZ(),
                                live.x(),
                                live.z(),
                                live.yaw(),
                                live.width(),
                                live.columnWidth(),
                                live.appearance(),
                                live.grounded(),
                                live.sky(),
                                skyward,
                                targetStretched,
                                bright,
                                live.vanishes(),
                                ticks > 0 || live.moving()));
            }
            viewer.liveFields().clear();
            viewer.liveFields().putAll(updated);
        });
    }

    /** Destroys any pending never-revealed staged field entities without touching visible live strips. */
    static void cancelStaged(final WallSink packets, final UUID id, final Viewer viewer) {
        final Viewer.StagedFields staged = viewer.stagedFields();
        if (staged != null) {
            viewer.setStagedFields(null);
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
            final double currentStretched,
            final double targetStretched,
            final int ticks,
            final Match match) {
        final boolean skyward = viewer.skyward();
        final boolean underground = viewer.underground();
        final Map<Integer, Viewer.LiveField> nextLive = new LinkedHashMap<>();
        for (final Map.Entry<Integer, ExpansionPlan.TargetField> entry :
                match.reused().entrySet()) {
            final Viewer.LiveField live = viewer.liveFields().get(entry.getKey());
            if (live != null) {
                nextLive.put(
                        live.id(),
                        updateLive(packets, id, live, entry.getValue(), skyward, targetStretched, underground, ticks));
            }
        }
        for (final ExpansionPlan.TargetField target : match.unmatched()) {
            final Viewer.LiveField spawned =
                    spawnVisible(packets, id, anchorY, viewRange, currentStretched, skyward, underground, target);
            nextLive.put(spawned.id(), spawned);
        }
        if (!match.retireIds().isEmpty()) {
            packets.remove(
                    id, match.retireIds().stream().mapToInt(Integer::intValue).toArray());
        }
        viewer.liveFields().clear();
        viewer.liveFields().putAll(nextLive);
    }

    private static Viewer.LiveField spawnVisible(
            final WallSink packets,
            final UUID id,
            final double anchorY,
            final float viewRange,
            final double currentStretched,
            final boolean skyward,
            final boolean underground,
            final ExpansionPlan.TargetField target) {
        final int entity = packets.newId();
        final Strips.FieldStrip strip = target.strip();
        final boolean dynamic = strip.width() == 1;
        final int bright = WallPackets.fieldBright(underground, dynamic, realBottom(strip, skyward));
        final Band.Range range = WallPackets.fieldVisualRange(
                dynamic, strip.grounded(), strip.sky(), currentStretched, strip.columnWidth());
        packets.spawnFieldStrip(
                id,
                entity,
                strip.x(),
                anchorY,
                strip.z(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.width(),
                strip.columnWidth(),
                viewRange,
                range,
                bright,
                strip.appearance());
        return new Viewer.LiveField(
                entity,
                strip.key(),
                strip.x(),
                anchorY,
                strip.z(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.width(),
                strip.columnWidth(),
                strip.appearance(),
                strip.grounded(),
                strip.sky(),
                skyward,
                currentStretched,
                bright,
                target.vanishes(),
                false);
    }

    private static Viewer.LiveField updateLive(
            final WallSink packets,
            final UUID id,
            final Viewer.LiveField live,
            final ExpansionPlan.TargetField target,
            final boolean skyward,
            final double targetStretched,
            final boolean underground,
            final int ticks) {
        final Strips.FieldStrip strip = target.strip();
        final boolean dynamic = strip.width() == 1;
        final int bright = WallPackets.fieldBright(underground, dynamic, realBottom(strip, skyward));
        final boolean posChanged = Math.abs(live.x() - strip.x()) > 1e-4 || Math.abs(live.z() - strip.z()) > 1e-4;
        final boolean widthChanged = Math.abs(live.columnWidth() - strip.columnWidth()) > 1e-4;
        final boolean appChanged = !live.appearance().equals(strip.appearance());
        final boolean brightChanged = live.brightness() != bright;
        final boolean rangeChanged = live.targetSky() != skyward
                || Math.abs(live.targetStretched() - targetStretched) > 1e-6
                || !live.grounded().equals(strip.grounded())
                || !live.sky().equals(strip.sky());
        final boolean sentUpdate = posChanged || widthChanged || appChanged || brightChanged || rangeChanged;
        if (sentUpdate) {
            final Band.Range range = WallPackets.fieldVisualRange(
                    dynamic, strip.grounded(), strip.sky(), targetStretched, strip.columnWidth());
            packets.updateFieldStrip(
                    id,
                    live.id(),
                    live.anchorX(),
                    live.anchorY(),
                    live.anchorZ(),
                    strip.x(),
                    strip.z(),
                    strip.width(),
                    strip.columnWidth(),
                    range,
                    ticks,
                    brightChanged ? bright : null,
                    appChanged ? strip.appearance() : null);
        }
        final boolean moving = sentUpdate ? ticks > 0 : live.moving();
        return new Viewer.LiveField(
                live.id(),
                strip.key(),
                live.anchorX(),
                live.anchorY(),
                live.anchorZ(),
                strip.x(),
                strip.z(),
                strip.yaw(),
                strip.width(),
                strip.columnWidth(),
                strip.appearance(),
                strip.grounded(),
                strip.sky(),
                skyward,
                targetStretched,
                bright,
                target.vanishes(),
                moving);
    }

    private static Match match(
            final Map<Integer, Viewer.LiveField> liveFields,
            final List<ExpansionPlan.TargetField> targets,
            final boolean replaceMoving) {
        final Map<Integer, ExpansionPlan.TargetField> reused = new LinkedHashMap<>();
        final List<ExpansionPlan.TargetField> unmatched = new ArrayList<>();
        final Set<Integer> claimed = new HashSet<>();
        for (final ExpansionPlan.TargetField target : targets) {
            // Fresh staged entities start from a constant renderState, avoiding Minecraft Display.lastProgress skew.
            if (replaceMoving && target.moves()) {
                unmatched.add(target);
                continue;
            }
            final Strips.FieldStrip strip = target.strip();
            Viewer.LiveField best = null;
            double bestErr = Double.POSITIVE_INFINITY;
            for (final Viewer.LiveField live : liveFields.values()) {
                if (live.vanishes() || (replaceMoving && live.moving()) || claimed.contains(live.id())) {
                    continue;
                }
                if (live.width() != strip.width() || Math.abs(live.yaw() - strip.yaw()) > 0.05f) {
                    continue;
                }
                final double dx = Math.abs(live.x() - target.startX());
                final double dz = Math.abs(live.z() - target.startZ());
                final double dw = Math.abs(live.columnWidth() - target.startColWidth());
                if (dx > START_MATCH_EPS || dz > START_MATCH_EPS || dw > START_MATCH_EPS) {
                    continue;
                }
                if (Math.abs(strip.x() - live.anchorX()) > MAX_ANCHOR_DRIFT
                        || Math.abs(strip.z() - live.anchorZ()) > MAX_ANCHOR_DRIFT) {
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
        final List<Integer> retire = liveFields.keySet().stream()
                .filter(entity -> !claimed.contains(entity))
                .toList();
        return new Match(reused, unmatched, retire);
    }

    private static boolean needsSwap(
            final Map<Integer, Viewer.LiveField> liveFields,
            final List<Integer> retireIds,
            final List<ExpansionPlan.TargetField> unmatched) {
        if (retireIds.isEmpty() || unmatched.isEmpty()) {
            return false;
        }
        for (final int oldId : retireIds) {
            final Viewer.LiveField old = liveFields.get(oldId);
            if (old == null) {
                continue;
            }
            for (final ExpansionPlan.TargetField target : unmatched) {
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
            final Map<Integer, Viewer.LiveField> liveFields,
            final Map<Integer, ExpansionPlan.TargetField> reused,
            final boolean skyward,
            final double targetStretched,
            final boolean underground) {
        for (final Map.Entry<Integer, ExpansionPlan.TargetField> entry : reused.entrySet()) {
            final Viewer.LiveField live = liveFields.get(entry.getKey());
            if (live == null) {
                continue;
            }
            final Strips.FieldStrip strip = entry.getValue().strip();
            final int bright = WallPackets.fieldBright(underground, strip.width() == 1, realBottom(strip, skyward));
            if (Math.abs(live.x() - strip.x()) > 1e-4
                    || Math.abs(live.z() - strip.z()) > 1e-4
                    || Math.abs(live.columnWidth() - strip.columnWidth()) > 1e-4
                    || !live.appearance().equals(strip.appearance())
                    || live.brightness() != bright
                    || live.targetSky() != skyward
                    || Math.abs(live.targetStretched() - targetStretched) > 1e-6
                    || !live.grounded().equals(strip.grounded())
                    || !live.sky().equals(strip.sky())) {
                return true;
            }
        }
        return false;
    }

    private static double realBottom(final Strips.FieldStrip strip, final boolean skyward) {
        return skyward
                ? Math.min(strip.grounded().bottom(), strip.sky().bottom())
                : strip.grounded().bottom();
    }

    static int[] liveSubset(final Map<Integer, ?> live, final List<Integer> ids) {
        final List<Integer> present = new ArrayList<>(ids.size());
        for (final int id : ids) {
            if (live.containsKey(id)) {
                present.add(id);
            }
        }
        return present.stream().mapToInt(Integer::intValue).toArray();
    }

    static void runBatch(final WallSink packets, final UUID id, final boolean bundle, final Runnable batch) {
        if (bundle) {
            packets.bundle(id, batch);
        } else {
            batch.run();
        }
    }

    private record Match(
            Map<Integer, ExpansionPlan.TargetField> reused,
            List<ExpansionPlan.TargetField> unmatched,
            List<Integer> retireIds) {}
}
