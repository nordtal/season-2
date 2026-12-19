package eu.nordtal.season.stewardagent.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.internalapi.agent.SnapshotResult;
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
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unit tests for {@link DatabaseDump} custom exec deadlines, timeout cancellation and partial cleanup. */
class DatabaseDumpTest {

    private static final Instant NOW = Instant.parse("2026-12-19T03:00:00Z");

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
    void saveUsesCallerDeadlineBeyondShortSocketTimeout() throws Exception {
        final FakeExecDaemon daemon = startDaemon(script -> {
            if (script.contains("pg_dump ")) {
                Thread.sleep(600);
                return new ScriptReply(0, "");
            }
            if (script.contains("stat -c %s")) {
                return new ScriptReply(0, "4096\n");
            }
            return new ScriptReply(0, "");
        });

        final Docker docker = new Docker(new DockerSocket(daemon.socket, Duration.ofMillis(250), TestScheduler.SHARED));
        final DatabaseDump dump = new DatabaseDump(docker, "nordtal-s2", "/backups", Clock.fixed(NOW, ZoneOffset.UTC));

        final SnapshotResult result = dump.save("postgres", "nordtal_backup", Duration.ofSeconds(3));

        assertTrue(result.ok(), String.valueOf(result));
        assertEquals(4096L, result.bytes());
        assertEquals("/backups/nordtal-20261219T030000Z.dump", result.file());
    }

    @Test
    void timedOutSaveCancelsBackendKillsPidAndDeletesPartialDump() throws Exception {
        final FakeExecDaemon daemon = startDaemon(script -> {
            if (script.contains("pg_dump ")) {
                Thread.sleep(2_000);
                return new ScriptReply(0, "");
            }
            return new ScriptReply(0, "");
        });

        final Docker docker = new Docker(new DockerSocket(daemon.socket, Duration.ofSeconds(5), TestScheduler.SHARED));
        final DatabaseDump dump = new DatabaseDump(docker, "nordtal-s2", "/backups", Clock.fixed(NOW, ZoneOffset.UTC));

        final SnapshotResult result = dump.save("postgres", "nordtal_backup", Duration.ofMillis(250));

        assertFalse(result.ok(), String.valueOf(result));
        assertTrue(
                daemon.scripts.stream()
                        .anyMatch(s -> s.contains("pg_terminate_backend") && s.contains("nordtal-dump-")),
                "expected pg_terminate_backend call, saw: " + daemon.scripts);
        assertTrue(
                daemon.scripts.stream().anyMatch(s -> s.contains("kill -TERM")),
                "expected pidfile kill call, saw: " + daemon.scripts);
        assertTrue(
                daemon.scripts.stream()
                        .anyMatch(s -> s.contains("rm -f '/backups/nordtal-20261219T030000Z.dump.partial'")),
                "expected partial dump deletion, saw: " + daemon.scripts);
    }

    @Test
    void timedOutRestoreCancelsBackendAndCleansPidFile() throws Exception {
        final FakeExecDaemon daemon = startDaemon(script -> {
            if (script.contains("pg_restore --file=-")) {
                Thread.sleep(2_000);
                return new ScriptReply(0, "");
            }
            return new ScriptReply(0, "");
        });

        final Docker docker = new Docker(new DockerSocket(daemon.socket, Duration.ofSeconds(5), TestScheduler.SHARED));
        final DatabaseDump dump = new DatabaseDump(docker, "nordtal-s2", "/backups", Clock.fixed(NOW, ZoneOffset.UTC));

        final SnapshotResult result = dump.restore("postgres", "nordtal-20261219T030000Z.dump", Duration.ofMillis(250));

        assertFalse(result.ok(), String.valueOf(result));
        assertTrue(
                daemon.scripts.stream()
                        .anyMatch(s -> s.contains("pg_terminate_backend") && s.contains("nordtal-restore-")),
                "expected pg_terminate_backend call, saw: " + daemon.scripts);
        assertTrue(
                daemon.scripts.stream()
                        .anyMatch(s -> s.contains("kill -TERM -\"$pid\"") && s.contains("pkill -TERM -P \"$pid\"")),
                "expected process group and child kill call, saw: " + daemon.scripts);
        assertTrue(
                daemon.scripts.stream().anyMatch(s -> s.contains("rm -f '/tmp/nordtal-restore-")),
                "expected pidfile cleanup, saw: " + daemon.scripts);
    }

    @Test
    void restoreStillSucceedsWhenPostCommitStatExecFails() throws Exception {
        final FakeExecDaemon daemon = startDaemon(script -> {
            if (script.contains("stat -c %s")) {
                throw new IOException("simulated daemon drop on stat");
            }
            return new ScriptReply(0, "");
        });

        final Docker docker = new Docker(new DockerSocket(daemon.socket, Duration.ofSeconds(5), TestScheduler.SHARED));
        final DatabaseDump dump = new DatabaseDump(docker, "nordtal-s2", "/backups", Clock.fixed(NOW, ZoneOffset.UTC));

        final SnapshotResult result = dump.restore("postgres", "nordtal-20261219T030000Z.dump", Duration.ofSeconds(3));

        assertTrue(result.ok(), String.valueOf(result));
        assertEquals(0L, result.bytes());
        assertFalse(
                daemon.scripts.stream().anyMatch(s -> s.contains("pg_terminate_backend")),
                "post-commit stat failure must not cancel or roll back committed restore: " + daemon.scripts);
    }

    @Test
    void nonTimeoutDockerFailureDoesNotClaimDeadlineExceeded() throws Exception {
        final FakeExecDaemon daemon = startDaemon(script -> {
            if (script.contains("pg_dump ")) {
                throw new IOException("daemon closed stream");
            }
            return new ScriptReply(0, "");
        });

        final Docker docker = new Docker(new DockerSocket(daemon.socket, Duration.ofSeconds(5), TestScheduler.SHARED));
        final DatabaseDump dump = new DatabaseDump(docker, "nordtal-s2", "/backups", Clock.fixed(NOW, ZoneOffset.UTC));

        final SnapshotResult result = dump.save("postgres", "nordtal_backup", Duration.ofSeconds(3));

        assertFalse(result.ok(), String.valueOf(result));
        assertFalse(
                String.valueOf(result.message()).contains("did not finish within"),
                "non-timeout socket drop should not report a deadline timeout: " + result.message());
    }

    private record ScriptReply(int exitCode, String output) {}

    @FunctionalInterface
    private interface ScriptHandler {
        ScriptReply run(String script) throws Exception;
    }

    private record FakeExecDaemon(Path socket, List<String> scripts) {}

    private FakeExecDaemon startDaemon(final ScriptHandler handler) throws IOException {
        final Path path = scratch.resolve("docker-" + System.nanoTime() + ".sock");
        final ServerSocketChannel socket = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        socket.bind(UnixDomainSocketAddress.of(path));
        open.add(socket);

        final List<String> scripts = new CopyOnWriteArrayList<>();
        final AtomicInteger ids = new AtomicInteger();
        final Map<String, String> execScripts = new ConcurrentHashMap<>();
        final Map<String, Integer> exitCodes = new ConcurrentHashMap<>();
        final Map<String, Boolean> running = new ConcurrentHashMap<>();

        final var _ = server.submit(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    final SocketChannel client = socket.accept();
                    open.add(client);
                    final var _ = server.submit(() -> {
                        handleConnection(client, handler, scripts, ids, execScripts, exitCodes, running);
                        return null;
                    });
                } catch (final Exception ended) {
                    return null;
                }
            }
            return null;
        });
        return new FakeExecDaemon(path, scripts);
    }

    private static void handleConnection(
            final SocketChannel client,
            final ScriptHandler handler,
            final List<String> scripts,
            final AtomicInteger ids,
            final Map<String, String> execScripts,
            final Map<String, Integer> exitCodes,
            final Map<String, Boolean> running) {
        try (client) {
            final String request = readHttpRequest(client);
            final String line = request.lines().findFirst().orElse("");
            final String body = bodyOf(request);
            if (line.startsWith("GET /containers/json")) {
                writeJson(
                        client,
                        "[{\"Id\":\"pg-1\",\"Names\":[\"/nordtal-s2-postgres-1\"],\"Image\":\"postgres\","
                                + "\"ImageID\":\"sha256:1\",\"State\":\"running\",\"Status\":\"Up\","
                                + "\"Labels\":{\"com.docker.compose.project\":\"nordtal-s2\","
                                + "\"com.docker.compose.service\":\"postgres\"}}]");
                return;
            }
            if (line.startsWith("POST /containers/pg-1/exec ")) {
                final String execId = "exec-" + ids.incrementAndGet();
                final JsonObject json = Json.decode(body, JsonObject.class);
                final JsonArray cmd = json.getAsJsonArray("Cmd");
                final String script = cmd.size() >= 3 ? cmd.get(2).getAsString() : cmd.toString();
                execScripts.put(execId, script);
                scripts.add(script);
                writeJson(client, "{\"Id\":\"" + execId + "\"}");
                return;
            }
            if (line.startsWith("POST /exec/") && line.contains("/start ")) {
                final String execId = extractExecId(line);
                running.put(execId, true);
                try {
                    final ScriptReply reply = handler.run(execScripts.getOrDefault(execId, ""));
                    running.put(execId, false);
                    exitCodes.put(execId, reply.exitCode());
                    writeFrames(client, reply.output());
                } finally {
                    running.put(execId, false);
                }
                return;
            }
            if (line.startsWith("GET /exec/") && line.contains("/json ")) {
                final String execId = extractExecId(line);
                final boolean isRunning = running.getOrDefault(execId, false);
                final int exitCode = exitCodes.getOrDefault(execId, 0);
                writeJson(client, "{\"Running\":" + isRunning + ",\"ExitCode\":" + exitCode + ",\"Pid\":4242}");
            }
        } catch (final Exception ignored) {
            // Client closed channel on deadline or test shut down.
        }
    }

    private static String extractExecId(final String requestLine) {
        final int start = requestLine.indexOf("/exec/") + "/exec/".length();
        final int end = requestLine.indexOf('/', start);
        return requestLine.substring(start, end);
    }

    private static String readHttpRequest(final SocketChannel client) throws IOException {
        final ByteBuffer buffer = ByteBuffer.allocate(16 * 1024);
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        while (client.read(buffer) > 0) {
            buffer.flip();
            raw.write(buffer.array(), 0, buffer.limit());
            buffer.clear();
            final String text = raw.toString(StandardCharsets.UTF_8);
            final int sep = text.indexOf("\r\n\r\n");
            if (sep >= 0) {
                int contentLength = 0;
                for (final String header : text.substring(0, sep).split("\r\n", -1)) {
                    if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                        contentLength = Integer.parseInt(
                                header.substring("content-length:".length()).trim());
                    }
                }
                if (raw.size() >= sep + 4 + contentLength) {
                    return text;
                }
            }
        }
        return raw.toString(StandardCharsets.UTF_8);
    }

    private static String bodyOf(final String request) {
        final int sep = request.indexOf("\r\n\r\n");
        return sep < 0 ? "" : request.substring(sep + 4);
    }

    private static void writeJson(final SocketChannel client, final String json) throws IOException {
        final byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        final String head =
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + payload.length + "\r\n\r\n";
        client.write(ByteBuffer.wrap(head.getBytes(StandardCharsets.US_ASCII)));
        client.write(ByteBuffer.wrap(payload));
    }

    private static void writeFrames(final SocketChannel client, final String output) throws IOException {
        final byte[] data = output.getBytes(StandardCharsets.UTF_8);
        final ByteArrayOutputStream framed = new ByteArrayOutputStream();
        if (data.length > 0) {
            framed.write(1);
            framed.write(0);
            framed.write(0);
            framed.write(0);
            framed.write((data.length >>> 24) & 0xff);
            framed.write((data.length >>> 16) & 0xff);
            framed.write((data.length >>> 8) & 0xff);
            framed.write(data.length & 0xff);
            framed.write(data);
        }
        final byte[] payload = framed.toByteArray();
        final String head = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.docker.raw-stream\r\nContent-Length: "
                + payload.length + "\r\n\r\n";
        client.write(ByteBuffer.wrap(head.getBytes(StandardCharsets.US_ASCII)));
        client.write(ByteBuffer.wrap(payload));
    }
}
