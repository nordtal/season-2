package eu.nordtal.season.database.payment;

import org.jspecify.annotations.Nullable;

/** Filter and cursor parameters for reading one page of payment requests. */
public record PaymentsQuery(
        @Nullable String search,
        @Nullable PaymentRequestStatus status,
        boolean onlyOverdue,
        @Nullable String after,
        int limit) {

    public PaymentsQuery {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive, got " + limit);
        }
    }
}
