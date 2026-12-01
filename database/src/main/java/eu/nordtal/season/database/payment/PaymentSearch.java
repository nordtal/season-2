package eu.nordtal.season.database.payment;

import eu.nordtal.season.common.id.DiscordId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.Query;
import org.jspecify.annotations.Nullable;

/** Runs full-table payment totals and filtered cursor-paginated payment queries joined with person names. */
final class PaymentSearch {

    private static final String TOTALS_SQL = """
            SELECT count(*) FILTER (WHERE status = 'OPEN') AS open_count,
                   count(*) FILTER (WHERE status = 'OPEN' AND expires <= now()) AS overdue_count,
                   count(*) FILTER (WHERE status = 'PAID') AS paid_count,
                   coalesce(sum(coalesce(matched_cents, amount_cents + donation_cents))
                       FILTER (WHERE status = 'PAID'), 0) AS paid_cents,
                   coalesce(sum(donation_cents) FILTER (WHERE status = 'PAID'), 0) AS donation_cents,
                   coalesce(sum(amount_cents + donation_cents) FILTER (WHERE status = 'PAID'), 0) AS requested_cents
            FROM payment_request
            """;

    private static final String SELECT_SQL = """
            SELECT pr.id,
                   pr.reference,
                   pr.discord_id,
                   pr.days,
                   pr.amount_cents,
                   pr.donation_cents,
                   pr.status,
                   pr.bunq_tab_id,
                   pr.share_url,
                   pr.bunq_payment_id,
                   pr.created,
                   pr.expires,
                   pr.settled,
                   pr.tab_refusal,
                   pr.tab_failed,
                   pr.tab_cancelled,
                   pr.matched_cents,
                   pr.matched_by,
                   usr.discord_username,
                   usr.discord_display_name,
                   usr.discord_avatar_url,
                   link.mc_uuid,
                   link.mc_name
            FROM payment_request pr
                     LEFT JOIN discord_user usr ON usr.discord_id = pr.discord_id
                     LEFT JOIN account_link link ON link.discord_id = pr.discord_id
            """;

    private PaymentSearch() {}

    static PaymentsSlice page(final Handle handle, final PaymentsQuery query) {
        final PaymentTotals totals = handle.createQuery(TOTALS_SQL)
                .map((rs, ctx) -> new PaymentTotals(
                        rs.getInt("open_count"),
                        rs.getInt("overdue_count"),
                        rs.getInt("paid_count"),
                        rs.getLong("paid_cents"),
                        rs.getLong("donation_cents"),
                        rs.getLong("requested_cents")))
                .one();

        final List<String> clauses = filterClauses(query);
        final String filterWhere = clauses.isEmpty() ? "" : "WHERE " + String.join(" AND ", clauses);
        final Query countQuery = handle.createQuery("""
                SELECT count(*)
                FROM payment_request pr
                         LEFT JOIN discord_user usr ON usr.discord_id = pr.discord_id
                         LEFT JOIN account_link link ON link.discord_id = pr.discord_id
                """ + filterWhere);
        bindFilters(countQuery, query);
        final int total = countQuery.mapTo(Integer.class).one();

        final @Nullable Cursor cursor = parseCursor(query.after());
        if (cursor != null) {
            clauses.add("(pr.created, pr.id) < (:afterCreated, :afterId)");
        }
        final String where = clauses.isEmpty() ? "" : "WHERE " + String.join(" AND ", clauses);
        final Query select =
                handle.createQuery(SELECT_SQL + where + " ORDER BY pr.created DESC, pr.id DESC LIMIT :limit");
        bindFilters(select, query);
        if (cursor != null) {
            select.bind("afterCreated", cursor.created().atOffset(ZoneOffset.UTC));
            select.bind("afterId", cursor.id());
        }
        select.bind("limit", query.limit() + 1);
        final List<PaymentSummary> rows = select.map((rs, ctx) -> mapRow(rs)).list();
        final boolean hasMore = rows.size() > query.limit();
        final List<PaymentSummary> items = hasMore ? rows.subList(0, query.limit()) : rows;
        final @Nullable String next =
                hasMore ? items.getLast().created() + "_" + items.getLast().id() : null;
        return new PaymentsSlice(items, next, total, totals);
    }

    private static void bindFilters(final Query statement, final PaymentsQuery query) {
        if (query.status() != null) {
            statement.bind("status", query.status().name());
        }
        if (query.search() != null && !query.search().isBlank()) {
            final String escaped =
                    query.search().trim().replace("!", "!!").replace("%", "!%").replace("_", "!_");
            statement.bind("pattern", "%" + escaped + "%");
        }
    }

    private static List<String> filterClauses(final PaymentsQuery query) {
        final List<String> clauses = new ArrayList<>();
        if (query.status() != null) {
            clauses.add("pr.status = :status");
        }
        if (query.onlyOverdue()) {
            clauses.add("pr.status = 'OPEN' AND pr.expires <= now()");
        }
        if (query.search() != null && !query.search().isBlank()) {
            clauses.add("""
                    (pr.reference ILIKE :pattern ESCAPE '!'
                     OR pr.discord_id ILIKE :pattern ESCAPE '!'
                     OR coalesce(usr.discord_username, '') ILIKE :pattern ESCAPE '!'
                     OR coalesce(usr.discord_display_name, '') ILIKE :pattern ESCAPE '!'
                     OR coalesce(link.mc_name, '') ILIKE :pattern ESCAPE '!')
                    """);
        }
        return clauses;
    }

    private static PaymentSummary mapRow(final ResultSet rs) throws SQLException {
        final String refusal = rs.getString("tab_refusal");
        final String matchedBy = rs.getString("matched_by");
        return new PaymentSummary(
                rs.getObject("id", UUID.class),
                rs.getString("reference"),
                DiscordId.of(rs.getString("discord_id")),
                rs.getInt("days"),
                rs.getInt("amount_cents"),
                rs.getInt("donation_cents"),
                PaymentRequestStatus.valueOf(rs.getString("status")),
                rs.getObject("bunq_tab_id", Long.class),
                rs.getString("share_url"),
                rs.getObject("bunq_payment_id", Long.class),
                instant(rs, "created"),
                instant(rs, "expires"),
                nullableInstant(rs, "settled"),
                refusal == null ? null : TabRefusal.valueOf(refusal),
                nullableInstant(rs, "tab_failed"),
                nullableInstant(rs, "tab_cancelled"),
                rs.getObject("matched_cents", Integer.class),
                matchedBy == null ? null : PaymentMatch.valueOf(matchedBy),
                rs.getString("discord_username"),
                rs.getString("discord_display_name"),
                rs.getString("discord_avatar_url"),
                rs.getObject("mc_uuid", UUID.class),
                rs.getString("mc_name"));
    }

    private static Instant instant(final ResultSet rs, final String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static @Nullable Instant nullableInstant(final ResultSet rs, final String column) throws SQLException {
        final OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static @Nullable Cursor parseCursor(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final int sep = raw.indexOf('_');
        if (sep <= 0 || sep == raw.length() - 1) {
            throw new IllegalArgumentException("invalid payments cursor");
        }
        return new Cursor(Instant.parse(raw.substring(0, sep)), UUID.fromString(raw.substring(sep + 1)));
    }

    private record Cursor(Instant created, UUID id) {}
}
