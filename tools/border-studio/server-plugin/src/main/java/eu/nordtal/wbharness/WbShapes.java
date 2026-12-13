package eu.nordtal.wbharness;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Border shape presets and the plane geometry the runner needs to stand a camera inside them. */
final class WbShapes {

    /** One polygon of a border spec, as x and z pairs. */
    record Poly(String name, int[] corners) {}

    /** The polygons per dimension and the overworld regions selected at the start. */
    record Shape(List<Poly> overworld, List<Poly> nether, List<Poly> end, Set<String> regions) {}

    /** A standing point found along a ray. */
    record Stand(double x, double z, double distance) {}

    /** The farthest standing distance a request may ask for, which covers every preset. */
    static final double MAX_STAND_DISTANCE = 500.0;

    private static final int[] SQUARE_200 = {-200, -200, 200, -200, 200, 200, -200, 200};
    private static final int[] DIAGONAL_DEEP = {160, -12, 196, -12, 204, -2, 197, 4, 204, 12, 160, 12};

    private WbShapes() {}

    static Shape preset(final String name) {
        return switch (name) {
            case "square" -> single(square("bench", -200, -200, 200, 200));
            // The NE corner sits inside the flat meadow at (200, -6).
            case "corner_square" -> single(square("bench", 150, -6, 200, 44));
            // The concave 90 degree notch sits at (195, 0) in the flat meadow.
            case "polygon_l" ->
                single(new Poly("bench", new int[] {150, -14, 202, -14, 202, 0, 195, 0, 195, 14, 150, 14}));
            // Diagonal edges with non-integer lengths and a concave notch.
            case "polygon_diag" ->
                new Shape(
                        List.of(new Poly(
                                "bench", new int[] {155, -15, 194, -15, 204, -5, 198, 2, 205, 11, 190, 16, 155, 15})),
                        List.of(new Poly("nether", DIAGONAL_DEEP)),
                        List.of(new Poly("end", DIAGONAL_DEEP)),
                        Set.of("bench"));
            // Spawn milestones around (185, 0). Opening foothold grows the wall by 13 blocks on every side.
            case "regions_concentric" ->
                withOverworld(
                        List.of(
                                square("departure", 173, -12, 197, 12),
                                square("foothold", 160, -25, 210, 25),
                                square("settlement", 140, -45, 230, 45)),
                        Set.of("departure"));
            // Two polygons share the edge x=196.
            case "regions_adjacent" ->
                withOverworld(
                        List.of(
                                square("base", 165, -12, 196, 12),
                                new Poly("east", new int[] {196, -12, 208, -6, 208, 6, 196, 12})),
                        Set.of("base"));
            default -> throw new IllegalArgumentException("Unknown shape preset: " + name);
        };
    }

    static Poly square(final String name, final int minX, final int minZ, final int maxX, final int maxZ) {
        return new Poly(name, new int[] {minX, minZ, maxX, minZ, maxX, maxZ, minX, maxZ});
    }

    /**
     * Finds the point farthest from the feature, up to the requested distance, on the ray from the feature toward the
     * target that lies at least the margin inside one of the polygons.
     */
    static @Nullable Stand stand(
            final List<Poly> polys,
            final double featureX,
            final double featureZ,
            final double targetX,
            final double targetZ,
            final double requested,
            final double margin) {
        // A request beyond the bound would never shrink at 1.0 per step once it exceeds the double precision.
        if (!(requested <= MAX_STAND_DISTANCE)) {
            throw new IllegalArgumentException("The distance must be at most " + MAX_STAND_DISTANCE + " blocks");
        }
        final double length = Math.hypot(targetX - featureX, targetZ - featureZ);
        if (length == 0.0) {
            return null;
        }
        final double dx = (targetX - featureX) / length;
        final double dz = (targetZ - featureZ) / length;
        for (double d = requested; d >= 4.0; d -= 1.0) {
            final double x = featureX + dx * d;
            final double z = featureZ + dz * d;
            for (final Poly poly : polys) {
                if (contains(poly.corners(), x, z) && edgeDistance(poly.corners(), x, z) >= margin) {
                    return new Stand(x, z, d);
                }
            }
        }
        return null;
    }

    static boolean contains(final int[] corners, final double x, final double z) {
        boolean inside = false;
        final int n = corners.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            final double xi = corners[2 * i];
            final double zi = corners[2 * i + 1];
            final double xj = corners[2 * j];
            final double zj = corners[2 * j + 1];
            if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) {
                inside = !inside;
            }
        }
        return inside;
    }

    static double edgeDistance(final int[] corners, final double x, final double z) {
        double best = Double.MAX_VALUE;
        final int n = corners.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            best = Math.min(
                    best,
                    segmentDistance(x, z, corners[2 * j], corners[2 * j + 1], corners[2 * i], corners[2 * i + 1]));
        }
        return best;
    }

    private static double segmentDistance(
            final double px, final double pz, final double ax, final double az, final double bx, final double bz) {
        final double abx = bx - ax;
        final double abz = bz - az;
        final double lengthSquared = abx * abx + abz * abz;
        final double t = lengthSquared == 0.0
                ? 0.0
                : Math.max(0.0, Math.min(1.0, ((px - ax) * abx + (pz - az) * abz) / lengthSquared));
        return Math.hypot(px - (ax + t * abx), pz - (az + t * abz));
    }

    private static Shape single(final Poly bench) {
        return withOverworld(List.of(bench), Set.of("bench"));
    }

    private static Shape withOverworld(final List<Poly> overworld, final Set<String> regions) {
        return new Shape(
                overworld, List.of(new Poly("nether", SQUARE_200)), List.of(new Poly("end", SQUARE_200)), regions);
    }
}
