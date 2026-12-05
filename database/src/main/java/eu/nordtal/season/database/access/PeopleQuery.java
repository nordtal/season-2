package eu.nordtal.season.database.access;

import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Filter, sort and cursor parameters for reading one page of the roster.
 *
 * @param search case-insensitive substring matched against Discord and Minecraft names and IDs
 * @param linked {@code true} for linked accounts only, {@code false} for unlinked only, {@code null} for both
 */
public record PeopleQuery(
        @Nullable String search,
        AccessFilter access,
        boolean onlyAdmins,
        boolean onlySupporters,
        @Nullable Boolean linked,
        Sort sort,
        boolean descending,
        @Nullable String after,
        int limit) {

    public PeopleQuery {
        Objects.requireNonNull(sort, "sort");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive, got " + limit);
        }
    }

    /** Which current access states a roster query includes. */
    public enum AccessFilter {
        ALL,
        ACTIVE,
        ACTIVE_OR_SCHEDULED,
        SCHEDULED,
        REVOKED_OR_EXPIRED,
        NONE
    }

    /** The sortable columns of the Users table. */
    public enum Sort {
        SEEN,
        ACCESS,
        PLAYTIME,
        AURA,
        SPINS;

        /** Parses a query parameter name into a sort column, defaulting to {@link #SEEN}. */
        public static Sort parse(final @Nullable String raw) {
            if (raw == null || raw.isBlank()) {
                return SEEN;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "seen" -> SEEN;
                case "access" -> ACCESS;
                case "playtime" -> PLAYTIME;
                case "aura" -> AURA;
                case "spins" -> SPINS;
                default -> throw new IllegalArgumentException("unknown sort: " + raw);
            };
        }
    }
}
