package eu.nordtal.season.smp.wall;

import org.bukkit.World;

/**
 * How the wall is drawn: one of the fields the pack's item shader draws, or a pixel-art texture without a shader.
 *
 * A world's environment chooses its field. The pixel look is kept for clients that skip the pack's shader.
 */
enum Look {
    /** The snow wall: a band on the ground that rises to the build limit while the player flies. */
    FIELD("border/field"),
    /** The Nether's wall: muted red blocks with glowing seams and embers on the ground band and flight rise. */
    NETHER("border/nether"),
    /** The End's wall: muted purple blocks with stationary stars and motes on the ground band and flight rise. */
    END("border/end"),
    PIXEL("border/pixel");

    /** The patterns a field's panels alternate between along an edge. */
    static final int VARIANTS = 8;

    /** The pixel look fades its last panels through these models, the outermost first, one block each. */
    private static final String[] PIXEL_FADE = {"border/pixel_fade_1", "border/pixel_fade_2", "border/pixel_fade_3"};

    private final String model;

    Look(final String model) {
        this.model = model;
    }

    /** The field of a world with this environment. */
    static Look of(final World.Environment environment) {
        return switch (environment) {
            case NETHER -> NETHER;
            case THE_END -> END;
            default -> FIELD;
        };
    }

    /** Whether the pack's item shader draws this look on full-height panels with ground band and flight rise. */
    boolean field() {
        return this != PIXEL;
    }

    /**
     * The height of a panel, in blocks, from the band's base up.
     *
     * A field stands 8 blocks taller than the pixel look: that room above the wall holds what falls or rises only.
     */
    float height() {
        return field() ? 16 : 8;
    }

    /** The item model, in namespace {@code nordtal}, of a field strip {@code width} columns wide (1 to 8). */
    String stripModel(final int width) {
        return model + "_strip_" + width;
    }

    /** The item model of a grounded shader-pack fallback strip {@code width} columns wide (1, 2, 4 or 8). */
    String fallbackGroundModel(final int width) {
        return fallbackGroundModel(width, false);
    }

    /** The item model of a grounded fallback strip, omitting particles beyond the particle fade distance. */
    String fallbackGroundModel(final int width, final boolean far) {
        return model + (far ? "_fb_ground_far_" : "_fb_ground_") + width;
    }

    /** The item model of a floating shader-pack fallback strip {@code width} columns wide (1, 2, 4 or 8). */
    String fallbackFloatModel(final int width) {
        return model + "_fb_float_" + width;
    }

    /** The item model of a 96-block flight fallback segment {@code width} columns wide, plain or top-faded. */
    String fallbackSkyModel(final int width, final boolean top) {
        return model + (top ? "_fb_sky_top_" : "_fb_sky_") + width;
    }

    /** The item model, in the namespace {@code nordtal}, of a pixel panel this far from the player. */
    String model(final double distance, final int variant, final boolean skyward) {
        if (field()) {
            return stripModel(1);
        }
        final int fromEnd = (int) Math.floor(Band.RADIUS - distance);
        return fromEnd >= 0 && fromEnd < PIXEL_FADE.length ? PIXEL_FADE[fromEnd] : model;
    }
}
