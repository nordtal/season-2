package eu.nordtal.season.proxy.pack;

import eu.nordtal.season.database.pack.PublishedPackStore;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The two packs the proxy offers: the pack of the player's language, and the map pack that every language shares. */
public enum PackKind {
    LANGUAGE(PublishedPackStore.Kind.MAIN),
    MAP(PublishedPackStore.Kind.MAP);

    private final PublishedPackStore.Kind stored;

    PackKind(final PublishedPackStore.Kind stored) {
        this.stored = stored;
    }

    /** Returns the published pack row for this kind, or {@code null} when none is published. */
    public PublishedPackStore.@Nullable PublishedPack of(
            final Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> packs) {
        return packs.get(stored);
    }

    /** Returns the download URL published for this pack, empty when unpublished. */
    public String url(final Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> packs) {
        final PublishedPackStore.PublishedPack pack = of(packs);
        return pack == null ? "" : pack.url();
    }

    /** Returns the SHA-1 published for this pack, empty when unpublished. */
    public String sha1(final Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> packs) {
        final PublishedPackStore.PublishedPack pack = of(packs);
        return pack == null ? "" : pack.sha1();
    }

    /** Returns whether a published pack exists for this kind, so the proxy offers it. */
    public boolean named(final Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> packs) {
        return !sha1(packs).isBlank();
    }
}
