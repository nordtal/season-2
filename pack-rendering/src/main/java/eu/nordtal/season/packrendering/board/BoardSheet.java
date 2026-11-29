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

    /** The cells a reader's language changes, and the bars it does not. */
    public record Sheet(List<Cell> texts, List<Cell> bars) {}

    public record AuraLine(UUID player, String name, long aura) {}

    /** {@code label} stands at the row's right end, and {@code ratio} fills its bar from 0 to 1. */
    public record ObjectiveLine(String name, String label, double ratio, boolean done) {}

    static final TextColor INK = TextColor.color(0x1D1A16);
    static final TextColor GREEN = TextColor.color(0x1C7C1C);
    static final TextColor RED = TextColor.color(0xB3261E);
    static final TextColor FADED = TextColor.color(0x3A3632);

    static final int BAR_EMPTY = 0xFF4A3524;
    static final int BAR_FILLING = 0xFF2E8B2E;
    static final int BAR_DONE = 0xFFE0B020;

    private static final Key FONT = Key.key(Glyphs.FONT_BOARD);
    private static final String[] SHIELDS = {
        Glyphs.BOARD_SHIELD_SMALL_1, Glyphs.BOARD_SHIELD_SMALL_2, Glyphs.BOARD_SHIELD_SMALL_3
    };

    /** The gap between the sheet and its texts, which keeps both from sharing a plane. */
    private static final double FACE = 0.0625 + 0.012;

    /** A space is 4 of the 40 pixels a block holds at scale 1. */
    private static final double SPACE = 4.0 / 40.0;

    /** A line is a quarter block high at scale 1. */
    private static final double LINE = 0.25;

    /** The background of one space is an eighth block wide at scale 1, and its middle lies this far left. */
    private static final double BAR_UNIT = 0.125;

    private static final double BAR_SHIFT = -0.0125;
    private static final double BAR_HEIGHT = 0.05;
    private static final double BAR_LIFT = 0.004;

    /** A bold text's ink lies half a pixel right of its box, so a centred bold text moves back by it. */
    private static final double BOLD_SHIFT = -0.0125;

    private static final double TITLE_Y = 2.765;
    private static final double SUBTITLE_Y = 2.50;
    private static final float SUBTITLE_SCALE = 0.52f;

    /** The font pixels at scale 1 a line under the title has between the sheet's borders. */
    private static final float SUBTITLE_ROOM = 70f;

    private static final float ROW_SCALE = 0.58f;

    private static final double AURA_BOTTOM = 1.12;
    private static final double RANK_EDGE = -0.785;
    private static final double NAME_EDGE = -0.645;
    private static final double AMOUNT_EDGE = 0.965;
    private static final int RANK_SPACES = 7;
    private static final int NAME_SPACES = 30;
    private static final int AMOUNT_SPACES = 14;

    /** The font pixels from the name column's left edge to the amount column's right edge. */
    private static final int ROW_PIXELS = 111;

    /** The font pixels of a row's head, the space after it and the least gap before the amount. */
    private static final int HEAD_PIXELS = 17;

    private static final double OBJECTIVE_EDGE = 0.95;
    private static final double OBJECTIVE_TOP = 2.17;
    private static final double OBJECTIVE_STEP = 0.33;
    private static final double OBJECTIVE_BOTTOM = 1.18;
    private static final int OBJECTIVE_SPACES = 34;
    private static final int LABEL_SPACES = 14;
    private static final double BAR_DROP = 0.085;

    /** The room a row of full size needs, below which the rows of a dense board shrink. */
    private static final double ROW_ROOM = 0.24;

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
        final List<Component> names = new ArrayList<>();
        final List<Component> amounts = new ArrayList<>();
        for (int index = 0; index < AURA_ROWS; index++) {
            if (index >= lines.size()) {
                // A column stands on its last line, so an absent row keeps the first row at the top.
                ranks.add(Component.empty());
                names.add(Component.empty());
                amounts.add(Component.empty());
                continue;
            }
            final AuraLine line = lines.get(index);
            final boolean top = index < SHIELDS.length;
            ranks.add(top ? shield(index) : Component.text((index + 1) + ".", INK));
            final TextComponent amount = amount(line.aura(), locale);
            final int taken = top ? Letters.boldWidth(amount.content()) : Letters.width(amount.content());
            final int room = ROW_PIXELS - HEAD_PIXELS - taken;
            final String name = top ? Letters.boldCut(line.name(), room) : Letters.cut(line.name(), room);
            names.add(Component.textOfChildren(
                    Component.object(ObjectContents.playerHead(line.player())),
                    Component.text(" " + name, INK).decoration(TextDecoration.BOLD, top)));
            amounts.add(amount.decoration(TextDecoration.BOLD, top));
        }
        texts.add(column(RANK_EDGE, AURA_BOTTOM, ranks, RANK_SPACES, Align.RIGHT));
        texts.add(column(NAME_EDGE, AURA_BOTTOM, names, NAME_SPACES, Align.LEFT));
        texts.add(column(AMOUNT_EDGE, AURA_BOTTOM, amounts, AMOUNT_SPACES, Align.RIGHT));
        return new Sheet(texts, List.of());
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
            texts.add(subtitle(milestone, RED));
        } else if (note != null) {
            texts.add(subtitle(note, FADED));
        }
        final double step = lines.size() < 5 ? OBJECTIVE_STEP : (OBJECTIVE_TOP - OBJECTIVE_BOTTOM) / (lines.size() - 1);
        final double dense = Math.min(1.0, step / ROW_ROOM);
        final float scale = (float) (ROW_SCALE * dense);
        double y = OBJECTIVE_TOP;
        for (final ObjectiveLine line : lines) {
            final TextColor colour = line.done() ? GREEN : INK;
            final Component name = Component.text(line.name(), colour);
            final Component label = Component.text(line.label(), colour).decoration(TextDecoration.BOLD, line.done());
            texts.add(column(-OBJECTIVE_EDGE, y, List.of(name), OBJECTIVE_SPACES, Align.LEFT, scale));
            texts.add(column(OBJECTIVE_EDGE, y, List.of(label), LABEL_SPACES, Align.RIGHT, scale));
            final double barY = y - BAR_DROP * dense;
            bars.add(bar(-OBJECTIVE_EDGE, OBJECTIVE_EDGE, barY, BAR_EMPTY, 0));
            final double ratio = Math.clamp(line.ratio(), 0.0, 1.0);
            if (ratio > 0) {
                final double end = -OBJECTIVE_EDGE + 2 * OBJECTIVE_EDGE * ratio;
                bars.add(bar(-OBJECTIVE_EDGE, end, barY, line.done() ? BAR_DONE : BAR_FILLING, BAR_LIFT));
            }
            y -= step;
        }
        return new Sheet(texts, bars);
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
        final Component text = Component.text(words, INK, TextDecoration.BOLD);
        return new Cell(BOLD_SHIFT, TITLE_Y, FACE, text, 1f, 1f, Align.CENTER, 0);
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
        return column(edge, y, lines, spaces, align, ROW_SCALE);
    }

    private static Cell column(
            final double edge,
            final double y,
            final List<Component> lines,
            final int spaces,
            final Align align,
            final float scale) {
        final double width = spaces * SPACE * scale;
        final double centre = align == Align.LEFT ? edge + width / 2 : edge - width / 2;
        // An empty root keeps a bold first line from passing its style to the spaces, which would widen the cell.
        final TextComponent.Builder text = Component.text();
        for (final Component line : lines) {
            text.append(line).append(Component.newline());
        }
        text.append(Component.text(" ".repeat(spaces)));
        return new Cell(centre, y - LINE * scale, FACE, text.build(), scale, scale, align, 0);
    }

    /** Returns a bar from {@code from} to {@code to}: one space whose background is stretched to the bar. */
    static Cell bar(final double from, final double to, final double y, final int colour, final double lift) {
        final double stretch = (to - from) / BAR_UNIT;
        final double centre = (from + to) / 2 + BAR_SHIFT * stretch;
        return new Cell(
                centre,
                y,
                FACE + lift,
                Component.space(),
                (float) stretch,
                (float) (BAR_HEIGHT / LINE),
                Align.CENTER,
                colour);
    }
}
