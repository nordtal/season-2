package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol.InsertCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.MoveCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.RemoveCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.SetHeight;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.bridgemod.area.AreaEditor.Action;
import eu.nordtal.season.bridgemod.area.AreaEditor.Outcome;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class AreaEditorTest {

    private static final Vec3 DOWN = new Vec3(0, -1, 0);

    /** A 10 by 10 square from block 0 to 10 with heights 64 to 69, its top face at 70. */
    private static AreaPolygon square() {
        return new AreaPolygon(
                "shape:0",
                "square",
                0x4CB4FF,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10)),
                true,
                64,
                69);
    }

    private static AreaEditor editor(final List<Message> sent) {
        return new AreaEditor(List.of(square()), sent::add);
    }

    /** Looks straight down onto the corner block at {@code x}, {@code z} from above the top. */
    private static void lookAtCorner(final AreaEditor editor, final int x, final int z) {
        editor.look(new Vec3(x + 0.5, 80, z + 0.5), DOWN, null);
    }

    @Test
    void aRightClickOnACornerGrabsItAndASecondPlacesItAndEmitsMoveCorner() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        lookAtCorner(editor, 10, 10);
        assertEquals(Action.MOVE_CORNER, editor.hints().getFirst().action());
        assertEquals(Outcome.NONE, editor.rightClick());
        editor.look(new Vec3(0, 80, 0), DOWN, new Corner(14, 12));
        assertEquals(new Corner(14, 12), editor.polygons().getFirst().corners().get(2));
        assertEquals(Action.PLACE_CORNER, editor.hints().getFirst().action());
        assertTrue(sent.isEmpty());
        editor.rightClick();
        assertEquals(List.of(new MoveCorner("shape:0", 2, 14, 12)), sent);
    }

    @Test
    void aLeftClickWhileMovingPutsTheCornerBackWithoutSendingAMutation() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        lookAtCorner(editor, 10, 10);
        editor.rightClick();
        editor.look(new Vec3(0, 80, 0), DOWN, new Corner(30, 30));
        editor.leftClick();
        assertEquals(square(), editor.polygons().getFirst());
        assertTrue(sent.isEmpty());
    }

    @Test
    void aRightClickOnAnEdgeInsertsTheGhostCornerWithoutRedFlashAndEmitsInsertCorner() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        // From outside the square, the look hits the wall of the edge from corner 0 to corner 1 at x 5.5.
        editor.look(new Vec3(5.5, 66, -8), new Vec3(0, 0, 1), null);
        assertEquals(Action.ADD_CORNER, editor.hints().getFirst().action());
        final AreaTargeting.EdgeTarget edge = assertInstanceOf(AreaTargeting.EdgeTarget.class, editor.hover());
        assertEquals(new Corner(5, 0), edge.ghost());
        editor.rightClick();
        assertFalse(editor.crosses(0), "inserting a collinear ghost corner must not flash red");
        editor.look(new Vec3(0, 80, 0), DOWN, new Corner(5, -3));
        editor.rightClick();
        assertEquals(
                List.of(new Corner(0, 0), new Corner(5, -3), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10)),
                editor.polygons().getFirst().corners());
        assertEquals(List.of(new InsertCorner("shape:0", 0, 5, -3)), sent);
    }

    @Test
    void aLeftClickRemovesACornerAndEmitsRemoveCornerWhileKeepingThree() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        lookAtCorner(editor, 10, 10);
        assertEquals(Outcome.NONE, editor.leftClick());
        assertEquals(3, editor.polygons().getFirst().corners().size());
        assertEquals(List.of(new RemoveCorner("shape:0", 2)), sent);
        lookAtCorner(editor, 10, 0);
        assertEquals(Outcome.TOO_FEW_CORNERS, editor.leftClick());
        assertEquals(3, editor.polygons().getFirst().corners().size());
        assertEquals(1, sent.size());
    }

    @Test
    void theTopFollowsTheLookNeverSinksBelowTheBottomAndEmitsSetHeight() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        editor.look(new Vec3(5.5, 80, 4.5), DOWN, null);
        assertEquals(Action.CHANGE_TOP, editor.hints().getFirst().action());
        editor.rightClick();
        // Looking level from y 75 at the grabbed point sets the top face to 75.
        editor.look(new Vec3(-10, 75, 4.5), new Vec3(1, 0, 0), null);
        assertEquals(74, editor.polygons().getFirst().top());
        editor.look(new Vec3(-10, 20, 4.5), new Vec3(1, 0, 0), null);
        assertEquals(64, editor.polygons().getFirst().top());
        editor.rightClick();
        assertEquals(List.of(new SetHeight("shape:0", true, 64)), sent);
    }

    @Test
    void theWheelMovesAGrabbedFaceOneBlockAndStopsItFollowingTheLook() {
        final List<Message> sent = new ArrayList<>();
        final AreaEditor editor = editor(sent);
        editor.look(new Vec3(5.5, 50, 4.5), new Vec3(0, 1, 0), null);
        assertEquals(Action.CHANGE_BOTTOM, editor.hints().getFirst().action());
        editor.rightClick();
        assertTrue(editor.scroll(-1));
        assertTrue(editor.scroll(-1));
        editor.look(new Vec3(-10, 90, 4.5), new Vec3(1, 0, 0), null);
        assertEquals(62, editor.polygons().getFirst().bottom());
        editor.rightClick();
        assertEquals(List.of(new SetHeight("shape:0", false, 62)), sent);
    }

    @Test
    void aRightClickOnNothingAsksForTheMenu() {
        final AreaEditor editor = editor(new ArrayList<>());
        editor.look(new Vec3(100, 80, 100), DOWN, null);
        assertEquals(Action.OPEN_MENU, editor.hints().getFirst().action());
        assertEquals(Outcome.OPEN_MENU, editor.rightClick());
    }

    @Test
    void snappingAppliesWhileACornerMovesAndSurvivesServerSync() {
        final AreaEditor editor = editor(new ArrayList<>());
        editor.cycleSnapping();
        editor.sync(List.of(square()), true, false);
        assertEquals(Snapping.CHUNK, editor.snapping());
        assertTrue(editor.canUndo());
        assertFalse(editor.canRedo());
        lookAtCorner(editor, 10, 10);
        editor.rightClick();
        editor.look(new Vec3(0, 80, 0), DOWN, new Corner(13, 20));
        assertEquals(new Corner(15, 16), editor.polygons().getFirst().corners().get(2));
    }

    @Test
    void aCrossingPolygonIsFlagged() {
        final AreaEditor editor = editor(new ArrayList<>());
        lookAtCorner(editor, 10, 10);
        editor.rightClick();
        editor.look(new Vec3(0, 80, 0), DOWN, new Corner(-5, 5));
        assertTrue(editor.crosses(0));
    }

    @Test
    void theLookMeetsTheGrabHeightWhenItHitsNoBlock() {
        assertEquals(new Corner(10, 0), AreaEditor.onPlane(new Vec3(0.5, 74, 0.5), new Vec3(1, -1, 0).normalize(), 64));
    }
}
