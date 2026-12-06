package eu.nordtal.season.smp.wheel;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.smp.port.PrizeSource;
import org.jdbi.v3.core.Handle;

public final class ExtraSpins implements PrizeSource {

    private final SpinDao dao;

    public ExtraSpins(final SpinDao dao) {
        this.dao = dao;
    }

    @Override
    public void grant(final DiscordId discordId, final int spins) {
        dao.grantSpins(discordId, spins);
    }

    @Override
    public void grant(final Handle handle, final DiscordId discordId, final int spins) {
        handle.attach(SpinDao.class).grantSpins(discordId, spins);
    }
}
