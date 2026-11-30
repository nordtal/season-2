package eu.nordtal.season.smp.wall;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The panels and strips one player's client holds: entities, heights and how far they are stretched. */
final class Viewer {

    private final String world;
    private final Map<Panel, Shown> shown = new HashMap<>();
    private final Map<Strips.FieldKey, ShownField> fieldStrips = new HashMap<>();
    private final Map<Strips.FallbackKey, ShownFallback> fallbackStrips = new HashMap<>();
    private double base = Double.NaN;
    private boolean skyward;
    private int lastSkyReveal;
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

    /** Whether the field's strips stretch toward the build limit, not toward the band on the ground. */
    boolean skyward() {
        return skyward;
    }

    /** Whether fallback strips should use flight segments: while flying or while contracting back to the ground. */
    boolean skyModel(final long now) {
        return skyward || left(now) > 0;
    }

    int lastSkyReveal() {
        return lastSkyReveal;
    }

    void markSkyReveal(final int count) {
        this.lastSkyReveal = count;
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

    void addField(final Strips.FieldStrip strip, final int id, final double y) {
        fieldStrips.put(strip.key(), new ShownField(id, y, strip.appearance(), strip.grounded(), strip.sky()));
    }

    int updateField(final Strips.FieldStrip strip) {
        final ShownField before = Objects.requireNonNull(fieldStrips.get(strip.key()));
        fieldStrips.put(
                strip.key(),
                new ShownField(before.id(), before.y(), strip.appearance(), strip.grounded(), strip.sky()));
        return before.id();
    }

    int[] forgetFields(final Collection<Strips.FieldKey> keys) {
        final List<Strips.FieldKey> copy = List.copyOf(keys);
        final int[] removed = new int[copy.size()];
        for (int i = 0; i < copy.size(); i++) {
            removed[i] = Objects.requireNonNull(fieldStrips.remove(copy.get(i))).id();
        }
        return removed;
    }

    void addFallback(final Strips.FallbackStrip strip, final int id, final double y) {
        fallbackStrips.put(strip.key(), new ShownFallback(id, y, strip.anchorY(), strip.model()));
    }

    int updateFallback(final Strips.FallbackStrip strip) {
        final ShownFallback before = Objects.requireNonNull(fallbackStrips.get(strip.key()));
        fallbackStrips.put(strip.key(), new ShownFallback(before.id(), before.y(), strip.anchorY(), strip.model()));
        return before.id();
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

    /** Drops every pixel panel, field strip and fallback strip and returns all their entity IDs. */
    int[] forgetAll() {
        final int total = shown.size() + fieldStrips.size() + fallbackStrips.size();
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
        shown.clear();
        fieldStrips.clear();
        fallbackStrips.clear();
        return ids;
    }

    /** A pixel panel in the client: its entity, anchor height, appearance and grounded vertical bounds. */
    record Shown(int id, double y, Band.Seen seen, Band.Range grounded) {}

    /** A field strip in the client: its entity, anchor height, appearance and vertical ranges. */
    record ShownField(int id, double y, Strips.FieldAppearance appearance, Band.Range grounded, Band.Range sky) {}

    /** An unscaled fallback strip in the client: its entity, anchor height, target Y and model. */
    record ShownFallback(int id, double y, int anchorY, String model) {}
}
