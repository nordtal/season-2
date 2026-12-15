package eu.nordtal.season.smp.wall;

import java.util.Collection;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/**
 * Schedules the 4-tick expansion heartbeat with 2-tick look-ahead pre-warming.
 * Commits replacement strips atomically on step boundaries and runs one final static settle after expansion ends.
 */
final class SpreadSchedule {

    static final long STEP_MS = WallPackets.SPREAD_INTERP_TICKS * 50L;

    /** Pre-warm on the very first tick after a commit so slow shader clients have the full step window to tick. */
    private static final long PREWARM_LEAD_MS = STEP_MS;

    private long nextStepAt;
    private boolean prewarmed;
    private Walls.@Nullable Read prewarmedRead;
    private boolean settling;

    boolean active(final boolean hasStages) {
        return hasStages || settling;
    }

    void reset() {
        prewarmed = false;
        prewarmedRead = null;
        settling = false;
    }

    void scheduleNext(final long now) {
        reset();
        nextStepAt = now + STEP_MS;
    }

    /** Advances pre-warm, commit or final static settle for the overworld border expansion. */
    void tick(
            final String overworld,
            final WallDisplay display,
            final Map<String, Walls.Drawn> walls,
            final boolean hasStages,
            final long now,
            final Collection<? extends Player> online,
            final LongFunction<Walls.@Nullable Read> evaluateAt,
            final Consumer<Walls.Read> applyRead,
            final Runnable fallbackReadAndShow,
            final BooleanSupplier stillSpreading,
            final Consumer<Long> markReadAt) {
        if (!hasStages && !settling) {
            return;
        }
        if (settling) {
            tickSettle(overworld, display, walls, now, online);
            return;
        }
        final Walls.Drawn currentDrawn = walls.get(overworld);
        if (!online.isEmpty() && !prewarmed && now >= nextStepAt - PREWARM_LEAD_MS) {
            if (now >= nextStepAt) {
                nextStepAt = now + 50L;
            }
            if (currentDrawn != null) {
                prewarmedRead = evaluateAt.apply(nextStepAt);
                final Walls.Drawn nextDrawn =
                        prewarmedRead == null ? null : prewarmedRead.walls().get(overworld);
                if (nextDrawn != null) {
                    display.prewarmStep(
                            overworld, currentDrawn, nextDrawn, online, nextStepAt, nextStepAt + STEP_MS, false);
                }
                prewarmed = true;
            }
            return;
        }
        if (now < nextStepAt || (prewarmed && !display.readyToCommit(overworld, online, false))) {
            return;
        }
        final long scheduled = nextStepAt;
        final boolean usePrewarmed = prewarmedRead != null;
        final Walls.Read cached = prewarmedRead;
        prewarmedRead = null;
        final boolean wasPrewarmed = prewarmed;
        prewarmed = false;
        if (usePrewarmed && cached != null) {
            applyRead.accept(cached);
            markReadAt.accept(scheduled);
            display.clearGroundShapes(overworld);
            display.commitStep(cached.walls(), overworld, online, now, now + STEP_MS, false);
        } else {
            fallbackReadAndShow.run();
            if (now - scheduled < STEP_MS) {
                markReadAt.accept(scheduled);
            }
            if (wasPrewarmed) {
                display.commitStep(walls, overworld, online, now, now + STEP_MS, false);
            }
        }
        if (stillSpreading.getAsBoolean()) {
            // Keep a full STEP_MS window for the newly committed glide even when the previous commit arrived late.
            nextStepAt = now + STEP_MS;
        } else {
            settling = true;
            nextStepAt = now + STEP_MS;
        }
    }

    private void tickSettle(
            final String overworld,
            final WallDisplay display,
            final Map<String, Walls.Drawn> walls,
            final long now,
            final Collection<? extends Player> online) {
        final Walls.Drawn currentDrawn = walls.get(overworld);
        if (currentDrawn == null) {
            settling = false;
            return;
        }
        if (!prewarmed && now >= nextStepAt - PREWARM_LEAD_MS) {
            display.prewarmStep(overworld, currentDrawn, currentDrawn, online, nextStepAt, nextStepAt, true);
            prewarmed = true;
            return;
        }
        if (now < nextStepAt || (prewarmed && !display.readyToCommit(overworld, online, true))) {
            return;
        }
        prewarmed = false;
        settling = false;
        display.clearGrounds(overworld);
        display.commitStep(walls, overworld, online, now, now, true);
    }
}
