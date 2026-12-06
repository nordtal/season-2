package eu.nordtal.season.steward.pack;

import eu.nordtal.season.database.PackSaveReceipt;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Save attribution returned by a pack-affecting Steward write so the browser can match the resulting build attempt.
 *
 * @param saveXid PostgreSQL transaction id of the write
 * @param observedPublicationId main publication id visible inside that write transaction, or {@code null}
 * @param observedSha1 main publication SHA-1 visible inside that write transaction, or {@code null}
 */
public record PackWatch(
        String saveXid,
        @Nullable Long observedPublicationId,
        @Nullable String observedSha1) {

    public PackWatch {
        Objects.requireNonNull(saveXid, "saveXid");
    }

    /** Converts a database save receipt into its API wire shape. */
    public static PackWatch of(final PackSaveReceipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        return new PackWatch(receipt.saveXid(), receipt.observedPublicationId(), receipt.observedSha1());
    }
}
