package eu.nordtal.season.packbuilder.zip;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReproducibleZipTest {

    @Test
    void theSameFilesGiveTheSameBytesInAnyOrderAndAnyTimeZone() {
        final Map<String, byte[]> one = new LinkedHashMap<>();
        one.put("b/two.json", bytes("{}"));
        one.put("a.txt", bytes("one"));
        final Map<String, byte[]> other = new LinkedHashMap<>();
        other.put("a.txt", bytes("one"));
        other.put("b/two.json", bytes("{}"));
        final TimeZone zone = TimeZone.getDefault();
        final byte[] first;
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"));
            first = ReproducibleZip.write(one);
        } finally {
            TimeZone.setDefault(zone);
        }
        assertArrayEquals(first, ReproducibleZip.write(other));
    }

    @Test
    void theZipHoldsItsFilesAloneSortedAndAtOneTime() throws IOException {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("b/two.json", bytes("{}"));
        files.put("a.txt", bytes("one"));
        final List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(ReproducibleZip.write(files)))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
                assertEquals(LocalDateTime.of(1980, 2, 1, 0, 0), entry.getTimeLocal());
                assertEquals(ZipEntry.DEFLATED, entry.getMethod());
                assertArrayEquals(files.get(entry.getName()), zip.readAllBytes());
            }
        }
        assertEquals(List.of("a.txt", "b/two.json"), names);
    }

    @Test
    void theSha1IsLowerCaseHex() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", ReproducibleZip.sha1(bytes("abc")));
    }

    @Test
    void streamingToDiskMatchesInMemoryZipAndSha1(@TempDir final Path root) throws IOException {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("b/two.json", bytes("{}"));
        files.put("a.txt", bytes("one"));
        final byte[] expected = ReproducibleZip.write(files);
        final Path destination = root.resolve("out/pack.zip");
        final Map<String, ReproducibleZip.Entry> entries = new LinkedHashMap<>();
        files.forEach((path, content) -> entries.put(path, out -> out.write(content)));

        final String sha1 = ReproducibleZip.write(destination, entries);

        assertArrayEquals(expected, Files.readAllBytes(destination));
        assertEquals(ReproducibleZip.sha1(expected), sha1);
        assertEquals(sha1, ReproducibleZip.sha1(destination));
    }

    @Test
    void aFailedStreamedWriteKeepsTheExistingZipAndLeavesNoTempFile(@TempDir final Path root) throws IOException {
        final Path destination = root.resolve("pack.zip");
        Files.writeString(destination, "original");
        final Map<String, ReproducibleZip.Entry> broken = Map.of("a.txt", out -> {
            out.write(bytes("partial"));
            throw new IOException("disk full");
        });

        assertThrows(UncheckedIOException.class, () -> ReproducibleZip.write(destination, broken));

        assertEquals("original", Files.readString(destination));
        try (var listed = Files.list(root)) {
            assertEquals(List.of(destination), listed.toList());
        }
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
