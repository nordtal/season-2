package eu.nordtal.season.smp.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.packrendering.ui.Advances;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import eu.nordtal.season.packrendering.ui.ScrollState;
import eu.nordtal.season.papercommon.dialog.Dialogs;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class ObjectiveDialogTest {

    private static final AppliedDocuments DOCUMENTS =
            new AppliedDocuments(ObjectiveDialogTest.class.getClassLoader(), Set.of("smp"));

    private static final MessageRenderer RENDERER = MessageRenderer.of(
                    Messages.load("messages/database", Locale.ENGLISH, Locale.GERMAN))
            .reading(DOCUMENTS);

    @Test
    void theExampleComposesAgainstThePackAtEveryScrollOffsetForSevenAndTwentyMilestones() {
        final GameDocument document = new GameDocument(
                RENDERER,
                DOCUMENTS.applied(ObjectiveDialog.DOCUMENT),
                Viewer.of(Locale.GERMAN),
                new DocumentSpec.None());
        final Dialogs dialogs = new Dialogs(Runnable::run, (player, feedback) -> {});
        for (final int[] track : List.of(new int[] {7, 3}, new int[] {20, 9}, new int[] {20, 0}, new int[] {20, 19})) {
            final ObjectiveDialog example =
                    ObjectiveDialog.example(document, dialogs, Locale.GERMAN, track[0], track[1]);
            final List<ObjectiveDialog.Card> cards = example.cards();
            for (int offset = 0; offset <= 3; offset++) {
                final ScrollState scroll = ScrollState.of(cards.size(), ObjectiveDialog.VISIBLE_ROWS, offset);
                final DialogCanvas header = example.headerCanvas();
                final Component framed = header.build(DialogTitle.of(DialogPanel.WIDE_161));
                assertEquals(ObjectiveDialog.HEADER_ROWS, Advances.rows(framed).size());
                assertEquals(0, Advances.rows(framed).getFirst(), "offset " + offset);

                final Dialogs.Send send = dialogs.send();
                int totalHeight = 9 * ObjectiveDialog.HEADER_ROWS + 8;
                final int count = Math.min(ObjectiveDialog.VISIBLE_ROWS, cards.size() - scroll.offset());
                for (int i = 0; i < count; i++) {
                    final boolean last = i == count - 1;
                    final int rowY = ObjectiveDialog.ROW_TOP + i * ObjectiveDialog.ROW_PITCH;
                    final int descRows =
                            last ? (DialogPanel.WIDE_161.height() - rowY - 8) / 9 : ObjectiveDialog.ROW_TEXT_ROWS;
                    final Component desc =
                            example.rowDescription(i, last, descRows, cards.get(scroll.offset() + i), scroll, send);
                    final List<Integer> rows = Advances.rows(desc);
                    assertEquals(descRows, rows.size());
                    assertEquals(0, rows.getFirst());
                    assertEquals(ObjectiveDialog.DESC_WIDTH - 8, rows.get(1));
                    totalHeight += 10 + (9 * descRows + 8);
                }
                assertEquals(DialogPanel.WIDE_161.height(), totalHeight, "body height matches WIDE_161 exactly");
            }
        }
    }

    @Test
    void everyVisibleRowCountFromOneToThreeReachesThePanelFootExactly() {
        for (int visible = 1; visible <= ObjectiveDialog.VISIBLE_ROWS; visible++) {
            int totalHeight = 9 * ObjectiveDialog.HEADER_ROWS + 8;
            for (int i = 0; i < visible; i++) {
                final boolean last = i == visible - 1;
                final int rowY = ObjectiveDialog.ROW_TOP + i * ObjectiveDialog.ROW_PITCH;
                final int remaining = DialogPanel.WIDE_161.height() - rowY;
                assertEquals(0, (remaining - 8) % 9, "visible=" + visible + " row=" + i);
                final int descRows = last ? (remaining - 8) / 9 : ObjectiveDialog.ROW_TEXT_ROWS;
                totalHeight += 10 + (9 * descRows + 8);
            }
            assertEquals(DialogPanel.WIDE_161.height(), totalHeight, "visible=" + visible);
        }
    }

    @Test
    void disabledScrollArrowsCarryNoClickCallbacks() {
        final GameDocument document = new GameDocument(
                RENDERER,
                DOCUMENTS.applied(ObjectiveDialog.DOCUMENT),
                Viewer.of(Locale.GERMAN),
                new DocumentSpec.None());
        final Dialogs dialogs = new Dialogs(Runnable::run, (player, feedback) -> {});
        final ObjectiveDialog example = ObjectiveDialog.example(document, dialogs, Locale.GERMAN);
        final List<ObjectiveDialog.Card> cards = example.cards();
        final ScrollState atTop = ScrollState.of(cards.size(), ObjectiveDialog.VISIBLE_ROWS, 0);
        final Component topRow = example.rowDescription(
                0, false, ObjectiveDialog.ROW_TEXT_ROWS, cards.getFirst(), atTop, dialogs.send());
        final List<ClickEvent> topClicks = new ArrayList<>();
        collectClicks(topRow, topClicks);
        assertTrue(topClicks.isEmpty(), "disabled up arrow and read-only hand-in carry no click callbacks");

        final ScrollState atBottom = ScrollState.of(cards.size(), ObjectiveDialog.VISIBLE_ROWS, 3);
        final Component bottomRow = example.rowDescription(2, true, 4, cards.getLast(), atBottom, dialogs.send());
        final List<ClickEvent> bottomClicks = new ArrayList<>();
        collectClicks(bottomRow, bottomClicks);
        assertTrue(bottomClicks.isEmpty(), "disabled down arrow carries no click callback");
    }

    @Test
    void countsFromOneThousandUpAreShortenedAndNeverRoundedUp() {
        assertEquals("0", ObjectiveDialog.shortCount(0, Locale.ENGLISH));
        assertEquals("999", ObjectiveDialog.shortCount(999, Locale.GERMAN));
        assertEquals("1k", ObjectiveDialog.shortCount(1000, Locale.ENGLISH));
        assertEquals("5.2k", ObjectiveDialog.shortCount(5210, Locale.ENGLISH));
        assertEquals("5,2k", ObjectiveDialog.shortCount(5210, Locale.GERMAN));
        assertEquals("8.9k", ObjectiveDialog.shortCount(8999, Locale.ENGLISH));
        assertEquals("8,9k", ObjectiveDialog.shortCount(8999, Locale.GERMAN));
        assertEquals("9k", ObjectiveDialog.shortCount(9000, Locale.ENGLISH));
    }

    @Test
    void objectiveIconMaterialResolvesHandInAndAdvancementIcons() {
        final java.util.function.Predicate<Material> renderable =
                material -> material != Material.AIR && material != Material.WATER;
        final Objective handIn = new Objective(
                "iron",
                ObjectiveType.HAND_IN,
                "",
                64,
                List.of("minecraft:iron_ingot", "IRON_BLOCK"),
                "",
                List.of(),
                "",
                0,
                0);
        assertEquals(Material.IRON_INGOT, ObjectiveIcons.material(handIn, key -> null, renderable));

        final Objective handInNonItem =
                new Objective("bad", ObjectiveType.HAND_IN, "", 64, List.of("WATER"), "", List.of(), "", 0, 0);
        assertEquals(Material.CHEST, ObjectiveIcons.material(handInNonItem, key -> null, renderable));

        final Objective adv = new Objective(
                "end",
                ObjectiveType.ADVANCEMENT,
                "",
                10,
                List.of(),
                "",
                List.of(),
                "minecraft:story/enter_the_end",
                0,
                0);
        assertEquals(Material.ENDER_PEARL, ObjectiveIcons.material(adv, key -> Material.ENDER_PEARL, renderable));
        assertEquals(Material.KNOWLEDGE_BOOK, ObjectiveIcons.material(adv, key -> null, renderable));
    }

    @Test
    void objectiveIconMaterialResolvesStatisticBlocksMobHeadsAndFallbacks() {
        final java.util.function.Predicate<Material> renderable =
                material -> material != Material.AIR && material != Material.WATER;
        final Objective mineBlock = new Objective(
                "mine",
                ObjectiveType.STATISTIC,
                "",
                500,
                List.of(),
                "MINE_BLOCK",
                List.of("minecraft:diamond_ore"),
                "",
                0,
                0);
        assertEquals(Material.DIAMOND_ORE, ObjectiveIcons.material(mineBlock, key -> null, renderable));

        final Objective killZombie = new Objective(
                "kill", ObjectiveType.STATISTIC, "", 50, List.of(), "KILL_ENTITY", List.of("ZOMBIE"), "", 0, 0);
        assertEquals(Material.ZOMBIE_HEAD, ObjectiveIcons.material(killZombie, key -> null, renderable));

        final Objective killMany = new Objective(
                "hostiles",
                ObjectiveType.STATISTIC,
                "",
                50,
                List.of(),
                "KILL_ENTITY",
                List.of("ZOMBIE", "SKELETON"),
                "",
                0,
                0);
        assertEquals(Material.IRON_SWORD, ObjectiveIcons.material(killMany, key -> null, renderable));
    }

    @Test
    void spinsLabelShowsSpinCountWhenAvailable() {
        final GameDocument document = new GameDocument(
                RENDERER,
                DOCUMENTS.applied(ObjectiveDialog.DOCUMENT),
                Viewer.of(Locale.GERMAN),
                new DocumentSpec.None());
        final Dialogs dialogs = new Dialogs(Runnable::run, (player, feedback) -> {});
        final ObjectiveDialog example = ObjectiveDialog.example(document, dialogs, Locale.GERMAN);
        assertEquals("2", example.spinsLabel());
        assertTrue(example.spinsWidth("2") >= 34);
    }

    private static void collectClicks(final Component component, final List<ClickEvent> clicks) {
        final ClickEvent click = component.clickEvent();
        if (click != null && !clicks.contains(click)) {
            clicks.add(click);
        }
        component.children().forEach(child -> collectClicks(child, clicks));
    }
}
