package eu.nordtal.season.packbuilder.zip;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A zip whose bytes depend on its files alone: files only, sorted by path, deflated, all at one fixed time.
 * The time is written as local time without a time zone, so the zip is the same wherever it is built.
 */
public final class ReproducibleZip {

    /** The time every entry carries: the first of February 1980, the earliest a zip writes everywhere. */
    private static final LocalDateTime TIME = LocalDateTime.of(1980, 2, 1, 0, 0);

    private static final int BUFFER_SIZE = 8192;

    /** One zip entry's content written straight to the zip stream. */
    @FunctionalInterface
    public interface Entry {

        void writeTo(OutputStream out) throws IOException;
    }

    private ReproducibleZip() {}

    /** The zip of {@code files}, each path a file's path in the zip. */
    public static byte[] write(final Map<String, byte[]> files) {
        final Map<String, Entry> entries = new TreeMap<>();
        files.forEach((path, bytes) -> entries.put(path, out -> out.write(bytes)));
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        write(bytes, entries);
        return bytes.toByteArray();
    }

    /** Writes the zip of {@code files} into {@code out}, closes {@code out} and returns its lower-case SHA-1. */
    public static String write(final OutputStream out, final Map<String, Entry> files) {
        try {
            return writeChecked(out, files);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Streams the zip of {@code files} atomically to {@code destination} and returns its lower-case SHA-1. */
    public static String write(final Path destination, final Map<String, Entry> files) throws IOException {
        final Path target = destination.toAbsolutePath().normalize();
        final Path parent = target.getParent();
        final Path fileName = target.getFileName();
        if (parent == null || fileName == null) {
            throw new IOException("destination is not a file path: " + destination);
        }
        Files.createDirectories(parent);
        final Path staged = Files.createTempFile(parent, fileName + ".", ".part");
        try {
            final String hash;
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(staged))) {
                hash = writeChecked(out, files);
            }
            moveReplacing(staged, target);
            return hash;
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static String writeChecked(final OutputStream out, final Map<String, Entry> files) throws IOException {
        final MessageDigest digest = sha1Digest();
        final DigestOutputStream hashed = new DigestOutputStream(out, digest);
        try (ZipOutputStream zip = new ZipOutputStream(hashed)) {
            zip.setMethod(ZipOutputStream.DEFLATED);
            for (final Map.Entry<String, Entry> file : new TreeMap<>(files).entrySet()) {
                final ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(TIME);
                zip.putNextEntry(entry);
                file.getValue().writeTo(zip);
                zip.closeEntry();
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** The SHA-1 of {@code bytes} in lower-case hex. */
    public static String sha1(final byte[] bytes) {
        return HexFormat.of().formatHex(sha1Digest().digest(bytes));
    }

    /** Streams {@code file} and returns its SHA-1 in lower-case hex. */
    public static String sha1(final Path file) throws IOException {
        final MessageDigest digest = sha1Digest();
        final byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha1Digest() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("the JDK has no SHA-1", e);
        }
    }

    private static void moveReplacing(final Path source, final Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (final AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
