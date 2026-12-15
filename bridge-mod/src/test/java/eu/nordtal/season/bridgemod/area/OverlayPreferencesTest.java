package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OverlayPreferencesTest {

    @Test
    void missingFileReturnsEmptyCategories(@TempDir final Path dir) {
        assertTrue(OverlayPreferences.read(dir.resolve(OverlayPreferences.FILE)).isEmpty());
    }

    @Test
    void writtenCategoriesRoundTripThroughDisk(@TempDir final Path dir) throws IOException {
        final Path file = dir.resolve("nested").resolve(OverlayPreferences.FILE);
        final Set<OverlayCategory> saved = Set.of(OverlayCategory.SPAWN, OverlayCategory.DUELS);

        OverlayPreferences.write(file, saved);
        assertEquals(saved, OverlayPreferences.read(file));

        OverlayPreferences.write(file, Set.of());
        assertTrue(OverlayPreferences.read(file).isEmpty());
    }
}
