package eu.nordtal.season.smp.port;

import eu.nordtal.season.common.id.DiscordId;
import org.jdbi.v3.core.Handle;

/** Grants the wheel spins of an objective's spin budget. */
public interface PrizeSource {

    /** Grants {@code spins} extra spins. It blocks and joins the open transaction of the caller. */
    void grant(DiscordId discordId, int spins);

    /** Grants {@code spins} extra spins using the caller's open transaction {@code handle}. */
    default void grant(final Handle handle, final DiscordId discordId, final int spins) {
        grant(discordId, spins);
    }
}
