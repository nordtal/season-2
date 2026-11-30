package eu.nordtal.season.smp.board;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.joml.Matrix3d;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Generates {@code rig-poses.tsv}, {@code rig_table.glsl}, {@code rig-capes.txt} and cape pack JSONs.
 * Run through {@code :smp:generateRig}; {@code RigPosesTest} verifies the committed files match its output.
 */
final class RigGenerator {

    static final int STEPS = 21;
    static final int TICKS = 4;
    static final int BLOCK_BASE = 8;
    static final int SKY_BASE = 8;
    static final int SKY_SPAN = 8;
    static final int MAX_VARIANTS = (16 - BLOCK_BASE) * SKY_SPAN;

    private static final double BADGE_LIFT = 0.28;
    private static final double HAT = 9.0 / 8.5;
    private static final double LAP = 0.05;
    private static final Matrix3d HALF_TURN = RigSkeleton.ry(180.0);

    private static final Map<String, Integer> KIND = Map.ofEntries(
            Map.entry("thigh_r", 0),
            Map.entry("thigh_l", 1),
            Map.entry("shin_r", 2),
            Map.entry("shin_l", 3),
            Map.entry("chest", 4),
            Map.entry("hips", 5),
            Map.entry("uarm_r", 6),
            Map.entry("uarm_l", 7),
            Map.entry("larm_r", 10),
            Map.entry("larm_l", 11),
            Map.entry("foot_r", 14),
            Map.entry("foot_l", 15),
            Map.entry("neck", 16),
            Map.entry("head", 17),
            Map.entry("hat", 18));

    record Variant(int kind, int topQ, int botQ, int topSxM, int topSzM, int botSxM, int botSzM)
            implements Comparable<Variant> {

        private static final Comparator<Variant> ORDER = Comparator.comparingInt(Variant::kind)
                .thenComparingInt(Variant::topQ)
                .thenComparingInt(Variant::botQ)
                .thenComparingInt(Variant::topSxM)
                .thenComparingInt(Variant::topSzM)
                .thenComparingInt(Variant::botSxM)
                .thenComparingInt(Variant::botSzM);

        @Override
        public int compareTo(final Variant other) {
            return ORDER.compare(this, other);
        }
    }

    record DisplayTransform(int variant, Vector3d translation, Quaternionf left, Vector3d scale, Quaternionf right) {

        boolean sameAs(final DisplayTransform other) {
            return variant == other.variant
                    && eq(translation.x, other.translation.x)
                    && eq(translation.y, other.translation.y)
                    && eq(translation.z, other.translation.z)
                    && eq(left.x, other.left.x)
                    && eq(left.y, other.left.y)
                    && eq(left.z, other.left.z)
                    && eq(left.w, other.left.w)
                    && eq(scale.x, other.scale.x)
                    && eq(scale.y, other.scale.y)
                    && eq(scale.z, other.scale.z)
                    && eq(right.x, other.right.x)
                    && eq(right.y, other.right.y)
                    && eq(right.z, other.right.z)
                    && eq(right.w, other.right.w);
        }

        private static boolean eq(final double a, final double b) {
            return Math.abs(a - b) < 1e-6;
        }
    }

    record FigureData(
            int slot,
            boolean slim,
            RigSkeleton.PoseSpec pose,
            Map<String, RigSkeleton.Placed> rest,
            Vector3d anchor,
            Map<String, RigSkeleton.CutInfo> cuts,
            Map<String, RigSkeleton.HeldSpec> items) {}

    record Output(String posesTsv, String shaderTableGlsl) {}

    private RigGenerator() {}

    public static void main(final String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: RigGenerator <repo-root>");
        }
        final Path root = Path.of(args[0]);
        final Output output = generate();
        final Path posesPath = root.resolve("smp/src/main/resources/rig/rig-poses.tsv");
        final Path tablePath = root.resolve("resource-pack/src/assets/nordtal/shaders/include/rig_table.glsl");
        Files.createDirectories(posesPath.getParent());
        Files.writeString(posesPath, output.posesTsv(), StandardCharsets.UTF_8);
        Files.writeString(tablePath, output.shaderTableGlsl(), StandardCharsets.UTF_8);
        writeCapes(root);
    }

    static Output generate() {
        final List<RigSkeleton.SpotSpec> slots = RigSkeleton.slots();
        final List<List<FigureData>> figures = new ArrayList<>();
        for (int slot = 0; slot < slots.size(); slot++) {
            figures.add(List.of(figure(slot, slots.get(slot), false), figure(slot, slots.get(slot), true)));
        }
        final List<Variant> table = collectVariants(figures);
        if (table.size() > MAX_VARIANTS) {
            throw new IllegalStateException("too many rig variants: " + table.size() + " > " + MAX_VARIANTS);
        }
        return new Output(buildPosesTsv(figures, table), buildShaderTable(table));
    }

    static List<String> capeHashes(final Path repoRoot) throws IOException {
        final Path texDir = repoRoot.resolve("resource-pack/src/assets/nordtal/textures/item/rig/cape");
        try (Stream<Path> files = Files.list(texDir)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".png"))
                    .map(name -> name.substring(0, name.length() - 4))
                    .sorted()
                    .toList();
        }
    }

    static String capesTxt(final List<String> hashes) {
        return String.join("\n", hashes) + "\n";
    }

    static String capeItemJson(final String hash) {
        return "{\n"
                + "  \"model\": {\n"
                + "    \"type\": \"minecraft:model\",\n"
                + "    \"model\": \"nordtal:item/rig/cape/" + hash + "\"\n"
                + "  }\n"
                + "}\n";
    }

    static String capeModelJson(final String hash) {
        return "{\n"
                + "  \"parent\": \"nordtal:item/rig/cape/base\",\n"
                + "  \"textures\": {\n"
                + "    \"skin\": \"nordtal:item/rig/cape/" + hash + "\",\n"
                + "    \"particle\": \"nordtal:item/rig/cape/" + hash + "\"\n"
                + "  }\n"
                + "}\n";
    }

    private static void writeCapes(final Path root) throws IOException {
        final List<String> hashes = capeHashes(root);
        final Path listPath = root.resolve("smp/src/main/resources/rig/rig-capes.txt");
        Files.writeString(listPath, capesTxt(hashes), StandardCharsets.UTF_8);
        final Path itemsDir = root.resolve("resource-pack/src/assets/nordtal/items/rig/cape");
        final Path modelsDir = root.resolve("resource-pack/src/assets/nordtal/models/item/rig/cape");
        Files.createDirectories(itemsDir);
        Files.createDirectories(modelsDir);
        for (final String hash : hashes) {
            Files.writeString(itemsDir.resolve(hash + ".json"), capeItemJson(hash), StandardCharsets.UTF_8);
            Files.writeString(modelsDir.resolve(hash + ".json"), capeModelJson(hash), StandardCharsets.UTF_8);
        }
    }

    private static FigureData figure(final int slot, final RigSkeleton.SpotSpec spot, final boolean slim) {
        final RigSkeleton.PoseSpec fitted = RigSkeleton.fitPose(spot.pose(), slim);
        final double height = RigSkeleton.standHeight(fitted, slim);
        final Map<String, RigSkeleton.Placed> rest = RigSkeleton.solve(fitted, slim, 0.0);
        double anchorX = spot.posX();
        if (spot.touchPart() != null) {
            double maxX = Double.NEGATIVE_INFINITY;
            for (final Vector3d corner : RigSkeleton.corners(rest, slim, spot.touchPart())) {
                maxX = Math.max(maxX, corner.x);
            }
            anchorX = spot.touchX() - maxX * RigSkeleton.PX;
        }
        final Vector3d anchor = new Vector3d(anchorX, height * RigSkeleton.PX, spot.posZ());
        return new FigureData(slot, slim, fitted, rest, anchor, RigSkeleton.cuts(rest, slim), spot.items());
    }

    private static List<Variant> collectVariants(final List<List<FigureData>> figures) {
        final Set<Variant> found = new TreeSet<>();
        found.add(variantOf(KIND.get("neck"), RigSkeleton.CutInfo.NONE));
        found.add(variantOf(KIND.get("head"), RigSkeleton.CutInfo.NONE));
        found.add(variantOf(KIND.get("hat"), RigSkeleton.CutInfo.NONE));
        for (final List<FigureData> shapes : figures) {
            for (final FigureData fig : shapes) {
                for (final String name : RigSkeleton.boxes(fig.slim()).keySet()) {
                    if (!name.equals("head")) {
                        final int kind = KIND.get(name) + (fig.slim() && name.contains("arm") ? 2 : 0);
                        found.add(variantOf(kind, fig.cuts().get(name)));
                    }
                }
            }
        }
        return List.copyOf(found);
    }

    private static Variant variantOf(final int kind, final RigSkeleton.CutInfo cut) {
        return new Variant(
                kind,
                quarter(cut.top()),
                quarter(cut.bottom()),
                milli(cut.topSlope().sx()),
                milli(cut.topSlope().sz()),
                milli(cut.botSlope().sx()),
                milli(cut.botSlope().sz()));
    }

    private static int quarter(final double pixels) {
        return Math.clamp(Math.round(pixels * 4.0), 0, 16);
    }

    private static int milli(final double slope) {
        return (int) Math.round(slope * 1000.0);
    }

    private static String buildShaderTable(final List<Variant> table) {
        final StringBuilder out = new StringBuilder();
        out.append("// Written by :smp:generateRig together with smp's rig-poses.tsv. Lightmap UV2 names a row.\n");
        out.append("#define RIG_BLOCK_BASE ").append(BLOCK_BASE).append('\n');
        out.append("#define RIG_SKY_BASE ").append(SKY_BASE).append('\n');
        out.append("#define RIG_SKY_SPAN ").append(SKY_SPAN).append('\n');
        out.append("#define RIG_COUNT ").append(table.size()).append('\n');
        out.append("// Kind, and the quarter skin pixels the box runs past its top and bottom joint.\n");
        out.append("const ivec3 RIG_PART[")
                .append(table.size())
                .append("] = ivec3[")
                .append(table.size())
                .append("](\n");
        for (int i = 0; i < table.size(); i++) {
            final Variant v = table.get(i);
            out.append(String.format(Locale.ROOT, "    ivec3(%d, %d, %d)", v.kind(), v.topQ(), v.botQ()));
            out.append(i + 1 < table.size() ? ",\n" : ");\n");
        }
        out.append("// Mitre plane slopes (top sx, top sz, bottom sx, bottom sz) in rows per skin pixel.\n");
        out.append("const vec4 RIG_SLOPE[")
                .append(table.size())
                .append("] = vec4[")
                .append(table.size())
                .append("](\n");
        for (int i = 0; i < table.size(); i++) {
            final Variant v = table.get(i);
            out.append(String.format(
                    Locale.ROOT,
                    "    vec4(%.3f, %.3f, %.3f, %.3f)",
                    v.topSxM() / 1000.0,
                    v.topSzM() / 1000.0,
                    v.botSxM() / 1000.0,
                    v.botSzM() / 1000.0));
            out.append(i + 1 < table.size() ? ",\n" : ");\n");
        }
        return out.toString();
    }

    private static String buildPosesTsv(final List<List<FigureData>> figures, final List<Variant> table) {
        final StringBuilder out = new StringBuilder();
        out.append("# Written by :smp:generateRig together with rig_table.glsl.\n");
        out.append(String.format(Locale.ROOT, "light\t%d\t%d\t%d\n", BLOCK_BASE, SKY_BASE, SKY_SPAN));
        out.append(String.format(Locale.ROOT, "breath\t%d\t%d\n", STEPS, TICKS));
        out.append(String.format(Locale.ROOT, "variants\t%d\n", table.size()));
        for (int slot = 0; slot < figures.size(); slot++) {
            appendSlot(out, slot, figures.get(slot), table);
        }
        return out.toString();
    }

    private static void appendSlot(
            final StringBuilder out, final int slot, final List<FigureData> shapes, final List<Variant> table) {
        final Vector3d home = shapes.get(0).anchor();
        out.append(String.format(Locale.ROOT, "home\t%d\t%.6f\t%.6f\t%.6f\n", slot, home.x, home.y, home.z));
        final Vector3d badge = badgeSpot(shapes, home);
        out.append(String.format(Locale.ROOT, "badge\t%d\t%.6f\t%.6f\t%.6f\n", slot, badge.x, badge.y, badge.z));
        shapes.get(0)
                .items()
                .forEach((side, held) ->
                        out.append(String.format(Locale.ROOT, "held\t%d\titem_%s\t%s\n", slot, side, held.itemId())));
        for (int shape = 0; shape < 2; shape++) {
            final FigureData fig = shapes.get(shape);
            final Vector3d shift = new Vector3d(fig.anchor()).sub(home);
            final List<Map<String, DisplayTransform>> frames = cycle(fig, shift, table);
            for (int step = 0; step < STEPS; step++) {
                final Map<String, DisplayTransform> frame = frames.get(step);
                for (final Map.Entry<String, DisplayTransform> entry : frame.entrySet()) {
                    if (step > 0 && entry.getValue().sameAs(frames.get(0).get(entry.getKey()))) {
                        continue;
                    }
                    appendPart(out, slot, shape, step, entry.getKey(), entry.getValue());
                }
            }
        }
    }

    private static Vector3d badgeSpot(final List<FigureData> shapes, final Vector3d home) {
        final Vector3d m0 = new Vector3d(shapes.get(0).anchor())
                .add(RigSkeleton.point(shapes.get(0).rest(), "head", new Vector3d(0, 4, 0))
                        .mul(RigSkeleton.PX));
        final Vector3d m1 = new Vector3d(shapes.get(1).anchor())
                .add(RigSkeleton.point(shapes.get(1).rest(), "head", new Vector3d(0, 4, 0))
                        .mul(RigSkeleton.PX));
        final Vector3d middle = m0.add(m1).mul(0.5);
        double maxTop = Double.NEGATIVE_INFINITY;
        for (final FigureData fig : shapes) {
            for (int i = 0; i <= 10; i++) {
                final Map<String, RigSkeleton.Placed> solved = RigSkeleton.solve(fig.pose(), fig.slim(), i / 10.0);
                for (final Vector3d corner : RigSkeleton.corners(solved, fig.slim(), "head")) {
                    maxTop = Math.max(maxTop, corner.y);
                }
            }
        }
        return new Vector3d(middle.x, home.y + (maxTop + 0.5) * RigSkeleton.PX + BADGE_LIFT, middle.z);
    }

    private static List<Map<String, DisplayTransform>> cycle(
            final FigureData fig, final Vector3d shift, final List<Variant> table) {
        final List<Map<String, DisplayTransform>> frames = new ArrayList<>(STEPS);
        for (int step = 0; step < STEPS; step++) {
            final double breath = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * step / STEPS);
            frames.add(displays(fig, breath, shift, table));
        }
        for (int step = 1; step < STEPS; step++) {
            for (final Map.Entry<String, DisplayTransform> entry :
                    frames.get(step).entrySet()) {
                final Quaternionf now = entry.getValue().left();
                final Quaternionf before =
                        frames.get(step - 1).get(entry.getKey()).left();
                if (now.dot(before) < 0.0f) {
                    now.mul(-1.0f);
                }
            }
        }
        return frames;
    }

    private static Map<String, DisplayTransform> displays(
            final FigureData fig, final double breath, final Vector3d shift, final List<Variant> table) {
        final Map<String, RigSkeleton.Placed> solved = RigSkeleton.solve(fig.pose(), fig.slim(), breath);
        final Map<String, DisplayTransform> out = new LinkedHashMap<>();
        for (final Map.Entry<String, RigSkeleton.Box> entry :
                RigSkeleton.boxes(fig.slim()).entrySet()) {
            final String name = entry.getKey();
            if (name.equals("head")) {
                continue;
            }
            final RigSkeleton.Box box = entry.getValue();
            final RigSkeleton.CutInfo cut = fig.cuts().get(name);
            final int kind = KIND.get(name) + (fig.slim() && name.contains("arm") ? 2 : 0);
            final Variant variant = variantOf(kind, cut);
            final double up = variant.topQ() > 0 ? variant.topQ() * 0.25 + LAP : 0.0;
            final double down = variant.botQ() > 0 ? variant.botQ() * 0.25 + LAP : 0.0;
            out.put(
                    name,
                    segment(
                            solved.get(name),
                            new Vector3d(box.x0(), box.y0() - down, box.z0()),
                            new Vector3d(box.x1(), box.y1() + up, box.z1()),
                            table.indexOf(variant),
                            shift));
        }
        out.put(
                "head",
                segment(
                        solved.get("head"),
                        new Vector3d(-4, 0, -4),
                        new Vector3d(4, 8, 4),
                        table.indexOf(variantOf(KIND.get("head"), RigSkeleton.CutInfo.NONE)),
                        shift));
        final double grow = 4.0 * HAT;
        out.put(
                "hat",
                segment(
                        solved.get("head"),
                        new Vector3d(-grow, 4.0 - grow, -grow),
                        new Vector3d(grow, 4.0 + grow, grow),
                        table.indexOf(variantOf(KIND.get("hat"), RigSkeleton.CutInfo.NONE)),
                        shift));
        // Compact centered neck plug stays strictly inside the 8x4 chest at every head angle.
        out.put(
                "neck",
                segment(
                        solved.get("head"),
                        new Vector3d(-1.5, -0.8, -1.1),
                        new Vector3d(1.5, 0.2, 1.1),
                        table.indexOf(variantOf(KIND.get("neck"), RigSkeleton.CutInfo.NONE)),
                        shift));
        out.put("cape", plain(solved.get("cape"), shift));
        fig.items()
                .forEach((side, held) -> out.put("item_" + side, plain(RigSkeleton.held(solved, side, held), shift)));
        return out;
    }

    private static DisplayTransform segment(
            final RigSkeleton.Placed placed,
            final Vector3d lo,
            final Vector3d hi,
            final int variantIndex,
            final Vector3d shift) {
        final Vector3d size = new Vector3d(hi).sub(lo).mul(placed.scale());
        final Vector3d mid = new Vector3d(lo).add(hi).mul(0.5).mul(placed.scale());
        final Vector3d at = new Vector3d(placed.origin())
                .add(placed.turn().transform(mid))
                .mul(RigSkeleton.PX)
                .add(shift);
        return new DisplayTransform(
                variantIndex, at, RigSkeleton.quat(placed.turn()), size.mul(RigSkeleton.PX), new Quaternionf());
    }

    private static DisplayTransform plain(final RigSkeleton.Placed placed, final Vector3d shift) {
        final Vector3d at = new Vector3d(placed.origin()).mul(RigSkeleton.PX).add(shift);
        final Vector3d scale = new Vector3d(placed.scale()).mul(RigSkeleton.PX * 16.0);
        return new DisplayTransform(-1, at, RigSkeleton.quat(placed.turn()), scale, RigSkeleton.quat(HALF_TURN));
    }

    private static void appendPart(
            final StringBuilder out,
            final int slot,
            final int shape,
            final int step,
            final String name,
            final DisplayTransform transform) {
        out.append(String.format(
                Locale.ROOT,
                "part\t%d\t%d\t%d\t%s\t%d\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\n",
                slot,
                shape,
                step,
                name,
                transform.variant(),
                transform.translation().x,
                transform.translation().y,
                transform.translation().z,
                transform.left().x,
                transform.left().y,
                transform.left().z,
                transform.left().w,
                transform.scale().x,
                transform.scale().y,
                transform.scale().z,
                transform.right().x,
                transform.right().y,
                transform.right().z,
                transform.right().w));
    }
}
