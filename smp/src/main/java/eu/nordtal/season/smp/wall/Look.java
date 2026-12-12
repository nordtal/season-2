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
    /** The Nether's wall: crimson-amber haze and rising embers on the ground band and flight rise. */
    NETHER("border/nether"),
    /** The End's wall: lavender nebula veil with stars and drifting motes on the ground band and flight rise. */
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

    /** The item model of a field strip, selecting a sub-step stub variant when a 1-column stub needs fine width. */
    String stripModel(final int width, final double columnWidth) {
        if (width == 1) {
            final int sub = WallPackets.fieldWidthSubStep(columnWidth);
            if (sub != 4) {
                return model + "_strip_1_s" + sub;
            }
        }
        return stripModel(width);
    }

    /** Returns the 1-column strip model with the fine sub-step suffix matching {@code columnWidth}. */
    static String stubSubModel(final String model, final double columnWidth) {
        final int idx = model.indexOf("_strip_1");
        if (idx < 0) {
            return model;
        }
        final int sub = WallPackets.fieldWidthSubStep(columnWidth);
        final String base = model.substring(0, idx + "_strip_1".length());
        return sub == 4 ? base : base + "_s" + sub;
    }

    /** Grounded fallback strip model for depth, tier, width, UV phase and mirror flag. */
    String fallbackGroundModel(
            final int depth, final int tier, final int width, final int phase, final boolean mirror) {
        return model + "_fb_ground_d" + depth + "_t" + tier + variantSuffix(width, phase, mirror);
    }

    /** Grounded fallback model with the shared boundary alpha tiers of an aligned chunk. */
    String fallbackGroundRampModel(final int depth, final Strips.Fade fade, final int width, final int phase) {
        return model + "_fb_ground_d" + depth + "_" + fade.suffix() + variantSuffix(width, phase, fade.mirrored());
    }

    /** Floating fallback strip with a left, right, double or absent lateral fade. */
    String fallbackFloatModel(
            final int tier, final int width, final int phase, final boolean leftEdge, final boolean rightEdge) {
        final String shape = leftEdge && rightEdge ? "_cap" : leftEdge ? "_left" : rightEdge ? "_right" : "";
        return model + "_fb_float" + shape + "_t" + tier + variantSuffix(width, phase, false);
    }

    /** Flight fallback segment model with a flat tier or a shared boundary ramp. */
    String fallbackSkyModel(final Strips.Fade fade, final int width, final int phase, final boolean top) {
        return model
                + (top ? "_fb_sky_top_" : "_fb_sky_")
                + fade.suffix()
                + variantSuffix(width, phase, fade.mirrored());
    }

    /** World-anchored Overworld flight snowfall model for the given tier, slice and top flag. */
    static String fallbackSkySnowModel(final int tier, final int width, final int phase, final boolean top) {
        final String base = tier >= 4 ? "border/field_fb_sky_snow_far" : "border/field_fb_sky_snow";
        return base + (top ? "_top" : "") + variantSuffix(width, phase, false);
    }

    /** World-anchored Overworld floating-band snowfall model for {@code width}, {@code phase} and {@code top}. */
    static String fallbackFloatSnowModel(final int width, final int phase, final boolean top) {
        return "border/field_fb_float_snow" + (top ? "_top" : "") + variantSuffix(width, phase, false);
    }

    private static String variantSuffix(final int width, final int phase, final boolean mirror) {
        return "_" + width + (phase > 0 ? "_p" + phase : "") + (mirror ? "_m" : "");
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
