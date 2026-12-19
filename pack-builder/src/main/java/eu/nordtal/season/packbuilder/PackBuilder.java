package eu.nordtal.season.packbuilder;

import eu.nordtal.season.packbuilder.vanilla.VanillaFacts;
import eu.nordtal.season.packbuilder.wheel.WheelPack;
import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Builds the resource pack: the wheel's files for a prize list, merged with the pack's source folders into one zip.
 * Its bytes depend on its inputs alone, so the same inputs give the same SHA-1.
 */
public final class PackBuilder {

    /** How many turn variants the wheel holds. */
    public static final int VARIANTS = 12;

    private PackBuilder() {}

    /** The wheel's files for {@code prizes}, each path a path in the pack. */
    public static Map<String, byte[]> wheel(final VanillaFacts facts, final List<WheelPack.Prize> prizes) {
        final WheelPack pack = new WheelPack(facts, prizes);
        final Map<String, byte[]> out = new TreeMap<>(pack.statics());
        out.putAll(pack.items(WheelPack.offsets(VARIANTS)));
        return out;
    }

    /** The wheel's timetable, which the plugin reads as {@code nordtal/wheel/wheel.properties}. */
    public static String timetable() {
        return WheelPack.timetable(WheelPack.offsets(VARIANTS));
    }

    /** The pack zip of every file under {@code roots} and of {@code generated}; no path may come twice. */
    public static byte[] build(final List<Path> roots, final Map<String, byte[]> generated) {
        try {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ReproducibleZip.write(bytes, entries(roots, generated));
            return bytes.toByteArray();
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Streams the pack zip of {@code roots} and {@code generated} to {@code destination} and returns its SHA-1. */
    public static String write(final Path destination, final List<Path> roots, final Map<String, byte[]> generated)
            throws IOException {
        return ReproducibleZip.write(destination, entries(roots, generated));
    }

    private static Map<String, ReproducibleZip.Entry> entries(
            final List<Path> roots, final Map<String, byte[]> generated) throws IOException {
        final Map<String, ReproducibleZip.Entry> entries = new TreeMap<>();
        for (final Path root : roots) {
            try (Stream<Path> paths = Files.walk(root)) {
                for (final Path path : paths.filter(Files::isRegularFile).toList()) {
                    final String name = root.relativize(path).toString().replace('\\', '/');
                    add(entries, name, out -> Files.copy(path, out));
                }
            }
        }
        generated.forEach((path, bytes) -> add(entries, path, out -> out.write(bytes)));
        return entries;
    }

    private static void add(
            final Map<String, ReproducibleZip.Entry> files, final String path, final ReproducibleZip.Entry entry) {
        if (files.putIfAbsent(path, entry) != null) {
            throw new IllegalArgumentException("the pack holds " + path + " twice");
        }
    }

    /** Every file under {@code root}, by its path from {@code root} with forward slashes. */
    public static Map<String, byte[]> files(final Path root) {
        final Map<String, byte[]> out = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (final Path path : paths.filter(Files::isRegularFile).toList()) {
                final String name = root.relativize(path).toString().replace('\\', '/');
                out.put(name, Files.readAllBytes(path));
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
