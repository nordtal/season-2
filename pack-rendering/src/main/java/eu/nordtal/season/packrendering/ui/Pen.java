package eu.nordtal.season.packrendering.ui;

import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.menu.MenuFont;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.event.HoverEventSource;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.jspecify.annotations.Nullable;

/**
 * Composes one line of glyphs left to right, as the client advances its cursor: art, letters, symbols and moves.
 * Positions are pixels from where the component starts. Every piece names its font and colour and casts no shadow.
 */
public final class Pen {

    private static final int[] RUNS = {256, 128, 64, 32, 16, 8, 4, 2, 1};

    /** Which pieces a pen draws. A piece it leaves out is moved over, so the others keep their places. */
    public enum Layer {
        /** Everything. */
        ALL,
        /** Art alone, such as a pill's panel. */
        ART,
        /** Letters and symbols alone. */
        INK
    }

    private final Layer layer;
    private final boolean isolateMoves;

    private final List<Component> parts = new ArrayList<>();
    private final StringBuilder run = new StringBuilder();
    private @Nullable String runFont;
    private @Nullable TextColor runColour;
    private int x;
    private int pending;

    private Pen(final Layer layer, final boolean isolateMoves) {
        this.layer = layer;
        this.isolateMoves = isolateMoves;
    }

    /** Returns a pen at x 0. */
    public static Pen start() {
        return new Pen(Layer.ALL, false);
    }

    /** Returns a pen at x 0 that keeps cursor moves in standalone space components for interactive buttons. */
    static Pen startInteractive() {
        return new Pen(Layer.ALL, true);
    }

    /** Returns a pen at x 0 that draws only {@code layer}. */
    public static Pen start(final Layer layer) {
        return new Pen(layer, false);
    }

    /** Returns where the next piece starts. */
    public int x() {
        return x + pending;
    }

    /** Moves to {@code target}, without drawing. */
    public Pen moveTo(final int target) {
        return move(target - x());
    }

    /** Moves by {@code pixels}, forward or back, without drawing. */
    public Pen move(final int pixels) {
        pending += pixels;
        return this;
    }

    /** Draws {@code glyph} of {@code font}, whose ink is {@code width} columns, and moves {@code width} on. */
    public Pen art(final String font, final String glyph, final int width) {
        if (layer == Layer.INK) {
            return move(width);
        }
        put(font, Colours.ART, glyph, width + 1);
        return move(-1);
    }

    /** Draws {@code glyph} as {@link #art(String, String, int)} does, tinted in {@code colour}. */
    public Pen art(final String font, final String glyph, final int width, final TextColor colour) {
        if (layer == Layer.INK) {
            return move(width);
        }
        put(font, colour, glyph, width + 1);
        return move(-1);
    }

    /** Draws {@code glyphs} of {@code font} in {@code colour} on every layer, moving the cursor {@code advance}. */
    public Pen draw(final String font, final String glyphs, final TextColor colour, final int advance) {
        put(font, colour, glyphs, advance);
        return this;
    }

    /**
     * Draws {@code text} in bold in {@code font}, a font of vanilla's letters, and moves by its bold advance.
     * The bold piece stands alone, so no move joins it and grows by the client's bold column.
     */
    public Pen bold(final String font, final String text, final TextColor colour) {
        final int advance = Letters.boldWidth(text);
        if (layer == Layer.ART) {
            return move(advance);
        }
        final Component piece = Component.text(text)
                .font(Key.key(font))
                .color(colour)
                .decoration(TextDecoration.BOLD, true)
                .shadowColor(ShadowColor.none());
        return append(piece, advance);
    }

    /** Draws {@code glyph} as {@link #art(String, String, int)} does, showing {@code hover} under the mouse. */
    public Pen art(final String font, final String glyph, final int width, final HoverEventSource<?> hover) {
        if (layer == Layer.INK) {
            return move(width);
        }
        final Component piece = Component.text(glyph)
                .font(Key.key(font))
                .color(Colours.ART)
                .shadowColor(ShadowColor.none())
                .hoverEvent(hover);
        return append(piece, width + 1).move(-1);
    }

    /** Draws {@code text} in the ui text font {@code shift} pixels below the text row, and moves by its advance. */
    public Pen text(final int shift, final String text, final TextColor colour) {
        return text(textFont(shift), text, colour);
    }

    /** Draws {@code text} in {@code font}, a font of vanilla's letters other than the ui text font, and moves on. */
    public Pen text(final String font, final String text, final TextColor colour) {
        if (layer == Layer.ART) {
            return move(Letters.width(text));
        }
        if (!isolateMoves || text.indexOf(' ') < 0) {
            put(font, colour, text, Letters.width(text));
            return this;
        }
        int start = 0;
        while (start < text.length()) {
            final int space = text.indexOf(' ', start);
            if (space < 0) {
                final String part = text.substring(start);
                put(font, colour, part, Letters.width(part));
                break;
            }
            if (space > start) {
                final String part = text.substring(start, space);
                put(font, colour, part, Letters.width(part));
            }
            move(Letters.advance(' '));
            start = space + 1;
        }
        return this;
    }

    /** Draws {@code text} in the five-pixel header font, folded to capitals, and moves by its advance. */
    public Pen small(final String text, final TextColor colour) {
        final String folded = MenuFont.fold(text);
        final int advance = MenuFont.width(folded);
        if (layer == Layer.ART) {
            return move(advance);
        }
        put(Glyphs.FONT_UI_SMALL, colour, folded, advance);
        return this;
    }

    /** Draws {@code text} in the five-pixel font lowered {@code shift} pixels below the text row. */
    public Pen small(final int shift, final String text, final TextColor colour) {
        final String folded = MenuFont.fold(text);
        final int advance = MenuFont.width(folded);
        if (layer == Layer.ART) {
            return move(advance);
        }
        put(smallFont(shift), colour, folded, advance);
        return this;
    }

    /** Draws {@code symbol} in the ui text font {@code shift} pixels below the text row, and moves 8 on. */
    public Pen symbol(final int shift, final Symbol symbol, final TextColor colour) {
        if (layer == Layer.ART) {
            return move(Symbol.ADVANCE);
        }
        put(textFont(shift), colour, symbol.glyph(), Symbol.ADVANCE);
        return this;
    }

    /** Draws a plate of {@code look}, {@code width} wide, in the ui art font of {@code shift}. */
    public Pen plate(final int shift, final Look look, final int width) {
        if (width < 2) {
            throw new IllegalArgumentException("a plate is at least 2 columns wide, not " + width);
        }
        final String font = artFont(shift);
        final List<String> glyphs = look.glyphs();
        art(font, glyphs.get(0), 1);
        runs(font, glyphs.subList(2, glyphs.size()), width - 2);
        return art(font, glyphs.get(1), 1);
    }

    /** Draws runs of 1, 2, 4 to 256 columns from {@code glyphs}, smallest first, that fill {@code width} columns. */
    Pen runs(final String font, final List<String> glyphs, final int width) {
        return runs(font, glyphs, width, Colours.ART);
    }

    /** Draws runs as {@link #runs(String, List, int)} does, tinted in {@code colour}. */
    public Pen runs(final String font, final List<String> glyphs, final int width, final TextColor colour) {
        return drawRuns(font, glyphs, width, colour, false);
    }

    /** Draws runs on the ink layer, tinted in {@code colour}. */
    public Pen inkRuns(final String font, final List<String> glyphs, final int width, final TextColor colour) {
        return drawRuns(font, glyphs, width, colour, true);
    }

    private Pen drawRuns(
            final String font,
            final List<String> glyphs,
            final int width,
            final TextColor colour,
            final boolean onInk) {
        int rest = width;
        for (final int length : RUNS) {
            final int index = Integer.numberOfTrailingZeros(length);
            if (index >= glyphs.size()) {
                continue;
            }
            while (rest >= length) {
                if (onInk) {
                    if (layer == Layer.ART) {
                        move(length);
                    } else {
                        put(font, colour, glyphs.get(index), length + 1);
                        move(-1);
                    }
                } else {
                    art(font, glyphs.get(index), length, colour);
                }
                rest -= length;
            }
        }
        if (rest != 0) {
            throw new IllegalArgumentException("runs up to " + (1 << (glyphs.size() - 1)) + " cannot fill " + width);
        }
        return this;
    }

    /** Appends {@code component} as it is, which moves the cursor by {@code advance}. */
    public Pen append(final Component component, final int advance) {
        flushMove();
        flushRun();
        parts.add(component);
        x += advance;
        return this;
    }

    /** Returns the line, ending at x {@code end}, which is its net advance. */
    public Component build(final int end) {
        moveTo(end);
        return build();
    }

    /** Returns the line, ending where the cursor is. */
    public Component build() {
        flushMove();
        flushRun();
        return Component.empty().children(parts);
    }

    /**
     * Returns an interactive line where only drawn bitmap glyphs carry {@code click} and {@code hover}.
     * Space moves stay unstyled so lowered buttons never create phantom hitboxes on the unshifted text row.
     */
    Component buildInteractive(final @Nullable ClickEvent click, final @Nullable HoverEvent<Component> hover) {
        flushMove();
        flushRun();
        final boolean hasDrawn = parts.stream().anyMatch(Pen::isDrawnPart);
        if (!hasDrawn) {
            return applyEvents(Component.empty().children(parts), click, hover);
        }
        final List<Component> styled = new ArrayList<>(parts.size());
        for (final Component part : parts) {
            styled.add(isDrawnPart(part) ? applyEvents(part, click, hover) : part);
        }
        return Component.empty().children(styled);
    }

    private static boolean isDrawnPart(final Component part) {
        if (part instanceof final TextComponent text && text.font() != null) {
            final String font = text.font().asString();
            return !Glyphs.FONT_UI_SPACE.equals(font) && !Glyphs.FONT_UI_SILENT.equals(font);
        }
        return true;
    }

    private static Component applyEvents(
            final Component component, final @Nullable ClickEvent click, final @Nullable HoverEvent<Component> hover) {
        Component result = component;
        if (click != null) {
            result = result.clickEvent(click);
        }
        if (hover != null) {
            result = result.hoverEvent(hover);
        }
        return result;
    }

    /** The ui text font {@code shift} pixels below the text row. */
    public static String textFont(final int shift) {
        return font(Glyphs.FONT_UI_TEXT, shift, "text");
    }

    /** The ui art font {@code shift} pixels below the text row. */
    public static String artFont(final int shift) {
        return font(Glyphs.FONT_UI_ART, shift, "art");
    }

    /** The five-pixel ui font {@code shift} pixels below the text row. */
    public static String smallFont(final int shift) {
        return font(Glyphs.FONT_UI_SMALL_AT, shift, "small");
    }

    /** The ride map overlay font {@code shift} pixels below the text row. */
    public static String mapFont(final int shift) {
        return font(Glyphs.FONT_UI_MAP, shift, "map");
    }

    private static String font(final Map<Integer, String> fonts, final int shift, final String what) {
        final String font = fonts.get(shift);
        if (font == null) {
            throw new IllegalArgumentException(
                    "the pack has no ui " + what + " font " + shift + " px low; glyphs.json lists " + fonts.keySet());
        }
        return font;
    }

    private void put(final String font, final TextColor colour, final String glyphs, final int advance) {
        flushMove();
        if (!font.equals(runFont) || !colour.equals(runColour)) {
            flushRun();
            runFont = font;
            runColour = colour;
        }
        run.append(glyphs);
        x += advance;
    }

    private void flushMove() {
        if (pending == 0) {
            return;
        }
        final StringBuilder moves = new StringBuilder();
        int rest = Math.abs(pending);
        for (final int length : RUNS) {
            while (rest >= length) {
                moves.append(space(pending < 0, length));
                rest -= length;
            }
        }
        final int moved = pending;
        pending = 0;
        if (isolateMoves) {
            flushRun();
            parts.add(Component.text(moves.toString())
                    .font(Key.key(Glyphs.FONT_UI_SPACE))
                    .color(Colours.ART)
                    .shadowColor(ShadowColor.none()));
            x += moved;
            return;
        }
        if (runFont != null) {
            // Every ui font references the moves, so they join the run that is open.
            run.append(moves);
            x += moved;
            return;
        }
        put(Glyphs.FONT_UI_SPACE, Colours.ART, moves.toString(), moved);
    }

    private void flushRun() {
        if (run.isEmpty() || runFont == null || runColour == null) {
            return;
        }
        parts.add(Component.text(run.toString())
                .font(Key.key(runFont))
                .color(runColour)
                .shadowColor(ShadowColor.none()));
        run.setLength(0);
        runFont = null;
        runColour = null;
    }

    private static String space(final boolean back, final int length) {
        return switch (length) {
            case 256 -> back ? Glyphs.UI_BACK_256 : Glyphs.UI_FORWARD_256;
            case 128 -> back ? Glyphs.UI_BACK_128 : Glyphs.UI_FORWARD_128;
            case 64 -> back ? Glyphs.UI_BACK_64 : Glyphs.UI_FORWARD_64;
            case 32 -> back ? Glyphs.UI_BACK_32 : Glyphs.UI_FORWARD_32;
            case 16 -> back ? Glyphs.UI_BACK_16 : Glyphs.UI_FORWARD_16;
            case 8 -> back ? Glyphs.UI_BACK_8 : Glyphs.UI_FORWARD_8;
            case 4 -> back ? Glyphs.UI_BACK_4 : Glyphs.UI_FORWARD_4;
            case 2 -> back ? Glyphs.UI_BACK_2 : Glyphs.UI_FORWARD_2;
            default -> back ? Glyphs.UI_BACK_1 : Glyphs.UI_FORWARD_1;
        };
    }
}
