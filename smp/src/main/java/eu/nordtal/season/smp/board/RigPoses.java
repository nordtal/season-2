package eu.nordtal.season.smp.board;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Holds the key poses of the three figures at the aura board, read from {@code rig/rig-poses.tsv}.
 * The rig generator writes that file together with the pack's {@code rig_table.glsl}, so both change together.
 */
final class RigPoses {

    static final int SLOTS = 3;

    private static final String RESOURCE = "/rig/rig-poses.tsv";

    /**
     * One display of a figure at one key pose.
     * {@code variant} is the row of the pack's table that draws the display as a body part, or -1 for a plain item.
     */
    record Part(int variant, Vector3fc translation, Quaternionfc left, Vector3fc scale, Quaternionfc right) {}

    /** A place in the aura board's own coordinates. */
    record Spot(double x, double y, double z) {}

    /** The key poses of one slot with one arm shape, and the displays that move during a breath. */
    private record Figure(List<Map<String, Part>> steps, Set<String> moving) {}

    private final int grid;
    private final float step;
    private final float base;
    private final float rise;
    private final int steps;
    private final int ticks;
    private final int variants;
    private final Map<Integer, Spot> homes = new HashMap<>();
    private final Map<Integer, Spot> badges = new HashMap<>();
    private final Map<Integer, Map<String, String>> held = new HashMap<>();
    private final Map<Integer, Figure> figures = new HashMap<>();

    private RigPoses(final List<String> lines) {
        final Map<String, String[]> heads = new HashMap<>();
        final Map<Integer, Map<Integer, Map<String, Part>>> parts = new HashMap<>();
        for (final String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            final String[] cells = line.split("\t", -1);
            switch (cells[0]) {
                case "grid", "breath", "variants" -> heads.put(cells[0], cells);
                case "home" -> homes.put(Integer.parseInt(cells[1]), spot(cells));
                case "badge" -> badges.put(Integer.parseInt(cells[1]), spot(cells));
                case "held" ->
                    held.computeIfAbsent(Integer.parseInt(cells[1]), key -> new LinkedHashMap<>())
                            .put(cells[2], cells[3]);
                case "part" ->
                    parts.computeIfAbsent(
                                    figure(Integer.parseInt(cells[1]), cells[2].equals("1")), key -> new HashMap<>())
                            .computeIfAbsent(Integer.parseInt(cells[3]), key -> new LinkedHashMap<>())
                            .put(cells[4], part(cells));
                default -> throw new IllegalArgumentException("unknown line in " + RESOURCE + ": " + cells[0]);
            }
        }
        final String[] gridLine = head(heads, "grid");
        grid = Integer.parseInt(gridLine[1]);
        step = Float.parseFloat(gridLine[2]);
        base = Float.parseFloat(gridLine[3]);
        rise = Float.parseFloat(gridLine[4]);
        steps = Integer.parseInt(head(heads, "breath")[1]);
        ticks = Integer.parseInt(head(heads, "breath")[2]);
        variants = Integer.parseInt(head(heads, "variants")[1]);
        parts.forEach((figure, bySteps) -> figures.put(figure, figure(bySteps)));
    }

    static RigPoses load() {
        try (InputStream stream = RigPoses.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException(RESOURCE + " is missing from the jar");
            }
            return parse(new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .lines()
                    .toList());
        } catch (final IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static RigPoses parse(final List<String> lines) {
        return new RigPoses(lines);
    }

    /** The key poses of one breath. */
    int steps() {
        return steps;
    }

    /** The server ticks between two key poses. */
    int ticks() {
        return ticks;
    }

    /** The rows of the pack's table. */
    int variants() {
        return variants;
    }

    int grid() {
        return grid;
    }

    /** Returns where the displays of {@code slot} stand. */
    Spot home(final int slot) {
        return require(homes, slot);
    }

    /** Returns where the rank shield of {@code slot} stands. It is the same for both arm shapes. */
    Spot badge(final int slot) {
        return require(badges, slot);
    }

    /** Returns the item each held display of {@code slot} shows, by display name. */
    Map<String, String> held(final int slot) {
        return held.getOrDefault(slot, Map.of());
    }

    /** Returns every display of {@code slot} at the key pose {@code step} of its own breath. */
    Map<String, Part> pose(final int slot, final boolean slim, final int step) {
        return require(figures, figure(slot, slim)).steps().get(Math.floorMod(step, steps));
    }

    /** Returns the displays of {@code slot} that a breath moves. */
    Set<String> moving(final int slot, final boolean slim) {
        return require(figures, figure(slot, slim)).moving();
    }

    /** Returns the key poses {@code slot} breathes behind the first slot: each rank a third of a breath later. */
    int late(final int slot) {
        return slot * steps / SLOTS;
    }

    /**
     * Returns the far offset that names {@code variant} to the pack's entity shader.
     * It is in world axes, so no turn of a board applies to it.
     */
    Vector3f marker(final int variant) {
        final int b = variant / grid;
        final int c = variant % grid;
        final float middle = (grid - 1) / 2f;
        return new Vector3f(step * (b - middle), -(base + rise * ((b + c) % 2)), step * (c - middle));
    }

    private Figure figure(final Map<Integer, Map<String, Part>> bySteps) {
        final Map<String, Part> rest = bySteps.getOrDefault(0, Map.of());
        final List<Map<String, Part>> poses = new ArrayList<>();
        final Set<String> moving = new TreeSet<>();
        for (int index = 0; index < steps; index++) {
            final Map<String, Part> moved = bySteps.getOrDefault(index, Map.of());
            if (index > 0) {
                moving.addAll(moved.keySet());
            }
            // A key pose names only the displays that left their place in the first one.
            final Map<String, Part> pose = new LinkedHashMap<>(rest);
            pose.putAll(moved);
            poses.add(Map.copyOf(pose));
        }
        return new Figure(List.copyOf(poses), Set.copyOf(moving));
    }

    private static int figure(final int slot, final boolean slim) {
        return slot * 2 + (slim ? 1 : 0);
    }

    private static Spot spot(final String[] cells) {
        return new Spot(Double.parseDouble(cells[2]), Double.parseDouble(cells[3]), Double.parseDouble(cells[4]));
    }

    private static Part part(final String[] cells) {
        final float[] numbers = new float[14];
        for (int index = 0; index < numbers.length; index++) {
            numbers[index] = Float.parseFloat(cells[6 + index]);
        }
        return new Part(
                Integer.parseInt(cells[5]),
                new Vector3f(numbers[0], numbers[1], numbers[2]),
                new Quaternionf(numbers[3], numbers[4], numbers[5], numbers[6]),
                new Vector3f(numbers[7], numbers[8], numbers[9]),
                new Quaternionf(numbers[10], numbers[11], numbers[12], numbers[13]));
    }

    private static String[] head(final Map<String, String[]> heads, final String name) {
        final String[] cells = heads.get(name);
        if (cells == null) {
            throw new IllegalArgumentException(RESOURCE + " has no line " + name);
        }
        return cells;
    }

    private static <V> V require(final Map<Integer, V> values, final int key) {
        final V value = values.get(key);
        if (value == null) {
            throw new IllegalArgumentException(RESOURCE + " holds nothing for " + key);
        }
        return value;
    }
}
