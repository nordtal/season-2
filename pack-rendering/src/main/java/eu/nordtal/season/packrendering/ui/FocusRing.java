package eu.nordtal.season.packrendering.ui;

import eu.nordtal.season.packrendering.Glyphs;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;

/**
 * Frames a dialog body line so the client's white focus outline never shows: no menu draws a focus mark.
 * The outline comes first, so a cover row in the colours under it hides all of it.
 * The line's art follows the cover. The row advances 0, centred on the box; a move keeps the width.
 */
public final class FocusRing {

    /** A body line's box is this much wider than its art, so the ring stands clear of it. */
    public static final int MARGIN = 10;

    /** What the ring lies on. */
    public enum Ground {
        /** The panel's grey on every side: the line is narrower than the panel's inside. */
        PANEL(false, false),
        /**
         * The panel's bevel at left and right, for a line as wide as the panel's inside.
         * The left column lies on the white bevel, where the outline cannot be seen, the right on its dark.
         */
        BEVEL(true, false),
        /** As {@link #PANEL}, for a panel's last line, whose bottom row lies on the panel's black border. */
        PANEL_FOOT(false, true),
        /** As {@link #BEVEL}, for a panel's last line, whose bottom row lies on the panel's black border. */
        BEVEL_FOOT(true, true);

        private final boolean bevel;
        private final boolean foot;

        Ground(final boolean bevel, final boolean foot) {
            this.bevel = bevel;
            this.foot = foot;
        }
    }

    private static final int ROW = 9;
    private static final int BOX = 8;
    private static final int PADDING = 8;
    private static final int SIDE = 0;
    private static final int SHADE = 1;
    private static final int SHADE_FOOT = 2;
    private static final int TOP_RUNS = 3;
    private static final int BOTTOM_RUNS = 12;
    private static final int FOOT_RUNS = 21;
    private static final int RUN_COUNT = 9;
    private static final int SIDE_FOOT = 30;
    private static final int BEVEL_FOOT = 31;

    /** A full-width line's box is this much narrower than the panel that it draws. */
    private static final int PANEL_INSET = 4;

    private static final Map<Integer, List<String>> RINGS = Map.ofEntries(
            Map.entry(17, Glyphs.UI_RING_17),
            Map.entry(26, Glyphs.UI_RING_26),
            Map.entry(35, Glyphs.UI_RING_35),
            Map.entry(44, Glyphs.UI_RING_44),
            Map.entry(53, Glyphs.UI_RING_53),
            Map.entry(62, Glyphs.UI_RING_62),
            Map.entry(71, Glyphs.UI_RING_71),
            Map.entry(80, Glyphs.UI_RING_80),
            Map.entry(89, Glyphs.UI_RING_89),
            Map.entry(98, Glyphs.UI_RING_98),
            Map.entry(107, Glyphs.UI_RING_107),
            Map.entry(116, Glyphs.UI_RING_116),
            Map.entry(125, Glyphs.UI_RING_125),
            Map.entry(134, Glyphs.UI_RING_134),
            Map.entry(143, Glyphs.UI_RING_143),
            Map.entry(152, Glyphs.UI_RING_152),
            Map.entry(233, Glyphs.UI_RING_233));

    /** The fewest text rows a multi-row framed line has: its art and the row that keeps the box wide. */
    public static final int MIN_ROWS = 2;

    /** One text row, whose own advance sets the box width so the box is 17 px high. */
    public static final int SINGLE_ROW = 1;

    private FocusRing() {}

    /** The box width of a line whose art is {@code art} wide. */
    public static int box(final int art) {
        return art + MARGIN;
    }

    /**
     * Returns {@code line}, one text row that advances {@code art}, framed on {@code ground} in {@code rows} rows.
     * The box is {@code art} + {@link #MARGIN} wide.
     */
    public static Component frame(final Component line, final int art, final int rows, final Ground ground) {
        return frame(line, art, rows, ground, Map.of());
    }

    /**
     * As {@link #frame(Component, int, int, Ground)}, with {@code below} drawn on the lower text rows.
     * Each entry maps a row from 1 to {@code rows - 1} to art that advances 0 from the left edge of {@code line}.
     */
    public static Component frame(
            final Component line,
            final int art,
            final int rows,
            final Ground ground,
            final Map<Integer, Component> below) {
        final int width = box(art);
        final int left = left(width, rows);
        final int height = ROW * rows + BOX;
        final List<String> ring = RINGS.get(height);
        if (ring == null) {
            throw new IllegalArgumentException("the pack has no focus ring " + height + " px high");
        }
        final String font = Glyphs.FONT_UI_RING;
        final Pen pen = Pen.start();
        // The bevel's white column needs a cover only at the rounded foot; a side over a foot keeps its shade.
        final int from = ground.bevel ? left + 1 : left;
        final int to = ground.bevel ? left + width - 1 : left + width;
        final int side = ground.foot ? SIDE_FOOT : SIDE;
        if (!ground.bevel) {
            pen.moveTo(left).art(font, ring.get(side), 1);
        } else if (ground.foot) {
            pen.moveTo(left).art(font, ring.get(BEVEL_FOOT), 1);
        }
        final int right = ground.bevel ? (ground.foot ? SHADE_FOOT : SHADE) : side;
        pen.moveTo(left + width - 1).art(font, ring.get(right), 1);
        pen.moveTo(from).runs(font, ring.subList(TOP_RUNS, TOP_RUNS + RUN_COUNT), to - from);
        final int bottom = ground.foot ? FOOT_RUNS : BOTTOM_RUNS;
        pen.moveTo(from).runs(font, ring.subList(bottom, bottom + RUN_COUNT), to - from);
        pen.moveTo(left + (width - art) / 2).append(line, art);
        return rows(pen, art, rows, below);
    }

    /**
     * Returns {@code line} framed inside a centered {@code boxWidth} by {@code 9 * rows + 8} box.
     * {@code line} advances 0 and draws from the box's left edge over the cover that hides the client's focus outline.
     */
    public static Component frameBox(final Component line, final int boxWidth, final int rows, final Ground ground) {
        final int left = left(boxWidth, rows);
        final int height = ROW * rows + BOX;
        final List<String> ring = RINGS.get(height);
        if (ring == null) {
            throw new IllegalArgumentException("the pack has no focus ring " + height + " px high");
        }
        final String font = Glyphs.FONT_UI_RING;
        final Pen pen = Pen.start();
        final int from = ground.bevel ? left + 1 : left;
        final int to = ground.bevel ? left + boxWidth - 1 : left + boxWidth;
        final int side = ground.foot ? SIDE_FOOT : SIDE;
        if (!ground.bevel) {
            pen.moveTo(left).art(font, ring.get(side), 1);
        } else if (ground.foot) {
            pen.moveTo(left).art(font, ring.get(BEVEL_FOOT), 1);
        }
        final int right = ground.bevel ? (ground.foot ? SHADE_FOOT : SHADE) : side;
        pen.moveTo(left + boxWidth - 1).art(font, ring.get(right), 1);
        pen.moveTo(from).runs(font, ring.subList(TOP_RUNS, TOP_RUNS + RUN_COUNT), to - from);
        final int bottom = ground.foot ? FOOT_RUNS : BOTTOM_RUNS;
        pen.moveTo(from).runs(font, ring.subList(bottom, bottom + RUN_COUNT), to - from);
        pen.moveTo(left).append(line, 0);
        if (rows == SINGLE_ROW) {
            return pen.build(boxWidth - PADDING);
        }
        Component framed = pen.build(0);
        for (int row = 1; row < rows; row++) {
            framed = framed.append(Component.newline());
            if (row == 1) {
                framed = framed.append(Pen.start().move(boxWidth - PADDING).build());
            }
        }
        return framed;
    }

    /**
     * Returns {@code line} framed by {@code panel}, the art of the panel that the line draws, in {@code rows} rows.
     * The box spans the panel from 2 inside its left edge to 3 inside its right and from its top to its foot.
     * The panel drawn over the client's outline hides all of it: the pack fills the two corners the box reaches.
     */
    static Component panel(
            final Component line,
            final int art,
            final int rows,
            final DialogPanel panel,
            final Component drawn,
            final Map<Integer, Component> below) {
        final int width = box(art);
        if (width != panel.width() - PANEL_INSET || ROW * rows + BOX != panel.height()) {
            throw new IllegalArgumentException("a box " + width + " by " + (ROW * rows + BOX) + " misses " + panel);
        }
        return buildPanel(line, art, rows, width, drawn, below);
    }

    /**
     * Returns {@code line} as the top band of {@code panel} in {@code rows} rows, drawing the whole panel beneath.
     * For multi-body dialogs whose later bodies fill the rest of the panel below this band.
     */
    static Component panelHeader(
            final Component line,
            final int art,
            final int rows,
            final DialogPanel panel,
            final Component drawn,
            final Map<Integer, Component> below) {
        final int width = box(art);
        if (width != panel.width() - PANEL_INSET || ROW * rows + BOX > panel.height()) {
            throw new IllegalArgumentException(
                    "a header box " + width + " by " + (ROW * rows + BOX) + " misses " + panel);
        }
        return buildPanel(line, art, rows, width, drawn, below);
    }

    private static Component buildPanel(
            final Component line,
            final int art,
            final int rows,
            final int width,
            final Component drawn,
            final Map<Integer, Component> below) {
        final int left = left(width, rows);
        final Pen pen = Pen.start();
        pen.moveTo(left + width / 2).append(drawn, 0);
        pen.moveTo(left + (width - art) / 2).append(line, art);
        return rows(pen, art, rows, below);
    }

    /** Where the box's left edge stands from where the client starts the text row. */
    private static int left(final int width, final int rows) {
        if (rows < SINGLE_ROW) {
            throw new IllegalArgumentException("a framed line has at least " + SINGLE_ROW + " row, not " + rows);
        }
        return rows == SINGLE_ROW ? -(PADDING / 2) : -(width / 2);
    }

    private static Component rows(final Pen pen, final int art, final int rows, final Map<Integer, Component> below) {
        final int width = box(art);
        for (final int row : below.keySet()) {
            if (row < 1 || row >= rows) {
                throw new IllegalArgumentException("a framed line of " + rows + " rows has no lower row " + row);
            }
        }
        if (rows == SINGLE_ROW) {
            return pen.build(width - PADDING);
        }
        // A lower row advances the box's text width, so the client starts it at the text's left edge.
        final int lineLeft = (width - PADDING - art) / 2;
        Component framed = pen.build(0);
        for (int row = 1; row < rows; row++) {
            framed = framed.append(Component.newline());
            final Component drawn = below.get(row);
            if (drawn != null) {
                framed = framed.append(
                        Pen.start().move(lineLeft).append(drawn, 0).build(width - PADDING));
            } else if (row == 1) {
                framed = framed.append(Pen.start().move(width - PADDING).build());
            }
        }
        return framed;
    }
}
