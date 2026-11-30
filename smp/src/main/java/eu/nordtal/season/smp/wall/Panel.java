package eu.nordtal.season.smp.wall;

/**
 * One panel of the wall: a flat strip one block wide, centred on {@code x} and {@code z}, along the edge.
 * {@code yaw} turns the strip along its edge, in degrees.
 */
record Panel(double x, double z, float yaw) {

    /** One of {@code count} patterns, fixed for this panel and unordered along the wall. */
    int variant(final int count) {
        long mixed = Double.doubleToLongBits(x) * 0x9E3779B97F4A7C15L + Double.doubleToLongBits(z);
        mixed ^= mixed >>> 32;
        mixed *= 0xD6E8FEB86659FD93L;
        mixed ^= mixed >>> 32;
        return (int) Math.floorMod(mixed, (long) count);
    }

    double distance(final double fromX, final double fromZ) {
        return Math.hypot(x - fromX, z - fromZ);
    }
}
