package eu.nordtal.season.smp.board;

import com.destroystokyo.paper.profile.PlayerProfile;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.bukkit.profile.PlayerTextures;
import org.jspecify.annotations.Nullable;

/**
 * The look of an account on a figure: its signed profile, its arm shape, its cape's model and its skin's pixels.
 * {@code skin} is the skin's address, empty for an account without a skin of its own.
 */
record RigSkin(UUID id, PlayerProfile profile, String skin, boolean slim, String cape, RigSkinImage image) {

    private static final String CAPES_RESOURCE = "/rig/rig-capes.txt";

    /** The cape designs the pack holds a model for, each named by the first 16 digits of its texture's hash. */
    static final Set<String> CAPES = loadCapes();

    static final String NO_CAPE = "none";

    /** The default skins the client knows. It gives the first half slim arms. */
    private static final int DEFAULT_SKINS = 18;

    static RigSkin of(final UUID id, final PlayerProfile profile, final RigSkinImage image) {
        final PlayerTextures textures = profile.getTextures();
        final URL skin = textures.getSkin();
        final boolean slim =
                skin == null ? slimByDefault(id) : textures.getSkinModel() == PlayerTextures.SkinModel.SLIM;
        return new RigSkin(id, profile, address(profile), slim, capeModel(textures.getCape()), image);
    }

    /** Returns the address of the skin of {@code profile}, empty for an account without a skin of its own. */
    static String address(final PlayerProfile profile) {
        final URL skin = profile.getTextures().getSkin();
        return skin == null ? "" : skin.toString();
    }

    /** Returns whether the client draws the default skin of {@code id} with slim arms. */
    static boolean slimByDefault(final UUID id) {
        return Math.floorMod(id.hashCode(), DEFAULT_SKINS) < DEFAULT_SKINS / 2;
    }

    /** Returns the pack's model of the cape at {@code address}, or {@link #NO_CAPE} for none or an unknown design. */
    static String capeModel(final @Nullable URL address) {
        if (address == null) {
            return NO_CAPE;
        }
        final String path = address.getPath();
        final String hash = path.substring(path.lastIndexOf('/') + 1);
        final String model = hash.length() < 16 ? hash : hash.substring(0, 16);
        return CAPES.contains(model) ? model : NO_CAPE;
    }

    /** Returns whether a figure that shows {@code other} already looks like this one. */
    boolean looksLike(final @Nullable RigSkin other) {
        return other != null
                && id.equals(other.id)
                && skin.equals(other.skin)
                && slim == other.slim
                && cape.equals(other.cape)
                && image == other.image;
    }

    private static Set<String> loadCapes() {
        try (InputStream stream = RigSkin.class.getResourceAsStream(CAPES_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException(CAPES_RESOURCE + " is missing from the jar");
            }
            return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (final IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
