package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.Location;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class BoardPlaceTest {

    @Test
    void aBoardThatFacesSouthKeepsItsOwnAxes() {
        final Location at = place(0f).at(2, 1, 0.5);
        assertEquals(12.0, at.getX(), 1e-6);
        assertEquals(65.0, at.getY(), 1e-6);
        assertEquals(20.5, at.getZ(), 1e-6);
    }

    @Test
    void aBoardThatFacesNorthMirrorsItsSidesAndItsFront() {
        final Location at = place(180f).at(2, 1, 0.5);
        assertEquals(8.0, at.getX(), 1e-6);
        assertEquals(19.5, at.getZ(), 1e-6);
        assertEquals(180f, at.getYaw());
        assertEquals(0f, place(180f).unturned(2, 1, 0.5).getYaw());
    }

    @Test
    void aPartTurnsWithItsBoardAsAPlaceDoes() {
        // Yaw 90 faces west: the board's front points to -x and its right side to +z.
        final Location at = place(90f).at(0, 0, 1);
        assertEquals(9.0, at.getX(), 1e-6);
        assertEquals(20.0, at.getZ(), 1e-6);
        final Vector3f turned = place(90f).turn(new Vector3f(0f, 0f, 1f));
        assertEquals(-1f, turned.x, 1e-6f);
        assertEquals(0f, turned.z, 1e-6f);
        final Vector3f side = place(90f).turn(new Vector3f(1f, 0f, 0f));
        assertEquals(0f, side.x, 1e-6f);
        assertEquals(1f, side.z, 1e-6f);
    }

    // No test reads the world of a place.
    @SuppressWarnings("NullAway")
    private static BoardPlace place(final float yaw) {
        return new BoardPlace(null, 10, 64, 20, yaw);
    }
}
