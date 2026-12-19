package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.sqlobject.config.RegisterRowMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;

/** The people of the roster, one row each with link, access and profile. {@link AccessReader} is the API. */
interface PersonDao {

    /** Reads the current access decision and keeps the latest historical period separately. */
    String ACCESS_JOIN = """
                     LEFT JOIN LATERAL (
                SELECT max(grant_row.valid_until) AS access_until,
                       max(grant_row.valid_until) FILTER (WHERE grant_row.revoked IS NULL
                           AND grant_row.valid_until > now()) AS valid_until,
                       bool_or(grant_row.revoked IS NULL
                           AND grant_row.valid_from <= now()
                           AND grant_row.valid_until > now()) AS access_active,
                       min(grant_row.valid_from) FILTER (WHERE grant_row.revoked IS NULL
                           AND grant_row.valid_from > now()) AS starts_at,
                       max(least(grant_row.valid_until, grant_row.revoked)) FILTER (
                           WHERE grant_row.revoked IS NOT NULL) AS revoked_at,
                       max(grant_row.valid_until) FILTER (WHERE grant_row.revoked IS NULL
                           AND grant_row.valid_until <= now()) AS expired_at
                FROM access_grant grant_row
                WHERE grant_row.discord_id = usr.discord_id
                ) access ON true
                CROSS JOIN LATERAL (
                    SELECT CASE
                        WHEN access.access_active THEN 4
                        WHEN access.starts_at IS NOT NULL THEN 3
                        WHEN access.revoked_at IS NOT NULL AND
                            (access.expired_at IS NULL OR access.revoked_at >= access.expired_at) THEN 2
                        WHEN access.expired_at IS NOT NULL THEN 1
                        ELSE 0
                    END AS rank
                ) entitlement
                CROSS JOIN LATERAL (
                    SELECT CASE entitlement.rank
                        WHEN 4 THEN access.valid_until
                        WHEN 3 THEN access.starts_at
                        WHEN 2 THEN access.revoked_at
                        WHEN 1 THEN access.expired_at
                    END AS at
                ) entitlement_date
            """;

    /** The columns and joins of a {@link Person}, shared so the two queries cannot differ. */
    String PERSON_SELECTION = """
            SELECT usr.discord_id,
                   usr.member_state,
                   usr.donor,
                   usr.admin,
                   usr.locale,
                   usr.country,
                   usr.time_zone,
                   usr.updated,
                   link.mc_uuid,
                   link.linked,
                   access.access_until,
                   access.valid_until,
                   entitlement.rank AS access_rank,
                   entitlement_date.at AS access_at,
                   coalesce(access.access_active, false) AS access_active,
                   usr.discord_username,
                   usr.discord_username_updated,
                   usr.discord_display_name,
                   usr.discord_display_name_updated,
                   usr.discord_avatar_url,
                   usr.discord_avatar_url_updated,
                   link.mc_name,
                   link.mc_name_updated,
                   playtime.seconds AS playtime_seconds,
                   usr.admin_granted_by,
                   usr.admin_granted_at,
                   usr.pack_exempt_by,
                   usr.pack_exempt_at,
                   coalesce(smp.aura, 0) AS aura,
                   coalesce(spin.granted - spin.used, 0) AS spins,
                   online.mc_uuid IS NOT NULL AS online,
                   seen.seen AS last_seen
            FROM discord_user usr
                     LEFT JOIN account_link link ON link.discord_id = usr.discord_id
                     -- LEFT: somebody never online has no row, and Person keeps that NULL rather than a zero.
                     LEFT JOIN player_playtime playtime ON playtime.discord_id = usr.discord_id
                     LEFT JOIN smp_player smp ON smp.discord_id = usr.discord_id
                     LEFT JOIN smp_spin spin ON spin.discord_id = usr.discord_id
                     LEFT JOIN online_player online
                               ON online.mc_uuid = link.mc_uuid AND online.updated >= :onlineCutoff
                     LEFT JOIN player_last_seen seen ON seen.mc_uuid = link.mc_uuid
            """ + ACCESS_JOIN;

    /** Returns everyone the bot knows, one row per person. {@code discord_id} breaks ties on {@code updated}. */
    @SqlQuery(PERSON_SELECTION + """
            ORDER BY usr.updated DESC, usr.discord_id
            LIMIT :limit
            """)
    @RegisterRowMapper(PersonMapper.class)
    List<Person> people(@Bind("limit") int limit, @Bind("onlineCutoff") OffsetDateTime onlineCutoff);

    /** Returns the row of {@link #people(int, OffsetDateTime)} for one account, for {@code /api/me}. */
    @SqlQuery(PERSON_SELECTION + """
            WHERE usr.discord_id = :discordId
            """)
    @RegisterRowMapper(PersonMapper.class)
    Optional<Person> personOf(
            @Bind("discordId") DiscordId discordId, @Bind("onlineCutoff") OffsetDateTime onlineCutoff);

    String IDENTITY_SELECTION = """
            SELECT usr.discord_id,
                   usr.discord_username,
                   usr.discord_display_name,
                   usr.discord_avatar_url,
                   link.mc_uuid,
                   coalesce(online.mc_name, known_name.mc_name, link.mc_name) AS mc_name
            FROM discord_user usr
                     LEFT JOIN account_link link ON link.discord_id = usr.discord_id
                     LEFT JOIN online_player online ON online.mc_uuid = link.mc_uuid
                     LEFT JOIN player_name known_name ON known_name.mc_uuid = link.mc_uuid
            """;

    /** Returns compact identities matching any requested Discord id or Minecraft UUID. */
    @SqlQuery(IDENTITY_SELECTION + """
            WHERE usr.discord_id = ANY(cast(:discordIds AS text[]))
               OR link.mc_uuid = ANY(cast(:mcUuids AS uuid[]))
            ORDER BY usr.discord_id
            """)
    @RegisterRowMapper(PersonIdentityMapper.class)
    List<PersonIdentity> lookupIdentities(@Bind("discordIds") String[] discordIds, @Bind("mcUuids") UUID[] mcUuids);

    /** Returns compact identities matching a search query, with prefix matches ordered first. */
    @SqlQuery(IDENTITY_SELECTION + """
            WHERE usr.discord_id ILIKE :contains ESCAPE '!'
               OR coalesce(usr.discord_username, '') ILIKE :contains ESCAPE '!'
               OR coalesce(usr.discord_display_name, '') ILIKE :contains ESCAPE '!'
               OR coalesce(online.mc_name, known_name.mc_name, link.mc_name, '') ILIKE :contains ESCAPE '!'
               OR coalesce(link.mc_uuid::text, '') ILIKE :contains ESCAPE '!'
            ORDER BY CASE
                         WHEN coalesce(usr.discord_display_name, '') ILIKE :prefix ESCAPE '!'
                              OR coalesce(usr.discord_username, '') ILIKE :prefix ESCAPE '!'
                              OR coalesce(online.mc_name, known_name.mc_name, link.mc_name, '') ILIKE :prefix ESCAPE '!'
                              OR usr.discord_id ILIKE :prefix ESCAPE '!'
                              OR link.mc_uuid::text ILIKE :prefix ESCAPE '!'
                             THEN 0
                         ELSE 1
                     END,
                     lower(coalesce(
                             usr.discord_display_name,
                             usr.discord_username,
                             online.mc_name,
                             known_name.mc_name,
                             link.mc_name,
                             usr.discord_id)) ASC,
                     usr.discord_id ASC
            LIMIT :limit
            """)
    @RegisterRowMapper(PersonIdentityMapper.class)
    List<PersonIdentity> searchIdentities(
            @Bind("contains") String contains, @Bind("prefix") String prefix, @Bind("limit") int limit);

    /** Returns the first compact identities ordered alphabetically for an empty picker query. */
    @SqlQuery(IDENTITY_SELECTION + """
            ORDER BY lower(coalesce(
                             usr.discord_display_name,
                             usr.discord_username,
                             online.mc_name,
                             known_name.mc_name,
                             link.mc_name,
                             usr.discord_id)) ASC,
                     usr.discord_id ASC
            LIMIT :limit
            """)
    @RegisterRowMapper(PersonIdentityMapper.class)
    List<PersonIdentity> listIdentities(@Bind("limit") int limit);
}
