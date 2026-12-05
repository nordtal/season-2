package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.Jdbis;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Appends an access period and sets the donor flag in the transaction of the caller, so they commit together. */
public final class Grants {

    private Grants() {}

    public record Window(Instant from, Instant until) {}

    /** Computes the dates an append would use at the database's current instant. */
    public static Window preview(final DataSource dataSource, final DiscordId person, final int days) {
        final Instant start = Jdbis.over(dataSource)
                .withHandle(handle ->
                        handle.attach(AccessDao.class).grantStart(person).toInstant());
        return new Window(start, start.plus(Duration.ofDays(days)));
    }

    /**
     * Appends a period after the last running period of the person, and creates their {@code discord_user} row.
     *
     * @param paymentRequestId the request it was bought with, null for an admin's grant
     */
    public static AccessGrant append(
            final Handle handle,
            final DiscordId discordId,
            final int days,
            final AccessSource source,
            final @Nullable UUID paymentRequestId) {
        Objects.requireNonNull(discordId, "discordId");
        Objects.requireNonNull(source, "source");
        if (days <= 0) {
            throw new IllegalArgumentException("days must be positive, got: " + days);
        }
        final AccessDao dao = handle.attach(AccessDao.class);
        dao.ensureUser(discordId);
        final DiscordId owner = DiscordId.of(dao.lockGrantOwner(discordId).orElseThrow());
        return dao.grantAccess(owner, days, source.name(), paymentRequestId);
    }

    /** Marks somebody as donor, which is never taken back. */
    public static void markDonor(final Handle handle, final DiscordId discordId) {
        handle.attach(AccessDao.class).setDonor(Objects.requireNonNull(discordId, "discordId"), true);
    }
}
