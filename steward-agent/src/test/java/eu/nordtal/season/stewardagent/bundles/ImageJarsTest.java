package eu.nordtal.season.stewardagent.bundles;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies concurrent {@link ImageJars#fromContainers} lookups do not corrupt or fail on shared temp files. */
class ImageJarsTest {

    @TempDir
    Path scratch;

    private final ExecutorService server = Executors.newCachedThreadPool();
    private final List<AutoCloseable> open = new CopyOnWriteArrayList<>();

    @AfterEach
    void closeAll() {
        server.shutdownNow();
        for (final AutoCloseable closeable : open) {
            try {
                closeable.close();
            } catch (final Exception ignored) {
                // Test ended.
            }
        }
    }

    @Test
    void concurrentLookupsForTheSameUncachedImageProduceOneValidCachedJar() throws Exception {
        final byte[] jarBytes = new byte[96 * 1024];
        Arrays.fill(jarBytes, (byte) 0x5A);
        final byte[] tarPayload = singleFileTar("app.jar", jarBytes);
        final int callers = 4;
        final Path socketPath = startFakeDocker(tarPayload, new CountDownLatch(callers));

        final Docker docker = new Docker(new DockerSocket(socketPath, Duration.ofSeconds(5), TestScheduler.SHARED));
        final Path cache = scratch.resolve("cache");
        final ImageJars jars = ImageJars.fromContainers(docker, "nordtal-s2", cache);

        final ExecutorService clients = Executors.newFixedThreadPool(callers);
        try {
            final List<Future<Path>> futures = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                futures.add(clients.submit(() -> jars.jarOf("discord-bot")));
            }
            final Path expected = cache.resolve("discord-bot-abcdef123456.jar");
            for (final Future<Path> future : futures) {
                final Path result = future.get(10, TimeUnit.SECONDS);
                assertNotNull(result);
                assertEquals(expected, result);
            }
            assertArrayEquals(jarBytes, Files.readAllBytes(expected));
            try (var files = Files.list(cache)) {
                assertEquals(List.of(expected), files.toList());
            }
        } finally {
            clients.shutdownNow();
        }
    }

    private Path startFakeDocker(final byte[] tarPayload, final CountDownLatch archiveStarted) throws IOException {
        final Path socketPath = scratch.resolve("docker.sock");
        final ServerSocketChannel serverSocket = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        serverSocket.bind(UnixDomainSocketAddress.of(socketPath));
        open.add(serverSocket);
        final var _ = server.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    final SocketChannel client = serverSocket.accept();
                    open.add(client);
                    final var _ = server.submit(() -> {
                        handleClient(client, tarPayload, archiveStarted);
                        return null;
                    });
                } catch (final Exception ended) {
                    return null;
                }
            }
            return null;
        });
        return socketPath;
    }

    private static void handleClient(
            final SocketChannel client, final byte[] tarPayload, final CountDownLatch archiveStarted) {
        try (client) {
            final ByteBuffer buf = ByteBuffer.allocate(4096);
            client.read(buf);
            final String req = new String(buf.flip().array(), 0, buf.limit(), StandardCharsets.UTF_8);
            final String firstLine = req.lines().findFirst().orElse("");
            if (firstLine.startsWith("GET /containers/json")) {
                final String json = "[{\"Id\":\"bot-1\",\"Names\":[\"/nordtal-s2-discord-bot-1\"],"
                        + "\"Image\":\"nordtal/bot\",\"ImageID\":\"sha256:abcdef1234567890\","
                        + "\"State\":\"running\",\"Status\":\"Up\",\"Labels\":"
                        + "{\"com.docker.compose.project\":\"nordtal-s2\","
                        + "\"com.docker.compose.service\":\"discord-bot\"}}]";
                writeResponse(client, "application/json", json.getBytes(StandardCharsets.UTF_8));
            } else if (firstLine.contains("/archive?")) {
                archiveStarted.countDown();
                archiveStarted.await(5, TimeUnit.SECONDS);
                writeResponse(client, "application/x-tar", tarPayload);
            }
        } catch (final Exception ignored) {
            // Server closed.
        }
    }

    private static void writeResponse(final SocketChannel client, final String contentType, final byte[] body)
            throws IOException {
        final String head =
                "HTTP/1.1 200 OK\r\nContent-Type: " + contentType + "\r\nContent-Length: " + body.length + "\r\n\r\n";
        final ByteArrayOutputStream out = new ByteArrayOutputStream(head.length() + body.length);
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        final ByteBuffer buf = ByteBuffer.wrap(out.toByteArray());
        while (buf.hasRemaining()) {
            client.write(buf);
        }
    }

    private static byte[] singleFileTar(final String fileName, final byte[] body) {
        final byte[] header = new byte[512];
        final byte[] name = fileName.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(name, 0, header, 0, name.length);
        final byte[] size = String.format("%011o\0", body.length).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(size, 0, header, 124, size.length);
        header[156] = '0';
        final byte[] tar = new byte[512 + body.length];
        System.arraycopy(header, 0, tar, 0, 512);
        System.arraycopy(body, 0, tar, 512, body.length);
        return tar;
    }
}
