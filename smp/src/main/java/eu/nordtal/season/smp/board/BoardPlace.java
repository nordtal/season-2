package eu.nordtal.season.smp.board;

import eu.nordtal.season.smp.config.BoardSpec;
import org.bukkit.Location;
import org.bukkit.World;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where a board stands: its foot on the ground and the yaw it faces.
 * A board's own place is in blocks: x from its middle, y from the ground, z toward the reader.
 */
record BoardPlace(World world, double x, double y, double z, float yaw) {

    static BoardPlace of(final World world, final BoardSpec spec) {
        return new BoardPlace(world, spec.x(), spec.y(), spec.z(), spec.yaw());
    }

    /** Returns the world location of a place of the board, facing as the board does. */
    Location at(final double boardX, final double boardY, final double boardZ) {
        final double radians = Math.toRadians(yaw);
        final double cos = Math.cos(radians);
        final double sin = Math.sin(radians);
        return new Location(
                world, x + boardX * cos - boardZ * sin, y + boardY, z + boardX * sin + boardZ * cos, yaw, 0f);
    }

    /** Returns the same location without a facing, for an entity whose transformation carries the board's turn. */
    Location unturned(final double boardX, final double boardY, final double boardZ) {
        final Location location = at(boardX, boardY, boardZ);
        location.setYaw(0f);
        return location;
    }

    /** Returns the turn from the board's axes to the world's. */
    Quaternionf turn() {
        return new Quaternionf().rotationY((float) Math.toRadians(-yaw));
    }

    /** Turns {@code offset} from the board's axes to the world's, in place. */
    Vector3f turn(final Vector3f offset) {
        return turn().transform(offset);
    }
}
