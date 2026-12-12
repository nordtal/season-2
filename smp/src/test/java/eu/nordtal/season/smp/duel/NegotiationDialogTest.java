package eu.nordtal.season.smp.duel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.context.PlayerContext;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.packrendering.ui.Advances;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Tests that the kit dialog composes against the pack in every state and its sprites stand on text rows. */
class NegotiationDialogTest {

    private static final AppliedDocuments DOCUMENTS =
            new AppliedDocuments(NegotiationDialogTest.class.getClassLoader(), Set.of("smp"));

    private static final MessageRenderer RENDERER = MessageRenderer.of(
                    Messages.load("messages/database", Locale.ENGLISH, Locale.GERMAN))
            .reading(DOCUMENTS);

    private static final UUID SELF = new UUID(0, 1);
    private static final UUID ALEX = new UUID(0, 2);

    @Test
    void theKitSpriteAndTheFacesStandOnTextRows() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.COMPACT_116);
        final int kit = NegotiationDialog.TILE_Y + NegotiationDialog.MIDDLE;
        final int face = NegotiationDialog.TILE_Y - NegotiationDialog.FACE_UP + NegotiationDialog.FACE_IN;
        assertEquals(kit, canvas.spriteY(kit), "kit sprite");
        assertEquals(face, canvas.spriteY(face), "face");
    }

    @Test
    void everyStateComposesAgainstThePack() {
        final GameDocument document = new GameDocument(
                RENDERER,
                DOCUMENTS.applied(NegotiationDialog.DOCUMENT),
                Viewer.of(Locale.GERMAN),
                new DocumentSpec.None());
        final List<NegotiationDialog.Kit> kits = new ArrayList<>();
        final List<String> icons =
                List.of("minecraft:iron_sword", "minecraft:bow", "minecraft:iron_axe", "minecraft:trident");
        for (int count = 0; count <= NegotiationDialog.KITS; count++) {
            for (final Integer mine : picks(count)) {
                for (final Integer theirs : picks(count)) {
                    for (final long seconds : new long[] {0, 2}) {
                        final NegotiationDialog.View view = new NegotiationDialog.View(
                                List.copyOf(kits),
                                SELF,
                                mine,
                                theirs,
                                ALEX,
                                PlayerContext.of(PlayerId.of(ALEX), "Alex"),
                                seconds,
                                false);
                        final DialogCanvas canvas = NegotiationDialog.canvas(document, view, null, (player, kit) -> {});
                        assertEquals(
                                0,
                                Advances.rows(canvas.build(DialogTitle.of(DialogPanel.COMPACT_116)))
                                        .getFirst(),
                                count + " kits, " + mine + " and " + theirs);
                    }
                }
            }
            if (count < NegotiationDialog.KITS) {
                kits.add(new NegotiationDialog.Kit("Kit " + count, icons.get(count), List.of()));
            }
        }
    }

    private static List<@Nullable Integer> picks(final int count) {
        final List<@Nullable Integer> picks = new ArrayList<>();
        picks.add(null);
        for (int kit = 0; kit < count; kit++) {
            picks.add(kit);
        }
        return picks;
    }
}
