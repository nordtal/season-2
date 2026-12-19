package eu.nordtal.season.packbuilder.map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.Platform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapPackTest {

    @TempDir
    Path tiles;

    /** Writes a level-1 tile whose block at x and z has {@code colour} and {@code height}. */
    private void tile(final int tx, final int tz, final IntBinaryOperator colour, final IntBinaryOperator height)
            throws IOException {
        final BufferedImage image =
                new BufferedImage(MapRender.TILE + 1, MapRender.META + MapRender.TILE + 1, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < MapRender.TILE; z++) {
            for (int x = 0; x < MapRender.TILE; x++) {
                image.setRGB(x, z, colour.applyAsInt(x, z));
                final int stored = height.applyAsInt(x, z) & 0xFFFF;
                image.setRGB(x, MapRender.META + z, 0xFF000000 | 15 << 16 | stored);
            }
        }
        final Path file = tiles.resolve("1").resolve(MapRender.path("x", tx)).resolve(MapRender.path("z", tz) + ".png");
        Files.createDirectories(file.getParent());
        ImageIO.write(image, "png", file.toFile());
    }

    @Test
    void theWholePlayAreaGivesImagesForAllFiveScales() throws IOException {
        final Map<Integer, BufferedImage> images = MapRender.draw(tiles, MapArea.PLAY, MapPack.SCALES);

        assertEquals(List.of(4, 8, 16, 32, 64), List.copyOf(images.keySet()));
        assertEquals(2496, images.get(4).getWidth());
        assertEquals(2496, images.get(4).getHeight());
        assertEquals(1248, images.get(8).getWidth());
        assertEquals(624, images.get(16).getWidth());
        assertEquals(312, images.get(32).getWidth());
        assertEquals(156, images.get(64).getWidth());
    }

    @Test
    void everySheetOfAllFiveScalesIsInThePackFourTimesLowerEachRow() throws IOException {
        final Map<String, byte[]> files = MapPack.files(MapRender.draw(tiles, MapArea.PLAY, MapPack.SCALES));

        assertEquals(6 * 6, textures(files, 4));
        assertEquals(3 * 3, textures(files, 8));
        assertEquals(2 * 2, textures(files, 16));
        assertEquals(1, textures(files, 32));
        assertEquals(1, textures(files, 64));
        final String font = text(files, "assets/nordtal/font/terrain_v7_8.json");
        assertEquals(3 * 3 * MapPack.ROWS, count(font, "\"type\":\"bitmap\""));
        assertTrue(font.contains("\"ascent\":-92"), font.substring(0, 300));
        final String closeFont = text(files, "assets/nordtal/font/terrain_v7_4.json");
        assertEquals(6 * 6 * MapPack.ROWS, count(closeFont, "\"type\":\"bitmap\""));
        final String worldFont = text(files, "assets/nordtal/font/terrain_v7_64.json");
        assertTrue(worldFont.contains("\"ascent\":-8,"), worldFont.substring(0, 300));
    }

    @Test
    void everyFontAdvancesItsSpaceGlyphsSoATileAndItsBackMatchTwoMissingGlyphs() throws IOException {
        final Map<String, byte[]> files = MapPack.files(MapRender.draw(tiles, MapArea.PLAY, MapPack.SCALES));

        for (final int scale : MapPack.SCALES) {
            final String font = text(files, "assets/nordtal/font/terrain_v7_" + scale + ".json");
            assertTrue(font.startsWith("{\"providers\":[{\"type\":\"space\""), font.substring(0, 120));
            assertTrue(font.contains("\"" + Character.toString(MapPack.BACK) + "\":-17"), font.substring(0, 120));
        }
        assertEquals(2048 + 6, MapPack.HIDE_ADVANCE);
        assertEquals(6 - 2048, MapPack.SHOW_ADVANCE);
        assertEquals(0xF8000, MapPack.HIDE);
    }

    @Test
    void aPixelNoBlockCoversIsOpaqueSoEveryGlyphAdvancesItsFullWidth() throws IOException {
        final Map<String, byte[]> files = MapPack.files(MapRender.draw(tiles, MapArea.PLAY, MapPack.SCALES));

        final BufferedImage corner =
                ImageIO.read(new ByteArrayInputStream(files.get("assets/nordtal/textures/map/8/2_2.png")));
        assertEquals(13 * MapPack.GLYPH, corner.getWidth());
        assertEquals(MapPack.EMPTY, corner.getRGB(0, 0));
        final BufferedImage padded =
                ImageIO.read(new ByteArrayInputStream(files.get("assets/nordtal/textures/map/16/1_1.png")));
        assertEquals(MapPack.EMPTY, padded.getRGB(padded.getWidth() - 1, padded.getHeight() - 1));
    }

    @Test
    void aPixelAveragesTheColourOfItsBlocks() throws IOException {
        tile(0, 0, (x, z) -> (x + z) % 2 == 0 ? 0xFF000000 | 200 << 16 : 0xFF000000 | 100 << 8, (x, z) -> 64);

        final BufferedImage image =
                MapRender.draw(tiles, new MapArea(0, 0, 64), List.of(8)).get(8);

        assertEquals(8, image.getWidth());
        assertEquals(0xFF000000 | 100 << 16 | 50 << 8, image.getRGB(3, 3));
    }

    @Test
    void aSlopeRisingToTheSouthEastIsLitAndOneFallingIsShaded() throws IOException {
        tile(0, 0, (x, z) -> 0xFF808080, (x, z) -> x < 32 ? 64 : x < 48 ? 64 + (x - 32) : 80 - (x - 48));

        final BufferedImage image =
                MapRender.draw(tiles, new MapArea(0, 0, 64), List.of(8)).get(8);

        assertEquals(0x80, image.getRGB(1, 1) & 0xFF);
        assertTrue((image.getRGB(5, 1) & 0xFF) > 0x80);
        assertTrue((image.getRGB(7, 1) & 0xFF) < 0x80);
    }

    @Test
    void blocksWithoutATileOrWithoutColourStayTransparent() throws IOException {
        tile(0, 0, (x, z) -> z < 8 ? 0 : 0xFF336699, (x, z) -> 64);

        final BufferedImage image =
                MapRender.draw(tiles, new MapArea(0, 0, 512), List.of(8)).get(8);

        assertEquals(0, image.getRGB(0, 0) >>> 24);
        assertEquals(0xFF336699, image.getRGB(0, 1));
        assertEquals(0, image.getRGB(63, 63) >>> 24);
    }

    @Test
    void aTileThatIsNotBlueMapsLowResolutionTileIsRefused() throws IOException {
        final Path file = tiles.resolve("1/x0/z0.png");
        Files.createDirectories(file.getParent());
        ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", file.toFile());

        assertThrows(IOException.class, () -> MapRender.draw(tiles, new MapArea(0, 0, 64), List.of(8)));
    }

    @Test
    void aScaleThatDoesNotDivideTheAreaOrIsNotPositiveIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> MapRender.draw(tiles, new MapArea(0, 0, 65), List.of(8)));
        assertThrows(IllegalArgumentException.class, () -> MapRender.draw(tiles, new MapArea(0, 0, 64), List.of(0)));
        assertThrows(IllegalArgumentException.class, () -> MapRender.draw(tiles, new MapArea(0, 0, 64), List.of(-4)));
        assertThrows(IllegalArgumentException.class, () -> MapRender.draw(tiles, new MapArea(0, 0, 0), List.of(8)));
    }

    @Test
    void theSameTilesGiveTheSameZip() throws IOException {
        tile(0, 0, (x, z) -> 0xFF000000 | x << 8 | z % 256, (x, z) -> z / 4);
        tile(19, 19, (x, z) -> 0xFF00AA00, (x, z) -> -3);

        final byte[] first = MapPack.build(tiles);

        assertArrayEquals(first, MapPack.build(tiles));
        tile(19, 19, (x, z) -> 0xFF00AB00, (x, z) -> -3);
        assertFalse(Arrays.equals(first, MapPack.build(tiles)));
    }

    @Test
    void thePackTakesThePlatformsFormat() throws IOException {
        final String mcmeta = text(MapPack.files(Map.of()), "pack.mcmeta");

        assertTrue(mcmeta.contains("\"min_format\":" + Platform.PACK_FORMAT));
        assertTrue(mcmeta.contains("\"max_format\":" + Platform.PACK_FORMAT));
    }

    @Test
    void glyphsAreNumberedRowByRowFromTheNorthWest() {
        assertEquals(0xF0000, MapPack.codepoint(10, 0, 0));
        assertEquals(0xF0009, MapPack.codepoint(10, 9, 0));
        assertEquals(0xF000A, MapPack.codepoint(10, 0, 1));
    }

    @Test
    void aTileFolderHasOneLevelForEachDigit() {
        assertEquals("x1/9", MapRender.path("x", 19));
        assertEquals("z0", MapRender.path("z", 0));
        assertEquals("x-1/2", MapRender.path("x", -12));
        assertEquals(
                java.util.Optional.of(new MapRender.TileCoord(19, 0)), MapRender.parseTilePath(Path.of("x1/9/z0.png")));
        assertEquals(
                java.util.Optional.of(new MapRender.TileCoord(-12, 3)),
                MapRender.parseTilePath(Path.of("x-1/2/z3.png")));
        assertEquals(java.util.Optional.empty(), MapRender.parseTilePath(Path.of("x01/z0.png")));
    }

    @Test
    void colourPlaneExtractionWrites500By500AndDetectsPlayAreaCoverage() throws IOException {
        tile(19, 0, (x, z) -> x < 484 ? 0xFF228833 : 0, (x, z) -> 64);
        final Path nativeTile = tiles.resolve("1/x1/9/z0.png");
        final Path colourOut = tiles.resolve("colour/1/19/0.png");

        assertTrue(MapRender.extractColourPlane(nativeTile, colourOut, 19, 0, MapArea.PLAY));

        final BufferedImage plane = ImageIO.read(colourOut.toFile());
        assertEquals(MapRender.TILE, plane.getWidth());
        assertEquals(MapRender.TILE, plane.getHeight());
        assertEquals(0xFF228833, plane.getRGB(0, 0));
        assertEquals(0, plane.getRGB(499, 0) >>> 24);

        tile(20, 0, (x, z) -> 0xFF228833, (x, z) -> 64);
        final Path outOfPlay = tiles.resolve("1/x2/0/z0.png");
        assertFalse(MapRender.extractColourPlane(outOfPlay, tiles.resolve("colour/1/20/0.png"), 20, 0, MapArea.PLAY));
    }

    @Test
    void aHeightReadsGreenAndBlueAsOneNumberBelowZeroFromHalfway() {
        assertEquals(258, MapRender.height(0xFF0F0102));
        assertEquals(-2, MapRender.height(0xFF0FFFFD));
    }

    private static long textures(final Map<String, byte[]> files, final int scale) {
        return files.keySet().stream()
                .filter(path -> path.startsWith("assets/nordtal/textures/map/" + scale + "/"))
                .count();
    }

    private static String text(final Map<String, byte[]> files, final String path) {
        return new String(files.get(path), StandardCharsets.UTF_8);
    }

    private static int count(final String text, final String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }
}
