package eu.nordtal.season.database.pack;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;

/** Stores the active resource packs (main and map) published by steward-agent. */
public interface PublishedPackStore {

    /** Which published pack a row holds. */
    enum Kind {
        MAIN,
        MAP
    }

    /** One published pack with its download URL, 40-character SHA-1 and update timestamp. */
    record PublishedPack(Kind kind, String url, String sha1, Instant updated) {}

    /** Returns a store that borrows {@code dataSource}. */
    static PublishedPackStore using(final DataSource dataSource) {
        return new JdbiPublishedPackStore(dataSource);
    }

    /** Returns the published pack of {@code kind}, empty when none has been published yet. */
    Optional<PublishedPack> read(Kind kind);

    /** Returns all published packs keyed by their kind. */
    Map<Kind, PublishedPack> readAll();

    /**
     * Publishes {@code url} and {@code sha1} for {@code kind} if changed, notifying {@code nordtal_pack_build}.
     *
     * @return {@code true} if the row was inserted or changed
     */
    boolean publish(Kind kind, String url, String sha1);
}
