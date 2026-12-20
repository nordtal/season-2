package eu.nordtal.season.stewardagent.docker;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.TestScheduler;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What this client does when the other end of the socket stops talking.
 *
 * A real daemon does not accept and fall silent on request, so these bind a socket and answer by hand.
 */
class DockerSocketTest {

    @TempDir
    private Path directory;

    private final ExecutorService server = Executors.newCachedThreadPool();
    private final List<AutoCloseable> open = new CopyOnWriteArrayList<>();

    @AfterEach
    void closeEverything() {
        server.shutdownNow();
        for (final AutoCloseable closeable : open) {
            try {
                closeable.close();
            } catch (Exception ignored) {
                // The test is over.
            }
        }
    }

    @Test
    void aStreamWhoseDaemonNeverAnswersGivesUpInsteadOfHangingWhoeverAsked() throws IOException {
        // Accepted, then silence (a daemon mid-restart or wedged) must not hang the request thread.
        final Path socket = listening(client -> {});

        final long before = System.nanoTime();
        assertThrows(
                DockerException.class,
                () -> new DockerSocket(socket, Duration.ofMillis(300), TestScheduler.SHARED)
                        .stream("GET", "/containers/json", null));

        assertTrue(
                Duration.ofNanos(System.nanoTime() - before).toSeconds() < 10,
                "it gave up, but not within anything like the timeout it was given");
    }

    @Test
    void andOnceTheHeadersAreInAFollowMayBeSilentForLongerThanTheTimeout() throws Exception {
        // The watchdog is cancelled once the daemon answers: an hour of silence is a quiet server, not a fault.
        final Path socket = listening(client -> {
            write(client, "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\n");
            Thread.sleep(900);
            write(client, "[04:45:12 INFO]: nothing happened for a while\n");
            client.shutdownOutput();
        });

        try (DockerSocket.Stream stream =
                new DockerSocket(socket, Duration.ofMillis(300), TestScheduler.SHARED).stream("GET", "/logs", null)) {
            final List<String> lines = new ArrayList<>();
            LogFrames.read(stream.body(), false, lines::add);

            assertEquals(
                    List.of("[04:45:12 INFO]: nothing happened for a while"),
                    lines,
                    "three times the timeout of silence, and the line still arrived");
        }
    }

    @Test
    void aStopIsWaitedForUntilDockerHasKilledTheContainerNotJustForTheSocketsTimeout() throws Exception {
        // Docker answers a stop only after the grace period, so an equal wait reports a kill as a refusal.
        final Path socket = listening(client -> {
            Thread.sleep(900);
            write(client, "HTTP/1.1 204 No Content\r\n\r\n");
            client.shutdownOutput();
        });

        final Docker docker = new Docker(new DockerSocket(socket, Duration.ofMillis(300), TestScheduler.SHARED));

        assertDoesNotThrow(
                () -> docker.stop("c0ffee", 1),
                "the stop answers after three times the socket's timeout, which is still a stop and not a timeout");
    }

    @Test
    void execHonorsCustomDeadlineAndRejectsNonPositiveDeadline() throws Exception {
        final Path socket = directory.resolve("exec-deadline.sock");
        final ServerSocketChannel serverSocket = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        serverSocket.bind(UnixDomainSocketAddress.of(socket));
        open.add(serverSocket);
        final var _ = server.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try (SocketChannel client = serverSocket.accept()) {
                    open.add(client);
                    final String req = readHttpRequest(client);
                    final String first = req.lines().findFirst().orElse("");
                    if (first.startsWith("POST /containers/c0ffee/exec")) {
                        write(
                                client,
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 11\r\n\r\n{\"Id\":\"e1\"}");
                    } else if (first.startsWith("POST /exec/e1/start")) {
                        Thread.sleep(600);
                        write(
                                client,
                                "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.docker.raw-stream\r\nContent-Length: 0\r\n\r\n");
                    } else if (first.startsWith("GET /exec/e1/json")) {
                        final String json = "{\"Running\":false,\"ExitCode\":0}";
                        write(
                                client,
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                                        + json.getBytes(StandardCharsets.UTF_8).length
                                        + "\r\n\r\n"
                                        + json);
                    }
                    client.shutdownOutput();
                    awaitClose(client);
                } catch (final Exception ended) {
                    return null;
                }
            }
            return null;
        });

        final Docker docker = new Docker(new DockerSocket(socket, Duration.ofMillis(250), TestScheduler.SHARED));

        assertThrows(IllegalArgumentException.class, () -> docker.exec("c0ffee", List.of("true"), null, Duration.ZERO));
        final Docker.ExecResult result = docker.exec("c0ffee", List.of("true"), null, Duration.ofSeconds(3));
        assertTrue(result.ok(), "exec with 3s deadline must survive 600ms delay past 250ms socket timeout");
    }

    /** A unix socket that accepts one connection and hands it to {@code answer}. */
    private Path listening(final Answer answer) throws IOException {
        final Path path = directory.resolve("docker.sock");
        final ServerSocketChannel socket = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        socket.bind(UnixDomainSocketAddress.of(path));
        open.add(socket);
        final var _ = server.submit(() -> {
            try (SocketChannel client = socket.accept()) {
                open.add(client);
                // Read the full request before answering: closing with unread bytes causes EPIPE or RST.
                readHttpRequest(client);
                answer.answer(client);
                awaitClose(client);
            } catch (Exception ended) {
                // The test shut the pool down.
            }
            return null;
        });
        return path;
    }

    private static String readHttpRequest(final SocketChannel client) throws IOException {
        final ByteBuffer buffer = ByteBuffer.allocate(4096);
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        int read;
        while ((read = client.read(buffer)) != -1) {
            if (read == 0) {
                continue;
            }
            buffer.flip();
            raw.write(buffer.array(), 0, buffer.limit());
            buffer.clear();
            final byte[] bytes = raw.toByteArray();
            final int sep = headerEnd(bytes);
            if (sep >= 0 && bytes.length >= sep + 4 + contentLength(bytes, sep)) {
                return new String(bytes, StandardCharsets.UTF_8);
            }
        }
        return raw.toString(StandardCharsets.UTF_8);
    }

    private static int headerEnd(final byte[] bytes) {
        for (int i = 0; i <= bytes.length - 4; i++) {
            if (bytes[i] == '\r' && bytes[i + 1] == '\n' && bytes[i + 2] == '\r' && bytes[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static int contentLength(final byte[] bytes, final int headerEnd) {
        final String headers = new String(bytes, 0, headerEnd, StandardCharsets.US_ASCII);
        for (final String header : headers.split("\r\n", -1)) {
            if (header.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                return Integer.parseInt(
                        header.substring("content-length:".length()).trim());
            }
        }
        return 0;
    }

    private static void awaitClose(final SocketChannel client) throws IOException {
        final ByteBuffer drain = ByteBuffer.allocate(256);
        while (client.read(drain) != -1) {
            drain.clear();
        }
    }

    private static void write(final SocketChannel client, final String text) throws IOException {
        final ByteBuffer buffer = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
        while (buffer.hasRemaining()) {
            client.write(buffer);
        }
    }

    @FunctionalInterface
    private interface Answer {
        void answer(SocketChannel client) throws Exception;
    }
}
