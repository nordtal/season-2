package eu.nordtal.season.database.update;

import eu.nordtal.season.common.Sha256;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.Query;
import org.jdbi.v3.core.transaction.TransactionIsolationLevel;
import org.jspecify.annotations.Nullable;

/** Executes keyset run queries and boundary prefix validation inside one repeatable-read transaction. */
final class RunKeysetReader {

    private static final String DURATION_EXPR = "CASE WHEN r.started IS NULL THEN NULL ELSE "
            + "GREATEST(0::bigint, CAST(ROUND(EXTRACT(EPOCH FROM "
            + "(coalesce(r.finished, cast(:asOf AS timestamptz)) - r.started)) * 1000000) AS bigint)) END";

    private static final UpdateRequestMapper RUN_MAPPER = new UpdateRequestMapper();

    private final Jdbi jdbi;
    private final JdbiRunRecorder recorder;

    RunKeysetReader(final Jdbi jdbi, final JdbiRunRecorder recorder) {
        this.jdbi = jdbi;
        this.recorder = recorder;
    }

    RunQuery.KeysetPage read(final RunQuery query) {
        return jdbi.inTransaction(TransactionIsolationLevel.REPEATABLE_READ, handle -> readInTx(handle, query));
    }

    private RunQuery.KeysetPage readInTx(final Handle handle, final RunQuery query) {
        final Set<String> matchedPersons =
                query.search().active() ? query.search().personMatcher().apply(personActorIds(handle)) : Set.of();
        final FilterSql filter = FilterSql.of(query, matchedPersons);
        final List<PrefixEntry> prefix = validatePrefix(handle, query, filter);
        final List<PageRow> fetched = fetchPage(handle, query, filter);
        final int limit = Math.max(1, query.limit());
        final boolean hasMore = fetched.size() > limit;
        final List<PageRow> shown = hasMore ? fetched.subList(0, limit) : fetched;
        final List<UpdateRequest> items = shown.stream().map(PageRow::run).toList();
        final List<Long> ids = items.stream().map(UpdateRequest::id).toList();
        final Map<Long, List<String>> scopes = scopes(handle, ids);
        final Map<Long, List<String>> recorded = recordedServices(handle, ids);
        final Map<Long, List<RunStep.Row>> steps = recorder.stepSummaries(handle, ids);
        final RunQuery.@Nullable Boundary next = nextBoundary(hasMore, prefix, shown);
        return new RunQuery.KeysetPage(items, scopes, recorded, steps, prefix.size(), next);
    }

    private static Set<String> personActorIds(final Handle handle) {
        return new LinkedHashSet<>(handle.createQuery("""
                        SELECT DISTINCT actor_id FROM steward_inbox
                        WHERE actor_kind = 'PERSON' AND actor_id IS NOT NULL
                        """).mapTo(String.class).list());
    }

    private static List<PrefixEntry> validatePrefix(final Handle handle, final RunQuery query, final FilterSql filter) {
        final RunQuery.Boundary boundary = query.boundary();
        if (boundary == null) {
            return List.of();
        }
        final String keyExpr = sortExpression(query.sort());
        final String sql = "SELECT r.id, " + keyExpr + " AS sort_key FROM steward_inbox r WHERE " + filter.where()
                + " AND " + boundaryPredicate(query.sort(), query.ascending(), boundary, true)
                + " ORDER BY " + orderBy(query.sort(), query.ascending());
        final Query stmt = handle.createQuery(sql);
        bindCommon(stmt, query, filter);
        bindBoundary(stmt, query.sort(), boundary);
        final List<PrefixEntry> rows = stmt.map(
                        (rs, ctx) -> new PrefixEntry(rs.getLong("id"), readKey(rs, query.sort())))
                .list();
        if (rows.size() != boundary.count() || rows.isEmpty()) {
            throw new RunQuery.StaleCursorException("runs prefix length changed");
        }
        final PrefixEntry last = rows.getLast();
        if (last.id() != boundary.id() || !Objects.equals(last.key(), boundary.key())) {
            throw new RunQuery.StaleCursorException("runs boundary row changed");
        }
        if (!fingerprint(rows).equals(boundary.prefix())) {
            throw new RunQuery.StaleCursorException("runs prefix order changed");
        }
        return rows;
    }

    private static List<PageRow> fetchPage(final Handle handle, final RunQuery query, final FilterSql filter) {
        final String keyExpr = sortExpression(query.sort());
        final StringBuilder sql = new StringBuilder("""
                SELECT r.id, r.kind, r.status, r.actor_kind, r.actor_id, r.requested, r.scheduled_for,
                       r.countdown_end, r.started, r.finished, r.stage,
                       array(SELECT s.service FROM run_service s WHERE s.run = r.id AND s.moving ORDER BY s.service)
                               AS moving,
                """);
        sql.append(' ')
                .append(keyExpr)
                .append(" AS sort_key FROM steward_inbox r WHERE ")
                .append(filter.where());
        if (query.boundary() != null) {
            sql.append(" AND ").append(boundaryPredicate(query.sort(), query.ascending(), query.boundary(), false));
        }
        sql.append(" ORDER BY ")
                .append(orderBy(query.sort(), query.ascending()))
                .append(" LIMIT :limit");
        final Query stmt = handle.createQuery(sql.toString());
        bindCommon(stmt, query, filter);
        if (query.boundary() != null) {
            bindBoundary(stmt, query.sort(), query.boundary());
        }
        stmt.bind("limit", Math.max(1, query.limit()) + 1);
        return stmt.map((rs, ctx) -> new PageRow(RUN_MAPPER.map(rs, ctx), readKey(rs, query.sort())))
                .list();
    }

    private static RunQuery.@Nullable Boundary nextBoundary(
            final boolean hasMore, final List<PrefixEntry> prefix, final List<PageRow> shown) {
        if (!hasMore || shown.isEmpty()) {
            return null;
        }
        final List<PrefixEntry> combined = new ArrayList<>(prefix.size() + shown.size());
        combined.addAll(prefix);
        for (final PageRow row : shown) {
            combined.add(new PrefixEntry(row.run().id(), row.key()));
        }
        final PrefixEntry last = combined.getLast();
        return new RunQuery.Boundary(fingerprint(combined), combined.size(), last.key(), last.id());
    }

    private static String fingerprint(final List<PrefixEntry> entries) {
        final StringBuilder joined = new StringBuilder();
        for (final PrefixEntry entry : entries) {
            joined.append(entry.id())
                    .append(':')
                    .append(entry.key() == null ? "null" : entry.key())
                    .append('\n');
        }
        return Sha256.hex(joined.toString());
    }

    private static String sortExpression(final RunQuery.Sort sort) {
        return switch (sort) {
            case WHEN -> "coalesce(r.started, r.requested)";
            case ID -> "r.id";
            case KIND -> "r.kind";
            case STATUS -> "r.status";
            case DURATION -> DURATION_EXPR;
        };
    }

    private static String orderBy(final RunQuery.Sort sort, final boolean ascending) {
        final String dir = ascending ? "ASC" : "DESC";
        return switch (sort) {
            case ID -> "r.id " + dir;
            case WHEN -> "coalesce(r.started, r.requested) " + dir + ", r.id " + dir;
            case KIND -> "r.kind " + dir + ", r.id " + dir;
            case STATUS -> "r.status " + dir + ", r.id " + dir;
            case DURATION -> "(" + DURATION_EXPR + ") " + dir + " NULLS LAST, r.id " + dir;
        };
    }

    private static String boundaryPredicate(
            final RunQuery.Sort sort,
            final boolean ascending,
            final RunQuery.Boundary boundary,
            final boolean inclusivePrefix) {
        final boolean before = inclusivePrefix ? ascending : !ascending;
        final String cmp = before ? "<" : ">";
        final String idCmp = inclusivePrefix ? (ascending ? "<=" : ">=") : (ascending ? ">" : "<");
        return switch (sort) {
            case ID -> "r.id " + idCmp + " :boundId";
            case WHEN ->
                "(coalesce(r.started, r.requested) " + cmp + " cast(:boundKey AS timestamptz)"
                        + " OR (coalesce(r.started, r.requested) = cast(:boundKey AS timestamptz)"
                        + " AND r.id " + idCmp + " :boundId))";
            case KIND -> "(r.kind " + cmp + " :boundKey OR (r.kind = :boundKey AND r.id " + idCmp + " :boundId))";
            case STATUS -> "(r.status " + cmp + " :boundKey OR (r.status = :boundKey AND r.id " + idCmp + " :boundId))";
            case DURATION -> durationBoundary(cmp, idCmp, boundary.key() != null, inclusivePrefix);
        };
    }

    private static String durationBoundary(
            final String cmp, final String idCmp, final boolean hasKey, final boolean inclusivePrefix) {
        final String dur = "(" + DURATION_EXPR + ")";
        if (inclusivePrefix) {
            return hasKey
                    ? "(" + dur + " IS NOT NULL AND (" + dur + " " + cmp + " :boundKey OR (" + dur
                            + " = :boundKey AND r.id " + idCmp + " :boundId)))"
                    : "(" + dur + " IS NOT NULL OR r.id " + idCmp + " :boundId)";
        }
        return hasKey
                ? "(" + dur + " IS NULL OR " + dur + " " + cmp + " :boundKey OR (" + dur + " = :boundKey AND r.id "
                        + idCmp + " :boundId))"
                : "(" + dur + " IS NULL AND r.id " + idCmp + " :boundId)";
    }

    private static void bindCommon(final Query stmt, final RunQuery query, final FilterSql filter) {
        if (query.kind() != null) {
            stmt.bind("filterKind", query.kind().name());
        }
        if (query.status() != null) {
            stmt.bind("filterStatus", query.status().name());
        }
        if (query.service() != null) {
            stmt.bind("filterService", query.service());
        }
        if (query.sort() == RunQuery.Sort.DURATION) {
            final Instant asOf = Objects.requireNonNull(query.asOf(), "duration sort requires asOf");
            stmt.bind("asOf", Timestamp.from(asOf));
        }
        filter.bind(stmt);
    }

    private static void bindBoundary(final Query stmt, final RunQuery.Sort sort, final RunQuery.Boundary boundary) {
        stmt.bind("boundId", boundary.id());
        switch (sort) {
            case ID -> {}
            case WHEN ->
                stmt.bind("boundKey", Timestamp.from(Instant.parse(Objects.requireNonNull(boundary.key(), "key"))));
            case KIND, STATUS -> stmt.bind("boundKey", Objects.requireNonNull(boundary.key(), "key"));
            case DURATION -> {
                if (boundary.key() != null) {
                    stmt.bind("boundKey", Long.parseLong(boundary.key()));
                }
            }
        }
    }

    private static @Nullable String readKey(final ResultSet rs, final RunQuery.Sort sort) throws SQLException {
        return switch (sort) {
            case ID -> Long.toString(rs.getLong("id"));
            case WHEN ->
                Objects.requireNonNull(rs.getTimestamp("sort_key"), "sort_key")
                        .toInstant()
                        .toString();
            case KIND, STATUS -> Objects.requireNonNull(rs.getString("sort_key"), "sort_key");
            case DURATION -> {
                final Long micros = rs.getObject("sort_key", Long.class);
                yield micros == null ? null : Long.toString(micros);
            }
        };
    }

    static Map<Long, List<String>> recordedServices(final Handle handle, final List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final Map<Long, List<String>> grouped = new HashMap<>();
        final String sql = "SELECT r.id, " + RecordedServices.arraySubquery("r")
                + " AS services FROM steward_inbox r WHERE r.id = ANY(:ids)";
        handle.createQuery(sql)
                .bindArray("ids", Long.class, ids)
                .map((rs, ctx) -> {
                    final String[] values = (String[]) Objects.requireNonNull(rs.getArray("services"), "services")
                            .getArray();
                    grouped.put(rs.getLong("id"), List.of(values));
                    return 0;
                })
                .list();
        return grouped;
    }

    private static Map<Long, List<String>> scopes(final Handle handle, final List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final Map<Long, List<String>> grouped = new HashMap<>();
        for (final UpdateDao.ScopeRow row : handle.attach(UpdateDao.class).scopes(ids.toArray(Long[]::new))) {
            grouped.computeIfAbsent(row.run(), ignored -> new ArrayList<>()).add(row.service());
        }
        return grouped;
    }

    private record PrefixEntry(long id, @Nullable String key) {}

    private record PageRow(UpdateRequest run, @Nullable String key) {}

    /** Builds and binds the WHERE clause shared by prefix validation and page selection. */
    private record FilterSql(String where, RunQuery.Search search, Set<String> persons) {

        static FilterSql of(final RunQuery query, final Set<String> matchedPersons) {
            final List<String> clauses = new ArrayList<>();
            clauses.add("true");
            if (query.kind() != null) {
                clauses.add("r.kind = :filterKind");
            }
            if (query.status() != null) {
                clauses.add("r.status = :filterStatus");
            }
            if (query.service() != null) {
                clauses.add(RecordedServices.existsService("r", "filterService"));
            }
            if (query.search().active()) {
                clauses.add("(" + searchClause(query.search(), matchedPersons) + ")");
            }
            return new FilterSql(String.join(" AND ", clauses), query.search(), matchedPersons);
        }

        private static String searchClause(final RunQuery.Search search, final Set<String> persons) {
            final List<String> parts = new ArrayList<>();
            if (search.runId() != null) {
                parts.add("r.id = :searchRunId");
            }
            if (!search.kinds().isEmpty()) {
                parts.add("r.kind = ANY(cast(:searchKinds AS text[]))");
            }
            if (!search.statuses().isEmpty()) {
                parts.add("r.status = ANY(cast(:searchStatuses AS text[]))");
            }
            if (!search.actorKinds().isEmpty()) {
                parts.add("r.actor_kind = ANY(cast(:searchActorKinds AS text[]))");
            }
            if (!persons.isEmpty()) {
                parts.add("(r.actor_kind = 'PERSON' AND r.actor_id = ANY(cast(:searchPersons AS text[])))");
            }
            if (!search.serviceKeys().isEmpty()) {
                parts.add(RecordedServices.existsAnyService("r", "searchServices"));
            }
            if (search.servicePattern() != null) {
                parts.add(RecordedServices.existsServiceLike("r", "searchServicePattern"));
            }
            return parts.isEmpty() ? "false" : String.join(" OR ", parts);
        }

        void bind(final Query stmt) {
            if (!search.active()) {
                return;
            }
            if (search.runId() != null) {
                stmt.bind("searchRunId", search.runId());
            }
            if (!search.kinds().isEmpty()) {
                stmt.bind("searchKinds", search.kinds().stream().map(Enum::name).toArray(String[]::new));
            }
            if (!search.statuses().isEmpty()) {
                stmt.bind(
                        "searchStatuses",
                        search.statuses().stream().map(Enum::name).toArray(String[]::new));
            }
            if (!search.actorKinds().isEmpty()) {
                stmt.bind(
                        "searchActorKinds",
                        search.actorKinds().stream().map(Enum::name).toArray(String[]::new));
            }
            if (!persons.isEmpty()) {
                stmt.bind("searchPersons", persons.toArray(String[]::new));
            }
            if (!search.serviceKeys().isEmpty()) {
                stmt.bind("searchServices", search.serviceKeys().toArray(String[]::new));
            }
            if (search.servicePattern() != null) {
                stmt.bind("searchServicePattern", search.servicePattern());
            }
        }
    }
}
