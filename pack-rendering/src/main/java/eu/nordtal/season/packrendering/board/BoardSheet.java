package eu.nordtal.season.packrendering.board;

import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.ui.Letters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.object.ObjectContents;
import org.jspecify.annotations.Nullable;

/**
 * Lays out the sheet of a board at spawn as Text Display cells.
 * A place is in blocks: x from the board's middle, y from the ground, z from its middle plane toward the reader.
 */
public final class BoardSheet {

    /** The rows of the aura board. */
    public static final int AURA_ROWS = 10;

    /** How a cell's lines stand in its Text Display. */
    public enum Align {
        LEFT,
        CENTER,
        RIGHT
    }

    /** One Text Display: its place, its text, its scale and the colour behind it, 0 for none. */
    public record Cell(
            double x, double y, double z, Component text, float scaleX, float scaleY, Align align, int background) {}

    /** The text and bar cells that make up a reader's sheet. */
    public record Sheet(List<Cell> texts, List<Cell> bars) {}

    public record AuraLine(UUID player, String name, long aura) {}

    /** {@code label} stands at the row's right end, and {@code ratio} fills its bar from 0 to 1. */
    public record ObjectiveLine(String name, String label, double ratio, boolean done) {}

    static final TextColor INK = TextColor.color(0x080605);
    static final TextColor TITLE_INK = TextColor.color(0x100B08);
    static final TextColor MILESTONE = TextColor.color(0x160B04);
    static final TextColor GREEN = TextColor.color(0x021204);
    static final TextColor RED = TextColor.color(0x1F0302);
    static final TextColor FADED = TextColor.color(0x18110C);

    static final int BAR_EMPTY = 0xFF56442F;
    static final int BAR_FILLING = 0xFF201309;
    static final int BAR_DONE = 0xFF05220A;

    private static final Key FONT = Key.key(Glyphs.FONT_BOARD);
    private static final String[] SHIELDS = {
        Glyphs.BOARD_SHIELD_SMALL_1, Glyphs.BOARD_SHIELD_SMALL_2, Glyphs.BOARD_SHIELD_SMALL_3
    };

    /** The gap between the sheet and its texts, which keeps both from sharing a plane. */
    private static final double FACE = 0.0625 + 0.012;

    /** A font pixel is a 40th of a block at scale 1. */
    private static final double PIXEL = 1.0 / 40.0;

    private static final int SPACE_PIXELS = 4;
    private static final int LINE_PIXELS = 10;
    private static final double LINE = LINE_PIXELS * PIXEL;

    /** The background of one space is an eighth block wide at scale 1, and its middle lies this far left. */
    private static final double BAR_UNIT = 0.125;

    private static final double BAR_SHIFT = -0.0125;

    private static final double TITLE_Y = 2.79;
    private static final float TITLE_SCALE = 0.78f;
    private static final double SUBTITLE_Y = 2.50;
    private static final float SUBTITLE_SCALE = 0.52f;

    /** The font pixels at scale 1 a line under the title has between the sheet's borders. */
    private static final float SUBTITLE_ROOM = 70f;

    static final float ROW_SCALE = 0.5f;

    static final double AURA_EDGE = 0.97;
    private static final double AURA_BOTTOM = 1.22;

    /** The font pixels of the widest rank, the space after it and the head. */
    private static final int HEAD_PIXELS = 27;

    /** The font pixels from a row's left edge to its name. */
    private static final int NAME_START = HEAD_PIXELS + 3;

    private static final double HEAD_EDGE = -AURA_EDGE + HEAD_PIXELS * PIXEL * ROW_SCALE;
    private static final double NAME_EDGE = -AURA_EDGE + NAME_START * PIXEL * ROW_SCALE;

    /** The font pixels from the name's left edge to the amount's right edge. */
    private static final int NAME_PIXELS = (int) (2 * AURA_EDGE / (PIXEL * ROW_SCALE)) - NAME_START;

    static final int AMOUNT_GAP = 4;
    private static final int RANK_SPACES = 8;
    private static final int AMOUNT_SPACES = 16;

    /** The share of its width a player name keeps at least, below which its end is cut. */
    private static final double NARROWEST_PLAYER = 0.7;

    static final double OBJECTIVE_EDGE = 0.95;
    static final double OBJECTIVE_TOP = 2.33;
    static final double OBJECTIVE_BOTTOM = 1.095;
    static final int LABEL_GAP = 6;
    private static final int BAR_PIXELS = 4;

    /** The font pixels between a bar and the next objective: at least, and at most on a sheet with room. */
    private static final int LEAST_GAP = 5;

    private static final int WIDEST_GAP = 10;

    /** The share of its width an objective name keeps at least, below which it breaks into a second line. */
    private static final double NARROWEST_OBJECTIVE = 0.85;

    /** The steps of a hundredth that the rows of a full sheet shrink at most. */
    private static final int SHRINK_STEPS = 25;

    /** The lines of an objective name and the share of their width they keep. */
    private record Fitted(List<String> lines, double narrow) {}

    private BoardSheet() {}

    /** Returns the aura board: its title and its first ten lines, or {@code empty} while nobody has aura. */
    public static Sheet aura(final String title, final String empty, final List<AuraLine> lines, final Locale locale) {
        final List<Cell> texts = new ArrayList<>();
        texts.add(title(title));
        if (lines.isEmpty()) {
            texts.add(subtitle(empty, FADED));
            return new Sheet(texts, List.of());
        }
        final List<Component> ranks = new ArrayList<>();
        final List<Component> amounts = new ArrayList<>();
        final List<Cell> names = new ArrayList<>();
        int widest = AMOUNT_SPACES * SPACE_PIXELS;
        for (int index = 0; index < AURA_ROWS; index++) {
            if (index >= lines.size()) {
                // A column stands on its last line, so an absent row keeps the first row at the top.
                ranks.add(Component.empty());
                amounts.add(Component.empty());
                continue;
            }
            final AuraLine line = lines.get(index);
            final boolean top = index < SHIELDS.length;
            final Component rank = top ? shield(index) : Component.text((index + 1) + ".", INK);
            ranks.add(Component.textOfChildren(
                    rank, Component.space(), Component.object(ObjectContents.playerHead(line.player()))));
            final TextComponent amount = amount(line.aura(), locale);
            final int taken = top ? Letters.boldWidth(amount.content()) : Letters.width(amount.content());
            widest = Math.max(widest, taken);
            amounts.add(amount.decoration(TextDecoration.BOLD, top));
            final double y = AURA_BOTTOM + (AURA_ROWS - 1 - index) * LINE * ROW_SCALE;
            names.add(name(line.name(), top, NAME_PIXELS - AMOUNT_GAP - taken, y));
        }
        texts.add(column(HEAD_EDGE, AURA_BOTTOM, ranks, RANK_SPACES, Align.RIGHT));
        texts.add(column(AURA_EDGE, AURA_BOTTOM, amounts, spaces(widest), Align.RIGHT));
        texts.addAll(names);
        return new Sheet(texts, List.of());
    }

    /** Returns a player name whose row stands on {@code y}, narrowed to {@code room} pixels or cut beyond that. */
    private static Cell name(final String name, final boolean bold, final int room, final double y) {
        final int widest = (int) (room / NARROWEST_PLAYER);
        final String shown = bold ? Letters.boldCut(name, widest) : Letters.cut(name, widest);
        final int inked = bold ? Letters.boldVisibleWidth(shown) : Letters.visibleWidth(shown);
        final int advance = bold ? Letters.boldWidth(shown) : Letters.width(shown);
        final Component text = Component.text(shown, INK).decoration(TextDecoration.BOLD, bold);
        final float scale = (float) (ROW_SCALE * narrowing(inked, room, NARROWEST_PLAYER));
        return column(NAME_EDGE, y, List.of(text), spaces(advance), Align.LEFT, scale, ROW_SCALE);
    }

    /**
     * Returns the objective board: its title, the line under it and one row with a bar per objective.
     * {@code milestone} names the active milestone, and {@code note} stands in its place when there is none.
     */
    public static Sheet objectives(
            final String title,
            final @Nullable String milestone,
            final @Nullable String note,
            final List<ObjectiveLine> lines) {
        final List<Cell> texts = new ArrayList<>();
        final List<Cell> bars = new ArrayList<>();
        texts.add(title(title));
        if (milestone != null) {
            texts.add(subtitle(milestone, MILESTONE));
        } else if (note != null) {
            texts.add(subtitle(note, FADED));
        }
        if (lines.isEmpty()) {
            return new Sheet(texts, bars);
        }
        // A sheet whose rows do not fit at full size shrinks them, which also gives a name more room.
        int step = 0;
        List<Fitted> names = names(lines, rowScale(step));
        final double room = OBJECTIVE_TOP - OBJECTIVE_BOTTOM;
        while (step < SHRINK_STEPS && pixels(names, LEAST_GAP) * PIXEL * rowScale(step) > room) {
            step++;
            names = names(lines, rowScale(step));
        }
        final float scale = rowScale(step);
        final double pixel = PIXEL * scale;
        final double gap =
                Math.min(WIDEST_GAP, (room / pixel - pixels(names, 0)) / Math.max(1, lines.size() - 1)) * pixel;
        final double spare = room - pixels(names, 0) * pixel - gap * (lines.size() - 1);
        double top = OBJECTIVE_TOP - spare / 2;
        for (int index = 0; index < lines.size(); index++) {
            final double y = top - names.get(index).lines().size() * LINE * scale;
            row(lines.get(index), names.get(index), y, scale, texts, bars);
            top = y - BAR_PIXELS * pixel - gap;
        }
        return new Sheet(texts, bars);
    }

    private static float rowScale(final int step) {
        return ROW_SCALE - 0.01f * step;
    }

    /** Returns the font pixels the rows take from the first name's top to the last bar's bottom. */
    private static int pixels(final List<Fitted> names, final int gap) {
        int pixels = gap * (names.size() - 1);
        for (final Fitted name : names) {
            pixels += name.lines().size() * LINE_PIXELS + BAR_PIXELS;
        }
        return pixels;
    }

    private static List<Fitted> names(final List<ObjectiveLine> lines, final float scale) {
        return lines.stream().map(line -> fit(line, scale)).toList();
    }

    /**
     * Returns the name of an objective, whose last line shares the row with the label.
     * A name too wide for that room breaks at a space, and its first line then has the whole row.
     */
    private static Fitted fit(final ObjectiveLine line, final float scale) {
        final int row = rowPixels(scale);
        final int room = Math.max(1, row - labelPixels(line) - LABEL_GAP);
        final int wide = (int) (row / NARROWEST_OBJECTIVE);
        final int widest = (int) (room / NARROWEST_OBJECTIVE);
        final String name = line.name();
        if (Letters.visibleWidth(name) <= widest) {
            return narrowed(List.of(name), row, room);
        }
        for (int at = name.lastIndexOf(' '); at > 0; at = name.lastIndexOf(' ', at - 1)) {
            final String head = name.substring(0, at).stripTrailing();
            final String tail = name.substring(at + 1).stripLeading();
            if (Letters.visibleWidth(head) <= wide && Letters.visibleWidth(tail) <= widest) {
                return narrowed(List.of(head, tail), row, room);
            }
        }
        if (Letters.visibleWidth(name) <= wide) {
            // A name of one wide word has the first line alone, and the label stands under its end.
            return narrowed(List.of(name, ""), row, room);
        }
        final String head = Letters.wrapVisible(name, wide).get(0);
        final String tail = Letters.cut(name.substring(head.length()).strip(), widest);
        return narrowed(List.of(head, tail), row, room);
    }

    private static Fitted narrowed(final List<String> lines, final int row, final int room) {
        final String last = lines.get(lines.size() - 1);
        double narrow = narrowing(Letters.visibleWidth(last), room, NARROWEST_OBJECTIVE);
        if (lines.size() > 1) {
            narrow = Math.min(narrow, narrowing(Letters.visibleWidth(lines.get(0)), row, NARROWEST_OBJECTIVE));
        }
        return new Fitted(lines, narrow);
    }

    private static int rowPixels(final float scale) {
        return (int) (2 * OBJECTIVE_EDGE / (PIXEL * scale));
    }

    private static int labelPixels(final ObjectiveLine line) {
        return line.done() ? Letters.boldWidth(line.label()) : Letters.width(line.label());
    }

    /** Adds one objective whose last name line stands on {@code y}: name, label and the bar right under them. */
    private static void row(
            final ObjectiveLine line,
            final Fitted name,
            final double y,
            final float scale,
            final List<Cell> texts,
            final List<Cell> bars) {
        final TextColor colour = line.done() ? GREEN : INK;
        final List<Component> words = new ArrayList<>();
        int advance = 0;
        for (final String part : name.lines()) {
            words.add(Component.text(part, colour));
            advance = Math.max(advance, Letters.width(part));
        }
        final float narrowed = (float) (scale * name.narrow());
        texts.add(column(-OBJECTIVE_EDGE, y, words, spaces(advance), Align.LEFT, narrowed, scale));
        final Component label = Component.text(line.label(), colour).decoration(TextDecoration.BOLD, line.done());
        final int wide = Math.max(rowPixels(scale), labelPixels(line));
        texts.add(column(OBJECTIVE_EDGE, y, List.of(label), spaces(wide), Align.RIGHT, scale, scale));
        final double height = BAR_PIXELS * PIXEL * scale;
        final double ratio = Math.clamp(line.ratio(), 0.0, 1.0);
        final double end = -OBJECTIVE_EDGE + 2 * OBJECTIVE_EDGE * ratio;
        // The filled and the empty part lie side by side in one plane, so neither shows past the other.
        if (ratio > 0) {
            bars.add(bar(-OBJECTIVE_EDGE, end, y - height, height, line.done() ? BAR_DONE : BAR_FILLING));
        }
        if (ratio < 1) {
            bars.add(bar(end, OBJECTIVE_EDGE, y - height, height, BAR_EMPTY));
        }
    }

    /** Returns the share of its width a text of {@code inked} pixels keeps in {@code room}, {@code least} at least. */
    private static double narrowing(final int inked, final int room, final double least) {
        return Math.clamp((double) room / Math.max(1, inked), least, 1.0);
    }

    /** Returns the spaces that are at least {@code pixels} wide. */
    private static int spaces(final int pixels) {
        return Math.max(1, (pixels + SPACE_PIXELS - 1) / SPACE_PIXELS);
    }

    /** Returns the amount in green above zero, in red below it and faded at zero, grouped as {@code locale} does. */
    static TextComponent amount(final long aura, final Locale locale) {
        final String digits = String.format(locale, "%,d", Math.abs(aura));
        if (aura > 0) {
            return Component.text(digits, GREEN);
        }
        return aura < 0 ? Component.text("−" + digits, RED) : Component.text(digits, FADED);
    }

    private static Component shield(final int index) {
        return Component.text(SHIELDS[index] + Glyphs.BOARD_SPACE_MINUS_1).font(FONT);
    }

    private static Cell title(final String words) {
        final Component text = Component.text(words, TITLE_INK);
        return new Cell(0, TITLE_Y, FACE, text, TITLE_SCALE, TITLE_SCALE, Align.CENTER, 0);
    }

    private static Cell subtitle(final String words, final TextColor colour) {
        final Component text = Component.text(words, colour);
        // A line wider than the sheet shrinks until it fits.
        final float scale = Math.min(SUBTITLE_SCALE, SUBTITLE_ROOM / Math.max(1, Letters.width(words)));
        return new Cell(0, SUBTITLE_Y, FACE, text, scale, scale, Align.CENTER, 0);
    }

    /**
     * Returns lines as one cell whose left or right edge lies at {@code edge} and whose last line stands on {@code y}.
     * A Text Display centres its widest line on the entity, so a line of spaces below fixes the width.
     */
    static Cell column(
            final double edge, final double y, final List<Component> lines, final int spaces, final Align align) {
        return column(edge, y, lines, spaces, align, ROW_SCALE, ROW_SCALE);
    }

    private static Cell column(
            final double edge,
            final double y,
            final List<Component> lines,
            final int spaces,
            final Align align,
            final float scaleX,
            final float scaleY) {
        final double width = spaces * SPACE_PIXELS * PIXEL * scaleX;
        final double centre = align == Align.LEFT ? edge + width / 2 : edge - width / 2;
        // An empty root keeps a bold first line from passing its style to the spaces, which would widen the cell.
        final TextComponent.Builder text = Component.text();
        for (final Component line : lines) {
            text.append(line).append(Component.newline());
        }
        text.append(Component.text(" ".repeat(spaces)));
        return new Cell(centre, y - LINE * scaleY, FACE, text.build(), scaleX, scaleY, align, 0);
    }

    /** Returns a bar from {@code from} to {@code to} that stands on {@code y}: one space with a wide background. */
    static Cell bar(final double from, final double to, final double y, final double height, final int colour) {
        final double stretch = (to - from) / BAR_UNIT;
        final double centre = (from + to) / 2 + BAR_SHIFT * stretch;
        return new Cell(
                centre, y, FACE, Component.space(), (float) stretch, (float) (height / LINE), Align.CENTER, colour);
    }
}
