package eu.nordtal.season.smp.board;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.bukkit.Color;

/**
 * Holds the pixels of a skin in the 64 by 64 layout and colours the tinted faces of a body part from them.
 * A figure's body is drawn by ordinary item models, so it shows under a shader pack and takes the light of its place.
 */
final class RigSkinImage {

    static final int SIZE = 64;

    /** The height of a skin in the layout without left limbs and outer layers of its own. */
    private static final int LEGACY_HEIGHT = 32;

    /** The default skins in the client's order. An account without a skin shows the one its UUID's hash names. */
    private static final String[] DEFAULT_NAMES = {
        "alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"
    };

    /** The boxes that the old layout shows mirrored on the left limbs: start, shift, width and height. */
    private static final int[][] LEGACY_COPIES = {
        {4, 16, 16, 32, 4, 4},
        {8, 16, 16, 32, 4, 4},
        {0, 20, 24, 32, 4, 12},
        {4, 20, 16, 32, 4, 12},
        {8, 20, 8, 32, 4, 12},
        {12, 20, 16, 32, 4, 12},
        {44, 16, -8, 32, 4, 4},
        {48, 16, -8, 32, 4, 4},
        {40, 20, 0, 32, 4, 12},
        {44, 20, -8, 32, 4, 12},
        {48, 20, -16, 32, 4, 12},
        {52, 20, -8, 32, 4, 12},
    };

    private final int[] argb;

    private RigSkinImage(final int[] argb) {
        this.argb = argb;
    }

    /** Returns the skin in {@code image}, or nothing when it has neither of the two sizes of a skin. */
    static Optional<RigSkinImage> of(final BufferedImage image) {
        final boolean legacy = image.getHeight() == LEGACY_HEIGHT;
        if (image.getWidth() != SIZE || (image.getHeight() != SIZE && !legacy)) {
            return Optional.empty();
        }
        final int[] pixels = new int[SIZE * SIZE];
        image.getRGB(0, 0, SIZE, image.getHeight(), pixels, 0, SIZE);
        if (legacy) {
            for (final int[] copy : LEGACY_COPIES) {
                for (int y = 0; y < copy[5]; y++) {
                    for (int x = 0; x < copy[4]; x++) {
                        final int from = (copy[1] + y) * SIZE + copy[0] + x;
                        final int to = (copy[1] + copy[3] + y) * SIZE + copy[0] + copy[2] + copy[4] - 1 - x;
                        pixels[to] = pixels[from];
                    }
                }
            }
        }
        return Optional.of(new RigSkinImage(pixels));
    }

    /** Returns the default skin that the client shows for {@code id}, which the plugin's jar holds. */
    static RigSkinImage byDefault(final UUID id) {
        final int index = Math.floorMod(id.hashCode(), 2 * DEFAULT_NAMES.length);
        final String shape = index < DEFAULT_NAMES.length ? "slim" : "wide";
        final String resource = "/rig/skins/" + shape + "/" + DEFAULT_NAMES[index % DEFAULT_NAMES.length] + ".png";
        try (InputStream stream = RigSkinImage.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException(resource + " is missing from the jar");
            }
            return of(ImageIO.read(stream)).orElseThrow(() -> new IllegalStateException(resource + " is no skin"));
        } catch (final IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Returns the colour of each tinted face of the display {@code name}, in the order of its model's tints. */
    List<Color> colors(final String name, final boolean slim) {
        if (name.equals(RigBody.NECK)) {
            final Color chin = Color.fromRGB(argb[RigBody.NECK_V * SIZE + RigBody.NECK_U] & 0xFFFFFF);
            return Collections.nCopies(RigBody.faces(1, 1, 1).size(), chin);
        }
        final RigBody.Part part = RigBody.part(name, slim);
        final RigBody.Limb limb = part.limb();
        final List<Color> out = new ArrayList<>();
        for (final RigBody.Face face : RigBody.faces(limb.width(), part.rows(), limb.depth())) {
            final int[] offset = part.offset(face);
            final int inner = argb[(limb.v() + offset[1]) * SIZE + limb.u() + offset[0]];
            final int outer = argb[(limb.outerV() + offset[1]) * SIZE + limb.outerU() + offset[0]];
            out.add(Color.fromRGB(over(outer, inner)));
        }
        return out;
    }

    /** Returns the colour of {@code outer} lying on the opaque {@code inner}, by the outer pixel's alpha. */
    private static int over(final int outer, final int inner) {
        final int alpha = outer >>> 24;
        int mixed = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            final int top = (outer >> shift) & 0xFF;
            final int base = (inner >> shift) & 0xFF;
            mixed |= ((top * alpha + base * (255 - alpha) + 127) / 255) << shift;
        }
        return mixed;
    }
}
