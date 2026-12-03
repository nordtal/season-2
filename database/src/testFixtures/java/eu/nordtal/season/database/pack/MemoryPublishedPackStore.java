package eu.nordtal.season.database.pack;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** An in-memory {@link PublishedPackStore} for tests. */
public final class MemoryPublishedPackStore implements PublishedPackStore {

    private final Map<Kind, PublishedPack> packs = new EnumMap<>(Kind.class);

    @Override
    public synchronized Optional<PublishedPack> read(final Kind kind) {
        return Optional.ofNullable(packs.get(Objects.requireNonNull(kind, "kind")));
    }

    @Override
    public synchronized Map<Kind, PublishedPack> readAll() {
        return Map.copyOf(packs);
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
        packs.put(kind, new PublishedPack(kind, url, sha1, Instant.now()));
        return true;
    }
}
