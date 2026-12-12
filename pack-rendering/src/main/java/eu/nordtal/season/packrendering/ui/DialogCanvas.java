package eu.nordtal.season.packrendering.ui;

import eu.nordtal.season.packrendering.menu.MenuFont;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.object.ObjectContents;
import org.jspecify.annotations.Nullable;

/**
 * Places dialog elements freely at content coordinates (x, y) on a {@link DialogPanel} inside one focus-framed box.
 * Supports 280 by 161 and 200 by 116 panels, two-column card grids, item pictures and a scroll column, while enforcing
 * that disabled controls and the scroll position strip carry no click callback.
 */
public final class DialogCanvas {

    private static final int TEXT_ROW = 4;
    private static final int ROW = 9;
    private static final int BOX = 8;
    private static final int FOOT = 7;

    /**
     * Where a sprite's top stands under the box's top on the first text row.
     * The client draws an object 8 px high with ascent 8 in its own font, one row above a letter's top, and never in
     * a lowered font, so a sprite moves down only by whole text rows.
     */
    private static final int SPRITE_TOP = TEXT_ROW - 1;

    private record Piece(int x, int y, boolean plate, Consumer<BodyLine> draw) {}

    private record Sprite(int x, int row, Component drawn) {}

    private final @Nullable DialogPanel panel;
    private final boolean headerOnly;
    private final int width;
    private final int height;
    private final int rows;
    private final int top;
    private final List<Piece> pieces = new ArrayList<>();
    private final List<Sprite> sprites = new ArrayList<>();

    private DialogCanvas(
            final @Nullable DialogPanel panel,
            final boolean headerOnly,
            final int width,
            final int height,
            final int rows,
            final int top) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("canvas dimensions must be positive");
        }
        this.panel = panel;
        this.headerOnly = headerOnly;
        this.width = width;
        this.height = height;
        this.rows = rows;
        this.top = top;
    }

    /**
     * Starts a full-panel canvas for {@code panel}, the dialog's first and only body line, which draws the panel.
     * Its box starts on the panel's top and ends on its black border, so the panel moves with the body.
     * Content (0, 0) lies at (panel + 7, panel + 18). Refuses a panel whose height is no box of whole text rows.
     */
    public static DialogCanvas of(final DialogPanel panel) {
        if ((panel.height() - BOX) % ROW != 0) {
            throw new IllegalArgumentException(panel + " is " + panel.height() + " high, no box of whole text rows");
        }
        return new DialogCanvas(
                panel,
                false,
                panel.contentWidth(),
                panel.contentHeight(),
                (panel.height() - BOX) / ROW,
                BodyColumn.PANEL_TO_CONTENT);
    }

    /**
     * Starts the top band of {@code panel} in {@code rows} text rows, drawing the full panel beneath later bodies.
     * Content (0, 0) lies at (panel + 7, panel + 18).
     */
    public static DialogCanvas header(final DialogPanel panel, final int rows) {
        if (rows < FocusRing.SINGLE_ROW || ROW * rows + BOX > panel.height()) {
            throw new IllegalArgumentException(rows + " header rows do not fit " + panel);
        }
        return new DialogCanvas(
                panel, true, panel.contentWidth(), panel.contentHeight(), rows, BodyColumn.PANEL_TO_CONTENT);
    }

    /**
     * Starts a canvas {@code width} by {@code height} content pixels.
     * A {@code followed} canvas ends {@link BodyColumn#AFTER} under its art, otherwise on the panel's black border.
     */
    public static DialogCanvas of(final int width, final int height, final boolean followed) {
        final int below = followed ? BodyColumn.AFTER : FOOT;
        final int rows = Math.max(FocusRing.MIN_ROWS, Math.ceilDiv(TEXT_ROW + height + below - BOX, ROW));
        final int top = ROW * rows + BOX - below - height;
        return new DialogCanvas(null, false, width, height, rows, top);
    }

    /** Starts a canvas with explicit {@code rows} and {@code top} inside its box, for tight multi-band layouts. */
    public static DialogCanvas exact(final int width, final int height, final int rows, final int top) {
        return new DialogCanvas(null, false, width, height, rows, top);
    }

    /** The canvas's content width in pixels. */
    public int width() {
        return width;
    }

    /** The canvas's content height in pixels. */
    public int height() {
        return height;
    }

    /** The text rows of the canvas's focus-ring box. */
    public int rows() {
        return rows;
    }

    /** Where content y 0 stands under the box's top. */
    public int top() {
        return top;
    }

    /** Places a button plate at ({@code x}, {@code y}). Refuses a click callback when {@code look} is disabled. */
    public DialogCanvas plate(
            final int x,
            final int y,
            final int plateWidth,
            final @Nullable Symbol symbol,
            final String label,
            final Look look,
            final BodyLine.Press press) {
        BodyLine.Press.rejectDisabledClick(look, press);
        return place(x, y, true, line -> line.button(press, part -> part.plate(plateWidth, symbol, label, look)));
    }

    /** Places a 17 by 17 symbol plate at ({@code x}, {@code y}). Refuses a click callback when disabled. */
    public DialogCanvas symbolPlate(
            final int x,
            final int y,
            final Symbol symbol,
            final TextColor colour,
            final Look look,
            final BodyLine.Press press,
            final @Nullable String words) {
        BodyLine.Press.rejectDisabledClick(look, press);
        return place(
                x,
                y,
                true,
                line -> line.button(press, part -> {
                    part.symbolPlate(symbol, colour, look);
                    if (words != null) {
                        part.words(words);
                    }
                }));
    }

    /** Places a list row at ({@code x}, {@code y}). Refuses a click callback when {@code look} is disabled. */
    public DialogCanvas row(
            final int x,
            final int y,
            final int rowWidth,
            final @Nullable Symbol symbol,
            final @Nullable TextColor symbolColour,
            final String name,
            final @Nullable String value,
            final Look look,
            final BodyLine.Press press) {
        BodyLine.Press.rejectDisabledClick(look, press);
        return place(
                x,
                y,
                true,
                line -> line.button(press, part -> part.row(rowWidth, symbol, symbolColour, name, value, look)));
    }

    /** Places a favourite star toggle at ({@code x}, {@code y}). */
    public DialogCanvas star(
            final int x, final int y, final boolean on, final @Nullable String words, final BodyLine.Press press) {
        return place(
                x,
                y,
                true,
                line -> line.button(press, part -> {
                    part.star(on);
                    if (words != null) {
                        part.words(words);
                    }
                }));
    }

    /** Places plain text at ({@code x}, {@code y}) in {@code colour}. */
    public DialogCanvas text(final int x, final int y, final String text, final TextColor colour) {
        return place(x, y, false, line -> line.text(text, colour));
    }

    /** Places bold text at ({@code x}, {@code y}) in {@code colour}. */
    public DialogCanvas bold(final int x, final int y, final String text, final TextColor colour) {
        return place(x, y, false, line -> line.bold(text, colour));
    }

    /** Places five-pixel small text at ({@code x}, {@code y}) in {@code colour}. */
    public DialogCanvas small(final int x, final int y, final String text, final TextColor colour) {
        return place(x, y, false, line -> line.small(text, colour));
    }

    /** Places a 7 by 7 symbol at ({@code x}, {@code y}) in {@code colour}. */
    public DialogCanvas symbol(final int x, final int y, final Symbol symbol, final TextColor colour) {
        return place(x, y, false, line -> line.symbol(symbol, colour));
    }

    /** Places a dark item field ({@link ItemPicture#SMALL_FIELD} or {@link ItemPicture#LARGE_FIELD}) at (x, y). */
    public DialogCanvas darkField(final int x, final int y, final int size) {
        return place(x, y, true, line -> line.darkField(size));
    }

    /** Places a sunken 17 px counter badge at ({@code x}, {@code y}) for a readout with optional hover. */
    public DialogCanvas counterBadge(
            final int x,
            final int y,
            final int badgeWidth,
            final @Nullable Symbol symbol,
            final @Nullable TextColor symbolColour,
            final String label,
            final TextColor labelColour,
            final BodyLine.Press press) {
        return place(
                x,
                y,
                true,
                line -> line.button(
                        press, part -> part.counterBadge(badgeWidth, symbol, symbolColour, label, labelColour)));
    }

    /** Places a variable-width 4 px progress bar with 1 px light bottom edge at ({@code x}, {@code y}). */
    public DialogCanvas varBar(
            final int x,
            final int y,
            final int barWidth,
            final double progress,
            final double preview,
            final boolean done) {
        return place(x, y, false, line -> line.varBar(barWidth, progress, preview, done));
    }

    /** Places the milestone rail at ({@code x}, {@code y}) across {@code railWidth} px for {@code total} milestones. */
    public DialogCanvas rail(final int x, final int y, final int railWidth, final int total, final int current) {
        final List<MilestoneRail.Node> nodes = MilestoneRail.nodes(total, current, railWidth);
        for (final MilestoneRail.Segment segment : MilestoneRail.segments(nodes, total, current)) {
            place(x + segment.startX(), y, true, line -> line.railSegment(segment));
        }
        for (final MilestoneRail.Node node : nodes) {
            final int nx = x + node.x();
            place(nx, y, true, line -> line.railNode(node));
            if (node.state() == MilestoneRail.State.CURRENT) {
                final String label = Integer.toString(node.index() + 1);
                final int lx = nx + (node.width() - Letters.visibleWidth(label) + 1) / 2;
                text(lx, y + 2, label, Colours.ACCENT);
            } else if (node.state() == MilestoneRail.State.FUTURE) {
                final String label = Integer.toString(node.index() + 1);
                final TextColor colour = node.faded() ? Colours.RAIL_NODE_FADED : Colours.RAIL_NODE;
                final int lx = nx + (node.width() - MenuFont.visible(MenuFont.fold(label)) + 1) / 2;
                small(lx, y + 2, label, colour);
            }
        }
        return this;
    }

    /**
     * Places an item picture at ({@code x}, {@code y}), with optional hover or click.
     * A sprite's top stands at {@link #spriteY(int)}, a fallback symbol's at {@code y}.
     */
    public DialogCanvas itemPicture(final int x, final int y, final ItemPicture picture, final BodyLine.Press press) {
        Objects.requireNonNull(picture, "picture");
        if (picture.hasSprite()) {
            return sprite(x, y, picture.spriteComponent(), press);
        }
        return place(x, y, false, line -> line.button(press, part -> part.itemPicture(picture)));
    }

    /** Places {@code player}'s 8 px face with its hat layer, its top at {@link #spriteY(int)}. */
    public DialogCanvas face(final int x, final int y, final UUID player) {
        final Component face = Component.object(ObjectContents.playerHead(player))
                .color(NamedTextColor.WHITE)
                .decoration(TextDecoration.ITALIC, false)
                .shadowColor(ShadowColor.none());
        return sprite(x, y, face, BodyLine.Press.NONE);
    }

    /**
     * Returns the content y where a sprite placed at {@code y} draws its top: the nearest y a text row allows.
     * Refuses a y whose nearest row lies outside the box.
     */
    public int spriteY(final int y) {
        return spriteRow(y) * ROW + SPRITE_TOP - top;
    }

    private int spriteRow(final int y) {
        final int row = Math.floorDiv(top + y - SPRITE_TOP + ROW / 2, ROW);
        if (row < 0 || row >= rows) {
            throw new IllegalArgumentException("a sprite at content y " + y + " falls outside the " + rows + " rows");
        }
        return row;
    }

    private DialogCanvas sprite(final int x, final int y, final Component sprite, final BodyLine.Press press) {
        Component drawn = sprite;
        final ClickEvent click = press.click();
        if (click != null) {
            drawn = drawn.clickEvent(click);
        }
        final Component tooltip = press.tooltip();
        if (tooltip != null) {
            drawn = drawn.hoverEvent(HoverEvent.showText(tooltip));
        }
        sprites.add(new Sprite(x, spriteRow(y), drawn));
        return this;
    }

    /**
     * Places the vertical scroll column at ({@code x}, {@code y}) with arrows, track and flat position strip.
     * Disabled arrows and the position strip carry no click callback.
     */
    public DialogCanvas scrollColumn(
            final int x,
            final int y,
            final ScrollState state,
            final @Nullable ClickEvent upClick,
            final @Nullable ClickEvent downClick,
            final @Nullable ClickEvent pageUpClick,
            final @Nullable ClickEvent pageDownClick,
            final @Nullable String upWords,
            final @Nullable String downWords) {
        final Look upLook = state.canScrollUp() ? Look.NORMAL : Look.DISABLED;
        final BodyLine.Press upPress = state.canScrollUp() ? new BodyLine.Press(upClick, null) : BodyLine.Press.NONE;
        symbolPlate(x, y, Symbol.UP, upLook.ink(), upLook, upPress, upWords);

        final int trackY = y + BodyLine.PLATE + BodyLine.SIDE_GAP;
        place(x, trackY, true, BodyLine::scrollTrack);

        final int innerTop = trackY + 2;
        final ScrollState.Strip strip = state.strip(ScrollState.TRACK_INNER);
        if (strip.top() > 0 && pageUpClick != null) {
            placeTrackClicks(x + 2, innerTop, strip.top(), pageUpClick);
        }
        // The position strip is flat and carries no callback, so it never promises dragging.
        placeStrip(x + 2, innerTop + strip.top(), strip.height());
        final int below = ScrollState.TRACK_INNER - strip.bottom();
        if (below > 0 && pageDownClick != null) {
            placeTrackClicks(x + 2, innerTop + strip.bottom(), below, pageDownClick);
        }

        final int downY = trackY + ScrollState.TRACK_HEIGHT + BodyLine.SIDE_GAP;
        final Look downLook = state.canScrollDown() ? Look.NORMAL : Look.DISABLED;
        final BodyLine.Press downPress =
                state.canScrollDown() ? new BodyLine.Press(downClick, null) : BodyLine.Press.NONE;
        symbolPlate(x, downY, Symbol.DOWN, downLook.ink(), downLook, downPress, downWords);
        return this;
    }

    private void placeStrip(final int x, final int y, final int stripHeight) {
        int rest = stripHeight;
        int currentY = y;
        for (final int size : new int[] {16, 8, 4}) {
            while (rest >= size) {
                final int drawSize = size;
                place(x, currentY, true, line -> line.scrollStrip(drawSize));
                currentY += size;
                rest -= size;
            }
        }
    }

    private void placeTrackClicks(final int x, final int y, final int span, final ClickEvent click) {
        final BodyLine.Press press = new BodyLine.Press(click, null);
        int rest = span;
        int currentY = y;
        while (rest >= ScrollState.STRIP_STEP) {
            place(x, currentY, false, line -> line.button(press, part -> part.gap(ScrollState.STRIP_WIDTH)));
            currentY += ScrollState.STRIP_STEP;
            rest -= ScrollState.STRIP_STEP;
        }
    }

    /** Places an arbitrary {@link BodyLine} piece at content ({@code x}, {@code y}). */
    public DialogCanvas place(final int x, final int y, final boolean plate, final Consumer<BodyLine> draw) {
        pieces.add(new Piece(x, y, plate, Objects.requireNonNull(draw, "draw")));
        return this;
    }

    /** Builds the canvas framed on {@code ground}. Refuses a full-panel canvas, which draws its panel. */
    public Component build(final FocusRing.Ground ground) {
        if (panel != null) {
            throw new IllegalStateException("a canvas of " + panel + " draws its panel: build it with its title");
        }
        final Pen pen = draw();
        return FocusRing.frame(pen.build(width), width, rows, ground, lower());
    }

    /** Builds the full-panel or header-band canvas with {@code title}'s panel and header drawn under its art. */
    public Component build(final DialogTitle title) {
        if (title.panel() != panel) {
            throw new IllegalArgumentException("a canvas of " + panel + " cannot draw " + title.panel());
        }
        final Pen pen = draw();
        if (headerOnly) {
            return FocusRing.panelHeader(pen.build(width), width, rows, title.panel(), title.art(), lower());
        }
        return FocusRing.panel(pen.build(width), width, rows, title.panel(), title.art(), lower());
    }

    private Pen draw() {
        final Pen pen = Pen.start();
        final int shift = top - TEXT_ROW;
        for (final Piece piece : pieces) {
            final BodyLine line =
                    piece.plate() ? BodyLine.start(shift + piece.y()) : BodyLine.textRow(shift + piece.y());
            piece.draw().accept(line);
            pen.moveTo(piece.x()).append(line.build(), line.width());
        }
        for (final Sprite sprite : sprites) {
            if (sprite.row() == 0) {
                pen.moveTo(sprite.x()).append(sprite.drawn(), ItemPicture.SPRITE_ADVANCE);
            }
        }
        return pen;
    }

    private Map<Integer, Component> lower() {
        final Map<Integer, Pen> below = new HashMap<>();
        for (final Sprite sprite : sprites) {
            if (sprite.row() > 0) {
                below.computeIfAbsent(sprite.row(), key -> Pen.start())
                        .moveTo(sprite.x())
                        .append(sprite.drawn(), ItemPicture.SPRITE_ADVANCE);
            }
        }
        final Map<Integer, Component> lower = new HashMap<>();
        below.forEach((row, rowPen) -> lower.put(row, rowPen.build(0)));
        return lower;
    }
}
