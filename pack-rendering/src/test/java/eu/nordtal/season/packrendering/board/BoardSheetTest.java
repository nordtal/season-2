package eu.nordtal.season.packrendering.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.board.BoardSheet.AuraLine;
import eu.nordtal.season.packrendering.board.BoardSheet.Cell;
import eu.nordtal.season.packrendering.board.BoardSheet.ObjectiveLine;
import eu.nordtal.season.packrendering.board.BoardSheet.Sheet;
import eu.nordtal.season.packrendering.ui.Letters;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.ImageIO;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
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

    private static String[] rows(final Cell cell) {
        return plain(cell.text()).split("\n", -1);
    }

    /** Returns the width of a column in blocks: its line of spaces at four pixels each. */
    private static double width(final Cell cell) {
        final String[] rows = rows(cell);
        return rows[rows.length - 1].length() * 4 / 40.0 * cell.scaleX();
    }

    private static double left(final Cell cell) {
        return cell.x() - width(cell) / 2;
    }

    private static double right(final Cell cell) {
        return cell.x() + width(cell) / 2;
    }

    /** Returns where a bar ends: its one space draws five pixels wide, half a pixel left of its middle. */
    private static double barEnd(final Cell bar, final int side) {
        return bar.x() + 0.0125 * bar.scaleX() + side * 0.125 * bar.scaleX() / 2;
    }

    private static ObjectiveLine objective(final String name, final long amount, final long target, final Locale in) {
        final boolean done = amount >= target;
        final String finished = in.equals(Locale.GERMAN) ? "geschafft" : "done";
        final String label = done ? finished : String.format(in, "%,d / %,d", amount, target);
        return new ObjectiveLine(name, label, Math.min(1.0, (double) amount / target), done);
    }

    /** Asserts that every objective name is whole and ends before its label, and every label at the bar's end. */
    private static void assertRowsFit(final List<ObjectiveLine> lines) {
        final Sheet sheet = BoardSheet.objectives("Ziele", "Grenzland", null, lines);
        assertEquals(2 + 2 * lines.size(), sheet.texts().size());
        for (int index = 0; index < lines.size(); index++) {
            final ObjectiveLine line = lines.get(index);
            final Cell name = sheet.texts().get(2 + 2 * index);
            final Cell label = sheet.texts().get(3 + 2 * index);
            final String[] parts = rows(name);
            final List<String> shown = List.of(parts).subList(0, parts.length - 1);
            assertEquals(line.name(), String.join(" ", shown).strip(), "the name is whole");
            assertTrue(shown.size() <= 2, line.name());
            assertEquals(-0.95, left(name), 1e-6);
            assertEquals(0.95, right(label), 1e-6);
            assertEquals(name.y(), label.y(), 1e-9, "the label shares the name's last line");
            final int labelPixels = line.done() ? Letters.boldWidth(line.label()) : Letters.width(line.label());
            assertTrue(rows(label)[1].length() * 4 >= labelPixels, "the label does not widen its column");
            final double labelStart = 0.95 - (labelPixels + 5) / 40.0 * label.scaleX();
            for (int part = 0; part < shown.size(); part++) {
                final double end = -0.95 + Letters.visibleWidth(shown.get(part)) / 40.0 * name.scaleX();
                final double limit = part == shown.size() - 1 ? labelStart : 0.95;
                assertTrue(end <= limit + 1e-6, shown.get(part) + " ends before " + line.label());
            }
            assertTrue(name.scaleX() >= 0.85f * name.scaleY() - 1e-6, "a name narrows a little at most");
        }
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
        assertEquals(3 + 4, sheet.texts().size(), "the title, two columns and a name for each row");
        assertTrue(sheet.bars().isEmpty());
        final String[] ranks = rows(sheet.texts().get(1));
        assertEquals(Glyphs.BOARD_SHIELD_SMALL_1 + Glyphs.BOARD_SPACE_MINUS_1 + " ", ranks[0]);
        assertEquals(Glyphs.BOARD_SHIELD_SMALL_3 + Glyphs.BOARD_SPACE_MINUS_1 + " ", ranks[2]);
        assertEquals("4. ", ranks[3]);
    }

    @Test
    void aLineUnderTheTitleShrinksToTheSheet() {
        final Cell fits = BoardSheet.aura("Aura", "Nobody yet", List.of(), Locale.ENGLISH)
                .texts()
                .get(1);
        final String note = "Noch hat niemand Aura verdient.";
        final Cell wide =
                BoardSheet.aura("Aura", note, List.of(), Locale.GERMAN).texts().get(1);
        assertEquals(0.52f, fits.scaleX());
        assertTrue(wide.scaleX() < fits.scaleX());
        assertTrue(wide.scaleX() * Letters.width(note) <= 70.01f);
    }

    @Test
    void aNameOfSixteenLettersIsWholeInEveryRowAndEndsBeforeItsAmount() {
        final String[] names = {"xX_DragonSlayer_", "W".repeat(16), "Herobrine_Hunter", "MMMMMMMMMMMMMMMM"};
        final long[] auras = {98_765, 87_654, 76_543, 65_432, 54_321, 43_210, 3_210, 0, -4_321, -98_765};
        final List<AuraLine> lines = new ArrayList<>();
        for (int index = 0; index < auras.length; index++) {
            lines.add(new AuraLine(new UUID(0, index), names[index % names.length], auras[index]));
        }
        for (final Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            final Sheet sheet = BoardSheet.aura("Aura", "nobody", lines, locale);
            assertEquals(3 + 10, sheet.texts().size());
            final Cell amounts = sheet.texts().get(2);
            assertEquals(0.97, right(amounts), 1e-6);
            for (int index = 0; index < auras.length; index++) {
                final boolean bold = index < 3;
                final String name = lines.get(index).name();
                final Cell cell = sheet.texts().get(3 + index);
                assertEquals(name, rows(cell)[0], "row " + (index + 1) + " shows the whole name");
                final String amount = rows(amounts)[index];
                final int taken = bold ? Letters.boldWidth(amount) : Letters.width(amount);
                final int inked = bold ? Letters.boldVisibleWidth(name) : Letters.visibleWidth(name);
                final double end = left(cell) + inked / 40.0 * cell.scaleX();
                assertTrue(end <= 0.97 - (taken + 4) / 40.0 * 0.5 + 1e-6, "row " + (index + 1) + " ends in time");
                assertTrue(cell.scaleX() >= 0.7f * 0.5f - 1e-6, "a name keeps most of its width");
                assertEquals(0.5f, cell.scaleY());
                assertEquals(sheet.texts().get(3).x() - width(sheet.texts().get(3)) / 2, left(cell), 1e-6);
            }
        }
    }

    @Test
    void aShortNameKeepsItsFullWidth() {
        final Sheet sheet = BoardSheet.aura("Aura", "nobody", lines(48_210, 5, 4, 3), Locale.ENGLISH);
        assertEquals(0.5f, sheet.texts().get(3).scaleX());
        assertEquals(0.5f, sheet.texts().get(6).scaleX());
        assertEquals("Player3", rows(sheet.texts().get(6))[0]);
    }

    @Test
    void onlyANameTooWideForAnyRowIsCutBeforeTheAmount() {
        final String wide = "W".repeat(16);
        final List<AuraLine> lines = List.of(new AuraLine(new UUID(0, 1), wide, 1_000_000_000), lines(5).get(0));
        final Sheet sheet = BoardSheet.aura("Aura", "nobody", lines, Locale.ENGLISH);
        final Cell cut = sheet.texts().get(3);
        final String shown = rows(cut)[0];
        assertTrue(shown.endsWith(Letters.ELLIPSIS));
        assertTrue(shown.length() < wide.length());
        final int taken = Letters.boldWidth(rows(sheet.texts().get(2))[0]);
        assertTrue(left(cut) + Letters.boldVisibleWidth(shown) / 40.0 * cut.scaleX() <= 0.97 - taken / 40.0 * 0.5);
        assertEquals(0.97, right(sheet.texts().get(2)), 1e-6, "a wide amount widens its column to the left");
        assertEquals("Player0", rows(sheet.texts().get(4))[0]);
    }

    @Test
    void aBoardWithFewerThanTenPlayersKeepsItsFirstRowAtTheTop() {
        final Sheet few = BoardSheet.aura("Aura", "nobody", lines(5), Locale.ENGLISH);
        final Sheet full = BoardSheet.aura("Aura", "nobody", lines(10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0), Locale.ENGLISH);
        for (int column = 1; column <= 2; column++) {
            final String[] lines = rows(few.texts().get(column));
            assertEquals(BoardSheet.AURA_ROWS + 1, lines.length);
            assertEquals(lines.length, rows(full.texts().get(column)).length);
            assertTrue(lines[lines.length - 1].isBlank() && !lines[lines.length - 1].isEmpty());
        }
        assertEquals(few.texts().get(3).y(), full.texts().get(3).y(), 1e-9);
        assertEquals(3 + 10, full.texts().size(), "the eleventh player has no row");
        assertEquals(1.22 + 9 * 0.125 - 0.125, full.texts().get(3).y(), 1e-6);
        assertEquals(1.22 - 0.125, full.texts().get(12).y(), 1e-6);
        assertEquals(full.texts().get(1).y(), full.texts().get(12).y(), 1e-6, "the last name stands in the last row");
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
        // Ten spaces are 40 pixels, one block at scale 1 and half a block at the row scale.
        assertEquals(-0.5 + 0.25, left.x(), 1e-6);
        assertEquals(0.5 - 0.25, right.x(), 1e-6);
        assertEquals(2.0 - 0.125, left.y(), 1e-6);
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
        assertEquals(BoardSheet.MILESTONE, sheet.texts().get(1).text().color());
        assertEquals(4, sheet.bars().size(), "a full bar has no empty part and an empty one no filled part");

        final Cell half = sheet.bars().get(0);
        final Cell rest = sheet.bars().get(1);
        assertEquals(BoardSheet.BAR_FILLING, half.background());
        assertEquals(BoardSheet.BAR_EMPTY, rest.background());
        assertEquals(1.9 / 0.125 / 2, half.scaleX(), 1e-4);
        assertEquals(BoardSheet.BAR_DONE, sheet.bars().get(2).background());
        assertEquals(1.9 / 0.125, sheet.bars().get(2).scaleX(), 1e-4);
        assertEquals(BoardSheet.BAR_EMPTY, sheet.bars().get(3).background());

        final Component done = sheet.texts().get(5).text().children().get(0);
        assertEquals(BoardSheet.GREEN, done.color());
        assertEquals(TextDecoration.State.TRUE, done.decoration(TextDecoration.BOLD));
    }

    @Test
    void theFilledAndTheEmptyPartOfABarLieSideBySideInOnePlane() {
        final Sheet sheet = BoardSheet.objectives(
                "Objectives", "Foothold", null, List.of(objective("Logs", 1310, 2048, Locale.ENGLISH)));
        assertEquals(2, sheet.bars().size());
        final Cell filled = sheet.bars().get(0);
        final Cell empty = sheet.bars().get(1);
        assertEquals(filled.y(), empty.y());
        assertEquals(filled.z(), empty.z());
        assertEquals(filled.scaleY(), empty.scaleY());
        assertEquals(-0.95, barEnd(filled, -1), 1e-6);
        assertEquals(barEnd(filled, 1), barEnd(empty, -1), 1e-6, "the empty part starts where the filled one ends");
        assertEquals(-0.95 + 1.9 * 1310 / 2048, barEnd(filled, 1), 1e-6);
        assertEquals(0.95, barEnd(empty, 1), 1e-6);
    }

    @Test
    void anAmountOfFiveDigitsEndsAtTheBarsRightEnd() {
        for (final Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            assertRowsFit(List.of(
                    objective("Logs", 32_768, 65_536, locale),
                    objective("Logs", 16_384, 32_768, locale),
                    objective("Logs", 32_767, 32_768, locale),
                    new ObjectiveLine("Logs", String.format(locale, "%,d / %,d", 32_768, 32_768), 1.0, false),
                    objective("Logs", 99_998, 99_999, locale),
                    objective("Logs", 32_768, 32_768, locale)));
        }
    }

    @Test
    void theLongNamesOfTheDefaultMilestonesStayLeftOfTheirAmounts() {
        assertRowsFit(List.of(
                objective("Eisenbarren", 1_000, 8_192, Locale.GERMAN),
                objective("Netheritplatten", 0, 128, Locale.GERMAN),
                objective("Baublöcke", 16_384, 32_768, Locale.GERMAN),
                objective("Shulkerschalen", 16, 16, Locale.GERMAN),
                objective("Tiefenschiefer-Diamanterz abbauen", 12, 64, Locale.GERMAN),
                objective("Netheritrüstung", 0, 5, Locale.GERMAN)));
        assertRowsFit(List.of(
                objective("Iron ingots", 1_000, 8_192, Locale.ENGLISH),
                objective("Netherite scrap", 0, 128, Locale.ENGLISH),
                objective("Building blocks", 16_384, 32_768, Locale.ENGLISH),
                objective("Shulker shells", 16, 16, Locale.ENGLISH),
                objective("Mine deepslate diamond ore", 12, 64, Locale.ENGLISH),
                objective("Netherite armor", 0, 5, Locale.ENGLISH)));
        assertRowsFit(List.of(
                objective("Eisenbarren", 100, 512, Locale.GERMAN),
                objective("Diamanten", 64, 64, Locale.GERMAN),
                objective("Feindliche Monster", 1_000, 2_000, Locale.GERMAN),
                objective("Erster Diamant", 3, 10, Locale.GERMAN)));
        assertRowsFit(List.of(objective("Tiefenschiefer-Diamanterz abbauen", 64, 64, Locale.GERMAN)));
        assertRowsFit(List.of(objective("Tiefenschiefer-Diamanterz abbauen", 16_384, 32_768, Locale.GERMAN)));
        assertRowsFit(List.of(objective("Tiefenschieferdiamanterzabbau", 16_384, 32_768, Locale.GERMAN)));
    }

    @Test
    void aNameThatFitsBesideItsAmountStaysOnOneLine() {
        final Sheet sheet = BoardSheet.objectives(
                "Ziele", "Fuß fassen", null, List.of(objective("Eisenspitzhacke", 0, 10, Locale.GERMAN)));
        assertEquals(2, rows(sheet.texts().get(2)).length);
        assertEquals(0.5f, sheet.texts().get(2).scaleX());
    }

    @Test
    void anObjectiveNameTooWideForTwoLinesIsCut() {
        final String name = "Tiefenschiefer-Diamanterz abbauen und danach alles wieder einsetzen";
        final Sheet sheet =
                BoardSheet.objectives("Ziele", "Grenzland", null, List.of(objective(name, 1, 32_768, Locale.GERMAN)));
        final String[] parts = rows(sheet.texts().get(2));
        assertEquals(3, parts.length, "two lines and the line of spaces");
        assertTrue(name.startsWith(parts[0]));
        assertTrue(parts[1].endsWith(Letters.ELLIPSIS));
        final double labelStart = 0.95 - Letters.width("1 / 32.768") / 40.0 * 0.5;
        final float narrowed = sheet.texts().get(2).scaleX();
        assertTrue(-0.95 + Letters.visibleWidth(parts[0]) / 40.0 * narrowed <= 0.95 + 1e-6);
        assertTrue(-0.95 + Letters.visibleWidth(parts[1]) / 40.0 * narrowed < labelStart);
    }

    @Test
    void everyBarLiesRightUnderItsOwnNameAndClearOfTheNextFromOneToSixObjectives() {
        final String[] names = {
            "Eisenbarren", "Netheritplatten", "Baublöcke", "Shulkerschalen", "Zombies", "Netheritrüstung"
        };
        for (int count = 1; count <= 6; count++) {
            final List<ObjectiveLine> lines = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                lines.add(objective(names[index], 3, 320, Locale.GERMAN));
            }
            final Sheet sheet = BoardSheet.objectives("Ziele", "Grenzland", null, lines);
            assertEquals(2 * count, sheet.bars().size());
            final float scale = sheet.texts().get(2).scaleY();
            final double pixel = scale / 40.0;
            Double gap = null;
            for (int index = 0; index < count; index++) {
                final Cell name = sheet.texts().get(2 + 2 * index);
                final Cell bar = sheet.bars().get(2 * index);
                assertEquals(scale, name.scaleY(), "every row has one size");
                assertEquals(name.y() + 10 * pixel, bar.y() + bar.scaleY() * 0.25, 1e-6, "the bar touches its row");
                assertEquals(4 * pixel, bar.scaleY() * 0.25, 1e-6);
                if (index + 1 < count) {
                    final double nextTop = sheet.texts().get(4 + 2 * index).y() + 20 * pixel;
                    final double below = bar.y() - nextTop;
                    assertTrue(below >= 5 * pixel - 1e-6, count + " objectives keep a bar clear of the next name");
                    assertTrue(below <= 10 * pixel + 1e-6, count + " objectives stay one group");
                    if (gap != null) {
                        assertEquals(gap, below, 1e-6, "the rows are evenly apart");
                    }
                    gap = below;
                }
            }
            final double above = 2.33 - (sheet.texts().get(2).y() + 20 * pixel);
            final double under = sheet.bars().get(2 * count - 1).y() - 1.095;
            assertTrue(above >= -1e-6 && under >= -1e-6, count + " objectives stay on the sheet");
            assertEquals(above, under, 1e-6, "the rows stand in the middle of their room");
            assertEquals(count <= 4 ? 0.5f : scale, scale, "up to four objectives keep the full size");
            assertTrue(scale >= 0.44f, count + " objectives stay readable");
        }
    }

    @Test
    void manyObjectivesMoveCloserAndShrinkInsteadOfLeavingTheSheet() {
        final List<ObjectiveLine> lines = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            lines.add(new ObjectiveLine("Objective " + index, "1 / 2", 0.5, false));
        }
        final Sheet sheet = BoardSheet.objectives("Objectives", "Milestone", null, lines);
        final Cell last = sheet.texts().get(sheet.texts().size() - 1);
        assertTrue(last.scaleY() < 0.5f);
        assertTrue(sheet.bars().get(sheet.bars().size() - 1).y() >= 1.095 - 1e-6);
        assertTrue(sheet.texts().get(2).y() + 20 * last.scaleY() / 40.0 <= 2.33 + 1e-6);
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

    @Test
    void inkColoursKeepContrastAndDistinctHueOnTheParchmentTexture() throws IOException {
        final int[] parchment = parchmentRange();
        final int average = parchment[0];
        final int darkest = parchment[1];
        for (final TextColor ink : List.of(
                BoardSheet.INK,
                BoardSheet.TITLE_INK,
                BoardSheet.MILESTONE,
                BoardSheet.GREEN,
                BoardSheet.RED,
                BoardSheet.FADED)) {
            assertTrue(
                    contrast(average, ink.value()) >= 9.0,
                    "ink " + ink.asHexString()
                            + " keeps >= 9.0:1 raw contrast on average parchment for shader headroom");
            assertTrue(
                    contrast(darkest, ink.value()) >= 6.5,
                    "ink " + ink.asHexString() + " keeps >= 6.5:1 raw contrast on darkest parchment grain");
        }
        final int green = BoardSheet.GREEN.value();
        final int greenDominance = ((green >> 8) & 0xFF) - Math.max((green >> 16) & 0xFF, green & 0xFF);
        assertTrue(greenDominance >= 35, "positive aura green reads clearly green rather than near-black");
        final int red = BoardSheet.RED.value();
        final int redDominance = ((red >> 16) & 0xFF) - Math.max((red >> 8) & 0xFF, red & 0xFF);
        assertTrue(redDominance >= 80, "negative aura red reads clearly red rather than near-black");
    }

    @Test
    void progressBarColoursSeparateEmptyFilledAndDoneStatesClearly() throws IOException {
        final int[] parchment = parchmentRange();
        final int average = parchment[0];
        final int darkest = parchment[1];
        final int empty = BoardSheet.BAR_EMPTY & 0xFFFFFF;
        final int filling = BoardSheet.BAR_FILLING & 0xFFFFFF;
        final int done = BoardSheet.BAR_DONE & 0xFFFFFF;
        assertTrue(contrast(average, empty) >= 3.5, "empty bar track stays visible against parchment");
        assertTrue(contrast(empty, filling) >= 2.7, "empty track stands clearly lighter than filled progress");
        assertTrue(contrast(average, filling) >= 9.0, "filled progress keeps >= 9.0:1 raw contrast on parchment");
        assertTrue(contrast(darkest, filling) >= 6.5, "filled progress keeps >= 6.5:1 contrast on darkest grain");
        assertTrue(((filling >> 16) & 0xFF) > (filling & 0xFF), "filled bar stays warm-toned");
        assertTrue(contrast(average, done) >= 9.0, "completed bar keeps >= 9.0:1 raw contrast on parchment");
        assertTrue(contrast(darkest, done) >= 6.5, "completed bar keeps >= 6.5:1 contrast on darkest grain");
        final int doneGreen = ((done >> 8) & 0xFF) - Math.max((done >> 16) & 0xFF, done & 0xFF);
        assertTrue(doneGreen >= 35, "completed bar reads clearly green rather than near-black");
    }

    /** Samples the interior of {@code sheet.png} and returns its average and darkest RGB values. */
    private static int[] parchmentRange() throws IOException {
        final BufferedImage sheet = ImageIO.read(
                RepositoryRoot.resolve(RepositoryRoot.packAssets() + "/nordtal/textures/block/board/sheet.png")
                        .toFile());
        final int x0 = sheet.getWidth() / 4;
        final int x1 = sheet.getWidth() * 3 / 4;
        final int y0 = sheet.getHeight() / 4;
        final int y1 = sheet.getHeight() * 3 / 4;
        long sumR = 0;
        long sumG = 0;
        long sumB = 0;
        int count = 0;
        int darkest = 0xFFFFFF;
        double darkestLum = Double.MAX_VALUE;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                final int rgb = sheet.getRGB(x, y) & 0xFFFFFF;
                sumR += (rgb >> 16) & 0xFF;
                sumG += (rgb >> 8) & 0xFF;
                sumB += rgb & 0xFF;
                count++;
                final double lum = relativeLuminance(rgb);
                if (lum < darkestLum) {
                    darkestLum = lum;
                    darkest = rgb;
                }
            }
        }
        final int average = ((int) Math.round((double) sumR / count) << 16)
                | ((int) Math.round((double) sumG / count) << 8)
                | (int) Math.round((double) sumB / count);
        return new int[] {average, darkest};
    }

    private static double contrast(final int firstRgb, final int secondRgb) {
        final double l1 = relativeLuminance(firstRgb);
        final double l2 = relativeLuminance(secondRgb);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    private static double relativeLuminance(final int rgb) {
        return 0.2126 * linear((rgb >> 16) & 0xFF) + 0.7152 * linear((rgb >> 8) & 0xFF) + 0.0722 * linear(rgb & 0xFF);
    }

    private static double linear(final int channel) {
        final double srgb = channel / 255.0;
        return srgb <= 0.04045 ? srgb / 12.92 : Math.pow((srgb + 0.055) / 1.055, 2.4);
    }
}
