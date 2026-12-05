package eu.nordtal.season.database.guild;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;

/** Stores the roles of the guild. discord-bot writes the whole list, steward reads it for its role pickers. */
public interface GuildRoles {

    /** Returns the list that uses {@code dataSource} and never closes it. */
    static GuildRoles using(final DataSource dataSource) {
        return new JdbiGuildRoles(dataSource);
    }

    /** Replaces the list of {@code guildId} with {@code roles}, in the guild's order. */
    void publish(String guildId, List<GuildRole> roles);

    /** The roles and observation time from the same publication. */
    record Catalogue(Instant published, List<GuildRole> roles) {}

    /** Returns the latest publication for {@code guildId}, or nothing if the bot never published it. */
    Optional<Catalogue> catalogue(String guildId);
}
