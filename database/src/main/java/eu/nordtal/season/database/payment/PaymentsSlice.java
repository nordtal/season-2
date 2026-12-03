package eu.nordtal.season.database.payment;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** One cursor-paginated slice of payment requests together with filtered total count and full-table totals. */
public record PaymentsSlice(
        List<PaymentSummary> items, @Nullable String next, int total, PaymentTotals totals) {

    public PaymentsSlice {
        items = List.copyOf(items);
    }
}
