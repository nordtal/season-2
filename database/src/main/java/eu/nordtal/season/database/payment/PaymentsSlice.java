package eu.nordtal.season.database.payment;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** One cursor-paginated slice of payment requests together with full-table totals. */
public record PaymentsSlice(
        List<PaymentSummary> items, @Nullable String next, PaymentTotals totals) {

    public PaymentsSlice {
        items = List.copyOf(items);
    }
}
