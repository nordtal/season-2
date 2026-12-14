package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** Schedules delayed post-spawn swaps, stretches and full-metadata settle packets for newly spawned wall strips. */
final class StripSettle {

    /** Server ticks before sending a newly spawned strip's stretch target so Display.tick initializes renderState. */
    static final int STRETCH_SETTLE_TICKS = 4;
    /** Server ticks before resending full post-spawn metadata for non-gliding strips. */
    private static final int SETTLE_TICKS = 2;
    /** Maximum tangential offset in blocks when matching a removed strip to an advancing border front. */
    private static final double ADVANCING_TANGENTIAL_CAP = 12.0;

    private StripSettle() {}

    /** Runs {@code action} after {@code delayTicks} server ticks. */
    static void afterTicks(final Consumer<Runnable> nextTick, final int delayTicks, final Runnable action) {
        if (delayTicks <= 0) {
            action.run();
        } else {
            nextTick.accept(() -> afterTicks(nextTick, delayTicks - 1, action));
        }
    }

    /** Clears stretch-pending flags after renderState initializes and stretches strips if a flight transition runs. */
    static void settleStretch(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final boolean spawnedAtStretch,
            final boolean spawnedSkyward,
            final Collection<SpawnedField> strips) {
        afterTicks(nextTick, STRETCH_SETTLE_TICKS, () -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int remaining = viewer.left(clock.millis());
            final boolean needStretch = spawnedAtStretch || remaining > 0 || viewer.skyward() != spawnedSkyward;
            final int ticks = Math.max(1, remaining);
            for (final SpawnedField spawned : strips) {
                viewer.clearStretchPending(spawned.entity());
                if (!needStretch) {
                    continue;
                }
                final Viewer.ShownField current = viewer.fieldByEntity(spawned.entity());
                if (current != null) {
                    final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                    packets.stretchFieldStrip(id, current.id(), current.y(), target, current.columnWidth(), ticks);
                }
            }
        });
    }

    /** Resends field strip metadata after two ticks, or four ticks when a position or width glide is active. */
    static void settleFields(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final float viewRange,
            final Collection<SpawnedField> strips) {
        final List<SpawnedField> normal =
                strips.stream().filter(s -> !s.gliding()).toList();
        final List<SpawnedField> gliding =
                strips.stream().filter(SpawnedField::gliding).toList();
        if (!normal.isEmpty()) {
            scheduleFieldSettle(viewers, packets, clock, nextTick, SETTLE_TICKS, id, viewer, viewRange, normal);
        }
        if (!gliding.isEmpty()) {
            scheduleFieldSettle(
                    viewers, packets, clock, nextTick, WallPackets.SPREAD_INTERP_TICKS, id, viewer, viewRange, gliding);
        }
    }

    private static void scheduleFieldSettle(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final int delayTicks,
            final UUID id,
            final Viewer viewer,
            final float viewRange,
            final Collection<SpawnedField> strips) {
        afterTicks(nextTick, delayTicks, () -> {
            if (viewers.get(id) != viewer || viewer.left(clock.millis()) > 0) {
                return;
            }
            for (final SpawnedField spawned : strips) {
                final Viewer.ShownField current = viewer.fieldStrips().get(spawned.key());
                if (current != null
                        && current.id() == spawned.entity()
                        && Math.abs(current.columnWidth() - spawned.targetWidth()) <= 1e-4) {
                    final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                    packets.settleFieldStrip(
                            id,
                            current.id(),
                            current.y(),
                            current.yaw(),
                            viewRange,
                            target,
                            current.columnWidth(),
                            0,
                            current.appearance(),
                            current.brightness());
                }
            }
        });
    }

    /** Resends fallback strip metadata after two ticks, or four ticks when a position or width glide is active. */
    static void settleFallbacks(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final Collection<SpawnedFallback> strips) {
        final List<SpawnedFallback> normal =
                strips.stream().filter(s -> !s.gliding()).toList();
        final List<SpawnedFallback> gliding =
                strips.stream().filter(SpawnedFallback::gliding).toList();
        if (!normal.isEmpty()) {
            scheduleFallbackSettle(viewers, packets, nextTick, SETTLE_TICKS, id, viewer, look, viewRange, normal);
        }
        if (!gliding.isEmpty()) {
            scheduleFallbackSettle(
                    viewers, packets, nextTick, WallPackets.SPREAD_INTERP_TICKS, id, viewer, look, viewRange, gliding);
        }
    }

    private static void scheduleFallbackSettle(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final int delayTicks,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final Collection<SpawnedFallback> strips) {
        afterTicks(nextTick, delayTicks, () -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int brightness = WallPackets.fallbackBright(look, viewer.fallbackNight());
            for (final SpawnedFallback spawned : strips) {
                final Viewer.ShownFallback current = viewer.fallbackStrips().get(spawned.key());
                if (current != null
                        && current.id() == spawned.entity()
                        && Math.abs(current.columnWidth() - spawned.targetWidth()) <= 1e-4) {
                    packets.settleFallbackStrip(
                            id,
                            current.id(),
                            spawned.key().layer(),
                            current.y(),
                            current.yaw(),
                            current.anchorY(),
                            current.slope(),
                            current.columnWidth(),
                            viewRange,
                            current.model(),
                            brightness);
                }
            }
        });
    }

    /** Teleports deferred old field strips along an advancing front so they glide in lockstep until the T+1 swap. */
    static void teleportAdvancingFields(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final List<Strips.FieldKey> removed,
            final Collection<Strips.FieldStrip> targets) {
        final List<StripMigration.Pose> poses = targets.stream()
                .map(t -> new StripMigration.Pose(t.x(), t.z(), t.yaw(), t.width() * t.columnWidth()))
                .toList();
        final boolean skyward = viewer.skyward();
        for (final Strips.FieldKey key : removed) {
            final Viewer.ShownField old = viewer.fieldStrips().get(key);
            if (old == null) {
                continue;
            }
            if (!teleportAlongFront(packets, id, old.id(), old.x(), old.y(), old.z(), old.yaw(), poses)
                    && key.width() == 1) {
                final double[] grow =
                        StripMigration.growingTipShift(old.x(), old.z(), old.yaw(), old.columnWidth(), poses);
                if (grow != null) {
                    final double targetWidth = old.columnWidth() + grow[2];
                    final double stepWidth = old.columnWidth() + 0.375 * grow[2];
                    final Band.Range range = skyward ? old.sky() : old.grounded();
                    packets.updateFieldBrightness(
                            id, old.id(), WallPackets.fieldBright(viewer.underground(), stepWidth));
                    packets.stretchFieldStrip(
                            id, old.id(), old.y(), range, targetWidth, WallPackets.SPREAD_INTERP_TICKS);
                    packets.teleportStrip(id, old.id(), old.x() + grow[0], old.y(), old.z() + grow[1]);
                }
            }
        }
    }

    /** Teleports deferred old fallback strips along an advancing front so they glide in lockstep until the T+1 swap. */
    static void teleportAdvancingFallbacks(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final List<Strips.FallbackKey> removed,
            final Collection<Strips.FallbackStrip> targets) {
        final List<StripMigration.Pose> poses = targets.stream()
                .map(t -> new StripMigration.Pose(t.x(), t.z(), t.yaw(), t.key().width() * t.columnWidth()))
                .toList();
        for (final Strips.FallbackKey key : removed) {
            final Viewer.ShownFallback old = viewer.fallbackStrips().get(key);
            if (old == null) {
                continue;
            }
            if (!teleportAlongFront(packets, id, old.id(), old.x(), old.y(), old.z(), old.yaw(), poses)
                    && key.width() == 1) {
                final double[] grow =
                        StripMigration.growingTipShift(old.x(), old.z(), old.yaw(), old.columnWidth(), poses);
                if (grow != null) {
                    packets.moveFallbackStrip(
                            id,
                            old.id(),
                            key.layer(),
                            old.y(),
                            old.yaw(),
                            old.anchorY(),
                            old.slope(),
                            old.columnWidth() + grow[2],
                            WallPackets.SPREAD_INTERP_TICKS);
                    packets.teleportStrip(id, old.id(), old.x() + grow[0], old.y(), old.z() + grow[1]);
                }
            }
        }
    }

    private static boolean teleportAlongFront(
            final WallSink packets,
            final UUID id,
            final int entity,
            final double x,
            final double y,
            final double z,
            final float yaw,
            final List<StripMigration.Pose> targets) {
        final double rad = Math.toRadians(yaw);
        final double nx = -Math.sin(rad);
        final double nz = Math.cos(rad);
        final double tx = Math.cos(rad);
        final double tz = Math.sin(rad);
        double bestTang = ADVANCING_TANGENTIAL_CAP;
        double bestNormal = 0.0;
        for (final StripMigration.Pose target : targets) {
            if (Math.abs(target.yaw() - yaw) > 0.5f) {
                continue;
            }
            final double normal = (target.x() - x) * nx + (target.z() - z) * nz;
            final double tang = Math.abs((target.x() - x) * tx + (target.z() - z) * tz);
            if (Math.abs(normal) > 0.01 && Math.abs(normal) <= StripMigration.MIGRATE_MAX_DISTANCE && tang < bestTang) {
                bestTang = tang;
                bestNormal = normal;
            }
        }
        if (Math.abs(bestNormal) > 0.01) {
            packets.teleportStrip(id, entity, x + bestNormal * nx, y, z + bestNormal * nz);
            return true;
        }
        return false;
    }

    /** Retires uncovered disappearing 1-column field front stubs and returns remaining removed entity IDs. */
    static int[] retireShrinkingFieldStubs(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final List<Strips.FieldKey> removed,
            final Collection<Strips.FieldStrip> targets,
            final List<SpawnedField> spawned,
            final boolean swap) {
        final List<StripMigration.Pose> targetPoses = targets.stream()
                .map(t -> new StripMigration.Pose(t.x(), t.z(), t.yaw(), t.width() * t.columnWidth()))
                .toList();
        final List<StripMigration.Pose> coverPoses = new ArrayList<>(targetPoses.size() + spawned.size());
        coverPoses.addAll(targetPoses);
        for (final SpawnedField s : spawned) {
            coverPoses.add(s.spawnPose());
        }
        final List<Strips.FieldKey> unretired = new ArrayList<>(removed.size());
        final List<Strips.FieldKey> retiredKeys = new ArrayList<>();
        final List<Integer> retiredIds = new ArrayList<>();
        final boolean skyward = viewer.skyward();
        for (final Strips.FieldKey key : removed) {
            final Viewer.ShownField old = viewer.fieldStrips().get(key);
            if (old == null) {
                continue;
            }
            final double[] target = key.width() == 1
                            && !StripMigration.coveredByPose(old.x(), old.z(), old.yaw(), old.columnWidth(), coverPoses)
                    ? StripMigration.shrinkingStubRetireTarget(
                            old.x(), old.z(), old.yaw(), old.columnWidth(), targetPoses)
                    : null;
            if (target == null) {
                unretired.add(key);
                continue;
            }
            final int entity = old.id();
            final Band.Range range = skyward ? old.sky() : old.grounded();
            packets.stretchFieldStrip(id, entity, old.y(), range, 0.01, WallPackets.SPREAD_INTERP_TICKS);
            packets.teleportStrip(id, entity, target[0], old.y(), target[1]);
            scheduleRetiredFieldRamp(viewers, packets, nextTick, id, viewer, entity, old.columnWidth(), 1);
            retiredKeys.add(key);
            retiredIds.add(entity);
        }
        if (!retiredKeys.isEmpty()) {
            viewer.forgetFields(retiredKeys);
            scheduleRetiredDestroy(viewers, packets, nextTick, id, viewer, retiredIds);
        }
        if (unretired.isEmpty()) {
            return new int[0];
        }
        if (swap) {
            teleportAdvancingFields(packets, id, viewer, unretired, targets);
        }
        return viewer.forgetFields(unretired);
    }

    private static void scheduleRetiredDestroy(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final List<Integer> retired) {
        if (retired.isEmpty()) {
            return;
        }
        final int[] ids = retired.stream().mapToInt(Integer::intValue).toArray();
        viewer.deferRemoval(ids);
        afterTicks(nextTick, WallPackets.SPREAD_INTERP_TICKS, () -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int[] gone = viewer.claimDeferredRemovals(ids);
            if (gone.length > 0) {
                packets.remove(id, gone);
            }
        });
    }

    private static void scheduleRetiredFieldRamp(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final int entity,
            final double oldWidth,
            final int stepIndex) {
        if (stepIndex >= WallPackets.SPREAD_INTERP_TICKS) {
            return;
        }
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final double frac = Math.max(0.0, stepIndex - 0.5) / WallPackets.SPREAD_INTERP_TICKS;
            final double w = Math.max(0.01, oldWidth * (1.0 - frac));
            packets.updateFieldBrightness(id, entity, WallPackets.fieldBright(viewer.underground(), w));
            scheduleRetiredFieldRamp(viewers, packets, nextTick, id, viewer, entity, oldWidth, stepIndex + 1);
        });
    }

    /** Retires uncovered disappearing 1-column fallback front stubs and returns remaining removed entity IDs. */
    static int[] retireShrinkingFallbackStubs(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final List<Strips.FallbackKey> removed,
            final Collection<Strips.FallbackStrip> targets,
            final List<SpawnedFallback> spawned,
            final boolean swap) {
        final List<StripMigration.Pose> targetPoses = targets.stream()
                .map(t -> new StripMigration.Pose(t.x(), t.z(), t.yaw(), t.key().width() * t.columnWidth()))
                .toList();
        final List<StripMigration.Pose> coverPoses = new ArrayList<>(targetPoses.size() + spawned.size());
        coverPoses.addAll(targetPoses);
        for (final SpawnedFallback s : spawned) {
            coverPoses.add(s.spawnPose());
        }
        final List<Strips.FallbackKey> unretired = new ArrayList<>(removed.size());
        final List<Strips.FallbackKey> retiredKeys = new ArrayList<>();
        final List<Integer> retiredIds = new ArrayList<>();
        for (final Strips.FallbackKey key : removed) {
            final Viewer.ShownFallback old = viewer.fallbackStrips().get(key);
            if (old == null) {
                continue;
            }
            final double[] target = key.width() == 1
                            && !StripMigration.coveredByPose(old.x(), old.z(), old.yaw(), old.columnWidth(), coverPoses)
                    ? StripMigration.shrinkingStubRetireTarget(
                            old.x(), old.z(), old.yaw(), old.columnWidth(), targetPoses)
                    : null;
            if (target == null) {
                unretired.add(key);
                continue;
            }
            packets.moveFallbackStrip(
                    id,
                    old.id(),
                    key.layer(),
                    old.y(),
                    old.yaw(),
                    old.anchorY(),
                    old.slope(),
                    0.01,
                    WallPackets.SPREAD_INTERP_TICKS);
            packets.teleportStrip(id, old.id(), target[0], old.y(), target[1]);
            retiredKeys.add(key);
            retiredIds.add(old.id());
        }
        if (!retiredKeys.isEmpty()) {
            viewer.forgetFallbacks(retiredKeys);
            scheduleRetiredDestroy(viewers, packets, nextTick, id, viewer, retiredIds);
        }
        if (unretired.isEmpty()) {
            return new int[0];
        }
        if (swap) {
            teleportAdvancingFallbacks(packets, id, viewer, unretired, targets);
        }
        return viewer.forgetFallbacks(unretired);
    }

    /**
     * Completes a field strip sync by swapping replacements atomically at T+1, then destroying old strips at T+2.
     * When old strips are being replaced, newly spawned strips hide at T+0 and reveal in the same T+1 bundle that hides
     * the old strips so neither 1-frame holes nor double-alpha overlaps occur.
     */
    static void finishFieldSync(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final float viewRange,
            final List<SpawnedField> spawned,
            final int[] removedIds) {
        if (removedIds.length == 0) {
            final List<SpawnedField> gliding =
                    spawned.stream().filter(SpawnedField::gliding).toList();
            if (!gliding.isEmpty()) {
                nextTick.accept(() -> {
                    if (viewers.get(id) != viewer) {
                        return;
                    }
                    for (final SpawnedField s : gliding) {
                        revealField(viewers, packets, clock, nextTick, id, viewer, viewRange, s, false);
                    }
                });
            }
            return;
        }
        if (spawned.isEmpty()) {
            packets.remove(id, removedIds);
            return;
        }
        final int[] toHide = spawned.stream()
                .filter(SpawnedField::hideOnSpawn)
                .mapToInt(SpawnedField::entity)
                .toArray();
        if (toHide.length > 0) {
            packets.hideStrips(id, toHide);
        }
        viewer.deferRemoval(removedIds);
        final int gen = viewer.fieldSwap().enqueue(spawned, removedIds);
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer || !viewer.fieldSwap().isCurrent(gen)) {
                return;
            }
            final List<SpawnedField> toReveal = viewer.fieldSwap().takeReveals();
            final int[] hides = viewer.fieldSwap().takeHides();
            packets.bundle(id, () -> {
                for (final SpawnedField s : toReveal) {
                    revealField(viewers, packets, clock, nextTick, id, viewer, viewRange, s, s.hideOnSpawn());
                }
                final int[] due = viewer.stillDeferred(hides);
                if (due.length > 0) {
                    packets.hideStrips(id, due);
                }
            });
            scheduleDeferredDestroy(viewers, packets, nextTick, id, viewer, hides);
        });
    }

    private static void revealField(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final float viewRange,
            final SpawnedField spawned,
            final boolean hidden) {
        final Viewer.ShownField live = viewer.fieldByEntity(spawned.entity());
        if (live == null) {
            return;
        }
        if (spawned.gliding()) {
            if (hidden && spawned.pendingRamp() != null) {
                FieldWidthRamp.revealAndContinue(
                        viewers, packets, clock, nextTick, id, viewer, live, spawned.pendingRamp());
                packets.teleportStrip(id, spawned.entity(), live.x(), live.y(), live.z());
                packets.resetPositionInterpolation(id, spawned.entity());
                return;
            }
            if (spawned.widthGliding() && viewer.left(clock.millis()) == 0) {
                final Band.Range target = viewer.skyward() ? live.sky() : live.grounded();
                packets.stretchFieldStrip(
                        id,
                        spawned.entity(),
                        live.y(),
                        target,
                        live.columnWidth(),
                        WallPackets.SPREAD_INTERP_TICKS - 1);
            }
            packets.teleportStrip(id, spawned.entity(), live.x(), live.y(), live.z());
            packets.resetPositionInterpolation(id, spawned.entity());
            if (!spawned.widthGliding()) {
                packets.remodelFieldStrip(id, spawned.entity(), live.appearance());
            }
            return;
        }
        if (hidden) {
            if (viewer.left(clock.millis()) == 0) {
                final Band.Range target = viewer.skyward() ? live.sky() : live.grounded();
                packets.settleFieldStrip(
                        id,
                        live.id(),
                        live.y(),
                        live.yaw(),
                        viewRange,
                        target,
                        live.columnWidth(),
                        0,
                        live.appearance(),
                        live.brightness());
            } else {
                packets.remodelFieldStrip(id, spawned.entity(), live.appearance());
            }
        }
    }

    /**
     * Completes a fallback strip sync by swapping replacements atomically at T+1, then destroying old strips at T+2.
     * When old strips are being replaced, newly spawned strips hide at T+0 and reveal in the same T+1 bundle that hides
     * the old strips so neither 1-frame holes nor double-alpha overlaps occur.
     */
    static void finishFallbackSync(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final List<SpawnedFallback> spawned,
            final int[] removedIds) {
        if (removedIds.length == 0) {
            final List<SpawnedFallback> gliding =
                    spawned.stream().filter(SpawnedFallback::gliding).toList();
            if (!gliding.isEmpty()) {
                nextTick.accept(() -> {
                    if (viewers.get(id) != viewer) {
                        return;
                    }
                    for (final SpawnedFallback s : gliding) {
                        revealFallback(packets, id, viewer, look, viewRange, s, false);
                    }
                });
            }
            return;
        }
        if (spawned.isEmpty()) {
            packets.remove(id, removedIds);
            return;
        }
        final int[] toHide = spawned.stream()
                .filter(SpawnedFallback::hideOnSpawn)
                .mapToInt(SpawnedFallback::entity)
                .toArray();
        if (toHide.length > 0) {
            packets.hideStrips(id, toHide);
        }
        viewer.deferRemoval(removedIds);
        final int gen = viewer.fallbackSwap().enqueue(spawned, removedIds);
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer || !viewer.fallbackSwap().isCurrent(gen)) {
                return;
            }
            final List<SpawnedFallback> toReveal = viewer.fallbackSwap().takeReveals();
            final int[] hides = viewer.fallbackSwap().takeHides();
            packets.bundle(id, () -> {
                for (final SpawnedFallback s : toReveal) {
                    revealFallback(packets, id, viewer, look, viewRange, s, s.hideOnSpawn());
                }
                final int[] due = viewer.stillDeferred(hides);
                if (due.length > 0) {
                    packets.hideStrips(id, due);
                }
            });
            scheduleDeferredDestroy(viewers, packets, nextTick, id, viewer, hides);
        });
    }

    private static void revealFallback(
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final SpawnedFallback spawned,
            final boolean hidden) {
        final Viewer.ShownFallback live = viewer.fallbackByEntity(spawned.entity());
        if (live == null) {
            return;
        }
        if (spawned.gliding()) {
            if (spawned.widthGliding()) {
                packets.moveFallbackStrip(
                        id,
                        spawned.entity(),
                        spawned.key().layer(),
                        live.y(),
                        live.yaw(),
                        live.anchorY(),
                        live.slope(),
                        live.columnWidth(),
                        WallPackets.SPREAD_INTERP_TICKS - 1);
            }
            packets.teleportStrip(id, spawned.entity(), live.x(), live.y(), live.z());
            packets.resetPositionInterpolation(id, spawned.entity());
            packets.remodelFallbackStrip(id, spawned.entity(), live.model());
            return;
        }
        if (hidden) {
            packets.settleFallbackStrip(
                    id,
                    live.id(),
                    spawned.key().layer(),
                    live.y(),
                    live.yaw(),
                    live.anchorY(),
                    live.slope(),
                    live.columnWidth(),
                    viewRange,
                    live.model(),
                    WallPackets.fallbackBright(look, viewer.fallbackNight()));
        }
    }

    private static void scheduleDeferredDestroy(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final int[] removedIds) {
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int[] gone = viewer.claimDeferredRemovals(removedIds);
            if (gone.length > 0) {
                packets.remove(id, gone);
            }
        });
    }

    record SpawnedField(
            Strips.FieldKey key,
            int entity,
            double targetWidth,
            boolean gliding,
            boolean widthGliding,
            boolean hideOnSpawn,
            FieldWidthRamp.@Nullable PendingSpawn pendingRamp,
            StripMigration.Pose spawnPose) {}

    record SpawnedFallback(
            Strips.FallbackKey key,
            int entity,
            double targetWidth,
            boolean gliding,
            boolean widthGliding,
            boolean hideOnSpawn,
            StripMigration.Pose spawnPose) {}
}
