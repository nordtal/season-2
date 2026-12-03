package eu.nordtal.season.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.pack.MemoryPublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import org.junit.jupiter.api.Test;

/** Checks reading the published packs from {@link PublishedPackStore}. */
class PackStateTest {

    private static final String URL =
            "https://github.com/nordtal/season-2/releases/download/v0.1.0/nordtal-resource-pack-0.1.0.zip";

    private final MemoryPublishedPackStore store = new MemoryPublishedPackStore();

    @Test
    void aHashMadeOnlyOfDigitsIsTextNotANumber() {
        store.publish(PublishedPackStore.Kind.MAIN, URL, "0000000000000000000000000000000000000000");

        assertEquals(
                "0000000000000000000000000000000000000000",
                PackState.read(store).sha1());
    }

    @Test
    void theOrdinaryCaseUrlAndSha1ComeBackAsTheyAreStored() {
        store.publish(PublishedPackStore.Kind.MAIN, URL, "6f1ed002ab5595859014ebf0951522d9d0f2ee34");

        final PackState state = PackState.read(store);

        assertTrue(state.present());
        assertEquals("6f1ed002ab5595859014ebf0951522d9d0f2ee34", state.sha1());
        assertEquals(URL, state.url());
    }

    @Test
    void nothingStoredIsAbsent() {
        final PackState state = PackState.read(store);

        assertFalse(state.present());
        assertNull(state.url());
        assertNull(state.sha1());
    }

    @Test
    void theMapPackAndTheLanguagePackAreReadApart() {
        store.publish(PublishedPackStore.Kind.MAIN, URL, "6f1ed002ab5595859014ebf0951522d9d0f2ee34");
        store.publish(
                PublishedPackStore.Kind.MAP,
                "https://pack.nordtal.eu/map.zip",
                "0123456789abcdef0123456789abcdef01234567");

        assertEquals(
                new PackState("https://pack.nordtal.eu/map.zip", "0123456789abcdef0123456789abcdef01234567"),
                PackState.readMap(store));
        assertEquals(
                "6f1ed002ab5595859014ebf0951522d9d0f2ee34",
                PackState.read(store).sha1());
    }

    @Test
    void noMapBuildIsAnAbsentMapPack() {
        store.publish(PublishedPackStore.Kind.MAIN, URL, "6f1ed002ab5595859014ebf0951522d9d0f2ee34");

        assertFalse(PackState.readMap(store).present());
    }
}
