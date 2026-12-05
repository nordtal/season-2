package eu.nordtal.season.database.payment;

import java.util.UUID;

/** The terms shown before the buyer authorizes a payment request. */
public record PaymentOffer(UUID id, int days, int priceCents, int donationCents, boolean donating, int revision) {

    public int donation() {
        return donating ? donationCents : 0;
    }

    public int total() {
        return Math.addExact(priceCents, donation());
    }
}
