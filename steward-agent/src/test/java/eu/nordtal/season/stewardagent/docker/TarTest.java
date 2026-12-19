package eu.nordtal.season.stewardagent.docker;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The one tar entry the daemon's archive route sends for a file, as a jar copied out of an image arrives. */
class TarTest {

    @TempDir
    Path directory;

    private static byte[] entry(final byte type, final byte[] body, final int bodyBytesSent) {
        final byte[] header = new byte[512];
        final byte[] name = "app.jar".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, header, 0, name.length);
        final byte[] size = String.format("%011o\0", body.length).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(size, 0, header, 124, size.length);
        header[156] = type;
        final byte[] tar = new byte[512 + bodyBytesSent];
        System.arraycopy(header, 0, tar, 0, 512);
        System.arraycopy(body, 0, tar, 512, bodyBytesSent);
        return tar;
    }

    @Test
    void writesTheFirstEntrysBytesExactly() throws IOException {
        final byte[] body = new byte[70_000];
        Arrays.fill(body, (byte) 7);
        final Path target = directory.resolve("copy.jar");

        Tar.firstFile(new ByteArrayInputStream(entry((byte) '0', body, body.length)), target);

        assertArrayEquals(body, Files.readAllBytes(target));
    }

    @Test
    void extractsToSingleCharacterTargetFilenameWithoutTempPrefixError() throws IOException {
        final byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
        final Path target = directory.resolve("a");

        Tar.firstFile(new ByteArrayInputStream(entry((byte) '0', body, body.length)), target);

        assertArrayEquals(body, Files.readAllBytes(target));
    }

    @Test
    void aStreamThatEndsEarlyLeavesNoFileBehind() {
        final byte[] body = new byte[2_000];
        final Path target = directory.resolve("copy.jar");

        assertThrows(
                IOException.class,
                () -> Tar.firstFile(new ByteArrayInputStream(entry((byte) '0', body, 1_000)), target));
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(directory.resolve("copy.jar.part")));
    }

    @Test
    void aDirectoryIsRefused() {
        assertThrows(
                IOException.class,
                () -> Tar.firstFile(
                        new ByteArrayInputStream(entry((byte) '5', new byte[0], 0)), directory.resolve("copy.jar")));
    }

    @Test
    void concurrentExtractionsToTheSameTargetDoNotRaceOnSharedPartFile() throws Exception {
        final byte[] body = new byte[128 * 1024];
        Arrays.fill(body, (byte) 42);
        final byte[] tarBytes = entry((byte) '0', body, body.length);
        final Path target = directory.resolve("copy.jar");
        final int threads = 4;
        final CountDownLatch entered = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            final List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    final InputStream slow = new InputStream() {
                        private int pos;
                        private boolean paused;

                        @Override
                        public int read() {
                            return pos < tarBytes.length ? tarBytes[pos++] & 0xff : -1;
                        }

                        @Override
                        public int read(final byte[] buf, final int off, final int len) throws IOException {
                            if (pos >= tarBytes.length) {
                                return -1;
                            }
                            if (pos >= 512 && !paused) {
                                paused = true;
                                entered.countDown();
                                try {
                                    release.await(5, TimeUnit.SECONDS);
                                } catch (final InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IOException(interrupted);
                                }
                            }
                            final int chunk = Math.min(len, Math.min(4096, tarBytes.length - pos));
                            System.arraycopy(tarBytes, pos, buf, off, chunk);
                            pos += chunk;
                            return chunk;
                        }
                    };
                    Tar.firstFile(slow, target);
                    return null;
                }));
            }
            entered.await(5, TimeUnit.SECONDS);
            release.countDown();
            for (final Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertArrayEquals(body, Files.readAllBytes(target));
        try (var files = Files.list(directory)) {
            assertArrayEquals(new Path[] {target}, files.toArray(Path[]::new));
        }
    }
}
