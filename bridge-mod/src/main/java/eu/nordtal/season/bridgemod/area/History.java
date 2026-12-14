package eu.nordtal.season.bridgemod.area;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The editor's undo and redo steps, each the whole set of polygons before or after one edit. */
final class History {

    private final Deque<List<AreaPolygon>> undo = new ArrayDeque<>();
    private final Deque<List<AreaPolygon>> redo = new ArrayDeque<>();

    /** Records {@code before} as the state an undo returns to, and forgets every redo step. */
    void record(final List<AreaPolygon> before) {
        undo.push(List.copyOf(before));
        redo.clear();
    }

    /** Clears every recorded undo and redo step. */
    void clear() {
        undo.clear();
        redo.clear();
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Returns the state before the last edit, or null when there is none, and keeps {@code current} for redo. */
    @Nullable
    List<AreaPolygon> undo(final List<AreaPolygon> current) {
        if (undo.isEmpty()) {
            return null;
        }
        redo.push(List.copyOf(current));
        return undo.pop();
    }

    /** Returns the state after the last undone edit, or null when there is none, and keeps {@code current}. */
    @Nullable
    List<AreaPolygon> redo(final List<AreaPolygon> current) {
        if (redo.isEmpty()) {
            return null;
        }
        undo.push(List.copyOf(current));
        return redo.pop();
    }
}
