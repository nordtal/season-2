package eu.nordtal.season.database.payment;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Filter and cursor parameters for reading one page of payment requests. */
public record PaymentsQuery(
        @Nullable String search,
        @Nullable PaymentRequestStatus status,
        boolean onlyOverdue,
        Sort sort,
        boolean descending,
        @Nullable String after,
        int limit) {

    /** The order of payment requests in the operator table. */
    public enum Sort {
        CREATED,
        DEADLINE,
        PAID,
        AMOUNT,
        DAYS;

        public static Sort parse(final @Nullable String value) {
            return value == null || value.isBlank()
                    ? CREATED
                    : valueOf(value.trim().toUpperCase(Locale.ROOT));
        }
    }

    public PaymentsQuery(
            final @Nullable String search,
            final @Nullable PaymentRequestStatus status,
            final boolean onlyOverdue,
            final @Nullable String after,
            final int limit) {
        this(search, status, onlyOverdue, Sort.CREATED, true, after, limit);
    }

    public PaymentsQuery {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive, got " + limit);
        }
    }
}
