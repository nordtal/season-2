package eu.nordtal.season.smp.area;

import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.database.inbox.AreaShape.Corner;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The private draft of one admin's area editor: the shapes of one world and their authoritative undo and redo history.
 * Nothing outside the editor sees the draft until Steward saves it.
 */
final class AreaDraft {

    /** How many blocks a new polygon reaches to each side of the player. */
    static final int NEW_HALF = 8;

    /** How far below and above the player a new polygon with heights reaches. */
    static final int NEW_BELOW = 4;

    static final int NEW_ABOVE = 12;

    private static final int MAX_HISTORY = 128;

    private final String draftId;
    private final String purpose;
    private final String mode;
    private final String world;
    private final boolean heights;
    private final List<Shape> shapes = new ArrayList<>();
    private final Deque<List<AreaShape>> undo = new ArrayDeque<>();
    private final Deque<List<AreaShape>> redo = new ArrayDeque<>();
    private long revision = 1L;

    AreaDraft(final String world, final boolean heights, final List<AreaShape> shapes) {
        this(UUID.randomUUID().toString(), "border", "edit", world, heights, shapes);
    }

    AreaDraft(
            final String draftId,
            final String purpose,
            final String mode,
            final String world,
            final boolean heights,
            final List<AreaShape> shapes) {
        this.draftId = Objects.requireNonNull(draftId, "draftId");
        this.purpose = Objects.requireNonNull(purpose, "purpose");
        this.mode = Objects.requireNonNull(mode, "mode");
        this.world = Objects.requireNonNull(world, "world");
        this.heights = heights;
        loadShapes(shapes);
    }

    private static final class Shape {
        private final String name;
        private final List<Corner> corners;
        private int bottom;
        private int top;

        private Shape(final String name, final List<Corner> corners, final int bottom, final int top) {
            this.name = name;
            this.corners = new ArrayList<>(corners);
            this.bottom = bottom;
            this.top = top;
        }
    }

    String draftId() {
        return draftId;
    }

    String purpose() {
        return purpose;
    }

    String mode() {
        return mode;
    }

    String world() {
        return world;
    }

    boolean heights() {
        return heights;
    }

    long revision() {
        return revision;
    }

    int size() {
        return shapes.size();
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Returns the shapes as they are now, in the order Steward sent and added them. */
    List<AreaShape> shapes() {
        return shapes.stream()
                .map(shape -> new AreaShape(shape.name, shape.corners, shape.bottom, shape.top))
                .toList();
    }

    AreaShape shape(final int shape) {
        return shapes().get(shape);
    }

    /** Moves corner {@code corner} of shape {@code shape} to {@code x}, {@code z}. Returns whether it changed. */
    boolean move(final int shape, final int corner, final int x, final int z) {
        if (shape < 0 || shape >= shapes.size()) {
            return false;
        }
        final List<Corner> corners = shapes.get(shape).corners;
        if (corner < 0 || corner >= corners.size()) {
            return false;
        }
        final Corner next = new Corner(x, z);
        if (corners.get(corner).equals(next)) {
            return false;
        }
        recordUndo();
        corners.set(corner, next);
        revision++;
        return true;
    }

    /** Puts a new corner at {@code x}, {@code z} on the edge that starts at corner {@code edge}; returns its index. */
    int insert(final int shape, final int edge, final int x, final int z) {
        if (shape < 0 || shape >= shapes.size()) {
            return -1;
        }
        final List<Corner> corners = shapes.get(shape).corners;
        if (edge < 0 || edge >= corners.size()) {
            return -1;
        }
        recordUndo();
        corners.add(edge + 1, new Corner(x, z));
        revision++;
        return edge + 1;
    }

    /** Removes corner {@code corner}; refuses, and returns false, while the shape has only three. */
    boolean remove(final int shape, final int corner) {
        if (shape < 0 || shape >= shapes.size()) {
            return false;
        }
        final List<Corner> corners = shapes.get(shape).corners;
        if (corners.size() <= 3 || corner < 0 || corner >= corners.size()) {
            return false;
        }
        recordUndo();
        corners.remove(corner);
        revision++;
        return true;
    }

    /** Sets the bottom or top of shape {@code shape} to {@code y}. Returns whether it changed. */
    boolean height(final int shape, final boolean top, final int y) {
        if (shape < 0 || shape >= shapes.size()) {
            return false;
        }
        final Shape target = shapes.get(shape);
        if (top) {
            if (target.top == y) {
                return false;
            }
            recordUndo();
            target.top = y;
            revision++;
            return true;
        }
        if (target.bottom == y) {
            return false;
        }
        recordUndo();
        target.bottom = y;
        revision++;
        return true;
    }

    /** Adds a square shape named {@code name} around {@code x}, {@code y}, {@code z}. */
    void add(final String name, final int x, final int y, final int z) {
        recordUndo();
        shapes.add(new Shape(
                name, Polygons.square(x, z, NEW_HALF), heights ? y - NEW_BELOW : 0, heights ? y + NEW_ABOVE : 0));
        revision++;
    }

    /** Restores the previous snapshot from history and advances the revision. Returns whether an undo existed. */
    boolean undo() {
        if (undo.isEmpty()) {
            return false;
        }
        redo.push(shapes());
        loadShapes(undo.pop());
        revision++;
        return true;
    }

    /** Reapplies the last undone snapshot and advances the revision. Returns whether a redo existed. */
    boolean redo() {
        if (redo.isEmpty()) {
            return false;
        }
        undo.push(shapes());
        loadShapes(redo.pop());
        revision++;
        return true;
    }

    private void recordUndo() {
        undo.push(shapes());
        while (undo.size() > MAX_HISTORY) {
            undo.removeLast();
        }
        redo.clear();
    }

    private void loadShapes(final List<AreaShape> snapshot) {
        shapes.clear();
        for (final AreaShape shape : snapshot) {
            shapes.add(new Shape(shape.name(), shape.corners(), shape.bottom(), shape.top()));
        }
    }
}
