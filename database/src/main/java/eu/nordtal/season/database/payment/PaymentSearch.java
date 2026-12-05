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
import org.jdbi.v3.core.transaction.TransactionIsolationLevel;
import org.jspecify.annotations.Nullable;

/** Runs full-table payment totals and filtered cursor-paginated payment queries joined with person names. */
final class PaymentSearch {

    private static final String CANCELLATION_PENDING = """
            (pr.tab_cancelled IS NULL AND (pr.bunq_tab_id IS NOT NULL OR pr.tab_create_started)
             AND (pr.tab_cancel_requested OR pr.status = 'OPEN' AND pr.expires <= now())
             OR EXISTS (SELECT 1 FROM payment_extra_tab t WHERE t.payment = pr.id AND t.closed IS NULL))
            """;

    private static final String ACTIVE = """
            (pr.status <> 'PAID' AND (pr.status = 'OPEN' AND pr.expires > now() OR %s))
            """.formatted(CANCELLATION_PENDING);

    private static final String TOTALS_SQL = """
            SELECT count(*) FILTER (WHERE status = 'OPEN' AND expires > now()) AS open_count,
                   count(*) FILTER (WHERE status = 'OPEN' AND expires <= now()) AS overdue_count,
                   count(*) FILTER (WHERE status = 'PAID') AS paid_count,
                   coalesce(sum(matched_cents) FILTER (WHERE status = 'PAID'), 0) AS paid_cents,
                   (SELECT coalesce(sum(booking.donation_cents), 0)
                    FROM journal_booking booking
                    JOIN journal_entry entry ON entry.id = booking.entry
                    JOIN payment_request paid ON paid.id = entry.payment
                    WHERE paid.status = 'PAID' AND paid.bunq_payment_id IS NOT NULL) AS donation_cents,
                   coalesce(sum(amount_cents) FILTER (WHERE status = 'PAID'), 0) AS requested_cents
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
                   CASE WHEN pr.status = 'OPEN' AND pr.expires > now() AND pr.tab_cancelled IS NULL
                        THEN pr.share_url END AS share_url,
                   pr.bunq_payment_id,
                   pr.created,
                   pr.expires,
                   pr.settled,
                   pr.tab_refusal,
                   pr.tab_failed,
                   pr.tab_cancelled,
                   %s AS cancellation_pending,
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
            """.formatted(CANCELLATION_PENDING);

    private PaymentSearch() {}

    static List<PaymentSummary> recentOf(final Handle handle, final DiscordId buyer, final int limit) {
        return handle.createQuery(SELECT_SQL + """
                        WHERE pr.discord_id = :buyer
                        ORDER BY pr.created DESC, pr.id DESC
                        LIMIT :limit
                        """)
                .bind("buyer", buyer)
                .bind("limit", limit)
                .map((row, context) -> mapRow(row))
                .list();
    }

    static PaymentsSlice page(final Handle handle, final PaymentsQuery query) {
        // A booking between statements must not change this response's snapshot or its expiry cutoff.
        return handle.inTransaction(TransactionIsolationLevel.REPEATABLE_READ, read -> readPage(read, query));
    }

    private static PaymentsSlice readPage(final Handle handle, final PaymentsQuery query) {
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

        final String column = switch (query.sort()) {
            case CREATED -> "pr.created";
            case DEADLINE -> "pr.expires";
            case PAID -> "pr.settled";
            case AMOUNT -> "(CASE WHEN pr.status = 'PAID' THEN coalesce(pr.matched_cents, 0) ELSE pr.amount_cents END)";
            case DAYS -> "pr.days";
        };
        final String direction = query.descending() ? "DESC" : "ASC";
        final @Nullable Cursor cursor = parseCursor(query.after(), query.sort());
        if (cursor != null) {
            clauses.add(afterClause(
                    column, query.descending(), cursor.value() == null, query.sort() == PaymentsQuery.Sort.PAID));
        }
        final String where = clauses.isEmpty() ? "" : "WHERE " + String.join(" AND ", clauses);
        final Query select = handle.createQuery("""
                %s
                %s
                ORDER BY %s %s NULLS LAST, pr.id %s
                LIMIT :limit
                """.formatted(SELECT_SQL, where, column, direction, direction));
        bindFilters(select, query);
        if (cursor != null) {
            select.bind("afterId", cursor.id());
            if (cursor.value() != null) {
                select.bind("afterValue", cursor.value());
            }
        }
        select.bind("limit", query.limit() + 1);
        final List<PaymentSummary> rows = select.map((rs, ctx) -> mapRow(rs)).list();
        final boolean hasMore = rows.size() > query.limit();
        final List<PaymentSummary> items = hasMore ? rows.subList(0, query.limit()) : rows;
        final @Nullable String next = hasMore ? cursorOf(items.getLast(), query.sort()) : null;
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
            if (activeScope(query)) {
                statement.bind("exactReference", query.search().trim());
            }
        }
    }

    private static List<String> filterClauses(final PaymentsQuery query) {
        final List<String> clauses = new ArrayList<>();
        if (query.view() == PaymentsQuery.View.HISTORY) {
            clauses.add("pr.status <> 'PAID' AND NOT " + ACTIVE);
        } else if (query.view() == PaymentsQuery.View.PAID) {
            clauses.add("pr.status = 'PAID'");
        } else if (activeScope(query)) {
            clauses.add(
                    query.search() == null || query.search().isBlank()
                            ? ACTIVE
                            : "(" + ACTIVE + " OR upper(pr.reference) = upper(:exactReference))");
        }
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

    private static boolean activeScope(final PaymentsQuery query) {
        return query.view() == PaymentsQuery.View.ACTIVE
                && (query.status() == null || query.status() == PaymentRequestStatus.OPEN)
                && !query.onlyOverdue();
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
                rs.getBoolean("cancellation_pending"),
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

    private static String afterClause(
            final String column, final boolean descending, final boolean nullValue, final boolean nullable) {
        final String compare = descending ? " < " : " > ";
        if (nullValue) {
            return "(" + column + " IS NULL AND pr.id" + compare + ":afterId)";
        }
        final String tuple = "(" + column + ", pr.id)" + compare + "(:afterValue, :afterId)";
        return nullable ? "(" + tuple + " OR " + column + " IS NULL)" : tuple;
    }

    private static String cursorOf(final PaymentSummary row, final PaymentsQuery.Sort sort) {
        final String value = switch (sort) {
            case CREATED -> row.created().toString();
            case DEADLINE -> row.expires().toString();
            case PAID -> row.settled() == null ? "null" : row.settled().toString();
            case AMOUNT ->
                Integer.toString(
                        row.status() == PaymentRequestStatus.PAID
                                ? java.util.Objects.requireNonNullElse(row.matchedCents(), 0)
                                : row.amountCents());
            case DAYS -> Integer.toString(row.days());
        };
        return value + "_" + row.id();
    }

    private static @Nullable Cursor parseCursor(final @Nullable String raw, final PaymentsQuery.Sort sort) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final int sep = raw.indexOf('_');
        if (sep <= 0 || sep == raw.length() - 1) {
            throw new IllegalArgumentException("invalid payments cursor");
        }
        final String value = raw.substring(0, sep);
        final @Nullable Object parsed = switch (sort) {
            case CREATED, DEADLINE -> Instant.parse(value).atOffset(ZoneOffset.UTC);
            case PAID -> value.equals("null") ? null : Instant.parse(value).atOffset(ZoneOffset.UTC);
            case AMOUNT, DAYS -> Integer.valueOf(value);
        };
        return new Cursor(parsed, UUID.fromString(raw.substring(sep + 1)));
    }

    private record Cursor(@Nullable Object value, UUID id) {}
}
