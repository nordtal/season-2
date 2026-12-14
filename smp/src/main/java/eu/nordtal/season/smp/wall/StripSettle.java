package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Schedules delayed post-spawn stretch and full-metadata settle packets for newly spawned wall strips. */
final class StripSettle {

    /** Server ticks before sending a newly spawned strip's stretch target so Display.tick initializes renderState. */
    static final int STRETCH_SETTLE_TICKS = 2;
    /** Server ticks before resending full post-spawn metadata for non-gliding strips. */
    private static final int SETTLE_TICKS = 2;

    private StripSettle() {}

    /** Runs {@code action} after {@code delayTicks} server ticks. */
    static void afterTicks(final Consumer<Runnable> nextTick, final int delayTicks, final Runnable action) {
        if (delayTicks <= 0) {
            action.run();
        } else {
            nextTick.accept(() -> afterTicks(nextTick, delayTicks - 1, action));
        }
    }

    /** Sends newly spawned field strips their stretch target after client renderState has initialized. */
    static void settleStretch(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Collection<SpawnedField> strips) {
        afterTicks(nextTick, STRETCH_SETTLE_TICKS, () -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int ticks = Math.max(1, viewer.left(clock.millis()));
            for (final SpawnedField spawned : strips) {
                viewer.clearStretchPending(spawned.entity());
                final Viewer.ShownField current = viewer.fieldByEntity(spawned.entity());
                if (current != null) {
                    final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                    packets.stretchFieldStrip(id, current.id(), current.y(), target, current.columnWidth(), ticks);
                }
            }
        });
    }

    /** Resends field strip metadata after two ticks, or four ticks when a corner stub width glide is active. */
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
                strips.stream().filter(s -> !s.widthGliding()).toList();
        final List<SpawnedField> gliding =
                strips.stream().filter(SpawnedField::widthGliding).toList();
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
                final Viewer.ShownField current = viewer.fieldByEntity(spawned.entity());
                if (current != null) {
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

    /** Resends fallback strip metadata after two ticks in case teleporting or respawning hides the initial update. */
    static void settleFallbacks(
            final Map<UUID, Viewer> viewers,
            final WallSink packets,
            final Consumer<Runnable> nextTick,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final Collection<SpawnedFallback> strips) {
        afterTicks(nextTick, SETTLE_TICKS, () -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int brightness = WallPackets.fallbackBright(look, viewer.fallbackNight());
            for (final SpawnedFallback spawned : strips) {
                final Viewer.ShownFallback current = viewer.fallbackStrips().get(spawned.key());
                if (current != null && current.id() == spawned.entity()) {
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

    record SpawnedField(Strips.FieldKey key, int entity, boolean widthGliding) {}

    record SpawnedFallback(Strips.FallbackKey key, int entity) {}
}
