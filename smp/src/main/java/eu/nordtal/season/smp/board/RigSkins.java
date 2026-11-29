package eu.nordtal.season.smp.board;

import com.destroystokyo.paper.profile.PlayerProfile;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Finds the look of an account for a figure. Main thread only.
 * A player who is online brings their profile. Any other account is asked from Mojang once, off the main thread.
 */
final class RigSkins {

    /** The refreshes of the boards an account that Mojang did not answer for waits before the next try. */
    private static final int RETRY_AFTER = 120;

    private final PaperScheduler scheduler;
    private final Map<UUID, RigSkin> known = new HashMap<>();
    private final Map<UUID, Integer> waiting = new HashMap<>();

    RigSkins(final Plugin plugin) {
        this.scheduler = PaperScheduler.of(plugin);
    }

    /** Returns the look of {@code id}, or nothing while it is still asked for. */
    Optional<RigSkin> of(final UUID id) {
        final Player online = Bukkit.getPlayer(id);
        if (online != null) {
            final RigSkin skin = RigSkin.of(id, online.getPlayerProfile());
            known.put(id, skin);
            return Optional.of(skin);
        }
        final RigSkin skin = known.get(id);
        if (skin != null) {
            return Optional.of(skin);
        }
        final int wait = waiting.merge(id, -1, Integer::sum);
        if (wait < 0) {
            waiting.put(id, RETRY_AFTER);
            scheduler.execute(() -> ask(id));
        }
        return Optional.empty();
    }

    private void ask(final UUID id) {
        final PlayerProfile profile = Bukkit.createProfile(id);
        // A server behind the proxy runs offline, so the lookup names the online mode itself.
        final boolean complete = profile.complete(true, true);
        if (complete && profile.getName() != null) {
            scheduler.onMain(() -> {
                known.put(id, RigSkin.of(id, profile));
                waiting.remove(id);
            });
        }
    }
}
