package eu.nordtal.season.packbuilder;

import eu.nordtal.season.packbuilder.json.Json;
import eu.nordtal.season.packbuilder.map.MapPack;
import eu.nordtal.season.packbuilder.vanilla.VanillaFacts;
import eu.nordtal.season.packbuilder.wheel.WheelPack;
import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The pack builder's command line, one subcommand a step.
 * {@code facts <client jar> <facts>}, {@code timetable <file>}, {@code wheel <facts> <prizes> <folder>},
 * {@code zip <facts> <prizes> <zip> <root>...}, {@code map <tiles> <zip>} and {@code sha1 <file> <sha1 file>}.
 */
public final class PackBuilderMain {

    private PackBuilderMain() {}

    public static void main(final String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException("no subcommand: facts, timetable, wheel, zip, map or sha1");
        }
        final List<Path> paths = Arrays.stream(args).skip(1).map(Path::of).toList();
        switch (args[0]) {
            case "facts" -> {
                requireExactArgs("facts", paths, 2, "<client jar> <facts>");
                write(paths.get(1), VanillaFacts.extract(paths.get(0)));
            }
            case "timetable" -> {
                requireExactArgs("timetable", paths, 1, "<file>");
                write(paths.get(0), PackBuilder.timetable().getBytes(StandardCharsets.UTF_8));
            }
            case "wheel" -> {
                requireExactArgs("wheel", paths, 3, "<facts> <prizes> <folder>");
                wheel(paths);
            }
            case "zip" -> {
                requireAtLeastArgs("zip", paths, 3, "<facts> <prizes> <zip> [<root>...]");
                zip(paths);
            }
            case "map" -> {
                requireExactArgs("map", paths, 2, "<tiles> <zip>");
                MapPack.write(paths.get(0), paths.get(1));
            }
            case "sha1" -> {
                requireExactArgs("sha1", paths, 2, "<file> <sha1 file>");
                write(paths.get(1), (ReproducibleZip.sha1(paths.get(0)) + "\n").getBytes(StandardCharsets.UTF_8));
            }
            default -> throw new IllegalArgumentException("no subcommand " + args[0]);
        }
    }

    private static void requireExactArgs(
            final String command, final List<Path> paths, final int expected, final String usage) {
        if (paths.size() != expected) {
            throw new IllegalArgumentException(command + " expects " + usage + ", got " + paths.size() + " arguments");
        }
    }

    private static void requireAtLeastArgs(
            final String command, final List<Path> paths, final int minimum, final String usage) {
        if (paths.size() < minimum) {
            throw new IllegalArgumentException(command + " expects " + usage + ", got " + paths.size() + " arguments");
        }
    }

    private static Map<String, byte[]> wheelFiles(final List<Path> paths) throws IOException {
        final VanillaFacts facts = VanillaFacts.read(paths.get(0));
        final List<WheelPack.Prize> prizes = WheelPack.prizes(Json.parse(Files.readAllBytes(paths.get(1))));
        return PackBuilder.wheel(facts, prizes);
    }

    /** Writes the wheel's files into a fresh folder, for the tools that read the pack unzipped. */
    private static void wheel(final List<Path> paths) throws IOException {
        final Path folder = paths.get(2).toAbsolutePath().normalize();
        if (folder.getParent() == null) {
            throw new IllegalArgumentException("wheel target folder must not be a filesystem root: " + paths.get(2));
        }
        final Map<Path, byte[]> outputs = new LinkedHashMap<>();
        for (final Map.Entry<String, byte[]> file : wheelFiles(paths).entrySet()) {
            outputs.put(resolveContained(folder, file.getKey()), file.getValue());
        }
        clear(folder);
        outputs.forEach(PackBuilderMain::write);
    }

    /** Resolves {@code relative} strictly inside {@code root}, refusing root targets and path escapes. */
    static Path resolveContained(final Path root, final String relative) {
        final Path base = root.toAbsolutePath().normalize();
        if (base.getParent() == null) {
            throw new IllegalArgumentException("target folder must not be a filesystem root: " + root);
        }
        if (relative.isEmpty() || relative.contains("\\") || Path.of(relative).isAbsolute()) {
            throw new IllegalArgumentException("wheel output path must be relative: " + relative);
        }
        final Path target = base.resolve(relative).normalize();
        if (target.equals(base) || !target.startsWith(base)) {
            throw new IllegalArgumentException("wheel output escapes target folder: " + relative);
        }
        return target;
    }

    private static void zip(final List<Path> paths) throws IOException {
        final List<Path> roots = new ArrayList<>(paths.subList(3, paths.size()));
        PackBuilder.write(paths.get(2), roots, wheelFiles(paths));
    }

    private static void clear(final Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            for (final Path path : walk.sorted((a, b) -> b.compareTo(a)).toList()) {
                Files.delete(path);
            }
        }
    }

    private static void write(final Path path, final byte[] bytes) {
        try {
            final Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(path, bytes);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
