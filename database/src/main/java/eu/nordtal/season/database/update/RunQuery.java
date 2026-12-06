package eu.nordtal.season.database.update;

import eu.nordtal.season.common.id.Actor;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Filter, sort, search and keyset boundary parameters for a consistent paged read of runs.
 *
 * @param kind optional single kind filter
 * @param status optional single status filter
 * @param service optional single recorded service key filter
 * @param search pre-pagination search predicates, or {@link Search#NONE}
 * @param sort sort column
 * @param ascending {@code true} for ascending, {@code false} for descending
 * @param limit page size, at least 1
 * @param asOf frozen instant for {@link Sort#DURATION}, or {@code null} for other sorts
 * @param boundary cursor boundary from the preceding page, or {@code null} for page 1
 */
public record RunQuery(
        @Nullable UpdateKind kind,
        @Nullable UpdateStatus status,
        @Nullable String service,
        Search search,
        Sort sort,
        boolean ascending,
        int limit,
        @Nullable Instant asOf,
        @Nullable Boundary boundary) {

    /** The sortable columns of the Runs keyset endpoint. */
    public enum Sort {
        WHEN("when"),
        ID("id"),
        KIND("kind"),
        STATUS("status"),
        DURATION("duration");

        private final String wire;

        Sort(final String wire) {
            this.wire = wire;
        }

        public String wireName() {
            return wire;
        }

        public static Optional<Sort> fromWire(final String value) {
            final String lower = value.trim().toLowerCase(Locale.ROOT);
            for (final Sort candidate : values()) {
                if (candidate.wire.equals(lower)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Pre-pagination search predicates resolved before {@code LIMIT}.
     *
     * @param active whether a non-empty search query is applied
     * @param runId exact run id parsed from {@code #?digits}, or {@code null}
     * @param kinds kinds matched via {@link RunSearchVocabulary}
     * @param statuses statuses matched via {@link RunSearchVocabulary}
     * @param actorKinds non-person actor kinds matched by rendered label or alias
     * @param personMatcher resolves distinct {@code PERSON} {@code actor_id} values to matching ones
     * @param serviceKeys service keys matched via known display titles
     * @param servicePattern escaped SQL {@code ILIKE} pattern for recorded service keys, or {@code null}
     */
    public record Search(
            boolean active,
            @Nullable Long runId,
            Set<UpdateKind> kinds,
            Set<UpdateStatus> statuses,
            Set<Actor.Kind> actorKinds,
            Function<Set<String>, Set<String>> personMatcher,
            Set<String> serviceKeys,
            @Nullable String servicePattern) {

        public static final Search NONE =
                new Search(false, null, Set.of(), Set.of(), Set.of(), ids -> Set.of(), Set.of(), null);

        public Search {
            kinds = Set.copyOf(kinds);
            statuses = Set.copyOf(statuses);
            actorKinds = Set.copyOf(actorKinds);
            serviceKeys = Set.copyOf(serviceKeys);
        }
    }

    /**
     * Verified prefix boundary carried inside an opaque keyset cursor.
     *
     * @param prefix SHA-256 fingerprint of all matching {@code (id, sortKey)} pairs through this boundary
     * @param count number of matching rows through this boundary
     * @param key serialized primary sort key at this boundary, or {@code null} for null duration
     * @param id run id of the boundary row
     */
    public record Boundary(
            String prefix, int count, @Nullable String key, long id) {}

    /**
     * One consistent page of runs with its batch-loaded metadata and next boundary.
     *
     * @param offset number of rows preceding this page (0 on page 1)
     * @param nextBoundary boundary for the next page, or {@code null} on the final page
     */
    public record KeysetPage(
            List<UpdateRequest> items,
            Map<Long, List<String>> scopes,
            Map<Long, List<String>> recordedServices,
            Map<Long, List<RunStep.Row>> steps,
            int offset,
            @Nullable Boundary nextBoundary) {

        public KeysetPage {
            items = List.copyOf(items);
            scopes = Map.copyOf(scopes);
            recordedServices = Map.copyOf(recordedServices);
            steps = Map.copyOf(steps);
        }
    }

    /** Thrown when a cursor's prefix fingerprint no longer matches the consistent database read. */
    public static final class StaleCursorException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public StaleCursorException(final String message) {
            super(message);
        }
    }
}
