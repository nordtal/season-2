package eu.nordtal.season.database.access;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.Query;
import org.jspecify.annotations.Nullable;

/** Builds and runs server-side filtered, sorted and cursor-paginated queries over {@code discord_user}. */
final class PeopleSearch {

    private static final Instant EPOCH = Instant.EPOCH;
    private static final PersonMapper MAPPER = new PersonMapper();

    private static final String FROM_AND_JOINS = """
            FROM discord_user usr
                     LEFT JOIN account_link link ON link.discord_id = usr.discord_id
                     LEFT JOIN player_playtime playtime ON playtime.discord_id = usr.discord_id
                     LEFT JOIN smp_player smp ON smp.discord_id = usr.discord_id
                     LEFT JOIN smp_spin spin ON spin.discord_id = usr.discord_id
                     LEFT JOIN online_player online
                               ON online.mc_uuid = link.mc_uuid AND online.updated >= :onlineCutoff
                     LEFT JOIN player_last_seen seen ON seen.mc_uuid = link.mc_uuid
                     LEFT JOIN LATERAL (
                SELECT max(grant_row.valid_until)                    AS access_until,
                       bool_or(grant_row.revoked IS NULL
                           AND grant_row.valid_from <= now()
                           AND grant_row.valid_until > now())        AS access_active
                FROM access_grant grant_row
                WHERE grant_row.discord_id = usr.discord_id
                ) access ON true
            """;

    private static final String SELECT_COLUMNS = """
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
            """;

    private PeopleSearch() {}

    static PeopleSlice page(final Handle handle, final PeopleQuery query, final OffsetDateTime onlineCutoff) {
        final List<String> filters = filterClauses(query);
        final String where = filters.isEmpty() ? "" : "WHERE " + String.join(" AND ", filters);
        final int total = bindFilters(
                        handle.createQuery("SELECT count(*) " + FROM_AND_JOINS + where), query, onlineCutoff)
                .mapTo(Integer.class)
                .one();
        final List<String> pageClauses = new ArrayList<>(filters);
        final @Nullable Cursor cursor = parseCursor(query.after(), query.sort());
        if (cursor != null) {
            pageClauses.add(cursorClause(query.sort(), query.descending()));
        }
        final String pageWhere = pageClauses.isEmpty() ? "" : "WHERE " + String.join(" AND ", pageClauses);
        final Query select = handle.createQuery(SELECT_COLUMNS
                + FROM_AND_JOINS
                + pageWhere
                + " "
                + orderClause(query.sort(), query.descending())
                + " LIMIT :limit");
        bindFilters(select, query, onlineCutoff);
        if (cursor != null) {
            bindCursor(select, query.sort(), cursor);
        }
        select.bind("limit", query.limit() + 1);
        final List<Person> rows = select.map(MAPPER).list();
        final boolean hasMore = rows.size() > query.limit();
        final List<Person> items = hasMore ? rows.subList(0, query.limit()) : rows;
        final @Nullable String next = hasMore ? encodeCursor(items.getLast(), query.sort()) : null;
        return new PeopleSlice(items, total, next);
    }

    private static List<String> filterClauses(final PeopleQuery query) {
        final List<String> clauses = new ArrayList<>();
        if (query.onlyWithAccess()) {
            clauses.add("coalesce(access.access_active, false)");
        }
        if (query.onlyAdmins()) {
            clauses.add("usr.admin");
        }
        if (query.onlySupporters()) {
            clauses.add("usr.donor");
        }
        if (Boolean.TRUE.equals(query.linked())) {
            clauses.add("link.mc_uuid IS NOT NULL");
        } else if (Boolean.FALSE.equals(query.linked())) {
            clauses.add("link.mc_uuid IS NULL");
        }
        if (query.search() != null && !query.search().isBlank()) {
            clauses.add("""
                    (usr.discord_id ILIKE :pattern ESCAPE '!'
                     OR coalesce(usr.discord_username, '') ILIKE :pattern ESCAPE '!'
                     OR coalesce(usr.discord_display_name, '') ILIKE :pattern ESCAPE '!'
                     OR coalesce(link.mc_name, '') ILIKE :pattern ESCAPE '!'
                     OR coalesce(link.mc_uuid::text, '') ILIKE :pattern ESCAPE '!')
                    """);
        }
        return clauses;
    }

    private static Query bindFilters(final Query sql, final PeopleQuery query, final OffsetDateTime onlineCutoff) {
        sql.bind("onlineCutoff", onlineCutoff);
        if (query.search() != null && !query.search().isBlank()) {
            sql.bind("pattern", likePattern(query.search().trim()));
        }
        return sql;
    }

    private static String likePattern(final String needle) {
        final String escaped = needle.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static String orderClause(final PeopleQuery.Sort sort, final boolean descending) {
        final String dir = descending ? "DESC" : "ASC";
        return switch (sort) {
            case SEEN ->
                "ORDER BY " + seenRankExpr() + " " + dir + ", " + seenTimeExpr() + " " + dir + ", usr.discord_id ASC";
            case ACCESS ->
                "ORDER BY " + accessHasExpr() + " " + dir + ", " + accessTimeExpr() + " " + dir
                        + ", usr.discord_id ASC";
            case PLAYTIME -> "ORDER BY " + playtimeExpr() + " " + dir + ", usr.discord_id ASC";
            case AURA -> "ORDER BY coalesce(smp.aura, 0) " + dir + ", usr.discord_id ASC";
            case SPINS -> "ORDER BY coalesce(spin.granted - spin.used, 0) " + dir + ", usr.discord_id ASC";
        };
    }

    private static String cursorClause(final PeopleQuery.Sort sort, final boolean descending) {
        final String op = descending ? "<" : ">";
        return switch (sort) {
            case SEEN ->
                "(" + seenRankExpr() + " " + op + " :cursorRank"
                        + " OR (" + seenRankExpr() + " = :cursorRank AND " + seenTimeExpr() + " " + op + " :cursorTime)"
                        + " OR (" + seenRankExpr() + " = :cursorRank AND " + seenTimeExpr() + " = :cursorTime"
                        + " AND usr.discord_id > :cursorId))";
            case ACCESS ->
                "(" + accessHasExpr() + " " + op + " :cursorRank"
                        + " OR (" + accessHasExpr() + " = :cursorRank AND " + accessTimeExpr() + " " + op
                        + " :cursorTime)"
                        + " OR (" + accessHasExpr() + " = :cursorRank AND " + accessTimeExpr() + " = :cursorTime"
                        + " AND usr.discord_id > :cursorId))";
            case PLAYTIME ->
                "(" + playtimeExpr() + " " + op + " :cursorNum" + " OR (" + playtimeExpr()
                        + " = :cursorNum AND usr.discord_id > :cursorId))";
            case AURA ->
                "(coalesce(smp.aura, 0) " + op + " :cursorNum"
                        + " OR (coalesce(smp.aura, 0) = :cursorNum AND usr.discord_id > :cursorId))";
            case SPINS ->
                "(coalesce(spin.granted - spin.used, 0) " + op + " :cursorNum"
                        + " OR (coalesce(spin.granted - spin.used, 0) = :cursorNum AND usr.discord_id > :cursorId))";
        };
    }

    private static void bindCursor(final Query sql, final PeopleQuery.Sort sort, final Cursor cursor) {
        sql.bind("cursorId", cursor.discordId());
        switch (sort) {
            case SEEN, ACCESS -> {
                sql.bind("cursorRank", cursor.rank());
                sql.bind("cursorTime", cursor.time().atOffset(ZoneOffset.UTC));
            }
            case PLAYTIME, AURA, SPINS -> sql.bind("cursorNum", cursor.number());
        }
    }

    private static String seenRankExpr() {
        return "CASE WHEN online.mc_uuid IS NOT NULL THEN 2 WHEN seen.seen IS NOT NULL THEN 1 ELSE 0 END";
    }

    private static String seenTimeExpr() {
        return "coalesce(seen.seen, TIMESTAMPTZ '1970-01-01T00:00:00Z')";
    }

    private static String accessHasExpr() {
        return "CASE WHEN access.access_until IS NOT NULL THEN 1 ELSE 0 END";
    }

    private static String accessTimeExpr() {
        return "coalesce(access.access_until, TIMESTAMPTZ '1970-01-01T00:00:00Z')";
    }

    private static String playtimeExpr() {
        return "coalesce(playtime.seconds, -1)";
    }

    private static String encodeCursor(final Person last, final PeopleQuery.Sort sort) {
        final String id = last.discordId().value();
        return switch (sort) {
            case SEEN -> {
                final int rank = last.online() ? 2 : last.lastSeen() != null ? 1 : 0;
                final Instant time = last.lastSeen() != null ? last.lastSeen() : EPOCH;
                yield rank + "|" + time + "|" + id;
            }
            case ACCESS -> {
                final int rank = last.accessUntil() != null ? 1 : 0;
                final Instant time = last.accessUntil() != null ? last.accessUntil() : EPOCH;
                yield rank + "|" + time + "|" + id;
            }
            case PLAYTIME -> (last.playtimeSeconds() != null ? last.playtimeSeconds() : -1L) + "|" + id;
            case AURA -> last.aura() + "|" + id;
            case SPINS -> last.spins() + "|" + id;
        };
    }

    private static @Nullable Cursor parseCursor(final @Nullable String raw, final PeopleQuery.Sort sort) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String[] parts = raw.split("\\|", -1);
        return switch (sort) {
            case SEEN, ACCESS -> {
                if (parts.length != 3 || parts[2].isBlank()) {
                    throw new IllegalArgumentException("invalid people cursor");
                }
                yield new Cursor(Integer.parseInt(parts[0]), Instant.parse(parts[1]), 0L, parts[2]);
            }
            case PLAYTIME, AURA, SPINS -> {
                if (parts.length != 2 || parts[1].isBlank()) {
                    throw new IllegalArgumentException("invalid people cursor");
                }
                yield new Cursor(0, EPOCH, Long.parseLong(parts[0]), parts[1]);
            }
        };
    }

    private record Cursor(int rank, Instant time, long number, String discordId) {}
}
