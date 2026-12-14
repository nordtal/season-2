package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoublePredicate;
import java.util.function.Function;

/**
 * The part of the wall a player sees: the panels near them, as a band on the ground or up to the build limit.
 * The field's panels span the world's whole height, and the pack's item shader cuts the wall out of them with
 * these same numbers: a band on the ground under each panel, which rises to the build limit while the player flies.
 */
final class Band {

    /** Where the pixel look has faded out, in blocks along the wall: its last three panels fade. */
    static final double RADIUS = 30;

    /** Where the field has faded out, in blocks from the camera, as the shader fades it. */
    static final double FAR = 128;

    /** How far the camera can be from the eye, in blocks: a third-person camera stands up to 4 blocks away. */
    static final double CAMERA = 4;

    /** How far the Overworld and Nether band reaches below the ground, in blocks. */
    static final double BELOW = 8;

    /** How far the End band reaches below its ground or void anchor to dissolve softly, in blocks. */
    static final double END_BELOW = 16;

    /** How far the band reaches above ground in the Nether and End, matching the shader. */
    static final double ABOVE = 14;

    /** How far the Overworld band reaches above ground, holding the aurora curtain and soft snowfall fade. */
    static final double OVERWORLD_ABOVE = 18;

    /**
     * Threshold above which a field strip's upper end encodes flight rise for {@code core/item.fsh}.
     * Above this height every column rises from its own ground top so adjacent strips agree.
     */
    static final double RISE_FROM = 1024;

    /** The upper end of a field strip that has fully risen into the sky, {@code RISE_FROM} plus the shader's span. */
    static final double RISE_TOP = RISE_FROM + 65536;

    /** How far a fast player moves before the server sends what changed, in blocks. */
    static final double LEAD = 4;

    /** The ticks the client takes to stretch a panel from the ground band to the build limit. */
    static final int STRETCH_TICKS = 40;

    /** The ticks the client takes to adjust a panel's grounded bounds when terrain or cave state changes. */
    static final int GROUND_TICKS = 3;

    /** The free blocks below a player from which the wall rises to the build limit. */
    static final double RISE = 4;

    /** The free blocks below an elytra glider from which a grounded wall rises, ignoring brief ground hops. */
    static final double GLIDE_RISE = 3;

    /** The free blocks below a player up to which the risen wall stays, so it does not flicker at one height. */
    static final double SINK = 3;

    /** How far above the world's highest block the field's entities stand, where the client skips its section check. */
    static final double OVER = 16;

    /** Lowest ground top the 11-bit quarter-block tint carries, in blocks. */
    static final int LOWEST = -64;

    /** Lowest ground top in quarter-blocks. */
    static final int LOWEST_Q = LOWEST * 4;

    /** Highest encoded 11-bit quarter-block value (2047 is reserved so 0xFFFFFF stays unique for UNKNOWN). */
    static final int MAX_TOP_Q_ENCODED = (1 << 11) - 2;

    /** Highest ground top the tint carries, in quarter-blocks. */
    static final int HIGHEST_Q = LOWEST_Q + MAX_TOP_Q_ENCODED;

    /** Highest 3-bit foot-drop step carried in the tint (each step is 4 blocks; 7 means extend to strip bottom). */
    static final int MAX_FOOT_DROP = 7;

    /** Highest seam delta the tint carries in either direction, in quarter-blocks (-15 to +15). */
    static final int MAX_SEAM_DELTA = 15;

    /** Vertical margin added to unknown and underground bands so 1-block feet hysteresis never clips the shader. */
    static final double HYSTERESIS_MARGIN = 2;

    /** Vertical depth in blocks below feet used by the pixel look. */
    static final double PIXEL_BELOW = 3;

    private Band() {}

    /** The panels a player at {@code x}, {@code z} sees, each with its model and ground. */
    static Map<Panel, Seen> seen(
            final Wall wall,
            final Look look,
            final double x,
            final double z,
            final boolean skyward,
            final Function<Panel, Ground> ground) {
        final Map<Panel, Seen> seen = new HashMap<>();
        for (final Panel panel : wall.near(x, z, reach(look))) {
            final String model = look.model(panel.distance(x, z), panel.variant(Look.VARIANTS), skyward);
            seen.put(panel, new Seen(model, look.field() ? ground.apply(panel) : Ground.UNKNOWN));
        }
        return seen;
    }

    /**
     * How far from the player a panel is sent, in blocks.
     *
     * The field's reach from a camera up to {@link #CAMERA} beside the eye, for a player {@link #LEAD} farther on.
     */
    static double reach(final Look look) {
        return look.field() ? FAR + CAMERA + LEAD : RADIUS;
    }

    /** How far the band reaches above ground for {@code look}, in blocks. */
    static double above(final Look look) {
        return look == Look.FIELD ? OVERWORLD_ABOVE : ABOVE;
    }

    /** How far the band reaches below ground for {@code look}, in blocks. */
    static double below(final Look look) {
        return look == Look.END ? END_BELOW : BELOW;
    }

    /**
     * Grounded vertical bounds of one field panel: anchored strictly to world terrain and never raised by player Y.
     * Underground players extend only the lower bound downward so the wall remains visible inside caves.
     */
    static Range groundedRange(final Look look, final Ground ground, final double feetY, final boolean underground) {
        final double above = above(look);
        final double below = below(look);
        final double floorFeet = Math.floor(feetY);
        if (ground.equals(Ground.UNKNOWN)) {
            return new Range(floorFeet - below - HYSTERESIS_MARGIN, floorFeet + above + HYSTERESIS_MARGIN);
        }
        final double seamUp = Math.max(0, Math.max(ground.leftQ(), ground.rightQ())) * 0.125;
        final double top = ground.top() + above + seamUp;
        double bottom = ground.foot() - below;
        if (underground && look == Look.FIELD) {
            bottom = Math.min(bottom, floorFeet - below - HYSTERESIS_MARGIN);
        }
        return new Range(bottom, top);
    }

    /**
     * The skyward vertical bounds of a field panel.
     * Its upper end is {@link #RISE_TOP}, from which the shader raises every column to the build limit.
     */
    static Range skyRange(final Ground ground, final Range grounded, final int minHeight) {
        return new Range(ground.equals(Ground.UNKNOWN) ? minHeight : grounded.bottom(), RISE_TOP);
    }

    /** Interpolates between {@code grounded} and {@code sky} by {@code stretched} in {@code [0, 1]}. */
    static Range range(final Range grounded, final Range sky, final double stretched) {
        return new Range(
                grounded.bottom() + (sky.bottom() - grounded.bottom()) * stretched,
                grounded.top() + (sky.top() - grounded.top()) * stretched);
    }

    /**
     * Whether a player sees the wall up to the build limit.
     * Creative flight rises at once, elytra rises past {@link #GLIDE_RISE} free blocks, and falls rise from
     * {@link #RISE}.
     */
    static boolean skyward(
            final boolean before,
            final boolean flying,
            final boolean gliding,
            final boolean held,
            final DoublePredicate freeBelow) {
        if (flying) {
            return true;
        }
        if (gliding) {
            return before || freeBelow.test(GLIDE_RISE);
        }
        return !held && freeBelow.test(before ? SINK : RISE);
    }

    /**
     * The tint carrying a panel's smoothed top, foot drop and quarter-block seam deltas as 24-bit RGB.
     * Packs 11 bits {@code topQ - LOWEST_Q}, 3 bits 4-block foot drop (7 extends to strip bottom),
     * 5 bits {@code leftQ + 15} and 5 bits {@code rightQ + 15}.
     */
    static int tint(final Ground ground) {
        if (ground.equals(Ground.UNKNOWN)) {
            return 0xFFFFFF;
        }
        final int topBits = Math.clamp(ground.topQ() - LOWEST_Q, 0, MAX_TOP_Q_ENCODED);
        final double decodedTop = (topBits + LOWEST_Q) * 0.25;
        final int dropBlocks = Math.max(0, (int) Math.ceil(decodedTop - ground.foot()));
        final int footDrop = Math.clamp((dropBlocks + 3) / 4, 0, MAX_FOOT_DROP);
        final int left = Math.clamp(ground.leftQ(), -MAX_SEAM_DELTA, MAX_SEAM_DELTA) + MAX_SEAM_DELTA;
        final int right = Math.clamp(ground.rightQ(), -MAX_SEAM_DELTA, MAX_SEAM_DELTA) + MAX_SEAM_DELTA;
        return topBits << 13 | footDrop << 10 | left << 5 | right;
    }

    /** The height the pixel look's panels stand at for a player whose feet are at {@code feetY}. */
    static double base(final double feetY) {
        return Math.floor(feetY) - PIXEL_BELOW;
    }

    /** What turns the panels {@code shown} into the panels {@code seen}. */
    static Change change(final Map<Panel, Seen> shown, final Map<Panel, Seen> seen) {
        final Map<Panel, Seen> added = new HashMap<>();
        final List<Panel> removed = new ArrayList<>();
        final Map<Panel, Seen> remodelled = new HashMap<>();
        seen.forEach((panel, now) -> {
            final Seen before = shown.get(panel);
            if (before == null) {
                added.put(panel, now);
            } else if (!before.equals(now)) {
                remodelled.put(panel, now);
            }
        });
        for (final Panel panel : shown.keySet()) {
            if (!seen.containsKey(panel)) {
                removed.add(panel);
            }
        }
        return new Change(added, removed, remodelled);
    }

    /** A panel as the player sees it: its item model, in the namespace {@code nordtal}, and its ground. */
    record Seen(String model, Ground ground) {}

    /**
     * The ground contour under a panel, with quarter-block top precision and seam deltas to neighbours.
     * {@code foot} sets ground penetration and {@code leftQ}/{@code rightQ} tilt edges along the canonical tangent.
     */
    record Ground(int foot, int topQ, int leftQ, int rightQ) {

        /** A panel whose ground is unknown because no nearby border chunk is loaded yet. */
        static final Ground UNKNOWN = new Ground(Integer.MIN_VALUE, 0, 0, 0);

        static Ground flat(final int y) {
            return new Ground(y, y * 4, 0, 0);
        }

        static Ground of(final int foot, final double top) {
            return new Ground(foot, (int) Math.round(top * 4.0), 0, 0);
        }

        double top() {
            return topQ * 0.25;
        }
    }

    /**
     * The height the field's entities stand at in a world whose blocks end below {@code maxHeight}.
     *
     * The client draws an entity inside the world's height only once the section around it is built and has faded in.
     */
    static double anchor(final int maxHeight) {
        return maxHeight + OVER;
    }

    /** The view range that reaches from the anchor to the farthest camera below it, at the lowest entity distance. */
    static float viewRange(final int minHeight, final int maxHeight) {
        final double vertical = (maxHeight - minHeight) + OVER + CAMERA;
        // Include 16 blocks for horizontal translation offsets while a strip glides without re-anchoring.
        final double along = reach(Look.FIELD) + 16.0;
        // The client draws an entity up to its view range times 64 blocks, times the entity distance of at least half.
        return (float) Math.ceil(Math.hypot(vertical, along) / 32);
    }

    /** The heights from {@code bottom} to {@code top} that the field's panels cover, in blocks. */
    record Range(double bottom, double top) {}

    /** The panels to add and to remodel, each as it is seen, and the panels to remove. */
    record Change(Map<Panel, Seen> added, List<Panel> removed, Map<Panel, Seen> remodelled) {}
}
