package eu.nordtal.season.smp.rail;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.RepositoryRoot;
import eu.nordtal.season.packbuilder.map.MapPack;
import eu.nordtal.season.packrendering.FontFile;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.ui.Advances;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;

class RideTerrainTest {

    private static final int TERRAIN = 0xFF329C4B;

    /** How far the 26.3 client advances a glyph of a font it lacks. */
    private static final int CLIENT_MISSING_ADVANCE = 6;

    private static final List<String> FRAME = List.of(
            Glyphs.UI_MAP_BG_LEFT, Glyphs.UI_MAP_BG_RIGHT, Glyphs.UI_MAP_BORDER_LEFT, Glyphs.UI_MAP_BORDER_RIGHT);

    private record Glyph(int x, JsonObject provider, BufferedImage image) {}

    @Test
    void terrainCoversTheTopInteriorRowAndStaysOutOfTheFooterAtAllFiveZooms() throws IOException {
        for (final int scale : MapPack.SCALES) {
            final RideMapView.Viewport view = new RideMapView.Viewport(scale, 0, 0);
            final RailPos origin = new RailPos(400, 64, 400);
            final UUID destination = new UUID(0, 1);
            final RideDialog.Context context = new RideDialog.Context(
                    new RailGraph(List.of(origin), List.of(), List.of()),
                    origin,
                    List.of(),
                    Set.of(),
                    List.of(new RideList.Stop(destination, "Harbour", 0, false)),
                    "Spawn");
            final Component body = RideDialog.buildMapCanvas(
                            RideDialogTest.rideDocument(),
                            context,
                            RideDialog.State.initial().withViewport(view),
                            RideDialogTest.fakeSend(),
                            RideDialogTest.NOOP)
                    .build(DialogTitle.of(DialogPanel.RIDE_161));

            final BufferedImage content = composite(body, view.mapFont(), MapPack.files(Map.of(scale, terrain(scale))));
            final int startX = 1 + view.offsetX();
            final int startY = 1 + view.offsetY();
            final int width = Math.min(RideMapView.VIEW_WIDTH, RideMapView.PLAY_SIZE / scale);
            final int height = Math.min(RideMapView.VIEW_HEIGHT, RideMapView.PLAY_SIZE / scale);
            assertAll(
                    () -> assertTerrainBounds(content, startX, startY, width, height, scale),
                    () -> assertFooterGap(content, scale));
        }
    }

    @Test
    void withoutTheMapPackTheFrameKeepsItsPlaceAndTheMissingGlyphsStayLeftOfTheBody() {
        final RideMapView.Viewport view = new RideMapView.Viewport(8, 3, 2);
        final RailPos origin = new RailPos(400, 64, 400);
        final RideDialog.Context context = new RideDialog.Context(
                new RailGraph(List.of(origin), List.of(), List.of()),
                origin,
                List.of(),
                Set.of(),
                List.of(new RideList.Stop(new UUID(0, 1), "Harbour", 0, false)),
                "Spawn");
        final Component body = RideDialog.buildMapCanvas(
                        RideDialogTest.rideDocument(),
                        context,
                        RideDialog.State.initial().withViewport(view),
                        RideDialogTest.fakeSend(),
                        RideDialogTest.NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));

        final List<int[]> withPack = new ArrayList<>();
        place(body, view.mapFont(), code -> MapPack.SPACES.getOrDefault(code, MapPack.GLYPH + 1), withPack, new int[1]);
        final List<int[]> without = new ArrayList<>();
        place(body, view.mapFont(), code -> CLIENT_MISSING_ADVANCE, without, new int[1]);

        final List<String> framed = frame(withPack);
        assertEquals(4, framed.size(), "the frame's background and border");
        assertEquals(framed, frame(without), "frame positions without the map pack");
        final int frameX =
                withPack.stream().filter(glyph -> glyph[2] == 0).findFirst().orElseThrow()[1];
        final List<int[]> missing =
                without.stream().filter(glyph -> glyph[2] == 1).toList();
        assertEquals(RideMapView.TILE_ROWS * RideMapView.TILE_COLUMNS * 2 + 2, missing.size());
        for (final int[] glyph : missing) {
            assertTrue(
                    glyph[1] + CLIENT_MISSING_ADVANCE <= frameX - RideDialog.WIDTH,
                    "missing glyph " + Integer.toHexString(glyph[0]) + " at " + glyph[1] + ", frame at " + frameX);
        }
    }

    private static List<String> frame(final List<int[]> glyphs) {
        return glyphs.stream()
                .filter(glyph -> glyph[2] == 0)
                .map(glyph -> Integer.toHexString(glyph[0]) + "@" + glyph[1])
                .toList();
    }

    /** Collects {codepoint, x, terrain 1 or frame 0} for the terrain glyphs and frame art of row 0. */
    private static boolean place(
            final Component component,
            final String terrainFont,
            final IntUnaryOperator terrainAdvance,
            final List<int[]> glyphs,
            final int[] cursor) {
        if (component instanceof final TextComponent text && !text.content().isEmpty()) {
            if (text.content().contains("\n")) {
                return false;
            }
            final String font = text.font() == null ? "" : text.font().asString();
            for (final int code : text.content().codePoints().toArray()) {
                final String character = Character.toString(code);
                if (font.equals(terrainFont)) {
                    glyphs.add(new int[] {code, cursor[0], 1});
                    cursor[0] += terrainAdvance.applyAsInt(code);
                } else {
                    if (FRAME.contains(character)) {
                        glyphs.add(new int[] {code, cursor[0], 0});
                    }
                    cursor[0] += Advances.of(text.content(character).children(List.of()));
                }
            }
        }
        for (final Component child : component.children()) {
            if (!place(child, terrainFont, terrainAdvance, glyphs, cursor)) {
                return false;
            }
        }
        return true;
    }

    private static BufferedImage terrain(final int scale) {
        final int size = RideMapView.PLAY_SIZE / scale;
        final BufferedImage terrain = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        final int w = Math.min(size, RideMapView.VIEW_WIDTH);
        final int h = Math.min(size, RideMapView.VIEW_HEIGHT);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                terrain.setRGB(x, y, TERRAIN);
            }
        }
        return terrain;
    }

    private static void assertTerrainBounds(
            final BufferedImage content,
            final int startX,
            final int startY,
            final int width,
            final int height,
            final int scale) {
        for (int x = startX; x < startX + width; x++) {
            assertEquals(TERRAIN, content.getRGB(x, startY), "top terrain row at " + x + ", scale " + scale);
            assertEquals(
                    TERRAIN, content.getRGB(x, startY + height - 1), "bottom terrain row at " + x + ", scale " + scale);
            if (startY > 1) {
                assertEquals(0xFF2B2B2B, content.getRGB(x, 1), "centred top margin at " + x + ", scale " + scale);
            }
        }
    }

    private static void assertFooterGap(final BufferedImage content, final int scale) {
        for (int y = RideDialog.MAP_OUTER_H; y < RideDialog.CONTROLS_Y; y++) {
            for (int x = 0; x < RideDialog.MAP_OUTER_W; x++) {
                assertEquals(0, content.getRGB(x, y), "footer gap at " + x + ", " + y + ", scale " + scale);
            }
        }
    }

    private static BufferedImage composite(
            final Component body, final String terrainFont, final Map<String, byte[]> pack) throws IOException {
        final String path = "assets/" + fontPath(terrainFont);
        final JsonObject tiles = JsonParser.parseString(new String(pack.get(path), StandardCharsets.UTF_8))
                .getAsJsonObject();
        final List<Glyph> glyphs = new ArrayList<>();
        readRow(body, terrainFont, tiles, pack, glyphs, new int[] {0});
        final Glyph frame = glyphs.getFirst();
        final int frameAscent = frame.provider().get("ascent").getAsInt();
        final BufferedImage content =
                new BufferedImage(RideDialog.WIDTH, RideDialog.CONTROLS_Y + 17, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D canvas = content.createGraphics();
        try {
            for (final Glyph glyph : glyphs) {
                final int y = frameAscent - glyph.provider().get("ascent").getAsInt();
                canvas.drawImage(glyph.image(), glyph.x() - frame.x(), y, null);
            }
        } finally {
            canvas.dispose();
        }
        return content;
    }

    private static boolean readRow(
            final Component component,
            final String terrainFont,
            final JsonObject tiles,
            final Map<String, byte[]> pack,
            final List<Glyph> glyphs,
            final int[] cursor)
            throws IOException {
        if (component instanceof final TextComponent text && !text.content().isEmpty()) {
            if (text.content().contains("\n")) {
                return false;
            }
            final String font = text.font() == null ? "" : text.font().asString();
            if (font.equals(terrainFont)) {
                for (final int code : text.content().codePoints().toArray()) {
                    final JsonObject spaces = spaceProvider(tiles).getAsJsonObject("advances");
                    final String character = Character.toString(code);
                    if (spaces.has(character)) {
                        cursor[0] += spaces.get(character).getAsInt();
                        continue;
                    }
                    final TileMatch match = tileProvider(tiles, character);
                    final String texture =
                            match.provider().get("file").getAsString().replace(":", "/textures/");
                    final BufferedImage sheet = ImageIO.read(new ByteArrayInputStream(pack.get("assets/" + texture)));
                    final BufferedImage tile = sheet.getSubimage(
                            match.col() * MapPack.GLYPH, match.row() * MapPack.GLYPH, MapPack.GLYPH, MapPack.GLYPH);
                    glyphs.add(new Glyph(cursor[0], match.provider(), tile));
                    cursor[0] += tile.getWidth() + 1;
                }
            } else {
                for (final int code : text.content().codePoints().toArray()) {
                    final String character = Character.toString(code);
                    if (FRAME.contains(character)) {
                        final JsonObject art = JsonParser.parseString(
                                        RepositoryRoot.read(RepositoryRoot.packAssets() + "/" + fontPath(font)))
                                .getAsJsonObject();
                        final JsonObject provider = provider(art, character);
                        final BufferedImage image = ImageIO.read(
                                FontFile.texturePath(provider.get("file").getAsString())
                                        .toFile());
                        glyphs.add(new Glyph(cursor[0], provider, image));
                    }
                    cursor[0] += Advances.of(text.content(character).children(List.of()));
                }
            }
        }
        for (final Component child : component.children()) {
            if (!readRow(child, terrainFont, tiles, pack, glyphs, cursor)) {
                return false;
            }
        }
        return true;
    }

    private static String fontPath(final String font) {
        return font.replace(":", "/font/") + ".json";
    }

    private record TileMatch(JsonObject provider, int row, int col) {}

    private static TileMatch tileProvider(final JsonObject font, final String character) {
        final int target = character.codePointAt(0);
        for (final var entry : font.getAsJsonArray("providers")) {
            final JsonObject provider = entry.getAsJsonObject();
            if (!provider.has("chars")) {
                continue;
            }
            final var rows = provider.getAsJsonArray("chars");
            for (int r = 0; r < rows.size(); r++) {
                final int[] codes = rows.get(r).getAsString().codePoints().toArray();
                for (int c = 0; c < codes.length; c++) {
                    if (codes[c] == target) {
                        return new TileMatch(provider, r, c);
                    }
                }
            }
        }
        throw new AssertionError("missing bitmap for " + character);
    }

    private static JsonObject spaceProvider(final JsonObject font) {
        for (final var entry : font.getAsJsonArray("providers")) {
            final JsonObject provider = entry.getAsJsonObject();
            if ("space".equals(provider.get("type").getAsString())) {
                return provider;
            }
        }
        throw new AssertionError("no space provider in " + font);
    }

    private static JsonObject provider(final JsonObject font, final String character) {
        for (final var entry : font.getAsJsonArray("providers")) {
            final JsonObject provider = entry.getAsJsonObject();
            if (provider.has("chars")
                    && character.equals(provider.getAsJsonArray("chars").get(0).getAsString())) {
                return provider;
            }
        }
        throw new AssertionError("missing bitmap for " + character);
    }
}
