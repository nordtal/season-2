package eu.nordtal.season.packrendering.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packrendering.Glyphs;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Test;

/** Tests free placement, card grids, item pictures, scroll columns and disabled controls on the dialog canvas. */
class DialogCanvasTest {

    private static final ClickEvent UP = ClickEvent.suggestCommand("up");
    private static final ClickEvent DOWN = ClickEvent.suggestCommand("down");
    private static final ClickEvent PAGE_UP = ClickEvent.suggestCommand("page_up");
    private static final ClickEvent PAGE_DOWN = ClickEvent.suggestCommand("page_down");

    @Test
    void aFullPanelCanvasSpansItsPanelAndDrawsItUnderItsArt() {
        for (final DialogPanel panel : List.of(DialogPanel.WIDE_161, DialogPanel.RIDE_161, DialogPanel.COMPACT_116)) {
            final DialogCanvas canvas = DialogCanvas.of(panel);
            final DialogTitle title = DialogTitle.of(panel).header(Symbol.MEDAL, "Ziele", List.of());
            final Component framed = canvas.build(title);
            final Component built = title.build();

            assertEquals(DialogTitle.NET_WIDTH, Advances.of(built), panel + " title");
            assertFalse(
                    CompositionTest.text(built).contains(panel.tiles().getFirst()), panel + " title draws no panel");
            assertTrue(
                    CompositionTest.text(framed).contains(panel.tiles().getFirst()), panel + " line draws the panel");
            assertEquals(panel.contentWidth(), canvas.width(), panel + " content width");
            assertEquals(panel.contentHeight(), canvas.height(), panel + " content height");
            assertEquals(BodyColumn.PANEL_TO_CONTENT, canvas.top(), panel + " content under the header");
            assertEquals(panel.height(), 9 * canvas.rows() + 8, panel + " box from the panel's top to its foot");
            assertEquals(canvas.rows(), Advances.rows(framed).size(), panel + " framed rows");
            assertEquals(0, Advances.rows(framed).getFirst(), panel + " row 0 advances 0");
        }
    }

    @Test
    void aFullPanelCanvasRefusesAPanelOfNoWholeTextRowsAGroundAndAnotherPanelsTitle() {
        assertThrows(IllegalArgumentException.class, () -> DialogCanvas.of(DialogPanel.STATION_48));
        assertThrows(
                IllegalStateException.class,
                () -> DialogCanvas.of(DialogPanel.WIDE_161).build(FocusRing.Ground.PANEL));
        final DialogTitle other = DialogTitle.of(DialogPanel.COMPACT_116);
        assertThrows(
                IllegalArgumentException.class,
                () -> DialogCanvas.of(DialogPanel.WIDE_161).build(other));
        assertThrows(
                IllegalStateException.class,
                () -> DialogCanvas.of(DialogPanel.WIDE_161).build(DialogTitle.of(DialogPanel.WIDE_161, 50)));
    }

    @Test
    void everySymbolAdvancesWhatThePenCounts() {
        for (final Symbol symbol : Symbol.values()) {
            final Component drawn = Pen.start().symbol(0, symbol, Colours.INK).build();
            assertEquals(Symbol.ADVANCE, Advances.of(drawn), symbol.name());
        }
    }

    @Test
    void aSingleRowFocusRingFitsInOneLineAndAdvancesToTheBoxWidth() {
        for (final FocusRing.Ground ground : FocusRing.Ground.values()) {
            final Component framed = FocusRing.frame(Pen.start().move(60).build(), 60, FocusRing.SINGLE_ROW, ground);
            assertEquals(List.of(FocusRing.box(60) - 8), Advances.rows(framed), ground.name());
        }
    }

    @Test
    void anItemPictureFallsBackToASymbolWhenNoAtlasSpriteExists() {
        final ItemPicture missing = ItemPicture.of("minecraft:no_such_item", Symbol.PICKAXE, Colours.ACCENT);
        assertFalse(missing.hasSprite());
        assertEquals(Symbol.ADVANCE, missing.advance());

        final ItemPicture diamond = ItemPicture.of("minecraft:diamond", Symbol.PICKAXE, Colours.ACCENT);
        assertTrue(diamond.hasSprite());
        assertEquals(Advances.OBJECT, diamond.advance());
    }

    @Test
    void aSpriteStandsOnTheTextRowNearestItsYAndKeepsItsX() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.COMPACT_116);
        final ItemPicture diamond = ItemPicture.of("minecraft:diamond", Symbol.PICKAXE, Colours.ACCENT);
        // A sprite's top stands 1 px above its row's letters, 3 px under the box's top on the first row.
        assertEquals(3, canvas.top() + canvas.spriteY(3 - canvas.top()));
        assertEquals(3, canvas.spriteY(3));
        assertEquals(3, canvas.spriteY(7));
        assertEquals(12, canvas.spriteY(8));
        assertEquals(21, canvas.spriteY(21));
        assertThrows(IllegalArgumentException.class, () -> canvas.spriteY(-canvas.top() - 6));
        assertThrows(IllegalArgumentException.class, () -> canvas.spriteY(canvas.height() + 9));

        final List<int[]> placed = List.of(new int[] {40, -6}, new int[] {10, 3}, new int[] {60, 21});
        canvas.itemPicture(40, -6, diamond, BodyLine.Press.NONE)
                .face(10, 3, new UUID(0, 1))
                .itemPicture(60, 21, diamond, BodyLine.Press.NONE)
                .text(0, 0, "Kit", Colours.INK);
        final Component framed = canvas.build(DialogTitle.of(DialogPanel.COMPACT_116));

        final List<Integer> rows = Advances.rows(framed);
        assertEquals(canvas.rows(), rows.size());
        final List<Advances.Spot> spots = Advances.objects(framed);
        assertEquals(placed.size(), spots.size());
        final int box = FocusRing.box(canvas.width());
        for (int index = 0; index < placed.size(); index++) {
            final int x = placed.get(index)[0];
            final int y = placed.get(index)[1];
            final Advances.Spot spot = spots.get(index);
            assertEquals(canvas.top() + y, 3 + 9 * spot.row(), "sprite at y " + y);
            // The client starts a centred row half its advance left of the box's middle.
            assertEquals(-(box / 2) + 5 + x, -(rows.get(spot.row()) / 2) + spot.x(), "sprite at x " + x);
        }
    }

    @Test
    void disabledControlsRefuseClickCallbacks() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.WIDE_161);
        final BodyLine.Press click = new BodyLine.Press(UP, null);
        assertThrows(
                IllegalArgumentException.class, () -> canvas.plate(0, 0, 80, null, "Abgeben", Look.DISABLED, click));
        assertThrows(
                IllegalArgumentException.class,
                () -> canvas.symbolPlate(0, 0, Symbol.UP, Colours.FAINT, Look.DISABLED, click, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> canvas.row(0, 0, 120, null, null, "Hafen", "120 m", Look.DISABLED, click));

        // BodyLine.button itself enforces the guard even when called directly outside DialogCanvas.
        assertThrows(
                IllegalArgumentException.class,
                () -> BodyLine.start().button(click, part -> part.plate(80, null, "Abgeben", Look.DISABLED)));
        assertThrows(
                IllegalArgumentException.class,
                () -> BodyLine.start()
                        .button(click, part -> part.symbolPlate(Symbol.UP, Colours.FAINT, Look.DISABLED)));
        assertThrows(
                IllegalArgumentException.class,
                () -> BodyLine.start()
                        .button(click, part -> part.row(120, null, null, "Hafen", "120 m", Look.DISABLED)));
        assertThrows(
                IllegalArgumentException.class,
                () -> BodyLine.start()
                        .button(
                                click,
                                part -> part.card(120, Symbol.HANDIN, "Eisen", "Geschafft", 1.0, true, Look.DISABLED)));
        assertThrows(
                IllegalArgumentException.class,
                () -> BodyLine.start().button(click, part -> part.cardPlate(121, Look.DISABLED)));
    }

    @Test
    void theMilestoneRailShowsAllMilestonesWhenTheyFit() {
        final List<MilestoneRail.Node> one = MilestoneRail.nodes(1, 0, 207);
        assertEquals(1, one.size());
        assertEquals(MilestoneRail.State.CURRENT, one.getFirst().state());
        assertFalse(one.getFirst().faded());

        final List<MilestoneRail.Node> seven = MilestoneRail.nodes(7, 3, 207);
        assertEquals(
                List.of(0, 1, 2, 3, 4, 5, 6),
                seven.stream().map(MilestoneRail.Node::index).toList());
        assertEquals(0, seven.getFirst().x());
        assertEquals(207, seven.getLast().x() + seven.getLast().width());
        assertTrue(seven.get(0).faded());
        assertTrue(seven.get(2).faded());
        assertFalse(seven.get(3).faded());
        assertFalse(seven.get(6).faded());
        assertTrue(MilestoneRail.segments(seven, 7, 3).stream().noneMatch(MilestoneRail.Segment::elided));
    }

    @Test
    void theMilestoneRailPacksTwentyMilestonesWithCompactElisionMarks() {
        final List<MilestoneRail.Node> twentyFirst = MilestoneRail.nodes(20, 0, 207);
        assertTrue(twentyFirst.size() >= 12, "expected at least 12 nodes, got " + twentyFirst.size());
        assertEquals(0, twentyFirst.getFirst().index());
        assertEquals(19, twentyFirst.getLast().index());
        assertEquals(207, twentyFirst.getLast().x() + twentyFirst.getLast().width());
        assertFalse(twentyFirst.getLast().faded(), "last milestone is never faded");
        final List<MilestoneRail.Segment> firstSegs = MilestoneRail.segments(twentyFirst, 20, 0);
        assertEquals(1, firstSegs.stream().filter(MilestoneRail.Segment::elided).count());
        assertTrue(firstSegs.getLast().elided());
        assertEquals(
                MilestoneRail.ELLIPSIS_GAP,
                firstSegs.getLast().endX() - firstSegs.getLast().startX());

        final List<MilestoneRail.Node> twentyMid = MilestoneRail.nodes(20, 9, 207);
        assertTrue(twentyMid.size() >= 11, "expected at least 11 nodes, got " + twentyMid.size());
        assertEquals(0, twentyMid.getFirst().index());
        assertEquals(19, twentyMid.getLast().index());
        assertTrue(twentyMid.stream().anyMatch(n -> n.index() == 9 && n.state() == MilestoneRail.State.CURRENT));
        assertEquals(207, twentyMid.getLast().x() + twentyMid.getLast().width());
        final List<MilestoneRail.Segment> midSegs = MilestoneRail.segments(twentyMid, 20, 9);
        assertTrue(midSegs.getFirst().elided());
        assertTrue(midSegs.getLast().elided());
        assertEquals(
                MilestoneRail.ELLIPSIS_GAP,
                midSegs.getFirst().endX() - midSegs.getFirst().startX());
        assertEquals(
                MilestoneRail.ELLIPSIS_GAP,
                midSegs.getLast().endX() - midSegs.getLast().startX());
        for (int i = 0; i < twentyMid.size() - 1; i++) {
            assertTrue(
                    twentyMid.get(i).x() + twentyMid.get(i).width() + MilestoneRail.MIN_GAP
                            <= twentyMid.get(i + 1).x(),
                    "nodes must not overlap at " + i);
        }

        final List<MilestoneRail.Node> twentyLast = MilestoneRail.nodes(20, 19, 207);
        assertTrue(twentyLast.size() >= 13, "expected at least 13 nodes, got " + twentyLast.size());
        assertEquals(0, twentyLast.getFirst().index());
        assertEquals(19, twentyLast.getLast().index());
        assertFalse(twentyLast.getLast().faded());
        assertEquals(MilestoneRail.State.CURRENT, twentyLast.getLast().state());
        final List<MilestoneRail.Segment> lastSegs = MilestoneRail.segments(twentyLast, 20, 19);
        assertEquals(1, lastSegs.stream().filter(MilestoneRail.Segment::elided).count());
        assertTrue(lastSegs.getFirst().elided());
    }

    @Test
    void theHeaderBandRailCounterAndLeftFramedFocusRingComposeAgainstThePack() {
        final DialogCanvas header = DialogCanvas.header(DialogPanel.WIDE_161, 3)
                .rail(0, 3, 207, 20, 9)
                .counterBadge(232, 0, 34, Symbol.WHEEL, Colours.ACCENT, "2", Colours.TITLE, BodyLine.Press.NONE);
        final DialogTitle title = DialogTitle.of(DialogPanel.WIDE_161).header(Symbol.FLAG, "Objectives", List.of());
        final Component framed = header.build(title);
        assertEquals(3, Advances.rows(framed).size());
        assertEquals(0, Advances.rows(framed).getFirst());

        final Component leftOne =
                FocusRing.frameBox(Pen.start().build(0), 248, FocusRing.SINGLE_ROW, FocusRing.Ground.PANEL);
        assertEquals(List.of(240), Advances.rows(leftOne));

        final Component leftFoot = FocusRing.frameBox(Pen.start().build(0), 248, 3, FocusRing.Ground.PANEL_FOOT);
        assertEquals(List.of(0, 240, 0), Advances.rows(leftFoot));
    }

    @Test
    void theRailDarkFieldAndVariableBarComposeOnTheWidePanel() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.WIDE_161)
                .rail(0, 2, 223, 12, 5)
                .darkField(5, 29, ItemPicture.SMALL_FIELD)
                .varBar(32, 43, 50, 0.5, 0.25, false);
        final DialogTitle title = DialogTitle.of(DialogPanel.WIDE_161).header(Symbol.FLAG, "Objectives", List.of());
        final Component framed = canvas.build(title);
        assertEquals(canvas.rows(), Advances.rows(framed).size());
        assertEquals(0, Advances.rows(framed).getFirst(), "row 0 must advance 0 so the panel stays centred");
    }

    @Test
    void aWideObjectivesCanvasDrawsTheBoldHeaderSevenInsideThePanel() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.WIDE_161);
        final ItemPicture iron = ItemPicture.of("minecraft:iron_ingot", Symbol.HANDIN, Colours.ACCENT);
        final ItemPicture wood = ItemPicture.of("minecraft:oak_log", Symbol.HANDIN, Colours.FAINT);
        final ScrollState scroll = ScrollState.of(3, 2, 0);
        canvas.rail(0, 3, 222, 7, 3)
                .counterBadge(232, 0, 34, Symbol.WHEEL, Colours.ACCENT, "2", Colours.TITLE, BodyLine.Press.NONE)
                .darkField(5, 23, ItemPicture.SMALL_FIELD)
                .itemPicture(12, 30, iron, BodyLine.Press.NONE)
                .varBar(32, 38, 50, 0.5, 0.0, false)
                .plate(54, 51, 62, Symbol.HANDIN, "Hand in", Look.PRIMARY, BodyLine.Press.NONE)
                .darkField(130, 86, ItemPicture.SMALL_FIELD)
                .itemPicture(137, 93, wood, BodyLine.Press.NONE)
                .itemPicture(12, 93, ItemPicture.symbol(Symbol.SWORDS, Colours.ACCENT), BodyLine.Press.NONE)
                .scrollColumn(249, 24, scroll, UP, DOWN, PAGE_UP, PAGE_DOWN, "Up", "Down");
        final DialogTitle title = DialogTitle.of(DialogPanel.WIDE_161).header(Symbol.FLAG, "Objectives", List.of());
        final Component framed = canvas.build(title);

        assertEquals(DialogTitle.NET_WIDTH, Advances.of(title.build()));
        assertEquals(0, Advances.rows(framed).getFirst());
        // Framed row 0 starts on the box's centre, which is the panel's.
        assertEquals(
                DialogTitle.MARGIN + Symbol.BEFORE_TEXT - DialogPanel.WIDE_161.width() / 2,
                Advances.firstTextX(framed, "Objectives"),
                "the header's name stands 7 and a symbol inside the panel's left edge");
    }

    @Test
    void theScrollColumnOmitsCallbacksOnDisabledArrowsAndThePositionStrip() {
        final ScrollState atTop = ScrollState.of(6, 2, 0);
        assertFalse(atTop.canScrollUp());
        assertTrue(atTop.canScrollDown());
        final Component topBuilt = DialogCanvas.of(DialogPanel.WIDE_161)
                .scrollColumn(249, 24, atTop, UP, DOWN, PAGE_UP, PAGE_DOWN, "Up", "Down")
                .build(DialogTitle.of(DialogPanel.WIDE_161));
        final List<ClickEvent> topClicks = new ArrayList<>();
        collectClicks(topBuilt, topClicks);
        assertFalse(topClicks.contains(UP), "disabled up arrow must carry no callback");
        assertFalse(topClicks.contains(PAGE_UP), "no track space above the strip at top");
        assertTrue(topClicks.contains(DOWN));
        assertTrue(topClicks.contains(PAGE_DOWN));

        final ScrollState atBottom = ScrollState.of(6, 2, 4);
        assertTrue(atBottom.canScrollUp());
        assertFalse(atBottom.canScrollDown());
        final Component bottomBuilt = DialogCanvas.of(DialogPanel.WIDE_161)
                .scrollColumn(249, 24, atBottom, UP, DOWN, PAGE_UP, PAGE_DOWN, "Up", "Down")
                .build(DialogTitle.of(DialogPanel.WIDE_161));
        final List<ClickEvent> bottomClicks = new ArrayList<>();
        collectClicks(bottomBuilt, bottomClicks);
        assertTrue(bottomClicks.contains(UP));
        assertTrue(bottomClicks.contains(PAGE_UP));
        assertFalse(bottomClicks.contains(DOWN), "disabled down arrow must carry no callback");
        assertFalse(bottomClicks.contains(PAGE_DOWN), "no track space below the strip at bottom");
    }

    @Test
    void interactiveButtonLeavesSpaceMovesUnstyledSoNoPhantomHitboxAppearsOnRowZero() {
        final BodyLine.Press press = new BodyLine.Press(UP, Tooltip.hover("All Stations", null, null));
        final Component built = BodyLine.start(120)
                .button(press, part -> part.plate(80, Symbol.LIST, "All Stations", Look.NORMAL))
                .build();
        assertEquals(80, Advances.of(built));
        final int[] counts = {0, 0};
        checkSpaceEvents(built, false, counts);
        assertTrue(counts[0] > 0, "drawn glyphs must keep click and hover events");
        assertTrue(counts[1] > 0, "space moves must exist inside the plate");
    }

    private static void checkSpaceEvents(final Component component, final boolean inheritedEvent, final int[] counts) {
        final boolean hasEvent = inheritedEvent || component.clickEvent() != null || component.hoverEvent() != null;
        if (component instanceof final TextComponent text && !text.content().isEmpty()) {
            final String font = text.font() == null ? "" : text.font().asString();
            if (Glyphs.FONT_UI_SPACE.equals(font) || Glyphs.FONT_UI_SILENT.equals(font)) {
                assertFalse(hasEvent, "space component must carry no click or hover event: " + font);
                counts[1]++;
            } else {
                assertFalse(text.content().contains(" "), "interactive text run must not contain raw space");
                assertTrue(hasEvent, "drawn glyph must carry click or hover event");
                counts[0]++;
            }
        }
        component.children().forEach(child -> checkSpaceEvents(child, hasEvent, counts));
    }

    private static void collectClicks(final Component component, final List<ClickEvent> clicks) {
        final ClickEvent click = component.clickEvent();
        if (click != null && !clicks.contains(click)) {
            clicks.add(click);
        }
        component.children().forEach(child -> collectClicks(child, clicks));
    }
}
