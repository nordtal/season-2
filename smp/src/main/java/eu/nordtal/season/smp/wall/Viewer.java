package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Double-buffered strip state for one player's client.
 * Tracks live visible entities, staged hidden replacements and retiring entities awaiting destruction.
 */
final class Viewer {

    /** Minimum server ticks a staged entity warms up hidden when ping acks are unavailable. */
    static final int WARMUP_TICKS = 2;

    /** Safety timeout in server ticks before committing a staged batch if a client omits {@code CLIENT_TICK_END}. */
    static final int MAX_WARMUP_FALLBACK_TICKS = 10;

    /** Server ticks a hidden retired entity waits after commit before {@code DestroyEntities} removes it. */
    static final int RETIRE_TICKS = 4;

    private final String world;
    private final Map<Panel, Shown> shown = new HashMap<>();
    private final Map<Integer, LiveField> liveFields = new LinkedHashMap<>();
    private final Map<Integer, LiveFallback> liveFallbacks = new LinkedHashMap<>();
    private final List<RetiringBatch> retiring = new ArrayList<>();
    private @Nullable StagedFields stagedFields;
    private @Nullable StagedFallbacks stagedFallbacks;
    private long tick;
    private long glideEndMs;
    private int lastCommitPing;
    private long lastCommitTick = Long.MIN_VALUE;
    private boolean pendingRedraw;
    private double lastShowX = Double.NaN;
    private double lastShowZ = Double.NaN;
    private double base = Double.NaN;
    private int feetAnchor = Integer.MIN_VALUE;
    private boolean skyward;
    private boolean underground;
    private int lastSkyReveal;
    private int lastFallbackRise;
    private boolean fallbackNight;
    private double stretchedFrom;
    private long turnedAt = Long.MIN_VALUE / 2;

    Viewer(final String world) {
        this.world = world;
    }

    String world() {
        return world;
    }

    long tick() {
        return tick;
    }

    void advanceTick() {
        tick++;
    }

    long glideEndMs() {
        return glideEndMs;
    }

    void markGlideUntil(final long endMs) {
        this.glideEndMs = endMs;
    }

    /** Records the ping barrier sent right after committing a moving step, or clears it on static settle. */
    void markCommitPing(final int token, final boolean moving) {
        this.lastCommitPing = moving ? token : 0;
        this.lastCommitTick = moving ? tick : Long.MIN_VALUE;
    }

    /** Returns whether the client has finished all interpolation ticks of the previous committed moving step. */
    boolean commitSettled(final WallSink packets, final UUID id) {
        if (lastCommitTick == Long.MIN_VALUE) {
            return true;
        }
        if (lastCommitPing == 0) {
            return tick - lastCommitTick >= WallPackets.SPREAD_INTERP_TICKS;
        }
        return packets.clientTicksAfterPing(id, lastCommitPing) >= WallPackets.SPREAD_INTERP_TICKS
                || tick - lastCommitTick >= MAX_WARMUP_FALLBACK_TICKS;
    }

    void markPendingRedraw() {
        this.pendingRedraw = true;
    }

    boolean consumePendingRedraw() {
        final boolean was = pendingRedraw;
        pendingRedraw = false;
        return was;
    }

    /** Attaches one ping barrier token to every currently staged expansion batch for this viewer. */
    void attachStagePing(final int token) {
        if (stagedFields != null) {
            stagedFields = stagedFields.withPing(token);
        }
        if (stagedFallbacks != null) {
            stagedFallbacks = stagedFallbacks.withPing(token);
        }
    }

    int remainingGlideTicks(final long now) {
        if (glideEndMs <= now) {
            return 0;
        }
        return (int) Math.clamp(Math.round((glideEndMs - now) / 50.0), 1, WallPackets.SPREAD_INTERP_TICKS);
    }

    double lastShowX() {
        return lastShowX;
    }

    double lastShowZ() {
        return lastShowZ;
    }

    void markShowPosition(final double x, final double z) {
        this.lastShowX = x;
        this.lastShowZ = z;
    }

    /** The height the pixel look's panels stand at. */
    double base() {
        return base;
    }

    void lift(final double base) {
        this.base = base;
    }

    /** Updates and returns the hysteretic feet anchor, moving when {@code floor(playerY)} leaves {@code [F-1, F+1]}. */
    int anchorFeet(final double playerY) {
        final int floorY = (int) Math.floor(playerY);
        if (feetAnchor == Integer.MIN_VALUE || Math.abs(floorY - feetAnchor) > 1) {
            feetAnchor = floorY;
        }
        return feetAnchor;
    }

    /** Whether the field's strips stretch toward the build limit, not toward the band on the ground. */
    boolean skyward() {
        return skyward;
    }

    /** Whether field strips extend downward into an underground cave for this viewer. */
    boolean underground() {
        return underground;
    }

    void markUnderground(final boolean underground) {
        this.underground = underground;
    }

    /** Fallback rise state last sent to the client, from {@link Strips#fadeState(double)}. */
    int lastFallbackRise() {
        return lastFallbackRise;
    }

    void markFallbackRise(final int state) {
        this.lastFallbackRise = state;
    }

    int lastSkyReveal() {
        return lastSkyReveal;
    }

    void markSkyReveal(final int count) {
        this.lastSkyReveal = count;
    }

    /** Whether this viewer's Overworld fallback strips currently carry night brightness. */
    boolean fallbackNight() {
        return fallbackNight;
    }

    void markFallbackNight(final boolean night) {
        this.fallbackNight = night;
    }

    /** Turns the stretch around at {@code now}, in milliseconds, from wherever the client has brought it. */
    void turn(final boolean skyward, final long now) {
        stretchedFrom = stretched(now);
        turnedAt = now;
        this.skyward = skyward;
    }

    /** Snaps the stretch immediately to full flight when a player joins or teleports already flying. */
    void snapSkyward(final long now, final int revealCount) {
        stretchedFrom = 1.0;
        turnedAt = now - Band.STRETCH_TICKS * 50L;
        skyward = true;
        lastSkyReveal = revealCount;
        lastFallbackRise = Strips.RISE_STEPS;
    }

    /** How far the client has stretched the field's strips at {@code now}: 0 the ground band, 1 the whole wall. */
    double stretched(final long now) {
        final double target = skyward ? 1 : 0;
        return stretchedFrom + (target - stretchedFrom) * (1 - left(now) / (double) Band.STRETCH_TICKS);
    }

    /** The ticks the client still takes at {@code now} to finish the stretch. */
    int left(final long now) {
        return (int) Math.clamp(Band.STRETCH_TICKS - (now - turnedAt) / 50, 0, Band.STRETCH_TICKS);
    }

    Map<Panel, Shown> shown() {
        return shown;
    }

    /** Every field strip currently visible on the client, keyed by entity ID. */
    Map<Integer, LiveField> liveFields() {
        return liveFields;
    }

    /** Every fallback strip currently visible on the client, keyed by entity ID. */
    Map<Integer, LiveFallback> liveFallbacks() {
        return liveFallbacks;
    }

    @Nullable
    StagedFields stagedFields() {
        return stagedFields;
    }

    void setStagedFields(final @Nullable StagedFields staged) {
        this.stagedFields = staged;
    }

    @Nullable
    StagedFallbacks stagedFallbacks() {
        return stagedFallbacks;
    }

    void setStagedFallbacks(final @Nullable StagedFallbacks staged) {
        this.stagedFallbacks = staged;
    }

    /** Previous distance tier per currently visible fallback strip, for hysteresis. */
    Map<Strips.FallbackKey, Integer> fallbackTiers() {
        final Map<Strips.FallbackKey, Integer> tiers = new HashMap<>(liveFallbacks.size());
        for (final LiveFallback held : liveFallbacks.values()) {
            tiers.put(held.key(), held.tier());
        }
        return tiers;
    }

    /** Each pixel panel as the player sees it. */
    Map<Panel, Band.Seen> seen() {
        final Map<Panel, Band.Seen> seen = new HashMap<>();
        shown.forEach((panel, held) -> seen.put(panel, held.seen()));
        return seen;
    }

    void add(final Panel panel, final int id, final double y, final Band.Seen seen, final Band.Range grounded) {
        shown.put(panel, new Shown(id, y, seen, grounded));
    }

    /** Sets how a pixel panel is seen and returns its entity. */
    int remodel(final Panel panel, final Band.Seen seen, final Band.Range grounded) {
        final Shown before = Objects.requireNonNull(shown.get(panel));
        shown.put(panel, new Shown(before.id(), before.y(), seen, grounded));
        return before.id();
    }

    /** Drops the pixel panels and returns their entities. */
    int[] forget(final Collection<Panel> panels) {
        final List<Panel> copy = List.copyOf(panels);
        final int[] removed = new int[copy.size()];
        for (int i = 0; i < copy.size(); i++) {
            removed[i] = Objects.requireNonNull(shown.remove(copy.get(i))).id();
        }
        return removed;
    }

    /** Schedules hidden retired entity IDs for destruction after {@link #RETIRE_TICKS}. */
    void scheduleRetire(final int[] ids) {
        if (ids.length > 0) {
            final List<Integer> list = new ArrayList<>(ids.length);
            for (final int id : ids) {
                list.add(id);
            }
            retiring.add(new RetiringBatch(List.copyOf(list), tick + RETIRE_TICKS));
        }
    }

    /** Removes and returns all retired entity IDs whose destroy tick has been reached. */
    int[] drainDueRetirements() {
        if (retiring.isEmpty()) {
            return new int[0];
        }
        final List<Integer> due = new ArrayList<>();
        final Iterator<RetiringBatch> it = retiring.iterator();
        while (it.hasNext()) {
            final RetiringBatch batch = it.next();
            if (batch.destroyAtTick() <= tick) {
                due.addAll(batch.ids());
                it.remove();
            }
        }
        return due.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Drops every live, staged and retiring strip entity ID and returns them all for cleanup. */
    int[] forgetAllStrips() {
        final List<Integer> ids = new ArrayList<>();
        ids.addAll(liveFields.keySet());
        ids.addAll(liveFallbacks.keySet());
        if (stagedFields != null) {
            for (final StagedField s : stagedFields.staged()) {
                ids.add(s.id());
            }
        }
        if (stagedFallbacks != null) {
            for (final StagedFallback s : stagedFallbacks.staged()) {
                ids.add(s.id());
            }
        }
        for (final RetiringBatch batch : retiring) {
            ids.addAll(batch.ids());
        }
        liveFields.clear();
        liveFallbacks.clear();
        stagedFields = null;
        stagedFallbacks = null;
        retiring.clear();
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Drops every pixel panel, live strip, staged strip and retiring strip and returns all entity IDs. */
    int[] forgetAll() {
        final int[] pixelIds = forget(shown.keySet());
        final int[] stripIds = forgetAllStrips();
        final int[] all = new int[pixelIds.length + stripIds.length];
        System.arraycopy(pixelIds, 0, all, 0, pixelIds.length);
        System.arraycopy(stripIds, 0, all, pixelIds.length, stripIds.length);
        return all;
    }

    /** A pixel panel in the client: its entity, anchor height, appearance and grounded vertical bounds. */
    record Shown(int id, double y, Band.Seen seen, Band.Range grounded) {}

    /** A field strip currently visible on the client, with its fixed spawn anchor and current target pose. */
    record LiveField(
            int id,
            Strips.FieldKey key,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            float yaw,
            int width,
            double columnWidth,
            Strips.FieldAppearance appearance,
            Band.Range grounded,
            Band.Range sky,
            boolean targetSky,
            double targetStretched,
            int brightness,
            boolean vanishes,
            boolean moving) {}

    /** A fallback strip currently visible on the client, with its fixed spawn anchor and current target pose. */
    record LiveFallback(
            int id,
            Strips.FallbackKey key,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            float yaw,
            double columnWidth,
            double stripAnchorY,
            double slope,
            String model,
            int tier,
            boolean vanishes,
            boolean moving) {}

    /** A hidden strip entity staged before commit. */
    interface StagedEntity {
        int id();
    }

    private static boolean stageReady(
            final List<? extends StagedEntity> staged,
            final int pingToken,
            final long spawnTick,
            final WallSink packets,
            final UUID id,
            final long currentTick) {
        if (staged.isEmpty()) {
            return true;
        }
        if (pingToken == 0) {
            return currentTick - spawnTick >= WARMUP_TICKS;
        }
        return packets.clientTicksAfterPing(id, pingToken) >= 1 || currentTick - spawnTick >= MAX_WARMUP_FALLBACK_TICKS;
    }

    private static int[] stagedIdsOf(final List<? extends StagedEntity> staged) {
        final int[] ids = new int[staged.size()];
        for (int i = 0; i < staged.size(); i++) {
            ids[i] = staged.get(i).id();
        }
        return ids;
    }

    /** One hidden field strip warming up on the client at its exact start pose before commit. */
    record StagedField(
            int id, double anchorX, double anchorY, double anchorZ, ExpansionPlan.TargetField target, int brightness)
            implements StagedEntity {}

    /** One hidden fallback strip warming up on the client at its exact start pose before commit. */
    record StagedFallback(
            int id, double anchorX, double anchorY, double anchorZ, ExpansionPlan.TargetFallback target, int brightness)
            implements StagedEntity {}

    /** A pending field swap batch warming up hidden before one atomic commit bundle. */
    record StagedFields(
            List<StagedField> staged,
            Map<Integer, ExpansionPlan.TargetField> reused,
            List<Integer> retireIds,
            long spawnTick,
            boolean expansionStep,
            int glideTicks,
            double anchorY,
            int pingToken) {

        StagedFields withPing(final int token) {
            return new StagedFields(staged, reused, retireIds, spawnTick, expansionStep, glideTicks, anchorY, token);
        }

        boolean ready(final WallSink packets, final UUID id, final long currentTick) {
            return stageReady(staged, pingToken, spawnTick, packets, id, currentTick);
        }

        int[] stagedIds() {
            return stagedIdsOf(staged);
        }
    }

    /** Distinct fallback visual phases distinguishing ground, rising curtain and full flight layers. */
    enum FallbackPhase {
        GROUND,
        RISING,
        SKY;

        static FallbackPhase of(final double stretched) {
            if (stretched <= 1e-9) {
                return GROUND;
            }
            if (stretched >= 1.0 - 1e-9) {
                return SKY;
            }
            return RISING;
        }
    }

    /** A pending fallback swap batch warming up hidden before one atomic commit bundle. */
    record StagedFallbacks(
            List<StagedFallback> staged,
            Map<Integer, ExpansionPlan.TargetFallback> reused,
            List<Integer> retireIds,
            long spawnTick,
            boolean expansionStep,
            int glideTicks,
            double anchorY,
            @Nullable FallbackPhase plannedPhase,
            int pingToken) {

        StagedFallbacks withPing(final int token) {
            return new StagedFallbacks(
                    staged, reused, retireIds, spawnTick, expansionStep, glideTicks, anchorY, plannedPhase, token);
        }

        boolean ready(final WallSink packets, final UUID id, final long currentTick) {
            return stageReady(staged, pingToken, spawnTick, packets, id, currentTick);
        }

        int[] stagedIds() {
            return stagedIdsOf(staged);
        }
    }

    private record RetiringBatch(List<Integer> ids, long destroyAtTick) {}
}
