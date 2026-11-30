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

    /** The patterns a field's panels alternate between, so the fallback of a shader pack repeats no strip. */
    static final int VARIANTS = 16;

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

    /**
     * The item model, in the namespace {@code nordtal}, of a panel this far from the player.
     * A field's model carries the panel's {@code variant} and whether the wall stands {@code skyward}.
     */
    String model(final double distance, final int variant, final boolean skyward) {
        if (field()) {
            // The shader fades a field by its distance from the camera.
            return model + (skyward ? "_sky_" : "_") + variant;
        }
        final int fromEnd = (int) Math.floor(Band.RADIUS - distance);
        return fromEnd >= 0 && fromEnd < PIXEL_FADE.length ? PIXEL_FADE[fromEnd] : model;
    }
}
