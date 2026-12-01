package eu.nordtal.season.settings;

import eu.nordtal.season.database.pack.PublishedPackStore;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A published resource pack (main or map) from {@code published_pack}.
 * An update run or pack build sets the main pack, the nightly map build sets the map pack.
 */
public record PackState(@Nullable String url, @Nullable String sha1) {

    /** Returns whether a pack is set. The hash decides, because the client is held to it. */
    public boolean present() {
        return sha1 != null && !sha1.isBlank();
    }

    public static PackState read(final PublishedPackStore store) {
        return from(store.read(PublishedPackStore.Kind.MAIN));
    }

    /** Returns the map pack the proxy offers beside the language pack. */
    public static PackState readMap(final PublishedPackStore store) {
        return from(store.read(PublishedPackStore.Kind.MAP));
    }

    /** Returns a {@link PackState} from an optional published pack row. */
    public static PackState from(final Optional<PublishedPackStore.PublishedPack> pack) {
        return pack.map(found -> new PackState(found.url(), found.sha1())).orElseGet(() -> new PackState(null, null));
    }
}
