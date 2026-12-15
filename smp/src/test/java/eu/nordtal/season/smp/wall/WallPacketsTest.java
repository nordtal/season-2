package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3f;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class WallPacketsTest {

    @Test
    void aShearedStripRisesAlongItsLengthWhileItsUprightsStayUpright() {
        for (final float yaw : new float[] {0f, 37.5f, 90f, 213f}) {
            for (final float sx : new float[] {16f, 7.52f, 19f}) {
                for (final double slope : new double[] {0.0, 0.03, -0.03, 0.8, -1.7}) {
                    assertSheared(yaw, new Vector3f(sx, 16f, 1f), slope);
                    assertSheared(yaw, new Vector3f(sx * 2f, 64f, 1f), slope);
                }
            }
        }
    }

    @Test
    void aSlopeCrossingFlatTurnsTheStripByLessThanAQuarterTurn() {
        final WallPackets.FallbackTransform up = WallPackets.fallbackTransform(0f, new Vector3f(16f, 16f, 1f), 0.01);
        final WallPackets.FallbackTransform down = WallPackets.fallbackTransform(0f, new Vector3f(16f, 16f, 1f), -0.01);

        assertEquals(1.0, Math.abs(dot(up.left(), down.left())), 0.05);
        assertEquals(1.0, Math.abs(dot(up.right(), down.right())), 0.05);
    }

    private static void assertSheared(final float yaw, final Vector3f scale, final double slope) {
        final WallPackets.FallbackTransform t = WallPackets.fallbackTransform(yaw, scale, slope);
        final Matrix3f actual = new Matrix3f()
                .rotate(joml(t.left()))
                .scale(t.scale().x, t.scale().y, t.scale().z)
                .rotate(joml(t.right()));
        final Matrix3f shear = new Matrix3f();
        shear.m01((float) slope);
        final Matrix3f expected = new Matrix3f()
                .rotate(joml(WallPackets.yawRotation(yaw)))
                .mul(shear)
                .scale(scale.x, scale.y, scale.z);
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                assertEquals(
                        expected.get(column, row),
                        actual.get(column, row),
                        1e-3,
                        "yaw " + yaw + " sx " + scale.x + " slope " + slope + " at " + column + "," + row);
            }
        }
    }

    private static Quaternionf joml(final Quaternion4f q) {
        return new Quaternionf(q.getX(), q.getY(), q.getZ(), q.getW());
    }

    private static double dot(final Quaternion4f a, final Quaternion4f b) {
        return a.getX() * b.getX() + a.getY() * b.getY() + a.getZ() * b.getZ() + a.getW() * b.getW();
    }
}
