package eu.nordtal.season.database.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.database.npc.Dialogue.Step;
import eu.nordtal.season.database.npc.Dialogue.Words;
import eu.nordtal.season.database.npc.Npc.Place;
import eu.nordtal.season.database.npc.Npc.Pose;
import eu.nordtal.season.database.npc.NpcSkin.SkinModel;
import eu.nordtal.season.database.npc.NpcStore.Packed;
import eu.nordtal.season.database.npc.NpcStore.PackedSkin;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link NpcStore#shown(Npc, Packed)}. */
class NpcStoreTest {

    private static final UUID NPC_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID FIRST_SKIN = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID SECOND_SKIN = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private static Npc npc() {
        return new Npc(
                NPC_ID,
                new Words("Smith", "Schmiedin"),
                new Place("nordtal", 0, 64, 0, 0),
                Pose.STAND,
                1.0f,
                Map.of(),
                new Dialogue(
                        "hello",
                        List.of(new Step("hello", 0, 0, List.of(new Words("Hi", "Moin")), List.of(), null, null))));
    }

    @Test
    void aPublishedNpcWithANewSkinKeepsThePackedSkinAndModel() {
        final Npc published = npc().withSkin(SECOND_SKIN, SkinModel.CLASSIC);
        final Packed packed = new Packed(Map.of(NPC_ID, new PackedSkin(FIRST_SKIN, SkinModel.SLIM)), Map.of());

        final Npc shown = NpcStore.shown(published, packed);
        assertEquals(FIRST_SKIN, shown.skin());
        assertEquals(SkinModel.SLIM, shown.skinModel());
    }

    @Test
    void anNpcWhoseSkinWasRemovedDoesNotFallBackToThePackedSkin() {
        final Npc removed = npc().withSkin(null);
        final Packed packed = new Packed(Map.of(NPC_ID, new PackedSkin(FIRST_SKIN, SkinModel.SLIM)), Map.of());

        final Npc shown = NpcStore.shown(removed, packed);
        assertNull(shown.skin());
        assertEquals(SkinModel.CLASSIC, shown.skinModel());
    }

    @Test
    void aNewNpcWithAFirstSkinNotInThePackWearsTheDefaultSkin() {
        final Npc published = npc().withSkin(FIRST_SKIN, SkinModel.SLIM);

        final Npc shown = NpcStore.shown(published, Packed.NONE);
        assertNull(shown.skin());
        assertEquals(SkinModel.CLASSIC, shown.skinModel());
    }

    @Test
    void aPublishedNpcShowsItsNewSkinAndModelOnceTheActivePackHoldsIt() {
        final Npc published = npc().withSkin(SECOND_SKIN, SkinModel.CLASSIC);
        final Packed packed = new Packed(Map.of(NPC_ID, new PackedSkin(SECOND_SKIN, SkinModel.CLASSIC)), Map.of());

        final Npc shown = NpcStore.shown(published, packed);
        assertEquals(SECOND_SKIN, shown.skin());
        assertEquals(SkinModel.CLASSIC, shown.skinModel());
    }
}
