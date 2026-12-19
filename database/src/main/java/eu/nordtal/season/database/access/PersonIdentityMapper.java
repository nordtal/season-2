package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;

/** Maps a compact identity row of {@link PersonDao}. */
public final class PersonIdentityMapper implements RowMapper<PersonIdentity> {

    @Override
    public PersonIdentity map(final ResultSet rs, final StatementContext ctx) throws SQLException {
        return new PersonIdentity(
                DiscordId.of(rs.getString("discord_id")),
                rs.getString("discord_username"),
                rs.getString("discord_display_name"),
                rs.getString("discord_avatar_url"),
                rs.getObject("mc_uuid", UUID.class),
                rs.getString("mc_name"));
    }
}
