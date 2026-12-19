package eu.nordtal.season.packbuilder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackBuilderMainTest {

    @Test
    void wrongArgumentCountsAreRefusedWithIllegalArgumentException(@TempDir final Path root) {
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"facts", "only-one"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"facts", "a", "b", "c"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"timetable"}));
        assertThrows(
                IllegalArgumentException.class,
                () -> PackBuilderMain.main(
                        new String[] {"timetable", root.resolve("a").toString(), "extra"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"wheel", "a", "b"}));
        assertThrows(
                IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"wheel", "a", "b", "c", "d"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"zip", "a", "b"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"map", "a"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"map", "a", "b", "c"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"sha1", "a"}));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.main(new String[] {"sha1", "a", "b", "c"}));
    }

    @Test
    void sha1SubcommandWritesLowerCaseHexWithNewline(@TempDir final Path root) throws IOException {
        final Path input = root.resolve("sample.bin");
        final Path output = root.resolve("sample.sha1");
        Files.write(input, "abc".getBytes(StandardCharsets.UTF_8));

        PackBuilderMain.main(new String[] {"sha1", input.toString(), output.toString()});

        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d\n", Files.readString(output));
    }

    @Test
    void wheelOutputContainmentRefusesEscapesAndRootTargets(@TempDir final Path root) {
        final Path expected = root.toAbsolutePath().normalize().resolve("assets/nordtal/wheel.json");
        assertEquals(expected, PackBuilderMain.resolveContained(root, "assets/nordtal/wheel.json"));

        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, "../escape.json"));
        assertThrows(
                IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, "a/../../escape.json"));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, "/etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, ""));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, "."));
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(root, "a\\b.json"));
        final Path fsRoot = root.toAbsolutePath().getRoot();
        assertThrows(IllegalArgumentException.class, () -> PackBuilderMain.resolveContained(fsRoot, "a.json"));
        assertThrows(
                IllegalArgumentException.class,
                () -> PackBuilderMain.main(new String[] {"wheel", "facts.zip", "prizes.json", fsRoot.toString()}));
    }

    @Test
    void packBuilderWriteStreamsIdenticalZipAndSha1AndRefusesDuplicates(@TempDir final Path root) throws IOException {
        final Path src = Files.createDirectories(root.resolve("src/assets"));
        Files.writeString(src.resolve("a.txt"), "hello");
        final Map<String, byte[]> generated = Map.of("b.txt", "world".getBytes(StandardCharsets.UTF_8));
        final Path zip = root.resolve("out/pack.zip");

        final String sha1 = PackBuilder.write(zip, List.of(root.resolve("src")), generated);
        final byte[] inMemory = PackBuilder.build(List.of(root.resolve("src")), generated);

        assertArrayEquals(inMemory, Files.readAllBytes(zip));
        assertEquals(ReproducibleZip.sha1(inMemory), sha1);
        assertEquals(sha1, ReproducibleZip.sha1(zip));

        assertThrows(
                IllegalArgumentException.class,
                () -> PackBuilder.write(
                        root.resolve("dup.zip"),
                        List.of(root.resolve("src")),
                        Map.of("assets/a.txt", "dup".getBytes(StandardCharsets.UTF_8))));
        assertThrows(
                IOException.class,
                () -> PackBuilder.write(root.resolve("missing.zip"), List.of(root.resolve("missing")), Map.of()));
    }
}
