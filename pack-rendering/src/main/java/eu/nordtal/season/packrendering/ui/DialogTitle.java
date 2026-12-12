package eu.nordtal.season.packrendering.ui;

import eu.nordtal.season.packrendering.Glyphs;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/**
 * Composes a dialog's panel with its header, and the dialog's title, at a fixed net width of 250.
 * A drawn first body line draws the panel, so it moves with the body, or the title draws it at a fixed screen row.
 * x positions count from the panel's left edge, y positions from its top.
 */
public final class DialogTitle {

    /** Every title's net width, so the hidden warning button and its tooltip sit at one spot. */
    public static final int NET_WIDTH = 250;

    /** The panel's margin: from its edge to the header's capitals and to its content. */
    public static final int MARGIN = 7;

    /** The screen rows a title draws a panel's top at, which glyphs.json lists beside the body line's. */
    public static final List<Integer> TOPS = List.of(43, 50);

    /** The screen row of the title's capitals. */
    private static final int TITLE_ROW = 13;

    /** From a body line's box top to its text row. */
    private static final int BOX_TO_TEXT = 4;

    private static final int HEADER_ROW = 280;

    private static final int NAME_TO_MARK = 8;

    /** From the name's last advance to the rule's first column. */
    private static final int NAME_TO_RULE = 5;

    /** The shortest rule drawn, so a long name stands without a stub after it. */
    private static final int SHORTEST_RULE = 9;

    private final Pen pen = Pen.start();
    private final Pen said = Pen.start();
    private final DialogPanel panel;
    private final boolean inBody;
    /** The panel's top under the text row of the line that draws it. */
    private final int rise;

    private final int left;

    private DialogTitle(final DialogPanel panel, final boolean inBody, final int rise) {
        final String font = Glyphs.FONT_UI_DIALOG.get(rise + TITLE_ROW);
        if (font == null) {
            throw new IllegalArgumentException(
                    "the pack draws a dialog panel from y " + TOPS + " or a body line, not " + (rise + TITLE_ROW));
        }
        this.panel = panel;
        this.inBody = inBody;
        this.rise = rise;
        // A title centres itself, 10 px and the 20 px warning button: it starts 140 left of the centre.
        this.left = inBody ? -panel.width() / 2 : HEADER_ROW / 2 - panel.width() / 2;
        int rest = panel.width();
        pen.moveTo(left);
        for (final String tile : panel.tiles()) {
            final int width = Math.min(rest, DialogPanel.TILE);
            pen.art(font, tile, width);
            rest -= width;
        }
    }

    /** Starts the panel that the first body line draws, a full-panel {@link DialogCanvas} of {@code panel}. */
    public static DialogTitle of(final DialogPanel panel) {
        return new DialogTitle(panel, true, -BOX_TO_TEXT);
    }

    /**
     * Starts the title of {@code panel} whose top is at screen y {@code top}, one of {@link #TOPS}.
     * Only for a dialog whose body never moves: the client starts it at y 63 while it is at most the screen's height
     * less 96 with a footer button, or less 68 without.
     */
    public static DialogTitle of(final DialogPanel panel, final int top) {
        return new DialogTitle(panel, false, top - TITLE_ROW);
    }

    /**
     * Draws the header at panel + 7: {@code symbol}, the bold {@code name}, a rule and {@code marks}.
     * The rule runs out to the marks or the right margin. The marks end 8 inside the right edge.
     */
    public DialogTitle header(final Symbol symbol, final String name, final List<Mark> marks) {
        return header(symbol, name, marks, MARGIN);
    }

    /** Draws the header {@code margin} inside the panel, for a panel with a wider margin, such as the wheel's. */
    public DialogTitle header(final Symbol symbol, final String name, final List<Mark> marks, final int margin) {
        final int shift = rise + margin;
        final int nameX = margin + Symbol.BEFORE_TEXT;
        final int right = panel.width() - 1 - margin;
        final int marksLeft = Mark.draw(pen, marks, right, shift, this::local);
        final int end = marks.isEmpty() ? right : marksLeft - NAME_TO_MARK - 1;
        pen.moveTo(local(margin)).symbol(shift, symbol, Colours.TITLE);
        final String shown = Letters.boldCut(name, end + 1 - nameX);
        pen.moveTo(local(nameX)).bold(Pen.textFont(shift), shown, Colours.TITLE);
        final int rule = nameX + Letters.boldWidth(shown) + NAME_TO_RULE;
        if (end + 1 - rule >= SHORTEST_RULE) {
            pen.moveTo(local(rule)).inkRuns(Pen.textFont(shift), Glyphs.UI_RULE, end + 1 - rule, Colours.FAINT);
        }
        if (inBody) {
            said.append(BodyLine.silent(name), 0);
        }
        return this;
    }

    /** Draws {@code text} centred on the panel, its capitals at panel + {@code y}. */
    public DialogTitle centred(final int y, final String text, final TextColor colour) {
        return text(panel.width() / 2 - Letters.width(text) / 2, y, text, colour);
    }

    /** Draws {@code text} at panel + {@code x}, its capitals at panel + {@code y}. */
    public DialogTitle text(final int x, final int y, final String text, final TextColor colour) {
        pen.moveTo(local(x)).text(rise + y, text, colour);
        return this;
    }

    /** Draws the 186 by 28 wooden signboard bezel at panel + ({@code x}, {@code y}). */
    public DialogTitle stationBezel(final int x, final int y) {
        pen.moveTo(local(x)).art(Pen.artFont(rise + y), Glyphs.UI_STATION_BEZEL, BodyLine.STATION_BEZEL);
        return this;
    }

    /** Adds {@code words} for the narrator, which it reads with the title, such as what a redraw changed. */
    public DialogTitle words(final String words) {
        (inBody ? said : pen).append(BodyLine.silent(words), 0);
        return this;
    }

    /** Returns the title, {@link #NET_WIDTH} wide. */
    public Component build() {
        return (inBody ? said : pen).build(NET_WIDTH);
    }

    /** The panel this title draws. */
    DialogPanel panel() {
        return panel;
    }

    /** The panel and what it carries, for the first body line: x counts from the panel's centre, it advances 0. */
    Component art() {
        if (!inBody) {
            throw new IllegalStateException("the title draws " + panel + " itself");
        }
        return pen.build(0);
    }

    private int local(final int x) {
        return left + x;
    }
}
