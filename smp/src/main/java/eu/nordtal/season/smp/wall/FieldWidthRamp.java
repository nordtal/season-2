package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/** Steps packed shader width brightness and stub sub-step models across the teleport glide. */
final class FieldWidthRamp {

    private FieldWidthRamp() {}

    static void sync(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Viewer.ShownField before,
            final Strips.FieldStrip strip,
            final int targetBright,
            final int left) {
        final double oldWidth = before.columnWidth();
        final double newWidth = strip.columnWidth();
        final int oldBright = before.brightness();
        final int entity = before.id();
        final Strips.FieldAppearance targetApp = strip.appearance();
        if (left > 0 || Math.abs(oldWidth - newWidth) <= 0.02) {
            final boolean cancelledSubStep = oldBright != targetBright && strip.width() == 1;
            if (!before.appearance().equals(targetApp) || cancelledSubStep) {
                packets.remodelFieldStrip(id, entity, targetApp);
            }
            if (oldBright != targetBright) {
                packets.updateFieldBrightness(id, entity, targetBright);
            }
            return;
        }
        final boolean shrinking = newWidth < oldWidth;
        final double w0 = shrinking
                ? oldWidth
                : oldWidth + (newWidth - oldWidth) * Math.min(1.0, 1.5 / WallPackets.SPREAD_INTERP_TICKS);
        final int b0 = WallPackets.fieldBright(viewer.underground(), w0);
        final Strips.FieldAppearance a0 = appearanceAt(targetApp, w0);
        if (!before.appearance().equals(a0)) {
            packets.remodelFieldStrip(id, entity, a0);
        }
        if (b0 != oldBright) {
            packets.updateFieldBrightness(id, entity, b0);
        }
        final int steps = WallPackets.SPREAD_INTERP_TICKS;
        step(
                viewers,
                packets,
                clock,
                nextTick,
                new Ramp(
                        id,
                        viewer,
                        entity,
                        strip.key(),
                        oldWidth,
                        newWidth,
                        targetBright,
                        targetApp,
                        steps,
                        shrinking ? steps : steps - 1,
                        shrinking,
                        false),
                b0,
                a0,
                1);
    }

    /** Steps a newly spawned corner stub's width brightness and sub-step model across its glide ticks. */
    static void rampSpawned(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final int entity,
            final Strips.FieldStrip strip,
            final double startWidth,
            final int startBright,
            final Strips.@Nullable FieldAppearance startApp,
            final int targetBright) {
        final int steps = WallPackets.SPREAD_INTERP_TICKS - 1;
        final boolean shrinking = strip.columnWidth() < startWidth;
        step(
                viewers,
                packets,
                clock,
                nextTick,
                new Ramp(
                        id,
                        viewer,
                        entity,
                        strip.key(),
                        startWidth,
                        strip.columnWidth(),
                        targetBright,
                        strip.appearance(),
                        steps,
                        steps,
                        shrinking,
                        true),
                startBright,
                startApp,
                1);
    }

    /**
     * Reveals a swap-hidden width-gliding stub inside the T+1 swap bundle and schedules its remaining width steps.
     */
    static void revealAndContinue(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Viewer.ShownField live,
            final PendingSpawn pending) {
        final int steps = WallPackets.SPREAD_INTERP_TICKS - 1;
        final boolean shrinking = live.columnWidth() < pending.startWidth();
        final Ramp ramp = new Ramp(
                id,
                viewer,
                live.id(),
                pending.key(),
                pending.startWidth(),
                live.columnWidth(),
                live.brightness(),
                live.appearance(),
                steps,
                steps,
                shrinking,
                true);
        final int left = viewer.left(clock.millis());
        if (left > 0) {
            finishForStretch(packets, ramp, live, pending.startBright(), null, left);
            return;
        }
        final double frac = shrinking ? 0.0 : Math.min(1.0, 1.5 / steps);
        final double w = ramp.oldWidth() + (ramp.newWidth() - ramp.oldWidth()) * frac;
        final int nextBright = WallPackets.fieldBright(viewer.underground(), w);
        final Strips.FieldAppearance nextApp = appearanceAt(ramp.targetApp(), w);
        packets.remodelFieldStrip(id, live.id(), nextApp);
        if (nextBright != pending.startBright()) {
            packets.updateFieldBrightness(id, live.id(), nextBright);
        }
        final Band.Range target = viewer.skyward() ? live.sky() : live.grounded();
        packets.stretchFieldStrip(id, live.id(), live.y(), target, live.columnWidth(), steps);
        step(viewers, packets, clock, nextTick, ramp, nextBright, nextApp, shrinking ? 1 : 2);
    }

    /** Deferred width-ramp parameters held until a hidden swap replacement reveals inside the T+1 bundle. */
    record PendingSpawn(Strips.FieldKey key, double startWidth, int startBright) {}

    static Strips.FieldAppearance appearanceAt(final Strips.FieldAppearance target, final double width) {
        final String model = Look.stubSubModel(target.model(), width);
        return model.equals(target.model()) ? target : new Strips.FieldAppearance(model, target.tints());
    }

    private static void step(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final Ramp ramp,
            final int prevBright,
            final Strips.@Nullable FieldAppearance prevApp,
            final int stepIndex) {
        if (stepIndex > ramp.lastStep()) {
            return;
        }
        nextTick.accept(() -> {
            if (viewers.get(ramp.id()) != ramp.viewer()) {
                return;
            }
            final Viewer.ShownField live = ramp.viewer().fieldStrips().get(ramp.key());
            if (live == null
                    || live.id() != ramp.entity()
                    || live.brightness() != ramp.targetBright()
                    || !live.appearance().equals(ramp.targetApp())) {
                return;
            }
            final int left = ramp.viewer().left(clock.millis());
            if (left > 0) {
                finishForStretch(packets, ramp, live, prevBright, prevApp, left);
                return;
            }
            final double frac = ramp.shrinking()
                    ? Math.max(0.0, stepIndex - 0.5) / ramp.steps()
                    : Math.min(1.0, (stepIndex + (ramp.spawned() ? 0.5 : 1.5)) / ramp.steps());
            final double w = ramp.oldWidth() + (ramp.newWidth() - ramp.oldWidth()) * frac;
            final int nextBright = stepIndex == ramp.lastStep()
                    ? ramp.targetBright()
                    : WallPackets.fieldBright(ramp.viewer().underground(), w);
            final Strips.FieldAppearance nextApp =
                    stepIndex == ramp.lastStep() ? ramp.targetApp() : appearanceAt(ramp.targetApp(), w);
            final boolean appChanged = !nextApp.equals(prevApp);
            final boolean brightChanged = nextBright != prevBright;
            if (appChanged) {
                packets.remodelFieldStrip(ramp.id(), ramp.entity(), nextApp);
            }
            if (brightChanged) {
                packets.updateFieldBrightness(ramp.id(), ramp.entity(), nextBright);
            }
            final int remaining = ramp.steps() - stepIndex + (ramp.spawned() ? 1 : 0);
            if ((appChanged || brightChanged) && remaining > 0) {
                // Re-anchor transformation interpolation so metadata updates never accelerate scale past position.
                final Band.Range target = ramp.viewer().skyward() ? live.sky() : live.grounded();
                packets.stretchFieldStrip(ramp.id(), ramp.entity(), live.y(), target, live.columnWidth(), remaining);
            }
            step(viewers, packets, clock, nextTick, ramp, nextBright, nextApp, stepIndex + 1);
        });
    }

    private static void finishForStretch(
            final WallSink packets,
            final Ramp ramp,
            final Viewer.ShownField live,
            final int prevBright,
            final Strips.@Nullable FieldAppearance prevApp,
            final int left) {
        if (!ramp.targetApp().equals(prevApp)) {
            packets.remodelFieldStrip(ramp.id(), ramp.entity(), ramp.targetApp());
        }
        if (ramp.targetBright() != prevBright) {
            packets.updateFieldBrightness(ramp.id(), ramp.entity(), ramp.targetBright());
        }
        if (!ramp.viewer().isStretchPending(ramp.entity())) {
            final Band.Range target = ramp.viewer().skyward() ? live.sky() : live.grounded();
            packets.stretchFieldStrip(ramp.id(), ramp.entity(), live.y(), target, live.columnWidth(), left);
        }
    }

    private record Ramp(
            UUID id,
            Viewer viewer,
            int entity,
            Strips.FieldKey key,
            double oldWidth,
            double newWidth,
            int targetBright,
            Strips.FieldAppearance targetApp,
            int steps,
            int lastStep,
            boolean shrinking,
            boolean spawned) {}
}
