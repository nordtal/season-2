package eu.nordtal.season.smp.board;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.joml.Matrix3d;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Generates {@code rig-poses.tsv}, {@code rig-capes.txt} and the pack's models of the body boxes and the capes.
 * Run through {@code :smp:generateRig}; {@code RigPosesTest} verifies the committed files match its output.
 */
final class RigGenerator {

    static final int STEPS = 21;
    static final int TICKS = 4;
    /** The folders of the pack that hold an item and its model. */
    private static final String ITEMS = "resource-pack/src/assets/nordtal/items/";

    private static final String MODELS = "resource-pack/src/assets/nordtal/models/item/";

    /** The texture every body box draws, a white pixel that each face tints. */
    private static final String PIXEL = "nordtal:item/rig/pixel";

    /** The edge of a model's space, of which a body pixel takes one sixteenth. */
    private static final double MODEL_MIDDLE = 8.0;

    private static final double BADGE_LIFT = 0.28;
    private static final Matrix3d HALF_TURN = RigSkeleton.ry(180.0);

    record DisplayTransform(Vector3d translation, Quaternionf left, Vector3d scale, Quaternionf right) {

        boolean sameAs(final DisplayTransform other) {
            return eq(translation.x, other.translation.x)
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
            Map<String, RigSkeleton.Reach> reaches,
            Map<String, RigSkeleton.HeldSpec> items) {}

    private RigGenerator() {}

    public static void main(final String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: RigGenerator <repo-root>");
        }
        final Path root = Path.of(args[0]);
        final Path posesPath = root.resolve("smp/src/main/resources/rig/rig-poses.tsv");
        Files.createDirectories(posesPath.getParent());
        Files.writeString(posesPath, generate(), StandardCharsets.UTF_8);
        for (final Map.Entry<String, String> file : boxFiles().entrySet()) {
            Files.writeString(root.resolve(file.getKey()), file.getValue(), StandardCharsets.UTF_8);
        }
        writeCapes(root);
    }

    /** Returns the poses of the three figures as the lines of {@code rig-poses.tsv}. */
    static String generate() {
        final List<RigSkeleton.SpotSpec> slots = RigSkeleton.slots();
        final List<List<FigureData>> figures = new ArrayList<>();
        for (int slot = 0; slot < slots.size(); slot++) {
            figures.add(List.of(figure(slot, slots.get(slot), false), figure(slot, slots.get(slot), true)));
        }
        return buildPosesTsv(figures);
    }

    /** Returns every file of the pack that draws a body box, by its path in the repository. */
    static Map<String, String> boxFiles() {
        final Map<String, String> files = new TreeMap<>();
        final Set<List<Integer>> sizes = new LinkedHashSet<>();
        sizes.add(List.of(1, 1, 1));
        for (final boolean slim : List.of(false, true)) {
            for (final String name : RigSkeleton.boxes(slim).keySet()) {
                if (!name.equals("head")) {
                    final RigBody.Part part = RigBody.part(name, slim);
                    sizes.add(List.of(
                            part.limb().width(), part.rows(), part.limb().depth()));
                }
            }
        }
        for (final List<Integer> size : sizes) {
            final String model = RigBody.model(size.get(0), size.get(1), size.get(2));
            final List<RigBody.Face> faces = RigBody.faces(size.get(0), size.get(1), size.get(2));
            files.put(ITEMS + model + ".json", boxItemJson(model, faces.size()));
            files.put(MODELS + model + ".json", boxModelJson(size.get(0), size.get(1), size.get(2), faces));
        }
        return files;
    }

    private static String boxItemJson(final String model, final int tints) {
        final StringBuilder out = new StringBuilder("{\n  \"model\": {\n    \"type\": \"minecraft:model\",\n");
        out.append("    \"model\": \"nordtal:item/").append(model).append("\",\n    \"tints\": [\n");
        for (int index = 0; index < tints; index++) {
            out.append("      { \"type\": \"minecraft:custom_model_data\", \"index\": ")
                    .append(index)
                    .append(", \"default\": -1 }")
                    .append(index + 1 < tints ? ",\n" : "\n");
        }
        return out.append("    ]\n  }\n}\n").toString();
    }

    /** Returns a model of one flat element per pixel of the box's surface, each with its own tint. */
    private static String boxModelJson(
            final int width, final int rows, final int depth, final List<RigBody.Face> faces) {
        final double x0 = MODEL_MIDDLE - width / 2.0;
        final double y1 = MODEL_MIDDLE + rows / 2.0;
        final double z0 = MODEL_MIDDLE - depth / 2.0;
        final StringBuilder out = new StringBuilder("{\n  \"textures\": { \"pixel\": \"")
                .append(PIXEL)
                .append("\", \"particle\": \"")
                .append(PIXEL)
                .append("\" },\n  \"elements\": [\n");
        for (int tint = 0; tint < faces.size(); tint++) {
            final RigBody.Face face = faces.get(tint);
            final int c = face.column();
            final int r = face.row();
            // A strip of a skin runs right, front, left, back around its box, so left and back count against x and z.
            final double[] box = switch (face.side()) {
                case FRONT -> new double[] {x0 + c, y1 - r - 1, z0 + depth, x0 + c + 1, y1 - r, z0 + depth};
                case BACK -> new double[] {x0 + width - c - 1, y1 - r - 1, z0, x0 + width - c, y1 - r, z0};
                case RIGHT -> new double[] {x0, y1 - r - 1, z0 + c, x0, y1 - r, z0 + c + 1};
                case LEFT ->
                    new double[] {x0 + width, y1 - r - 1, z0 + depth - c - 1, x0 + width, y1 - r, z0 + depth - c};
                case TOP -> new double[] {x0 + c, y1, z0 + r, x0 + c + 1, y1, z0 + r + 1};
                case BOTTOM ->
                    new double[] {x0 + c, y1 - rows, z0 + depth - r - 1, x0 + c + 1, y1 - rows, z0 + depth - r};
            };
            final String direction = switch (face.side()) {
                case FRONT -> "south";
                case BACK -> "north";
                case RIGHT -> "west";
                case LEFT -> "east";
                case TOP -> "up";
                case BOTTOM -> "down";
            };
            out.append(String.format(
                    Locale.ROOT,
                    "    { \"from\": [%s, %s, %s], \"to\": [%s, %s, %s], \"faces\": { \"%s\": { \"texture\":"
                            + " \"#pixel\", \"tintindex\": %d } } }%s\n",
                    number(box[0]),
                    number(box[1]),
                    number(box[2]),
                    number(box[3]),
                    number(box[4]),
                    number(box[5]),
                    direction,
                    tint,
                    tint + 1 < faces.size() ? "," : ""));
        }
        return out.append("  ]\n}\n").toString();
    }

    private static String number(final double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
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
        return new FigureData(slot, slim, fitted, rest, anchor, RigSkeleton.reaches(rest, slim), spot.items());
    }

    private static String buildPosesTsv(final List<List<FigureData>> figures) {
        final StringBuilder out = new StringBuilder();
        out.append("# Written by :smp:generateRig.\n");
        out.append(String.format(Locale.ROOT, "breath\t%d\t%d\n", STEPS, TICKS));
        for (int slot = 0; slot < figures.size(); slot++) {
            appendSlot(out, slot, figures.get(slot));
        }
        return out.toString();
    }

    private static void appendSlot(final StringBuilder out, final int slot, final List<FigureData> shapes) {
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
            final List<Map<String, DisplayTransform>> frames = cycle(fig, shift);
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

    private static List<Map<String, DisplayTransform>> cycle(final FigureData fig, final Vector3d shift) {
        final List<Map<String, DisplayTransform>> frames = new ArrayList<>(STEPS);
        for (int step = 0; step < STEPS; step++) {
            final double breath = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * step / STEPS);
            frames.add(displays(fig, breath, shift));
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
            final FigureData fig, final double breath, final Vector3d shift) {
        final Map<String, RigSkeleton.Placed> solved = RigSkeleton.solve(fig.pose(), fig.slim(), breath);
        final Map<String, DisplayTransform> out = new LinkedHashMap<>();
        for (final Map.Entry<String, RigSkeleton.Box> entry :
                RigSkeleton.boxes(fig.slim()).entrySet()) {
            final String name = entry.getKey();
            if (name.equals("head")) {
                continue;
            }
            final RigSkeleton.Box box = entry.getValue();
            final RigSkeleton.Reach reach = fig.reaches().get(name);
            final RigBody.Part part = RigBody.part(name, fig.slim());
            out.put(
                    name,
                    box(
                            solved.get(name),
                            new Vector3d(box.x0(), box.y0() - reach.bottom(), box.z0()),
                            new Vector3d(box.x1(), box.y1() + reach.top(), box.z1()),
                            new Vector3d(
                                    part.limb().width(),
                                    part.rows(),
                                    part.limb().depth()),
                            shift));
        }
        // The head is a player head, whose model is a cube of one block.
        out.put(
                "head",
                box(
                        solved.get("head"),
                        new Vector3d(-4, 0, -4),
                        new Vector3d(4, 8, 4),
                        new Vector3d(16, 16, 16),
                        shift));
        // The neck stays inside the chest at every angle of the head and fills the gap a tilted head opens.
        out.put(
                RigBody.NECK,
                box(
                        solved.get("head"),
                        new Vector3d(-1.5, -0.8, -1.1),
                        new Vector3d(1.5, 0.2, 1.1),
                        new Vector3d(1, 1, 1),
                        shift));
        out.put("cape", plain(solved.get("cape"), shift));
        fig.items()
                .forEach((side, held) -> out.put("item_" + side, plain(RigSkeleton.held(solved, side, held), shift)));
        return out;
    }

    /** Returns the display that stretches a model of {@code pixels} over the box from {@code lo} to {@code hi}. */
    private static DisplayTransform box(
            final RigSkeleton.Placed placed,
            final Vector3d lo,
            final Vector3d hi,
            final Vector3d pixels,
            final Vector3d shift) {
        final Vector3d size = new Vector3d(hi).sub(lo).mul(placed.scale());
        final Vector3d mid = new Vector3d(lo).add(hi).mul(0.5).mul(placed.scale());
        final Vector3d at = new Vector3d(placed.origin())
                .add(placed.turn().transform(mid))
                .mul(RigSkeleton.PX)
                .add(shift);
        return new DisplayTransform(
                at,
                RigSkeleton.quat(placed.turn()),
                size.div(pixels).mul(RigSkeleton.PX * 16.0),
                RigSkeleton.quat(HALF_TURN));
    }

    private static DisplayTransform plain(final RigSkeleton.Placed placed, final Vector3d shift) {
        final Vector3d at = new Vector3d(placed.origin()).mul(RigSkeleton.PX).add(shift);
        final Vector3d scale = new Vector3d(placed.scale()).mul(RigSkeleton.PX * 16.0);
        return new DisplayTransform(at, RigSkeleton.quat(placed.turn()), scale, RigSkeleton.quat(HALF_TURN));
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
                "part\t%d\t%d\t%d\t%s\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\t%.6f\n",
                slot,
                shape,
                step,
                name,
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
