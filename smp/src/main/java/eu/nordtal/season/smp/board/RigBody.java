package eu.nordtal.season.smp.board;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Names the boxes of a figure's body in a skin and the order of the tinted faces of their pack models.
 * The rig generator writes a model's faces in this order, and a figure colours them in it.
 */
final class RigBody {

    /** The display that fills the gap between a tilted head and the chest. Its one colour is the chin's. */
    static final String NECK = "neck";

    /** The pixel under the head whose colour the neck takes. */
    static final int NECK_U = 20;

    static final int NECK_V = 4;

    /** A side of a box. FRONT is where the figure looks, RIGHT its own right. */
    enum Side {
        FRONT,
        BACK,
        RIGHT,
        LEFT,
        TOP,
        BOTTOM
    }

    /** A box of a 64 by 64 skin: where its inner and its outer layer start, and its size in pixels. */
    record Limb(int u, int v, int outerU, int outerV, int width, int height, int depth) {}

    /** One tinted face, a pixel of a side. A column counts from the texture's left, a row from its top. */
    record Face(Side side, int column, int row) {}

    /**
     * A body part: the rows from {@code first} up to {@code last} of a limb.
     * {@code top} and {@code bottom} say whether that end is the limb's own. Any other end lies inside a neighbour.
     */
    record Part(Limb limb, int first, int last, boolean top, boolean bottom) {

        int rows() {
            return last - first;
        }

        /** Returns the pack model that draws the part. */
        String model() {
            return RigBody.model(limb.width(), rows(), limb.depth());
        }

        /** Returns where a layer of the limb holds the pixel of {@code face}: right and down from its start. */
        int[] offset(final Face face) {
            final int depth = limb.depth();
            final int width = limb.width();
            final int row = first + face.row();
            return switch (face.side()) {
                case RIGHT -> new int[] {face.column(), depth + row};
                case FRONT -> new int[] {depth + face.column(), depth + row};
                case LEFT -> new int[] {depth + width + face.column(), depth + row};
                case BACK -> new int[] {2 * depth + width + face.column(), depth + row};
                // An end inside a neighbour has no pixels of its own and takes the front of its last row.
                case TOP ->
                    top
                            ? new int[] {depth + face.column(), face.row()}
                            : new int[] {depth + face.column(), depth + first};
                case BOTTOM ->
                    bottom
                            ? new int[] {depth + width + face.column(), face.row()}
                            : new int[] {depth + face.column(), depth + last - 1};
            };
        }
    }

    /** The neck's model, a box of one pixel that the display stretches. */
    static final String NECK_MODEL = model(1, 1, 1);

    private static final Limb TORSO = new Limb(16, 16, 16, 32, 8, 12, 4);
    private static final Limb RIGHT_LEG = new Limb(0, 16, 0, 32, 4, 12, 4);
    private static final Limb LEFT_LEG = new Limb(16, 48, 0, 48, 4, 12, 4);

    private static final Map<String, Part> PARTS = Map.of(
            "chest", new Part(TORSO, 0, 8, true, false),
            "hips", new Part(TORSO, 8, 12, false, true),
            "thigh_r", new Part(RIGHT_LEG, 0, 6, true, false),
            "shin_r", new Part(RIGHT_LEG, 6, 10, false, false),
            "foot_r", new Part(RIGHT_LEG, 10, 12, false, true),
            "thigh_l", new Part(LEFT_LEG, 0, 6, true, false),
            "shin_l", new Part(LEFT_LEG, 6, 10, false, false),
            "foot_l", new Part(LEFT_LEG, 10, 12, false, true));

    private RigBody() {}

    /** Returns the name of the pack model of a box of {@code width} by {@code rows} by {@code depth} pixels. */
    static String model(final int width, final int rows, final int depth) {
        return "rig/box_" + width + "x" + rows + "x" + depth;
    }

    /**
     * Returns the tinted faces of a box in the order of its model's tints.
     * The rows of the four sides come first, top down, then the top and the bottom.
     */
    static List<Face> faces(final int width, final int rows, final int depth) {
        final List<Face> out = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            for (final Side side : List.of(Side.FRONT, Side.BACK, Side.RIGHT, Side.LEFT)) {
                final int columns = side == Side.FRONT || side == Side.BACK ? width : depth;
                for (int column = 0; column < columns; column++) {
                    out.add(new Face(side, column, row));
                }
            }
        }
        for (final Side side : List.of(Side.TOP, Side.BOTTOM)) {
            for (int row = 0; row < depth; row++) {
                for (int column = 0; column < width; column++) {
                    out.add(new Face(side, column, row));
                }
            }
        }
        return out;
    }

    /** Returns whether the display {@code name} is a body part that a figure colours from its skin. */
    static boolean painted(final String name) {
        return name.equals(NECK) || PARTS.containsKey(name) || name.contains("arm_");
    }

    /** Returns the body part of the display {@code name}, with the arm width of {@code slim}. */
    static Part part(final String name, final boolean slim) {
        final Part part = PARTS.get(name);
        if (part != null) {
            return part;
        }
        final int width = slim ? 3 : 4;
        final Limb arm =
                name.endsWith("_r") ? new Limb(40, 16, 40, 32, width, 12, 4) : new Limb(32, 48, 48, 48, width, 12, 4);
        return switch (name.substring(0, name.length() - 2)) {
            case "uarm" -> new Part(arm, 0, 6, true, false);
            case "larm" -> new Part(arm, 6, 12, false, true);
            default -> throw new IllegalArgumentException("no body part is named " + name);
        };
    }
}
