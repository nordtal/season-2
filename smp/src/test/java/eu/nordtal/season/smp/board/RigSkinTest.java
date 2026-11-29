package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class RigSkinTest {

    @Test
    void anAccountWithoutASkinTakesTheArmShapeOfItsDefaultSkin() {
        // The client picks one of 18 default skins by the hash of the UUID, and the first nine have slim arms.
        assertTrue(RigSkin.slimByDefault(new UUID(0L, 0L)));
        assertTrue(RigSkin.slimByDefault(new UUID(0L, 8L)));
        assertFalse(RigSkin.slimByDefault(new UUID(0L, 9L)));
        assertFalse(RigSkin.slimByDefault(new UUID(0L, 17L)));
        assertTrue(RigSkin.slimByDefault(new UUID(0L, 18L)));
        assertFalse(RigSkin.slimByDefault(new UUID(0L, 0x80000000L)), "a negative hash still names a skin");
    }

    @Test
    void aCapeIsNamedByItsTextureHashAndAnUnknownDesignShowsNone() throws Exception {
        assertEquals(RigSkin.NO_CAPE, RigSkin.capeModel(null));
        assertEquals(
                "2340c0e03dd24a11",
                RigSkin.capeModel(URI.create(
                                "http://textures.minecraft.net/texture/2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933")
                        .toURL()));
        assertEquals(
                RigSkin.NO_CAPE,
                RigSkin.capeModel(URI.create("http://textures.minecraft.net/texture/0000000000000000aa")
                        .toURL()));
    }

    @Test
    void thePackHoldsAModelForEveryCapeTheFiguresName() throws IOException {
        final Path capes = RepositoryRoot.resolve("resource-pack/src/assets/nordtal/items/rig/cape");
        try (Stream<Path> files = Files.list(capes)) {
            final Set<String> models = files.map(
                            file -> file.getFileName().toString().replace(".json", ""))
                    .collect(Collectors.toSet());
            assertTrue(models.remove(RigSkin.NO_CAPE));
            assertEquals(RigSkin.CAPES, models);
        }
    }
}
