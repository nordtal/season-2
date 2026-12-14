package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The panels and strips one player's client holds: entities, heights and how far they are stretched. */
final class Viewer {

    private final String world;
    private final Map<Panel, Shown> shown = new HashMap<>();
    private final Map<Strips.FieldKey, ShownField> fieldStrips = new HashMap<>();
    private final Map<Strips.FallbackKey, ShownFallback> fallbackStrips = new HashMap<>();
    private final Set<Integer> pendingRemoval = new HashSet<>();
    private final Set<Integer> pendingStretch = new HashSet<>();
    private final SwapQueue<StripSettle.SpawnedField> fieldSwap = new SwapQueue<>();
    private final SwapQueue<StripSettle.SpawnedFallback> fallbackSwap = new SwapQueue<>();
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

    Map<Strips.FieldKey, ShownField> fieldStrips() {
        return fieldStrips;
    }

    Map<Strips.FallbackKey, ShownFallback> fallbackStrips() {
        return fallbackStrips;
    }

    /** Previous distance tier per currently shown fallback strip, for hysteresis. */
    Map<Strips.FallbackKey, Integer> fallbackTiers() {
        final Map<Strips.FallbackKey, Integer> tiers = new HashMap<>(fallbackStrips.size());
        fallbackStrips.forEach((key, held) -> tiers.put(key, held.tier()));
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

    void addField(
            final Strips.FieldStrip strip, final int id, final double y, final boolean targetSky, final int bright) {
        fieldStrips.put(
                strip.key(),
                new ShownField(
                        id,
                        strip.x(),
                        y,
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.appearance(),
                        strip.grounded(),
                        strip.sky(),
                        targetSky,
                        bright));
    }

    int updateField(final Strips.FieldStrip strip, final boolean targetSky, final int bright) {
        final ShownField before = Objects.requireNonNull(fieldStrips.get(strip.key()));
        fieldStrips.put(
                strip.key(),
                new ShownField(
                        before.id(),
                        strip.x(),
                        before.y(),
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.appearance(),
                        strip.grounded(),
                        strip.sky(),
                        targetSky,
                        bright));
        return before.id();
    }

    ShownField rekeyField(
            final Strips.FieldKey oldKey, final Strips.FieldStrip strip, final boolean targetSky, final int bright) {
        final ShownField before = Objects.requireNonNull(fieldStrips.remove(oldKey));
        fieldStrips.put(
                strip.key(),
                new ShownField(
                        before.id(),
                        strip.x(),
                        before.y(),
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.appearance(),
                        strip.grounded(),
                        strip.sky(),
                        targetSky,
                        bright));
        return before;
    }

    int[] forgetFields(final Collection<Strips.FieldKey> keys) {
        final List<Strips.FieldKey> copy = List.copyOf(keys);
        final int[] removed = new int[copy.size()];
        for (int i = 0; i < copy.size(); i++) {
            final int id =
                    Objects.requireNonNull(fieldStrips.remove(copy.get(i))).id();
            pendingStretch.remove(id);
            removed[i] = id;
        }
        return removed;
    }

    /** Marks a newly spawned field strip as waiting for its delayed initial stretch packet. */
    void markStretchPending(final int entity) {
        pendingStretch.add(entity);
    }

    boolean isStretchPending(final int entity) {
        return pendingStretch.contains(entity);
    }

    void clearStretchPending(final int entity) {
        pendingStretch.remove(entity);
    }

    /** Looks up a live field strip by entity ID so delayed tasks survive key migrations. */
    @Nullable
    ShownField fieldByEntity(final int entity) {
        for (final ShownField field : fieldStrips.values()) {
            if (field.id() == entity) {
                return field;
            }
        }
        return null;
    }

    void addFallback(final Strips.FallbackStrip strip, final int id, final double y) {
        fallbackStrips.put(
                strip.key(),
                new ShownFallback(
                        id,
                        strip.x(),
                        y,
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.anchorY(),
                        strip.slope(),
                        strip.model(),
                        strip.tier()));
    }

    int updateFallback(final Strips.FallbackStrip strip) {
        final ShownFallback before = Objects.requireNonNull(fallbackStrips.get(strip.key()));
        fallbackStrips.put(
                strip.key(),
                new ShownFallback(
                        before.id(),
                        strip.x(),
                        before.y(),
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.anchorY(),
                        strip.slope(),
                        strip.model(),
                        strip.tier()));
        return before.id();
    }

    ShownFallback rekeyFallback(final Strips.FallbackKey oldKey, final Strips.FallbackStrip strip) {
        final ShownFallback before = Objects.requireNonNull(fallbackStrips.remove(oldKey));
        fallbackStrips.put(
                strip.key(),
                new ShownFallback(
                        before.id(),
                        strip.x(),
                        before.y(),
                        strip.z(),
                        strip.yaw(),
                        strip.columnWidth(),
                        strip.anchorY(),
                        strip.slope(),
                        strip.model(),
                        strip.tier()));
        return before;
    }

    int[] forgetFallbacks(final Collection<Strips.FallbackKey> keys) {
        final List<Strips.FallbackKey> copy = List.copyOf(keys);
        final int[] removed = new int[copy.size()];
        for (int i = 0; i < copy.size(); i++) {
            removed[i] =
                    Objects.requireNonNull(fallbackStrips.remove(copy.get(i))).id();
        }
        return removed;
    }

    /** Looks up a live fallback strip by entity ID so delayed tasks survive key migrations. */
    @Nullable
    ShownFallback fallbackByEntity(final int entity) {
        for (final ShownFallback fallback : fallbackStrips.values()) {
            if (fallback.id() == entity) {
                return fallback;
            }
        }
        return null;
    }

    SwapQueue<StripSettle.SpawnedField> fieldSwap() {
        return fieldSwap;
    }

    SwapQueue<StripSettle.SpawnedFallback> fallbackSwap() {
        return fallbackSwap;
    }

    /** Records entity IDs whose destroy packet is deferred while replacement strips initialize. */
    void deferRemoval(final int[] ids) {
        for (final int id : ids) {
            pendingRemoval.add(id);
        }
    }

    /** Returns the subset of {@code ids} still awaiting deferred destruction without removing them. */
    int[] stillDeferred(final int[] ids) {
        final int[] buffer = new int[ids.length];
        int count = 0;
        for (final int id : ids) {
            if (pendingRemoval.contains(id)) {
                buffer[count++] = id;
            }
        }
        return count == ids.length ? buffer : Arrays.copyOf(buffer, count);
    }

    /** Removes and returns the subset of {@code ids} still awaiting deferred destruction. */
    int[] claimDeferredRemovals(final int[] ids) {
        final int[] buffer = new int[ids.length];
        int count = 0;
        for (final int id : ids) {
            if (pendingRemoval.remove(id)) {
                buffer[count++] = id;
            }
        }
        return count == ids.length ? buffer : Arrays.copyOf(buffer, count);
    }

    /** Drops every pixel panel, field strip, fallback strip and deferred removal and returns all their entity IDs. */
    int[] forgetAll() {
        final int total = shown.size() + fieldStrips.size() + fallbackStrips.size() + pendingRemoval.size();
        final int[] ids = new int[total];
        int i = 0;
        for (final Shown s : shown.values()) {
            ids[i++] = s.id();
        }
        for (final ShownField f : fieldStrips.values()) {
            ids[i++] = f.id();
        }
        for (final ShownFallback fb : fallbackStrips.values()) {
            ids[i++] = fb.id();
        }
        for (final int id : pendingRemoval) {
            ids[i++] = id;
        }
        shown.clear();
        fieldStrips.clear();
        fallbackStrips.clear();
        pendingRemoval.clear();
        pendingStretch.clear();
        fieldSwap.clear();
        fallbackSwap.clear();
        return ids;
    }

    /** Coalesces back-to-back strip swaps so old strips stay visible until the latest replacement reveals. */
    static final class SwapQueue<T> {

        private int generation;
        private final List<T> reveals = new ArrayList<>();
        private final List<Integer> hides = new ArrayList<>();

        int enqueue(final List<T> spawned, final int[] removedIds) {
            reveals.addAll(spawned);
            for (final int id : removedIds) {
                hides.add(id);
            }
            return ++generation;
        }

        boolean isCurrent(final int gen) {
            return generation == gen;
        }

        List<T> takeReveals() {
            final List<T> copy = List.copyOf(reveals);
            reveals.clear();
            return copy;
        }

        int[] takeHides() {
            final int[] copy = hides.stream().mapToInt(Integer::intValue).toArray();
            hides.clear();
            return copy;
        }

        void clear() {
            generation++;
            reveals.clear();
            hides.clear();
        }
    }

    /** A pixel panel in the client: its entity, anchor height, appearance and grounded vertical bounds. */
    record Shown(int id, double y, Band.Seen seen, Band.Range grounded) {}

    /** A field strip in the client: its entity, pose, column width, appearance, ranges, stretch target and light. */
    record ShownField(
            int id,
            double x,
            double y,
            double z,
            float yaw,
            double columnWidth,
            Strips.FieldAppearance appearance,
            Band.Range grounded,
            Band.Range sky,
            boolean targetSky,
            int brightness) {}

    /** An unscaled fallback strip in the client: entity, pose, column width, centre Y, slope, model and tier. */
    record ShownFallback(
            int id,
            double x,
            double y,
            double z,
            float yaw,
            double columnWidth,
            double anchorY,
            double slope,
            String model,
            int tier) {}
}
