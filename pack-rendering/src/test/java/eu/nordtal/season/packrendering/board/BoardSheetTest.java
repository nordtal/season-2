package eu.nordtal.season.packrendering.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.board.BoardSheet.AuraLine;
import eu.nordtal.season.packrendering.board.BoardSheet.Cell;
import eu.nordtal.season.packrendering.board.BoardSheet.ObjectiveLine;
import eu.nordtal.season.packrendering.board.BoardSheet.Sheet;
import eu.nordtal.season.packrendering.ui.Letters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

class BoardSheetTest {

    private static String plain(final Component text) {
        final StringBuilder words = new StringBuilder();
        if (text instanceof final TextComponent own) {
            words.append(own.content());
        }
        text.children().forEach(child -> words.append(plain(child)));
        return words.toString();
    }

    private static List<AuraLine> lines(final long... auras) {
        final List<AuraLine> lines = new ArrayList<>();
        for (int index = 0; index < auras.length; index++) {
            lines.add(new AuraLine(new UUID(0, index), "Player" + index, auras[index]));
        }
        return lines;
    }

    @Test
    void anAmountIsGreenAboveZeroRedBelowAndFadedAtZero() {
        assertEquals(BoardSheet.GREEN, BoardSheet.amount(48210, Locale.ENGLISH).color());
        assertEquals("48,210", BoardSheet.amount(48210, Locale.ENGLISH).content());
        assertEquals("48.210", BoardSheet.amount(48210, Locale.GERMAN).content());
        assertEquals(BoardSheet.RED, BoardSheet.amount(-1260, Locale.ENGLISH).color());
        assertEquals("−1,260", BoardSheet.amount(-1260, Locale.ENGLISH).content());
        assertEquals(BoardSheet.FADED, BoardSheet.amount(0, Locale.ENGLISH).color());
    }

    @Test
    void theFirstThreeRanksCarryAShieldAndTheOthersANumber() {
        final Sheet sheet = BoardSheet.aura("Aura Top 10", "nobody", lines(5, 4, 3, 2), Locale.ENGLISH);
        assertEquals(4, sheet.texts().size());
        assertTrue(sheet.bars().isEmpty());
        final String[] ranks = plain(sheet.texts().get(1).text()).split("\n", -1);
        assertEquals(Glyphs.BOARD_SHIELD_SMALL_1 + Glyphs.BOARD_SPACE_MINUS_1, ranks[0]);
        assertEquals(Glyphs.BOARD_SHIELD_SMALL_3 + Glyphs.BOARD_SPACE_MINUS_1, ranks[2]);
        assertEquals("4.", ranks[3]);
    }

    @Test
    void aLineUnderTheTitleShrinksToTheSheet() {
        final Cell fits = BoardSheet.aura("Aura", "Nobody yet", List.of(), Locale.ENGLISH)
                .texts()
                .get(1);
        final Cell wide = BoardSheet.aura("Aura", "Nobody has earned any aura yet", List.of(), Locale.ENGLISH)
                .texts()
                .get(1);
        assertEquals(0.52f, fits.scaleX());
        assertTrue(wide.scaleX() < fits.scaleX());
        assertTrue(wide.scaleX() * Letters.width("Nobody has earned any aura yet") <= 70.01f);
    }

    @Test
    void aNameTooWideForItsRowIsCutBeforeTheAmount() {
        final String wide = "W".repeat(16);
        final List<AuraLine> lines = List.of(new AuraLine(new UUID(0, 1), wide, 100_000), lines(5).get(0));
        final String[] names = plain(BoardSheet.aura("Aura", "nobody", lines, Locale.ENGLISH)
                        .texts()
                        .get(2)
                        .text())
                .split("\n", -1);
        assertTrue(names[0].endsWith(Letters.ELLIPSIS));
        assertTrue(names[0].length() < wide.length());
        assertEquals(" Player0", names[1]);
    }

    @Test
    void aBoardWithFewerThanTenPlayersKeepsItsFirstRowAtTheTop() {
        final Sheet few = BoardSheet.aura("Aura", "nobody", lines(5), Locale.ENGLISH);
        final Sheet full = BoardSheet.aura("Aura", "nobody", lines(10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0), Locale.ENGLISH);
        for (int column = 1; column <= 3; column++) {
            final String[] lines = plain(few.texts().get(column).text()).split("\n", -1);
            assertEquals(BoardSheet.AURA_ROWS + 1, lines.length);
            assertEquals(lines.length, plain(full.texts().get(column).text()).split("\n", -1).length);
            assertTrue(lines[lines.length - 1].isBlank() && !lines[lines.length - 1].isEmpty());
        }
        assertFalse(plain(full.texts().get(2).text()).contains("Player10"), "the eleventh player has no row");
    }

    @Test
    void anEmptyAuraBoardShowsItsNoteUnderTheTitle() {
        final Sheet sheet = BoardSheet.aura("Aura", "Nobody has earned any aura yet.", List.of(), Locale.ENGLISH);
        assertEquals(2, sheet.texts().size());
        assertEquals(
                "Nobody has earned any aura yet.", plain(sheet.texts().get(1).text()));
        assertEquals(BoardSheet.FADED, sheet.texts().get(1).text().color());
    }

    @Test
    void aColumnPutsItsNamedEdgeWhereItIsTold() {
        final Cell left = BoardSheet.column(-0.5, 2.0, List.of(Component.text("a")), 10, BoardSheet.Align.LEFT);
        final Cell right = BoardSheet.column(0.5, 2.0, List.of(Component.text("a")), 10, BoardSheet.Align.RIGHT);
        // Ten spaces are 40 pixels, one block at scale 1 and 0.58 block at the row scale.
        assertEquals(-0.5 + 0.29, left.x(), 1e-6);
        assertEquals(0.5 - 0.29, right.x(), 1e-6);
        assertEquals(2.0 - 0.145, left.y(), 1e-6);
        assertEquals("a\n" + " ".repeat(10), plain(left.text()));
    }

    @Test
    void anObjectiveRowHasItsNameItsLabelAndABarFilledToItsRatio() {
        final Sheet sheet = BoardSheet.objectives(
                "Objectives",
                "Into the Nether",
                null,
                List.of(
                        new ObjectiveLine("Mine diamonds", "40 / 64", 0.5, false),
                        new ObjectiveLine("Brew potions", "done", 1.0, true),
                        new ObjectiveLine("Trade emeralds", "0 / 30", 0.0, false)));
        assertEquals(2 + 3 * 2, sheet.texts().size());
        assertEquals(BoardSheet.RED, sheet.texts().get(1).text().color());
        assertEquals(5, sheet.bars().size(), "an objective nobody started has no filled bar");

        final Cell empty = sheet.bars().get(0);
        final Cell half = sheet.bars().get(1);
        assertEquals(BoardSheet.BAR_EMPTY, empty.background());
        assertEquals(BoardSheet.BAR_FILLING, half.background());
        assertEquals(1.9 / 0.125, empty.scaleX(), 1e-4);
        assertEquals(empty.scaleX() / 2, half.scaleX(), 1e-4);
        assertTrue(half.z() > empty.z(), "the filled bar lies in front of the empty one");
        assertEquals(BoardSheet.BAR_DONE, sheet.bars().get(3).background());

        final Component done = sheet.texts().get(5).text().children().get(0);
        assertEquals(BoardSheet.GREEN, done.color());
        assertEquals(TextDecoration.State.TRUE, done.decoration(TextDecoration.BOLD));
        assertEquals(0.33, sheet.texts().get(2).y() - sheet.texts().get(4).y(), 1e-6);
    }

    @Test
    void manyObjectivesMoveCloserAndShrinkInsteadOfLeavingTheSheet() {
        final List<ObjectiveLine> lines = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            lines.add(new ObjectiveLine("Objective " + index, "1 / 2", 0.5, false));
        }
        final Sheet sheet = BoardSheet.objectives("Objectives", "Milestone", null, lines);
        final Cell last = sheet.texts().get(sheet.texts().size() - 1);
        assertTrue(last.scaleY() < 0.58f);
        assertEquals(1.18 - 0.25 * last.scaleY(), last.y(), 1e-6);
    }

    @Test
    void aSeasonWithoutAnActiveMilestoneShowsItsNoteAndNoRows() {
        final Sheet finished = BoardSheet.objectives("Objectives", null, "All milestones completed.", List.of());
        assertEquals(2, finished.texts().size());
        assertEquals(BoardSheet.FADED, finished.texts().get(1).text().color());
        assertEquals(
                1,
                BoardSheet.objectives("Objectives", null, null, List.of())
                        .texts()
                        .size());
    }
}
