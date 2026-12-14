package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;

/** How a moved corner lands: on any block, on the outer blocks of its chunk, or in line with the corner before it. */
public enum Snapping {
    OFF,
    CHUNK,
    RIGHT_ANGLE;

    private static final int CHUNK_SIZE = 16;

    /** Returns the mode the menu's button switches to next. */
    public Snapping next() {
        return switch (this) {
            case OFF -> CHUNK;
            case CHUNK -> RIGHT_ANGLE;
            case RIGHT_ANGLE -> OFF;
        };
    }

    /**
     * Returns where {@code aimed} lands under this mode.
     *
     * @param previous the corner before the moved one, which {@link #RIGHT_ANGLE} lines up with
     */
    public Corner apply(final Corner aimed, final Corner previous) {
        return switch (this) {
            case OFF -> aimed;
            case CHUNK -> new Corner(chunkEdge(aimed.x()), chunkEdge(aimed.z()));
            case RIGHT_ANGLE ->
                Math.abs(aimed.x() - previous.x()) >= Math.abs(aimed.z() - previous.z())
                        ? new Corner(aimed.x(), previous.z())
                        : new Corner(previous.x(), aimed.z());
        };
    }

    /** Returns the block 0 or 15 of the chunk of {@code value}, whichever lies nearer. */
    private static int chunkEdge(final int value) {
        final int start = Math.floorDiv(value, CHUNK_SIZE) * CHUNK_SIZE;
        return value - start < CHUNK_SIZE / 2 ? start : start + CHUNK_SIZE - 1;
    }
}
