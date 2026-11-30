package eu.nordtal.season.smp.board;

import com.destroystokyo.paper.profile.PlayerProfile;
import eu.nordtal.season.common.http.WebClient;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import javax.imageio.ImageIO;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * Finds the look of an account for a figure. Main thread only.
 * A player who is online brings their profile. Any other account is asked from Mojang, off the main thread, and so
 * are the pixels of every skin, which colour the figure's body.
 */
final class RigSkins {

    /** The refreshes of the boards an account that Mojang did not answer for waits before the next try. */
    private static final int RETRY_AFTER = 120;

    /** The only host a skin is read from. A profile names it, and nothing else is ever asked. */
    static final String SKIN_HOST = "textures.minecraft.net";

    /** A skin is a PNG of a few thousand bytes. A longer answer is none. */
    private static final int LARGEST_SKIN = 1 << 18;

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final Plugin plugin;
    private final PaperScheduler scheduler;
    private final WebClient web = WebClient.create(TIMEOUT);
    private final Map<UUID, RigSkin> known = new HashMap<>();
    private final Map<UUID, Integer> waiting = new HashMap<>();
    private final Set<UUID> fallback = new HashSet<>();

    RigSkins(final Plugin plugin) {
        this.plugin = plugin;
        this.scheduler = PaperScheduler.of(plugin);
    }

    /** Returns the look of {@code id}, or nothing while it is still asked for. */
    Optional<RigSkin> of(final UUID id) {
        final RigSkin skin = known.get(id);
        final Player online = Bukkit.getPlayer(id);
        final PlayerProfile profile = online == null ? null : online.getPlayerProfile();
        if (skin != null
                && !fallback.contains(id)
                && (profile == null || skin.skin().equals(RigSkin.address(profile)))) {
            // The cape and the arm shape of a player who is online follow the profile at once.
            final RigSkin now = profile == null ? skin : RigSkin.of(id, profile, skin.image());
            known.put(id, now);
            return Optional.of(now);
        }
        final int wait = waiting.merge(id, -1, Integer::sum);
        if (wait < 0) {
            waiting.put(id, RETRY_AFTER);
            scheduler.execute(() -> ask(id, profile));
        }
        // A player who changed their skin keeps the old one on the figure until the new one is read.
        return Optional.ofNullable(skin);
    }

    private void ask(final UUID id, final @Nullable PlayerProfile online) {
        final PlayerProfile profile = online == null ? Bukkit.createProfile(id) : online;
        // A server behind the proxy runs offline, so the lookup names the online mode itself.
        if (online == null) {
            profile.complete(true, true);
            if (!profile.hasTextures() && profile.getName() == null) {
                return;
            }
        }
        final Optional<RigSkinImage> image = image(id, RigSkin.address(profile));
        if (image.isPresent()) {
            scheduler.onMain(() -> {
                known.put(id, RigSkin.of(id, profile, image.get()));
                fallback.remove(id);
                waiting.remove(id);
            });
            return;
        }
        // A failed skin download still shows the figure with a default body until the next retry succeeds.
        final RigSkinImage defaultBody = RigSkinImage.byDefault(id);
        scheduler.onMain(() -> {
            if (!known.containsKey(id)) {
                known.put(id, RigSkin.of(id, profile, defaultBody));
                fallback.add(id);
            }
        });
    }

    private Optional<RigSkinImage> image(final UUID id, final String address) {
        if (address.isEmpty()) {
            return Optional.of(RigSkinImage.byDefault(id));
        }
        final Optional<URI> source = source(address);
        if (source.isEmpty()) {
            plugin.getLogger().warning("figure skin not read: account=" + id + " cause=\"foreign address\"");
            return Optional.empty();
        }
        try (InputStream body = web.stream(source.get(), TIMEOUT, "image/png")) {
            final byte[] bytes = body.readNBytes(LARGEST_SKIN + 1);
            final BufferedImage picture =
                    bytes.length > LARGEST_SKIN ? null : ImageIO.read(new ByteArrayInputStream(bytes));
            final Optional<RigSkinImage> image = picture == null ? Optional.empty() : RigSkinImage.of(picture);
            if (image.isEmpty()) {
                plugin.getLogger().warning("figure skin not read: account=" + id + " cause=\"no skin image\"");
            }
            return image;
        } catch (final IOException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "figure skin not read: account=" + id + " cause=\"download failed\"", failure);
            return Optional.empty();
        }
    }

    /** Returns where the skin at {@code address} is read from, or nothing for an address outside Mojang's host. */
    static Optional<URI> source(final String address) {
        try {
            final URI uri = URI.create(address);
            final String path = uri.getRawPath();
            if (!SKIN_HOST.equalsIgnoreCase(uri.getHost()) || path == null || uri.getRawQuery() != null) {
                return Optional.empty();
            }
            return Optional.of(URI.create("https://" + SKIN_HOST + path));
        } catch (final IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
