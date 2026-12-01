package eu.nordtal.season.stewardagent.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerSocket;
import eu.nordtal.season.stewardagent.docker.FakeDaemon;
import eu.nordtal.season.stewardagent.docker.Resident;
import io.javalin.Javalin;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests {@link Docker#latest} and {@link LogStreams#capacity} for exited and running containers. */
class LogStreamsTest {

    @TempDir
    private Path scratch;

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
    void latestPrefersRunningContainerAndFallsBackToExited() throws IOException {
        final String containersJson = "["
                + container("exited-1", "smp", "exited")
                + ","
                + container("running-1", "smp", "running")
                + ","
                + container("exited-2", "hunger-games", "exited")
                + "]";
        final Docker docker = new Docker(
                new DockerSocket(listening(request -> containersJson), Duration.ofSeconds(5), TestScheduler.SHARED));

        final Optional<Docker.Container> smp = docker.latest("nordtal-s2", "smp");
        assertTrue(smp.isPresent());
        assertEquals("running-1", smp.get().id());
        assertTrue(smp.get().isRunning());

        final Optional<Docker.Container> hg = docker.latest("nordtal-s2", "hunger-games");
        assertTrue(hg.isPresent());
        assertEquals("exited-2", hg.get().id());
        assertFalse(hg.get().isRunning());

        assertTrue(docker.latest("nordtal-s2", "missing").isEmpty());
    }

    @Test
    void capacityCountsExitedContainerLines() throws IOException {
        final String containersJson = "[" + container("exited-hg", "hunger-games", "exited") + "]";
        final String inspectJson = "{\"Id\":\"exited-hg\",\"Image\":\"sha256:1\",\"State\":{\"Status\":\"exited\"},"
                + "\"Config\":{\"Image\":\"nordtal/hg\",\"Tty\":true}}";
        final String logsBody = "2026-09-14T04:15:00Z line one\n2026-09-14T04:15:01Z line two\n";
        final Docker docker = new Docker(new DockerSocket(
                listening(request -> {
                    if (request.startsWith("GET /containers/json")) {
                        return containersJson;
                    }
                    if (request.contains("/logs?")) {
                        return "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                                + logsBody.getBytes(StandardCharsets.UTF_8).length
                                + "\r\n\r\n"
                                + logsBody;
                    }
                    return inspectJson;
                }),
                Duration.ofSeconds(5),
                TestScheduler.SHARED));

        try (LogStreams streams = new LogStreams(
                docker,
                "nordtal-s2",
                null,
                Clock.fixed(Instant.parse("2026-09-14T04:20:00Z"), ZoneOffset.UTC),
                TestScheduler.SHARED)) {
            assertEquals(2, streams.capacity("hunger-games", 100));
            assertEquals(0, streams.capacity("missing", 100));
        }
    }

    @Test
    void logsConvertsRfc3339SinceToUnixSecondsForDockerApi() throws IOException {
        assertEquals("1796107190.774638031", Docker.toUnixSeconds("2026-12-01T06:39:50.774638031Z"));
        assertEquals("1796107190", Docker.toUnixSeconds("2026-12-01T06:39:50Z"));
        assertEquals("1796107190", Docker.toUnixSeconds("1796107190"));
        assertEquals(null, Docker.toUnixSeconds("  "));

        final List<String> requests = new CopyOnWriteArrayList<>();
        final Docker docker = new Docker(new DockerSocket(
                listening(request -> {
                    requests.add(request.lines().findFirst().orElse(""));
                    return "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 0\r\n\r\n";
                }),
                Duration.ofSeconds(5),
                TestScheduler.SHARED));

        try (var stream = docker.logs("cid", false, "all", "2026-12-01T06:39:50.774638031Z")) {
            stream.body().readAllBytes();
        }
        assertEquals(1, requests.size());
        assertTrue(
                requests.getFirst().contains("since=1796107190.774638031"),
                "expected Unix seconds in since query: " + requests.getFirst());
    }

    @Test
    void fakeDaemonHonorsSinceAndTailZeroOnResidentLogs() throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            daemon.chatty.set(false);
            final Resident smp = new Resident(
                    "smp",
                    "ghcr.io/nordtal/minecraft:latest",
                    true,
                    "healthy",
                    Duration.ofHours(1),
                    Duration.ZERO,
                    0,
                    1_000_000L,
                    2.5,
                    List.of("line one", "line two"));
            daemon.residents.add(smp);
            final Docker docker =
                    new Docker(new DockerSocket(daemon.socket(), Duration.ofSeconds(5), TestScheduler.SHARED));
            final List<String> all = docker.recentLines(smp.id(), 200, false);
            assertEquals(2, all.size());
            final String newestStamp = all.getLast().substring(0, all.getLast().indexOf(' '));
            try (var afterNewest = docker.logs(smp.id(), false, "all", newestStamp)) {
                assertEquals("", new String(afterNewest.body().readAllBytes(), StandardCharsets.UTF_8));
            }
            try (var tailZero = docker.logs(smp.id(), false, "0", null)) {
                assertEquals("", new String(tailZero.body().readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    @Test
    void runningContainerWithoutArchivesUsesOneLogsCallAndEmitsEachLineOnce() throws Exception {
        final String containersJson = "[" + container("running-smp", "smp", "running") + "]";
        final String inspectJson = "{\"Id\":\"running-smp\",\"Image\":\"sha256:1\",\"State\":{\"Status\":\"running\"},"
                + "\"Config\":{\"Image\":\"nordtal/smp\",\"Tty\":true}}";
        final String logsBody = "2026-09-14T04:15:00Z first line\n2026-09-14T04:15:01Z second line\n";
        final List<String> logRequests = new CopyOnWriteArrayList<>();
        final Docker docker = new Docker(new DockerSocket(
                listening(request -> {
                    final String line = request.lines().findFirst().orElse("");
                    if (line.startsWith("GET /containers/json")) {
                        return containersJson;
                    }
                    if (line.contains("/logs?")) {
                        logRequests.add(line);
                        return "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                                + logsBody.getBytes(StandardCharsets.UTF_8).length
                                + "\r\n\r\n"
                                + logsBody;
                    }
                    return inspectJson;
                }),
                Duration.ofSeconds(5),
                TestScheduler.SHARED));

        try (LogStreams streams = new LogStreams(
                docker,
                "nordtal-s2",
                null,
                Clock.fixed(Instant.parse("2026-09-14T04:20:00Z"), ZoneOffset.UTC),
                TestScheduler.SHARED)) {
            final Javalin app = Javalin.create(cfg -> {
                        cfg.startup.showJavalinBanner = false;
                        cfg.routes.sse("/logs/{service}", streams::follow);
                    })
                    .start("127.0.0.1", 0);
            try {
                final HttpResponse<String> response = HttpClient.newHttpClient()
                        .send(
                                HttpRequest.newBuilder(
                                                URI.create("http://127.0.0.1:" + app.port() + "/logs/smp?tail=200"))
                                        .header("Accept", "text/event-stream")
                                        .GET()
                                        .build(),
                                HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode());
                assertEquals(1, logRequests.size(), "expected one Docker /logs call: " + logRequests);
                assertTrue(logRequests.getFirst().contains("follow=1"), logRequests.getFirst());
                assertTrue(logRequests.getFirst().contains("tail=200"), logRequests.getFirst());
                final List<String> lines = response.body()
                        .lines()
                        .filter(l -> l.startsWith("data: "))
                        .toList();
                assertEquals(
                        List.of("data: 2026-09-14T04:15:00Z first line", "data: 2026-09-14T04:15:01Z second line"),
                        lines);
            } finally {
                app.stop();
            }
        }
    }

    private static String container(final String id, final String service, final String state) {
        return "{\"Id\":\"" + id + "\",\"Names\":[\"/nordtal-s2-" + service + "-1\"],\"Image\":\"i\","
                + "\"ImageID\":\"sha256:1\",\"State\":\"" + state + "\",\"Status\":\"" + state + "\",\"Labels\":"
                + "{\"com.docker.compose.project\":\"nordtal-s2\",\"com.docker.compose.service\":\"" + service
                + "\"}}";
    }

    private Path listening(final java.util.function.UnaryOperator<String> answer) throws IOException {
        final Path path = scratch.resolve("docker.sock");
        final ServerSocketChannel socket = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        socket.bind(UnixDomainSocketAddress.of(path));
        open.add(socket);
        final var _ = server.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try (SocketChannel client = socket.accept()) {
                    final ByteBuffer buffer = ByteBuffer.allocate(8192);
                    client.read(buffer);
                    final String request = new String(buffer.flip().array(), 0, buffer.limit(), StandardCharsets.UTF_8);
                    final String body = answer.apply(request);
                    final String head = body.startsWith("HTTP/")
                            ? body
                            : "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                                    + body.getBytes(StandardCharsets.UTF_8).length
                                    + "\r\n\r\n"
                                    + body;
                    client.write(ByteBuffer.wrap(head.getBytes(StandardCharsets.UTF_8)));
                } catch (final Exception ended) {
                    return null;
                }
            }
            return null;
        });
        return path;
    }
}
