package eu.nordtal.season.stewardagent.apply;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.pack.MemoryPublishedPackStore;
import eu.nordtal.season.settings.PackState;
import org.junit.jupiter.api.Test;

/** Checks publishing main and map packs into {@code published_pack}. */
class PackWriterTest {

    private static final String URL =
            "https://github.com/nordtal/season-2/releases/download/v0.2.0/nordtal-resource-pack-0.2.0.zip";
    private static final String SHA1 = "6f1ed002ab5595859014ebf0951522d9d0f2ee34";

    private final MemoryPublishedPackStore store = new MemoryPublishedPackStore();

    @Test
    void bothValuesAreStored() {
        assertTrue(PackWriter.write(store, URL, SHA1));

        assertEquals(new PackState(URL, SHA1), PackState.read(store));
    }

    @Test
    void anUnchangedPackIsNotWrittenAgain() {
        assertTrue(PackWriter.write(store, URL, SHA1));
        assertFalse(PackWriter.write(store, URL, SHA1));
    }

    @Test
    void theMapPackIsWrittenBesideTheLanguagePackAndOnlyOnce() {
        final String map = "0123456789abcdef0123456789abcdef01234567";
        final String mapUrl = "https://pack.nordtal.eu/" + map + ".zip";
        PackWriter.write(store, URL, SHA1);

        assertTrue(PackWriter.writeMap(store, mapUrl, map));
        assertFalse(PackWriter.writeMap(store, mapUrl, map));

        assertEquals(new PackState(mapUrl, map), PackState.readMap(store));
        assertEquals(new PackState(URL, SHA1), PackState.read(store));
    }
}
