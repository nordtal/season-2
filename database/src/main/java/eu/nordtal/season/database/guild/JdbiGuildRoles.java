package eu.nordtal.season.database.guild;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.Jdbis;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;

/** Implements {@link GuildRoles} with JDBI. */
final class JdbiGuildRoles implements GuildRoles {

    private final Jdbi jdbi;

    JdbiGuildRoles(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public void publish(final String guildId, final List<GuildRole> roles) {
        final String list = Json.encode(List.copyOf(roles));
        jdbi.useHandle(handle -> handle.createUpdate("""
                        INSERT INTO guild_roles (guild_id, roles, published)
                        VALUES (:guild, CAST(:roles AS jsonb), now())
                        ON CONFLICT (guild_id) DO UPDATE SET roles = CAST(:roles AS jsonb), published = now()""")
                .bind("guild", guildId)
                .bind("roles", list)
                .execute());
    }

    @Override
    public Optional<Catalogue> catalogue(final String guildId) {
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT roles::text, published FROM guild_roles WHERE guild_id = :guild")
                .bind("guild", guildId)
                .map((row, _) -> new Catalogue(
                        row.getObject("published", OffsetDateTime.class).toInstant(),
                        List.of(Json.decode(row.getString("roles"), GuildRole[].class))))
                .findOne());
    }
}
