package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.bridgemod.area.AreaEditor.Action;
import eu.nordtal.season.bridgemod.area.AreaEditor.Button;
import eu.nordtal.season.bridgemod.area.AreaEditor.Hint;
import java.util.List;
import org.junit.jupiter.api.Test;

class EditorInputTest {

    @Test
    void polygonEditorBlocksAttackAndUseOnlyWhileHoldingTool() {
        assertTrue(EditorInput.blocksAttack(SessionMode.POLYGON_EDITOR, true));
        assertTrue(EditorInput.blocksUse(SessionMode.POLYGON_EDITOR, true));
        assertFalse(EditorInput.blocksAttack(SessionMode.POLYGON_EDITOR, false));
        assertFalse(EditorInput.blocksUse(SessionMode.POLYGON_EDITOR, false));
    }

    @Test
    void spawnExceptionsBlocksUseWithoutBlockingAttack() {
        assertFalse(EditorInput.blocksAttack(SessionMode.SPAWN_EXCEPTIONS, false));
        assertFalse(EditorInput.blocksAttack(SessionMode.SPAWN_EXCEPTIONS, true));
        assertTrue(EditorInput.blocksUse(SessionMode.SPAWN_EXCEPTIONS, false));
        assertTrue(EditorInput.blocksUse(SessionMode.SPAWN_EXCEPTIONS, true));
    }

    @Test
    void inactiveSessionBlocksNeitherAttackNorUse() {
        assertFalse(EditorInput.blocksAttack(SessionMode.NONE, false));
        assertFalse(EditorInput.blocksAttack(SessionMode.NONE, true));
        assertFalse(EditorInput.blocksUse(SessionMode.NONE, false));
        assertFalse(EditorInput.blocksUse(SessionMode.NONE, true));
    }

    @Test
    void spawnExceptionHintsReflectCachedTickHoverAndBlockRaycast() {
        assertEquals(
                List.of(new Hint(Button.RIGHT, Action.TOGGLE_EXCEPTION)), EditorInput.spawnExceptionHints(true, false));
        assertEquals(
                List.of(new Hint(Button.RIGHT, Action.TOGGLE_EXCEPTION)), EditorInput.spawnExceptionHints(false, true));
        assertEquals(List.of(new Hint(Button.RIGHT, Action.OPEN_MENU)), EditorInput.spawnExceptionHints(false, false));
    }
}
