package eu.nordtal.season.smp.board;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.joml.Matrix3d;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

/**
 * Solves the top-three figure skeleton and how far each box runs past its bent joints, in skin pixels.
 * A figure faces +z with +x to its left and +y up, with its hips joint at the origin.
 */
final class RigSkeleton {

    static final double PX = 0.9375 / 16.0;
    static final double POST_FACE = -1.9375;

    private static final double BREATH_RISE = 0.05;
    private static final double BREATH_LIFT = 0.22;
    private static final double BREATH_OPEN = 1.2;
    private static final double BREATH_NOD = 1.0;
    private static final double BREATH_CAPE = 1.4;
    private static final double MAX_BEND = 85.0;

    /** Two boxes that share a plane at a joint differ by this much there, so one of them always covers the other. */
    private static final double INSET = 0.01;

    /** A bent thigh runs this far up into the hips, whose flat underside stays closed. */
    private static final double HIP_TUCK = 0.5;

    record Box(double x0, double x1, double y0, double y1, double z0, double z1) {}

    record Placed(Matrix3d turn, Vector3d origin, Vector3d scale) {}

    record ArmSpec(double forward, double outward, double twist, double bend, boolean still) {}

    record PlantedArm(Vector3d upper, Vector3d fore) {}

    record LegSpec(double forward, double outward, double knee) {}

    record FitSpec(String side, int index, double lo, double hi) {}

    record HeldSpec(String itemId, double turn, double roll, double size) {}

    record PoseSpec(
            double yaw,
            double leanForward,
            double leanLeft,
            double chestForward,
            double chestLeft,
            double headPitch,
            double headYaw,
            double headRoll,
            @Nullable ArmSpec armR,
            @Nullable ArmSpec armL,
            @Nullable PlantedArm plantedL,
            LegSpec legR,
            LegSpec legL,
            @Nullable FitSpec fit,
            double cape) {}

    record SpotSpec(
            double posX,
            double posZ,
            @Nullable String touchPart,
            double touchX,
            PoseSpec pose,
            Map<String, HeldSpec> items) {}

    /** How far a box runs past its top and its bottom joint. */
    record Reach(double top, double bottom) {
        static final Reach NONE = new Reach(0.0, 0.0);
    }

    private RigSkeleton() {}

    static List<SpotSpec> slots() {
        return List.of(rank1(), rank2(), rank3());
    }

    private static SpotSpec rank1() {
        final PoseSpec pose = new PoseSpec(
                0.0,
                0.0,
                12.0,
                0.0,
                0.0,
                2.0,
                8.0,
                8.0,
                new ArmSpec(6.0, 3.0, 0.0, 12.0, false),
                null,
                new PlantedArm(new Vector3d(0.643, 0.766, 0.0), new Vector3d(0.0, 1.0, 0.0)),
                new LegSpec(0.0, 0.0, 0.0),
                new LegSpec(0.0, 20.0, 0.0),
                new FitSpec("l", 1, 0.0, 45.0),
                6.0);
        return new SpotSpec(-2.8, 0.0, "larm_l", POST_FACE - 0.0012, pose, Map.of());
    }

    private static SpotSpec rank2() {
        final PoseSpec pose = new PoseSpec(
                79.0,
                0.0,
                0.0,
                10.0,
                0.0,
                -6.0,
                -12.0,
                0.0,
                new ArmSpec(57.4, 15.7, 0.0, 20.0, false),
                new ArmSpec(-30.0, 20.0, 0.0, 40.0, false),
                null,
                new LegSpec(-25.0, 0.0, 10.0),
                new LegSpec(40.0, 0.0, 45.0),
                new FitSpec("r", 2, 0.0, 80.0),
                22.0);
        return new SpotSpec(
                2.75, 0.55, null, 0.0, pose, Map.of("r", new HeldSpec("minecraft:iron_sword", -44.1, 20.2, 0.85)));
    }

    private static SpotSpec rank3() {
        final PoseSpec pose = new PoseSpec(
                -71.3,
                0.0,
                0.0,
                -5.0,
                0.0,
                6.0,
                10.0,
                0.0,
                new ArmSpec(-30.0, 25.0, 0.0, 30.0, false),
                new ArmSpec(27.5, 15.4, 0.0, 30.0, false),
                null,
                new LegSpec(34.0, 0.0, 32.0),
                new LegSpec(-22.0, 0.0, 12.0),
                new FitSpec("l", 2, 0.0, 80.0),
                20.0);
        return new SpotSpec(
                4.634, 0.446, null, 0.0, pose, Map.of("l", new HeldSpec("minecraft:iron_sword", -32.3, -26.8, 0.85)));
    }

    /** Returns the box of each part around its joint. Connected limbs narrow in X and Z down the chain. */
    static Map<String, Box> boxes(final boolean slim) {
        final double halfArm = (slim ? 3.0 : 4.0) / 2.0;
        final double one = INSET;
        final double two = 2.0 * INSET;
        final double three = 3.0 * INSET;
        final double four = 4.0 * INSET;
        final Map<String, Box> out = new LinkedHashMap<>();
        out.put("head", new Box(-4, 4, 0, 8, -4, 4));
        out.put("chest", new Box(-4, 4, 0, 8, -2, 2));
        out.put("hips", new Box(-4 + one, 4 - one, 0, 4, -2 + one, 2 - one));
        for (final String side : List.of("r", "l")) {
            // The inner faces of both thighs meet, so a thigh is inset on its outer face only; lower parts nest inside.
            final boolean right = side.equals("r");
            out.put("uarm_" + side, new Box(-halfArm, halfArm, -4, 2, -2 + one, 2 - one));
            out.put("larm_" + side, new Box(-halfArm + one, halfArm - one, -6, 0, -2 + two, 2 - two));
            out.put("thigh_" + side, leg(right, two, 0.0, -6, two));
            out.put("shin_" + side, leg(right, three, one, -4, three));
            out.put("foot_" + side, leg(right, four, two, -2, four));
        }
        return out;
    }

    private static Box leg(
            final boolean right, final double outer, final double inner, final double bottom, final double depth) {
        final double x0 = -2 + (right ? outer : inner);
        final double x1 = 2 - (right ? inner : outer);
        return new Box(x0, x1, bottom, 0, -2 + depth, 2 - depth);
    }

    /** Returns the size of a part's box in whole skin pixels: width, height and depth. */
    static int[] pixels(final String part, final boolean slim) {
        final Box box = boxes(slim).get(part);
        return new int[] {
            (int) Math.round(box.x1() - box.x0()),
            (int) Math.round(box.y1() - box.y0()),
            (int) Math.round(box.z1() - box.z0())
        };
    }

    static PoseSpec fitPose(final PoseSpec pose, final boolean slim) {
        final FitSpec fit = pose.fit();
        if (fit == null) {
            return pose;
        }
        final String other = fit.side().equals("r") ? "l" : "r";
        final double target = lowest(solve(pose, slim, 0.0, null), slim, other);
        double lo = fit.lo();
        double hi = fit.hi();
        final double gapLo =
                lowest(solve(withLeg(pose, fit.side(), fit.index(), lo), slim, 0.0, null), slim, fit.side()) - target;
        final double gapHi =
                lowest(solve(withLeg(pose, fit.side(), fit.index(), hi), slim, 0.0, null), slim, fit.side()) - target;
        final boolean rising = gapHi > gapLo;
        for (int step = 0; step < 60; step++) {
            final double mid = (lo + hi) / 2.0;
            final double gap =
                    lowest(solve(withLeg(pose, fit.side(), fit.index(), mid), slim, 0.0, null), slim, fit.side())
                            - target;
            if ((gap < 0.0) == rising) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        final double value = Math.round(((lo + hi) / 2.0) * 10000.0) / 10000.0;
        return withLeg(pose, fit.side(), fit.index(), value);
    }

    static double standHeight(final PoseSpec pose, final boolean slim) {
        final Map<String, Placed> rest = solve(pose, slim, 0.0, null);
        return -Math.min(lowest(rest, slim, "r"), lowest(rest, slim, "l"));
    }

    static Map<String, Placed> solve(final PoseSpec pose, final boolean slim, final double breath) {
        final Map<String, Placed> rest = pose.plantedL() != null && breath > 0.0 ? solve(pose, slim, 0.0, null) : null;
        return solve(pose, slim, breath, rest);
    }

    private static Map<String, Placed> solve(
            final PoseSpec pose, final boolean slim, final double breath, final @Nullable Map<String, Placed> rest) {
        final Map<String, Placed> out = new LinkedHashMap<>();
        final Matrix3d root = mul(ry(pose.yaw()), lean(pose.leanForward(), pose.leanLeft()));
        out.put("hips", new Placed(root, new Vector3d(), new Vector3d(1, 1, 1)));
        final Matrix3d chest = mul(root, lean(pose.chestForward(), pose.chestLeft()));
        final double sy = 1.0 + BREATH_RISE * breath;
        final Vector3d waist = transform(root, new Vector3d(0, 4.0, 0));
        out.put("chest", new Placed(chest, waist, new Vector3d(1, sy, 1)));
        final Vector3d neck = new Vector3d(waist).add(transform(chest, new Vector3d(0, 8.0 * sy, 0)));
        final Matrix3d head = mul(
                chest, mul(ry(pose.headYaw()), mul(rx(pose.headPitch() - BREATH_NOD * breath), rz(pose.headRoll()))));
        out.put("head", new Placed(head, neck, new Vector3d(1, 1, 1)));
        final Matrix3d hang = mul(root, mul(lean(0.0, pose.chestLeft()), rx(pose.cape() + BREATH_CAPE * breath)));
        out.put(
                "cape",
                new Placed(
                        hang,
                        new Vector3d(neck).add(transform(chest, new Vector3d(0, 0, -2.3))),
                        new Vector3d(1, 1, 1)));
        solveLimbs(pose, slim, breath, rest, root, chest, waist, sy, out);
        return out;
    }

    private static void solveLimbs(
            final PoseSpec pose,
            final boolean slim,
            final double breath,
            final @Nullable Map<String, Placed> rest,
            final Matrix3d root,
            final Matrix3d chest,
            final Vector3d waist,
            final double sy,
            final Map<String, Placed> out) {
        final double armWidth = slim ? 3.0 : 4.0;
        for (final String side : List.of("r", "l")) {
            final double sign = side.equals("r") ? -1.0 : 1.0;
            solveArm(pose, side, sign, armWidth, breath, rest, chest, waist, sy, out);
            solveLeg(pose, side, sign, root, out);
        }
    }

    private static void solveArm(
            final PoseSpec pose,
            final String side,
            final double sign,
            final double armWidth,
            final double breath,
            final @Nullable Map<String, Placed> rest,
            final Matrix3d chest,
            final Vector3d waist,
            final double sy,
            final Map<String, Placed> out) {
        if (side.equals("l") && rest != null) {
            out.put("uarm_l", rest.get("uarm_l"));
            out.put("larm_l", rest.get("larm_l"));
            return;
        }
        final Vector3d shoulder = new Vector3d(waist)
                .add(transform(chest, new Vector3d(sign * (4.0 + armWidth / 2.0), 6.0 * sy + BREATH_LIFT * breath, 0)));
        final Matrix3d upper;
        final double bend;
        if (side.equals("l") && pose.plantedL() != null) {
            final PlantedArm planted = pose.plantedL();
            final Matrix3d yawTurn = ry(pose.yaw());
            final Vector3d u = new Vector3d(planted.upper()).normalize();
            final Vector3d f = new Vector3d(planted.fore()).normalize();
            bend = Math.toDegrees(Math.acos(Math.clamp(u.dot(f), -1.0, 1.0)));
            upper = frameFrom(transform(yawTurn, u), transform(yawTurn, f));
        } else {
            final ArmSpec spec = side.equals("r") ? pose.armR() : pose.armL();
            if (spec == null) {
                throw new IllegalStateException("missing arm spec for " + side);
            }
            final double open = spec.still() ? 0.0 : BREATH_OPEN * breath;
            upper = mul(chest, mul(swing(spec.forward(), sign * (spec.outward() + open)), ry(-sign * spec.twist())));
            bend = spec.bend();
        }
        final Matrix3d lower = mul(upper, rx(-bend));
        final Vector3d elbow = new Vector3d(shoulder).add(transform(upper, new Vector3d(0, -4.0, 0)));
        out.put("uarm_" + side, new Placed(upper, shoulder, new Vector3d(1, 1, 1)));
        out.put("larm_" + side, new Placed(lower, elbow, new Vector3d(1, 1, 1)));
    }

    private static void solveLeg(
            final PoseSpec pose,
            final String side,
            final double sign,
            final Matrix3d root,
            final Map<String, Placed> out) {
        final LegSpec leg = side.equals("r") ? pose.legR() : pose.legL();
        final Vector3d hip = transform(root, new Vector3d(sign * 2.0, 0, 0));
        final Matrix3d thigh = mul(root, swing(leg.forward(), sign * leg.outward()));
        final Vector3d kneeAt = new Vector3d(hip).add(transform(thigh, new Vector3d(0, -6.0, 0)));
        final Matrix3d shin = mul(thigh, rx(leg.knee()));
        final Vector3d ankle = new Vector3d(kneeAt).add(transform(shin, new Vector3d(0, -4.0, 0)));
        final Vector3d up = new Vector3d(shin.m10, shin.m11, shin.m12);
        final Vector3d axis = new Vector3d(up).cross(0, 1, 0);
        final double axisLen = axis.length();
        final double tilt = Math.toDegrees(Math.atan2(axisLen, up.y));
        final Matrix3d level = tilt > 1e-9 ? rot(axis.normalize().mul(Math.min(tilt, MAX_BEND))) : new Matrix3d();
        out.put("thigh_" + side, new Placed(thigh, hip, new Vector3d(1, 1, 1)));
        out.put("shin_" + side, new Placed(shin, kneeAt, new Vector3d(1, 1, 1)));
        out.put("foot_" + side, new Placed(mul(level, shin), ankle, new Vector3d(1, 1, 1)));
    }

    /**
     * Returns how far each box runs past its bent joints.
     * Two equal boxes that each run on to the far edge of the plane halving their bend close it without a gap.
     */
    static Map<String, Reach> reaches(final Map<String, Placed> solved, final boolean slim) {
        final Map<String, double[]> reach = new LinkedHashMap<>();
        for (final String name : boxes(slim).keySet()) {
            reach.put(name, new double[2]);
        }
        mitre(solved, slim, "hips", "chest", true, reach);
        for (final String side : List.of("r", "l")) {
            if (turned(solved, "hips", "thigh_" + side) != null) {
                reach.get("thigh_" + side)[0] = HIP_TUCK;
            }
            mitre(solved, slim, "thigh_" + side, "shin_" + side, false, reach);
            mitre(solved, slim, "shin_" + side, "foot_" + side, false, reach);
            mitre(solved, slim, "uarm_" + side, "larm_" + side, false, reach);
        }
        final Map<String, Reach> out = new LinkedHashMap<>();
        reach.forEach((name, ends) -> out.put(name, new Reach(ends[0], ends[1])));
        return out;
    }

    private static void mitre(
            final Map<String, Placed> solved,
            final boolean slim,
            final String parent,
            final String child,
            final boolean parentTop,
            final Map<String, double[]> reach) {
        final Matrix3d rel = turned(solved, parent, child);
        if (rel == null) {
            return;
        }
        final Vector3d toward = new Vector3d(0, parentTop ? 1.0 : -1.0, 0);
        final Vector3d halving =
                new Vector3d(toward).add(transform(rel, toward)).normalize();
        final Vector3d halvingOfChild =
                transform(new Matrix3d(rel).transpose(), halving).normalize();
        reach.get(parent)[parentTop ? 0 : 1] = rise(halving, pixels(parent, slim));
        reach.get(child)[parentTop ? 1 : 0] = rise(halvingOfChild, pixels(child, slim));
    }

    /** Returns the turn from {@code parent} to {@code child}, or nothing for a straight joint. */
    private static @Nullable Matrix3d turned(
            final Map<String, Placed> solved, final String parent, final String child) {
        final Matrix3d rel = mul(
                new Matrix3d(solved.get(parent).turn()).transpose(),
                solved.get(child).turn());
        final double trace = rel.m00 + rel.m11 + rel.m22;
        final double angle = Math.toDegrees(Math.acos(Math.clamp((trace - 1.0) / 2.0, -1.0, 1.0)));
        return angle < 0.05 ? null : rel;
    }

    /** Returns how far the plane with {@code normal} rises from a box's axis to its furthest edge. */
    private static double rise(final Vector3d normal, final int[] pixels) {
        return Math.abs(normal.x / normal.y) * pixels[0] / 2.0 + Math.abs(normal.z / normal.y) * pixels[2] / 2.0;
    }

    static Placed held(final Map<String, Placed> solved, final String side, final HeldSpec item) {
        final Placed arm = solved.get("larm_" + side);
        final Matrix3d aim = mul(arm.turn(), mul(rx(-item.turn()), ry(item.roll())));
        final Matrix3d full = mul(aim, mul(ry(-90.0), rz(-45.0)));
        final double size = item.size() / (16.0 * PX);
        final Vector3d grip = new Vector3d(-5.0 * size, -5.0 * size, 0.0);
        final Vector3d hand = new Vector3d(arm.origin()).add(transform(arm.turn(), new Vector3d(0, -5.0, 0)));
        final Vector3d origin = hand.sub(transform(full, grip));
        return new Placed(full, origin, new Vector3d(size, size, size));
    }

    static List<Vector3d> corners(final Map<String, Placed> solved, final boolean slim, final String part) {
        final Box box = boxes(slim).get(part);
        final List<Vector3d> out = new ArrayList<>(8);
        for (final double x : new double[] {box.x0(), box.x1()}) {
            for (final double y : new double[] {box.y0(), box.y1()}) {
                for (final double z : new double[] {box.z0(), box.z1()}) {
                    out.add(point(solved, part, new Vector3d(x, y, z)));
                }
            }
        }
        return out;
    }

    static Vector3d point(final Map<String, Placed> solved, final String part, final Vector3d local) {
        final Placed placed = solved.get(part);
        final Vector3d scaled = new Vector3d(local).mul(placed.scale());
        return new Vector3d(placed.origin()).add(transform(placed.turn(), scaled));
    }

    static Quaternionf quat(final Matrix3d matrix) {
        return new Quaternionf().setFromNormalized(matrix);
    }

    private static double lowest(final Map<String, Placed> solved, final boolean slim, final String side) {
        double min = Double.POSITIVE_INFINITY;
        for (final Vector3d corner : corners(solved, slim, "foot_" + side)) {
            min = Math.min(min, corner.y);
        }
        return min;
    }

    private static PoseSpec withLeg(final PoseSpec pose, final String side, final int index, final double value) {
        final LegSpec old = side.equals("r") ? pose.legR() : pose.legL();
        final LegSpec updated = new LegSpec(
                index == 0 ? value : old.forward(),
                index == 1 ? value : old.outward(),
                index == 2 ? value : old.knee());
        return new PoseSpec(
                pose.yaw(),
                pose.leanForward(),
                pose.leanLeft(),
                pose.chestForward(),
                pose.chestLeft(),
                pose.headPitch(),
                pose.headYaw(),
                pose.headRoll(),
                pose.armR(),
                pose.armL(),
                pose.plantedL(),
                side.equals("r") ? updated : pose.legR(),
                side.equals("l") ? updated : pose.legL(),
                pose.fit(),
                pose.cape());
    }

    private static Matrix3d rot(final Vector3d degrees) {
        final double angle = Math.toRadians(degrees.length());
        if (angle < 1e-12) {
            return new Matrix3d();
        }
        final Vector3d axis = new Vector3d(degrees).normalize();
        return new Matrix3d().rotation(angle, axis);
    }

    private static Matrix3d rx(final double degrees) {
        return rot(new Vector3d(degrees, 0, 0));
    }

    static Matrix3d ry(final double degrees) {
        return rot(new Vector3d(0, degrees, 0));
    }

    private static Matrix3d rz(final double degrees) {
        return rot(new Vector3d(0, 0, degrees));
    }

    private static Matrix3d swing(final double forward, final double left) {
        return rot(new Vector3d(-forward, 0, left));
    }

    private static Matrix3d lean(final double forward, final double left) {
        return rot(new Vector3d(forward, 0, -left));
    }

    private static Matrix3d frameFrom(final Vector3d down, final Vector3d forward) {
        final Vector3d y = new Vector3d(down).normalize().negate();
        final Vector3d z = new Vector3d(forward);
        z.fma(-z.dot(y), y).normalize();
        final Vector3d x = new Vector3d(y).cross(z);
        return new Matrix3d(x.x, x.y, x.z, y.x, y.y, y.z, z.x, z.y, z.z);
    }

    private static Matrix3d mul(final Matrix3d a, final Matrix3d b) {
        return new Matrix3d(a).mul(b);
    }

    private static Vector3d transform(final Matrix3d matrix, final Vector3d vector) {
        return matrix.transform(new Vector3d(vector));
    }
}
