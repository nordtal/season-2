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

    /** How far the band reaches below the feet or the ground, in blocks. */
    static final double BELOW = 3;

    /** How far the band reaches above ground in the Nether and End, matching the shader. */
    static final double ABOVE = 13;

    /** How far the Overworld band reaches above ground, holding the raised wall and tall snowfall fade. */
    static final double OVERWORLD_ABOVE = 23.5;

    /** Horizontal reach of the underground cave band, matching the shader. */
    static final double CAVE_FAR = 25;

    /** Height above ground where the local floating band appears in open-sky worlds, matching the shader. */
    static final double FLOAT_START = 18;

    /** Horizontal reach of the local floating band, matching the shader. */
    static final double FLOAT_FAR = 48;

    /** Minimum vertical stretch above a grounded panel top so the shader still reaches full skyward fade. */
    static final double SKY_MARGIN = 48;

    /** How far a fast player moves before the server sends what changed, in blocks. */
    static final double LEAD = 4;

    /** The ticks the client takes to stretch a panel from the ground band to the build limit. */
    static final int STRETCH_TICKS = 40;

    /** The ticks the client takes to adjust a panel's grounded bounds when terrain or cave state changes. */
    static final int GROUND_TICKS = 3;

    /** The free blocks below a player from which the wall rises to the build limit. */
    static final double RISE = 4;

    /** The free blocks below a player up to which the risen wall stays, so it does not flicker at one height. */
    static final double SINK = 3;

    /** How far above the world's highest block the field's entities stand, where the client skips its section check. */
    static final double OVER = 16;

    /** The lowest and the highest foot the tint carries. */
    static final int LOWEST = -64;

    static final int HIGHEST = LOWEST + (1 << 9) - 1;

    /** The highest rise the tint carries (5 bits; {@link Grounds#MAX_RISE} is 20). */
    static final int HIGHEST_RISE = (1 << 5) - 1;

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

    /**
     * How far a grounded field panel reaches below its upper end, in blocks.
     * The fallback of a shader pack stretches with the panel, so one height keeps its wall and snow at one scale.
     */
    static double depth(final Look look) {
        return above(look) + BELOW + Grounds.MAX_RISE;
    }

    /**
     * Grounded vertical bounds of one field panel: from {@link #BELOW} under the foot in the Nether, bounded elsewhere.
     * In open-sky worlds, spans at least {@link #depth(Look)} below its top and covers nearby cave or floating bands.
     */
    static Range groundedRange(final Look look, final Ground ground, final double feetY, final double distance) {
        final double above = above(look);
        final double floorFeet = Math.floor(feetY);
        if (ground.equals(Ground.UNKNOWN)) {
            if (look == Look.NETHER) {
                return new Range(floorFeet - BELOW, floorFeet + above);
            }
            return below(look, floorFeet + above, floorFeet - BELOW);
        }
        // Round seam rise up to whole blocks so the shader-pack fallback stays aligned with the world's block grid.
        final double seamUp = Math.ceil(Math.max(0, Math.max(ground.left(), ground.right())) * 0.5);
        double top = ground.foot() + ground.rise() + above + seamUp;
        if (look == Look.NETHER) {
            return new Range(ground.foot() - BELOW, top);
        }
        if (feetY < ground.foot() - 2.0 && distance <= CAVE_FAR) {
            return below(look, floorFeet + above, floorFeet - BELOW);
        }
        if (feetY > ground.foot() + FLOAT_START && distance <= FLOAT_FAR) {
            top = Math.max(top, floorFeet + above);
        }
        return below(look, top, ground.foot() - BELOW);
    }

    /** The range from {@code top} down to {@code bottom}, and at least {@link #depth(Look)} tall. */
    private static Range below(final Look look, final double top, final double bottom) {
        return new Range(Math.min(bottom, top - depth(look)), top);
    }

    /** The skyward vertical bounds of a field panel stretched up to the build limit. */
    static Range skyRange(final Ground ground, final Range grounded, final int minHeight, final int maxHeight) {
        final double bottom = ground.equals(Ground.UNKNOWN) ? minHeight : grounded.bottom();
        final double top = Math.max(maxHeight, grounded.top() + SKY_MARGIN);
        return new Range(bottom, top);
    }

    /** Interpolates between {@code grounded} and {@code sky} by {@code stretched} in {@code [0, 1]}. */
    static Range range(final Range grounded, final Range sky, final double stretched) {
        return new Range(
                grounded.bottom() + (sky.bottom() - grounded.bottom()) * stretched,
                grounded.top() + (sky.top() - grounded.top()) * stretched);
    }

    /**
     * Whether a player sees the wall up to the build limit.
     * One {@code flying} does, and one in the air whom nothing {@code held} (water, lava or a climb), from
     * {@link #RISE} free blocks below until {@link #SINK} are no longer free.
     */
    static boolean skyward(
            final boolean before, final boolean flying, final boolean held, final DoublePredicate freeBelow) {
        return flying || (!held && freeBelow.test(before ? SINK : RISE));
    }

    /** The highest seam delta the tint carries in either direction (5 bits signed around 15, excluding 31). */
    static final int MAX_SEAM_DELTA = 15;

    /**
     * The tint carrying a panel's ground and seam deltas as 24-bit RGB.
     * Packs 9 bits foot above {@link #LOWEST}, 5 rise, 5 {@code left + 15} and 5 {@code right + 15}.
     */
    static int tint(final Ground ground) {
        if (ground.equals(Ground.UNKNOWN)) {
            return 0xFFFFFF;
        }
        final int foot = Math.clamp(ground.foot(), LOWEST, HIGHEST) - LOWEST;
        final int rise = Math.clamp(ground.rise(), 0, HIGHEST_RISE);
        final int left = Math.clamp(ground.left(), -MAX_SEAM_DELTA, MAX_SEAM_DELTA) + MAX_SEAM_DELTA;
        final int right = Math.clamp(ground.right(), -MAX_SEAM_DELTA, MAX_SEAM_DELTA) + MAX_SEAM_DELTA;
        return foot << 15 | rise << 10 | left << 5 | right;
    }

    /** The height the pixel look's panels stand at for a player whose feet are at {@code feetY}. */
    static double base(final double feetY) {
        return Math.floor(feetY) - BELOW;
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
     * The ground under a panel, where the band's foot stands.
     * The band's upper end is {@code rise} blocks higher than over open ground, and {@code left} and {@code right}
     * (-15 to +15) tilt its edges halfway toward adjacent panels along the canonical tangent so seams stay smooth.
     */
    record Ground(int foot, int rise, int left, int right) {

        /** A panel whose ground is unknown: follows feet on the ground and extends down while flying. */
        static final Ground UNKNOWN = new Ground(Integer.MIN_VALUE, 0, 0, 0);

        Ground(final int foot, final int rise) {
            this(foot, rise, 0, 0);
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
        final double down = anchor(maxHeight) - minHeight + CAMERA;
        final double along = reach(Look.FIELD);
        // The client draws an entity up to its view range times 64 blocks, times the entity distance of at least half.
        return (float) Math.ceil(Math.hypot(down, along) / 32);
    }

    /** The heights from {@code bottom} to {@code top} that the field's panels cover, in blocks. */
    record Range(double bottom, double top) {}

    /** The panels to add and to remodel, each as it is seen, and the panels to remove. */
    record Change(Map<Panel, Seen> added, List<Panel> removed, Map<Panel, Seen> remodelled) {}
}
