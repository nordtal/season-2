package eu.nordtal.season.database.pack;

import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/** An in-memory {@link PublishedPackStore} for tests. */
public final class MemoryPublishedPackStore implements PublishedPackStore {

    private final AtomicLong ids = new AtomicLong();
    private final Map<Kind, PublishedPack> packs = new EnumMap<>(Kind.class);
    private final Map<Long, Publication> publications = new HashMap<>();

    @Override
    public synchronized Optional<PublishedPack> read(final Kind kind) {
        return Optional.ofNullable(packs.get(Objects.requireNonNull(kind, "kind")));
    }

    @Override
    public synchronized Map<Kind, PublishedPack> readAll() {
        return Map.copyOf(packs);
    }

    @Override
    public synchronized Optional<Publication> publication(final long id) {
        return Optional.ofNullable(publications.get(id));
    }

    @Override
    public synchronized boolean publish(final Kind kind, final String url, final String sha1) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(sha1, "sha1");
        final PublishedPack current = packs.get(kind);
        if (current != null && current.url().equals(url) && current.sha1().equals(sha1)) {
            return false;
        }
        recordPublication(kind, url, sha1, null, null, null, null, null);
        return true;
    }

    @Override
    public synchronized Publication publishMap(
            final String url, final String sha1, final @Nullable Long sizeBytes, final @Nullable Instant builtAt) {
        return recordPublication(Kind.MAP, url, sha1, sizeBytes, builtAt, null, null, null);
    }

    @Override
    public synchronized Publication publishMain(
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable String builderImage,
            final @Nullable Long attemptId,
            final @Nullable Long runId) {
        return recordPublication(Kind.MAIN, url, sha1, sizeBytes, builtAt, builderImage, attemptId, runId);
    }

    @Override
    public synchronized boolean restoreMainPublication(
            final long expectedPublicationId, final @Nullable Long previousPublicationId) {
        final PublishedPack current = packs.get(Kind.MAIN);
        if (current == null || current.publicationId() == null || current.publicationId() != expectedPublicationId) {
            return false;
        }
        if (previousPublicationId == null) {
            packs.remove(Kind.MAIN);
            return true;
        }
        final Publication previous = publications.get(previousPublicationId);
        if (previous == null || previous.kind() != Kind.MAIN) {
            return false;
        }
        packs.put(
                Kind.MAIN,
                new PublishedPack(
                        Kind.MAIN,
                        previous.id(),
                        previous.url(),
                        previous.sha1(),
                        Instant.now(),
                        previous.sizeBytes(),
                        previous.builtAt(),
                        previous.builderImage(),
                        previous.legacy()));
        return true;
    }

    private Publication recordPublication(
            final Kind kind,
            final String url,
            final String sha1,
            final @Nullable Long sizeBytes,
            final @Nullable Instant builtAt,
            final @Nullable String builderImage,
            final @Nullable Long attemptId,
            final @Nullable Long runId) {
        final PublishedPack existing = packs.get(kind);
        final Long previousId = existing == null ? null : existing.publicationId();
        final long id = ids.incrementAndGet();
        final Instant now = Instant.now();
        final Publication publication = new Publication(
                id, kind, url, sha1, sizeBytes, builtAt, attemptId, builderImage, runId, previousId, now, false);
        publications.put(id, publication);
        packs.put(kind, new PublishedPack(kind, id, url, sha1, now, sizeBytes, builtAt, builderImage, false));
        return publication;
    }
}
