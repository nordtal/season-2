package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.language.Locales;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;
import org.jspecify.annotations.Nullable;

/** Maps a row of {@link PersonDao#people(int, OffsetDateTime)}, reading timestamps through {@link OffsetDateTime}. */
public final class PersonMapper implements RowMapper<Person> {

    @Override
    public Person map(final ResultSet rs, final StatementContext ctx) throws SQLException {
        final Locales.Preference language = Locales.personal(rs.getString("locale"));
        return new Person(
                DiscordId.of(rs.getString("discord_id")),
                rs.getString("member_state"),
                rs.getBoolean("donor"),
                rs.getBoolean("admin"),
                Locales.tag(language.language()),
                language.chosen(),
                rs.getString("country"),
                rs.getString("time_zone"),
                Objects.requireNonNull(instant(rs, "updated"), "updated"),
                rs.getObject("mc_uuid", UUID.class),
                instant(rs, "linked"),
                instant(rs, "access_until"),
                rs.getBoolean("access_active"),
                instant(rs, "valid_until"),
                Person.AccessStatus.atRank(rs.getInt("access_rank")),
                instant(rs, "access_at"),
                rs.getString("discord_username"),
                instant(rs, "discord_username_updated"),
                rs.getString("discord_display_name"),
                instant(rs, "discord_display_name_updated"),
                rs.getString("discord_avatar_url"),
                instant(rs, "discord_avatar_url_updated"),
                rs.getString("mc_name"),
                instant(rs, "mc_name_updated"),
                // getObject, as getLong answers 0 for NULL and zero is a real play time.
                rs.getObject("playtime_seconds", Long.class),
                rs.getString("admin_granted_by"),
                instant(rs, "admin_granted_at"),
                rs.getString("pack_exempt_by"),
                instant(rs, "pack_exempt_at"),
                rs.getInt("aura"),
                rs.getInt("spins"),
                rs.getBoolean("online"),
                instant(rs, "last_seen"));
    }

    static @Nullable Instant instant(final ResultSet rs, final String column) throws SQLException {
        final OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
