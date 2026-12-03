package eu.nordtal.season.database.payment;

/** Full-table counts and sums across all payment requests, independent of active filters or page size. */
public record PaymentTotals(
        int openCount, int overdueCount, int paidCount, long paidCents, long donationCents, long requestedCents) {}
