package eu.nordtal.season.database.pack;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/** Stores the active resource packs (main and map) and immutable publication lineage published by steward-agent. */
public interface PublishedPackStore {

    /** Which published pack a row holds. */
    enum Kind {
        MAIN,
        MAP
    }

    /**
     * One currently published pack with its download URL, 40-character SHA-1 and proven provenance metadata.
     *
     * @param publicationId immutable {@code pack_publication.id} for this publication, or null in legacy test doubles
     * @param sizeBytes proven zip size in bytes, or null when metadata is unavailable
     * @param builtAt proven build completion time, or null when metadata is unavailable
     * @param builderImage proven builder image tag or digest, or null when unavailable
     * @param legacy whether this publication predates atomic provenance recording
     */
    record PublishedPack(
            Kind kind,
            @Nullable Long publicationId,
            String url,
            String sha1,
            Instant updated,
            @Nullable Long sizeBytes,
            @Nullable Instant builtAt,
            @Nullable String builderImage,
            boolean legacy) {

        public PublishedPack(final Kind kind, final String url, final String sha1, final Instant updated) {
            this(kind, null, url, sha1, updated, null, null, null, false);
        }
    }

    /** Immutable record of a single main or map publication, including rollback lineage. */
    record Publication(
            long id,
            Kind kind,
            String url,
            String sha1,
            @Nullable Long sizeBytes,
            @Nullable Instant builtAt,
            @Nullable Long attemptId,
            @Nullable String builderImage,
            @Nullable Long runId,
            @Nullable Long previousId,
            Instant publishedAt,
            boolean legacy) {}

    /** Returns a store that borrows {@code dataSource}. */
    static PublishedPackStore using(final DataSource dataSource) {
        return new JdbiPublishedPackStore(dataSource);
    }

    /** Returns the published pack of {@code kind}, empty when none has been published yet. */
    Optional<PublishedPack> read(Kind kind);

    /** Returns all published packs keyed by their kind. */
    Map<Kind, PublishedPack> readAll();

    /** Returns one immutable publication record by id. */
    default Optional<Publication> publication(final long id) {
        return Optional.empty();
    }

    /**
     * Publishes {@code url} and {@code sha1} for {@code kind} if changed, notifying {@code nordtal_pack_build}.
     *
     * @return {@code true} if the row was inserted or changed
     */
    boolean publish(Kind kind, String url, String sha1);

    /** Publishes a map pack publication with optional size and build time, notifying {@code nordtal_pack_build}. */
    default Publication publishMap(
            final String url, final String sha1, final @Nullable Long sizeBytes, final @Nullable Instant builtAt) {
        publish(Kind.MAP, url, sha1);
        final PublishedPack pack = read(Kind.MAP).orElseThrow();
        return new Publication(
                pack.publicationId() == null ? 0L : pack.publicationId(),
                Kind.MAP,
                pack.url(),
                pack.sha1(),
                sizeBytes,
                builtAt,
                null,
                null,
                null,
                null,
                pack.updated(),
                false);
    }

    /**
     * Publishes a main pack publication with explicit provenance and run lineage.
     *
     * @return the newly created immutable publication record
     */
    default Publication publishMain(
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable String builderImage,
            final @Nullable Long attemptId,
            final @Nullable Long runId) {
        publish(Kind.MAIN, url, sha1);
        final PublishedPack pack = read(Kind.MAIN).orElseThrow();
        return new Publication(
                pack.publicationId() == null ? 0L : pack.publicationId(),
                Kind.MAIN,
                pack.url(),
                pack.sha1(),
                sizeBytes,
                builtAt,
                attemptId,
                builderImage,
                runId,
                null,
                pack.updated(),
                false);
    }

    /**
     * Restores the main pack to {@code previousPublicationId} only if {@code expectedPublicationId} is still active.
     * An intervening publication survives even when its SHA-1 repeats.
     *
     * @return {@code true} if the compare matched and the restore ran
     */
    default boolean restoreMainPublication(
            final long expectedPublicationId, final @Nullable Long previousPublicationId) {
        return false;
    }
}
