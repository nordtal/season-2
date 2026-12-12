package eu.nordtal.season.smp.wall;

/**
 * One panel of the wall: a flat strip {@code width} blocks wide, centred on {@code x} and {@code z}, along the edge.
 * {@code slotsAscend} tells whether edge slots increase along the display's local positive X axis.
 */
record Panel(double x, double z, float yaw, int slot, long edgeSeed, boolean slotsAscend, double width) {

    Panel(final double x, final double z, final float yaw) {
        this(x, z, yaw, defaultSlot(x, z, yaw), defaultEdge(x, z, yaw), defaultSlotsAscend(yaw), 1.0);
    }

    private static boolean defaultSlotsAscend(final float yaw) {
        final double[] tangent = Grounds.tangent(yaw);
        final double angle = Math.toRadians(yaw);
        return tangent[0] * Math.cos(angle) + tangent[1] * Math.sin(angle) < 0;
    }

    private static int defaultSlot(final double x, final double z, final float yaw) {
        final double[] tangent = Grounds.tangent(yaw);
        return (int) Math.floor(x * tangent[0] + z * tangent[1] + 0.5);
    }

    private static long defaultEdge(final double x, final double z, final float yaw) {
        final double[] tangent = Grounds.tangent(yaw);
        return (long) Math.floor(-x * tangent[1] + z * tangent[0] + 0.5);
    }

    /**
     * One of {@code count} patterns, fixed for this panel and shuffled along each edge without nearby repeats.
     * Splits every chunk of {@code count} panels into two disjoint shuffled halves so boundary neighbours never match.
     */
    int variant(final int count) {
        final long chunk = Math.floorDiv(slot, count);
        final int inChunk = Math.floorMod(slot, count);
        final int half = count / 2;
        if (half < 1) {
            return 0;
        }
        final boolean upper = inChunk >= half;
        final int size = upper ? count - half : half;
        final int offset = upper ? half : 0;
        final int index = upper ? inChunk - half : inChunk;
        final int[] order = new int[size];
        for (int i = 0; i < size; i++) {
            order[i] = offset + i;
        }
        long state = mix(edgeSeed * 0x9E3779B97F4A7C15L ^ chunk * 0xD6E8FEB86659FD93L ^ (upper ? 1L : 0L));
        for (int i = size - 1; i > 0; i--) {
            state = mix(state + i);
            final int j = (int) Math.floorMod(state, i + 1);
            final int swap = order[i];
            order[i] = order[j];
            order[j] = swap;
        }
        return order[index];
    }

    private static long mix(final long value) {
        long mixed = value;
        mixed ^= mixed >>> 32;
        mixed *= 0xD6E8FEB86659FD93L;
        mixed ^= mixed >>> 32;
        return mixed;
    }

    double distance(final double fromX, final double fromZ) {
        return Math.hypot(x - fromX, z - fromZ);
    }
}
