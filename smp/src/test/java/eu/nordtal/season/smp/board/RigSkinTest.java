package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bukkit.Color;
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

    @Test
    void skinDownloadRejectsAddressesOutsideMojangsTextureHost() {
        assertEquals(
                Optional.of(URI.create("https://textures.minecraft.net/texture/abc123")),
                RigSkins.source("http://textures.minecraft.net/texture/abc123"));
        assertEquals(Optional.empty(), RigSkins.source("https://example.com/texture/abc123"));
        assertEquals(Optional.empty(), RigSkins.source("https://textures.minecraft.net/texture/abc123?x=1"));
        assertEquals(Optional.empty(), RigSkins.source("not a uri"));
    }

    @Test
    void skinImageBlendsOuterLayerMirrorsLegacyLimbsAndRejectsWrongSizes() {
        assertTrue(RigSkinImage.of(new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB))
                .isEmpty());
        final BufferedImage modern = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        // Chest front top-left inner pixel is at (20, 20), outer jacket at (20, 36).
        modern.setRGB(20, 20, 0xFF102030);
        modern.setRGB(20, 36, 0x80F06010);
        // Chin pixel for the neck.
        modern.setRGB(RigBody.NECK_U, RigBody.NECK_V, 0xFF445566);
        final RigSkinImage skin = RigSkinImage.of(modern).orElseThrow();
        final List<Color> chest = skin.colors("chest", false);
        assertEquals(RigBody.faces(8, 8, 4).size(), chest.size());
        assertEquals(Color.fromRGB(0x80, 0x40, 0x20), chest.get(0));
        final List<Color> neck = skin.colors(RigBody.NECK, false);
        assertEquals(6, neck.size());
        assertEquals(Color.fromRGB(0x44, 0x55, 0x66), neck.get(0));

        // Legacy 64x32 skin mirrors right leg front (4..7, 20..31) onto left leg front (20..23, 52..63).
        final BufferedImage legacy = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
        legacy.setRGB(4, 20, 0xFFAABBCC);
        final RigSkinImage mirrored = RigSkinImage.of(legacy).orElseThrow();
        final List<Color> leftThigh = mirrored.colors("thigh_l", false);
        // Left thigh front row 0 has 4 columns; x=4 mirrors to x=23 (column 3).
        assertEquals(Color.fromRGB(0xAA, 0xBB, 0xCC), leftThigh.get(3));

        // Default skins are bundled in the jar for both slim and wide UUIDs.
        assertEquals(
                RigBody.faces(3, 6, 4).size(),
                RigSkinImage.byDefault(new UUID(0L, 0L)).colors("uarm_r", true).size());
        assertEquals(
                RigBody.faces(4, 6, 4).size(),
                RigSkinImage.byDefault(new UUID(0L, 9L)).colors("uarm_r", false).size());
    }
}
