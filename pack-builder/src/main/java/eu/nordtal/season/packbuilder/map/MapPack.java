package eu.nordtal.season.packbuilder.map;

import eu.nordtal.season.common.Platform;
import eu.nordtal.season.packbuilder.json.Json;
import eu.nordtal.season.packbuilder.png.Png;
import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The map pack: the play area's images as bitmap glyphs, one font for each number of blocks per pixel.
 *
 * Every language gets the same map pack, so the language pack keeps its hash when only the map changes.
 */
public final class MapPack {

    /** The blocks per pixel of the five zoom levels. */
    public static final List<Integer> SCALES = List.of(4, 8, 16, 32, 64);

    /** The pixels along each side of one glyph's texture. */
    public static final int GLYPH = 28;

    /** The tiles packed along each side of one bitmap sheet, keeping provider counts small on the client. */
    static final int SHEET = 16;

    /** The rows of glyphs the client draws below one another from one text line, each lowered by {@link #GLYPH}. */
    public static final int ROWS = 4;

    /** The map viewport's inner height in pixels, used to centre shorter full-world scales vertically. */
    public static final int VIEW_HEIGHT = ROWS * GLYPH;

    /**
     * The name of each scale's font, followed by its blocks per pixel.
     * A new glyph layout takes a new name, so a client that still holds an older map pack draws nothing wrong.
     */
    public static final String FONT = "nordtal:terrain_v7_";

    /** Aligns the first terrain row with the ride dialog's map interior. */
    private static final int ASCENT = -8;

    /** The codepoint of the glyph in the north-west corner; the others follow row by row. */
    public static final int FIRST_CODEPOINT = 0xF0000;

    /** The codepoint offset from one row of glyphs to the same glyphs lowered by one more {@link #GLYPH}. */
    public static final int ROW_OFFSET = 0x2000;

    /**
     * How far the client advances a glyph that no font of the client draws.
     * A client without this map pack advances every terrain glyph by it, and the space glyphs below keep its body line
     * as long as with the pack.
     */
    public static final int MISSING_ADVANCE = 6;

    /** How far a client without the pack draws the terrain left of where the pack draws it, outside the body. */
    public static final int HIDDEN = 2048;

    /** The space glyph before the first tile, which moves a client without the pack {@link #HIDDEN} px left. */
    public static final int HIDE = FIRST_CODEPOINT + ROWS * ROW_OFFSET;

    /** The advance of {@link #HIDE} with the pack. */
    public static final int HIDE_ADVANCE = MISSING_ADVANCE + HIDDEN;

    /** The space glyph after the last tile, which undoes {@link #HIDE}. */
    public static final int SHOW = HIDE + 1;

    /** The advance of {@link #SHOW} with the pack. */
    public static final int SHOW_ADVANCE = MISSING_ADVANCE - HIDDEN;

    /** The space glyph after each tile, which makes the tile and itself advance as far as two missing glyphs. */
    public static final int BACK = HIDE + 2;

    /** The advance of a tile and its {@link #BACK}, with or without the pack. */
    public static final int TILE_ADVANCE = 2 * MISSING_ADVANCE;

    /** The space glyphs' advances in every terrain font. */
    public static final Map<Integer, Integer> SPACES =
            Map.of(HIDE, HIDE_ADVANCE, SHOW, SHOW_ADVANCE, BACK, TILE_ADVANCE - (GLYPH + 1));

    /**
     * The colour of a pixel no block covers.
     * The client advances a glyph by its rightmost column with alpha, so every glyph stays opaque to its edge.
     */
    static final int EMPTY = 0xFF2B2B2B;

    private MapPack() {}

    /** Returns the zip of the map pack that BlueMap's {@code tiles} folder draws for the play area. */
    public static byte[] build(final Path tiles) throws IOException {
        return ReproducibleZip.write(files(MapRender.draw(tiles, MapArea.PLAY, SCALES)));
    }

    /** Streams the map pack zip for {@code tiles} directly to {@code destination} and returns its SHA-1. */
    public static String write(final Path tiles, final Path destination) throws IOException {
        final Map<String, ReproducibleZip.Entry> entries = new TreeMap<>();
        files(MapRender.draw(tiles, MapArea.PLAY, SCALES))
                .forEach((path, bytes) -> entries.put(path, out -> out.write(bytes)));
        return ReproducibleZip.write(destination, entries);
    }

    /** Returns the pack's files by path for {@code images}, keyed by blocks per pixel. */
    public static Map<String, byte[]> files(final Map<Integer, BufferedImage> images) {
        final Map<String, byte[]> files = new TreeMap<>();
        files.put("pack.mcmeta", Json.bytes(mcmeta()));
        for (final Map.Entry<Integer, BufferedImage> image : images.entrySet()) {
            final int scale = image.getKey();
            final BufferedImage whole = image.getValue();
            final int columns = glyphs(whole.getWidth());
            final int rows = glyphs(whole.getHeight());
            final int offsetY = verticalOffset(whole.getHeight());
            final List<Object> providers = new ArrayList<>();
            providers.add(spaces());
            for (int sy = 0; sy < rows; sy += SHEET) {
                final int sheetRows = Math.min(SHEET, rows - sy);
                for (int sx = 0; sx < columns; sx += SHEET) {
                    final int sheetCols = Math.min(SHEET, columns - sx);
                    final String texture = "map/" + scale + "/" + (sx / SHEET) + "_" + (sy / SHEET) + ".png";
                    files.put(
                            "assets/nordtal/textures/" + texture, Png.png(sheet(whole, sx, sy, sheetCols, sheetRows)));
                    for (int row = 0; row < ROWS; row++) {
                        providers.add(provider(
                                "nordtal:" + texture,
                                ASCENT - offsetY - row * GLYPH,
                                sheetChars(columns, sx, sy, sheetCols, sheetRows, row)));
                    }
                }
            }
            final String font = FONT.replace(":", "/font/") + scale + ".json";
            files.put("assets/" + font, Json.bytes(Map.of("providers", providers)));
        }
        return files;
    }

    /** Returns the vertical pixel offset centring an image of {@code imageHeight} inside {@link #VIEW_HEIGHT}. */
    public static int verticalOffset(final int imageHeight) {
        return Math.max(0, (VIEW_HEIGHT - imageHeight) / 2);
    }

    /** Returns the glyphs along a side of {@code pixels}; the last one is padded with {@link #EMPTY}. */
    static int glyphs(final int pixels) {
        return Math.ceilDiv(pixels, GLYPH);
    }

    /** Returns the codepoint of the glyph in column {@code tx} and row {@code ty} of a map {@code columns} wide. */
    public static int codepoint(final int columns, final int tx, final int ty) {
        return FIRST_CODEPOINT + ty * columns + tx;
    }

    /** Returns the codepoint of tile ({@code tx}, {@code ty}) drawn {@code row} glyph rows below the text line. */
    public static int tileCodepoint(final int columns, final int tx, final int ty, final int row) {
        return codepoint(columns, tx, ty) + row * ROW_OFFSET;
    }

    private static BufferedImage sheet(
            final BufferedImage whole, final int sx, final int sy, final int sheetCols, final int sheetRows) {
        final int width = sheetCols * GLYPH;
        final int height = sheetRows * GLYPH;
        final BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            final int wy = sy * GLYPH + y;
            for (int x = 0; x < width; x++) {
                final int wx = sx * GLYPH + x;
                final int rgb = wx < whole.getWidth() && wy < whole.getHeight() ? whole.getRGB(wx, wy) : 0;
                out.setRGB(x, y, rgb >>> 24 == 0 ? EMPTY : rgb);
            }
        }
        return out;
    }

    private static List<String> sheetChars(
            final int columns, final int sx, final int sy, final int sheetCols, final int sheetRows, final int row) {
        final List<String> lines = new ArrayList<>(sheetRows);
        for (int dy = 0; dy < sheetRows; dy++) {
            final StringBuilder line = new StringBuilder(sheetCols * 2);
            for (int dx = 0; dx < sheetCols; dx++) {
                line.appendCodePoint(tileCodepoint(columns, sx + dx, sy + dy, row));
            }
            lines.add(line.toString());
        }
        return lines;
    }

    private static Map<String, Object> spaces() {
        final Map<String, Object> advances = new TreeMap<>();
        SPACES.forEach((codepoint, advance) -> advances.put(Character.toString(codepoint), advance));
        final Map<String, Object> provider = new LinkedHashMap<>();
        provider.put("type", "space");
        provider.put("advances", advances);
        return provider;
    }

    private static Map<String, Object> provider(final String file, final int ascent, final List<String> chars) {
        final Map<String, Object> provider = new LinkedHashMap<>();
        provider.put("type", "bitmap");
        provider.put("file", file);
        provider.put("ascent", ascent);
        provider.put("height", GLYPH);
        provider.put("chars", chars);
        return provider;
    }

    private static Map<String, Object> mcmeta() {
        final Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("min_format", Platform.PACK_FORMAT);
        pack.put("max_format", Platform.PACK_FORMAT);
        pack.put("description", "§9Nordtal map");
        return Map.of("pack", pack);
    }
}
