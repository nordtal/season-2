package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.bridgemod.area.AreaEditor.Action;
import eu.nordtal.season.bridgemod.area.AreaEditor.Button;
import eu.nordtal.season.bridgemod.area.AreaEditor.Hint;
import java.util.List;

/** Pure input-suppression and hint decisions for editor modes, free of Minecraft and Fabric types. */
final class EditorInput {

    private EditorInput() {}

    /** Whether left-click attack input is suppressed for {@code mode} and {@code holdingPolygonTool}. */
    static boolean blocksAttack(final SessionMode mode, final boolean holdingPolygonTool) {
        return mode == SessionMode.POLYGON_EDITOR && holdingPolygonTool;
    }

    /** Whether right-click use input is suppressed for {@code mode} and {@code holdingPolygonTool}. */
    static boolean blocksUse(final SessionMode mode, final boolean holdingPolygonTool) {
        return (mode == SessionMode.POLYGON_EDITOR && holdingPolygonTool) || mode == SessionMode.SPAWN_EXCEPTIONS;
    }

    /** Returns the crosshair hint for spawn-exception mode from the latest tick's hover and block raycast. */
    static List<Hint> spawnExceptionHints(final boolean hasHoveredBox, final boolean hasAimedBlock) {
        return hasHoveredBox || hasAimedBlock
                ? List.of(new Hint(Button.RIGHT, Action.TOGGLE_EXCEPTION))
                : List.of(new Hint(Button.RIGHT, Action.OPEN_MENU));
    }
}
