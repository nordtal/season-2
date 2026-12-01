package eu.nordtal.season.stewardagent.apply;

import eu.nordtal.season.database.pack.PublishedPackStore;

/**
 * Publishes the active resource packs (main and map) into {@code published_pack}.
 *
 * The agent writes the main pack after each pack build and the map pack after each nightly map build.
 */
public final class PackWriter {

    private PackWriter() {}

    /**
     * Publishes the main pack, which the proxy offers at once to every player in its waiting room.
     *
     * @return {@code true} if it changed, {@code false} if {@code published_pack} already held this
     */
    public static boolean write(final PublishedPackStore store, final String url, final String sha1) {
        return store.publish(PublishedPackStore.Kind.MAIN, url, sha1);
    }

    /**
     * Publishes the map pack, which the proxy offers beside the language pack to every player who joins next.
     *
     * @return {@code true} if it changed, {@code false} if {@code published_pack} already held this
     */
    public static boolean writeMap(final PublishedPackStore store, final String url, final String sha1) {
        return store.publish(PublishedPackStore.Kind.MAP, url, sha1);
    }
}
