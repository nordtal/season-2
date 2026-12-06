package eu.nordtal.season.database;

import java.util.Objects;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/**
 * Save attribution returned by a pack-affecting Steward write within the same transaction.
 *
 * @param saveXid PostgreSQL transaction id of the write ({@code pg_current_xact_id()::text})
 * @param observedPublicationId main publication id visible inside that write transaction, or {@code null}
 * @param observedSha1 main publication SHA-1 visible inside that write transaction, or {@code null}
 */
public record PackSaveReceipt(
        String saveXid,
        @Nullable Long observedPublicationId,
        @Nullable String observedSha1) {

    public PackSaveReceipt {
        Objects.requireNonNull(saveXid, "saveXid");
    }

    /** Reads the current transaction id and visible main publication without acquiring extra locks. */
    public static PackSaveReceipt readWithin(final Handle handle) {
        return handle.createQuery("""
                        SELECT pg_current_xact_id()::text AS save_xid,
                               (SELECT publication_id FROM published_pack WHERE kind = 'MAIN') AS publication_id,
                               (SELECT sha1 FROM published_pack WHERE kind = 'MAIN') AS sha1""")
                .map((rows, ctx) -> {
                    final long pubId = rows.getLong("publication_id");
                    final @Nullable Long observedPub = rows.wasNull() ? null : pubId;
                    return new PackSaveReceipt(rows.getString("save_xid"), observedPub, rows.getString("sha1"));
                })
                .one();
    }
}
