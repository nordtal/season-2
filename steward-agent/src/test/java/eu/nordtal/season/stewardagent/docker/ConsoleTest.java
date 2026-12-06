package eu.nordtal.season.stewardagent.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.http.ConflictResponse;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests console validation, {@code mc} handoff, idempotency receipts across lost replies and uncertain exec failures.
 */
class ConsoleTest {

    @TempDir
    Path scratch;

    @Test
    void aServiceWithoutAConsoleIsRefusedAndToldWhichOnesHaveOne() throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            final IllegalArgumentException refused = assertThrows(
                    IllegalArgumentException.class, () -> console(daemon).send("postgres", "list", Actor.STEWARD));
            assertEquals("postgres has no console. The services with one are proxy, smp.", refused.getMessage());
            assertTrue(daemon.execs.isEmpty(), "a refused line reached the daemon");
        }
    }

    @Test
    void aLineReachesTheServerThroughMcAsOneArgument() throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            console(daemon).send("smp", "say hello; rm -rf /", Actor.STEWARD);
            assertEquals(1, daemon.execs.size());
            assertTrue(
                    daemon.execs.getFirst().contains("[\"mc\",\"say hello; rm -rf /\"]"),
                    "the line should be one argument of mc, never a shell: " + daemon.execs.getFirst());
        }
    }

    @Test
    void anEmptyLineIsNotACommand() throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            assertThrows(IllegalArgumentException.class, () -> console(daemon).send("smp", "  ", Actor.STEWARD));
            assertTrue(daemon.execs.isEmpty());
        }
    }

    @Test
    void aLineWithAControlCharacterIsRefused() throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            for (final String line : List.of("list\nstop", "\u0003", "say a\u007f", "say\ta")) {
                assertThrows(
                        IllegalArgumentException.class,
                        () -> console(daemon).send("smp", line, Actor.STEWARD),
                        "accepted " + line.codePoints().boxed().toList());
            }
            assertTrue(daemon.execs.isEmpty(), "a refused line reached the daemon");
        }
    }

    @Test
    void lostReplyRetryWithSameCommandIdReturnsStoredReceiptWithoutDoubleExecutionWhileNewCommandIdExecutes()
            throws IOException {
        try (FakeDaemon daemon = new FakeDaemon(scratch)) {
            final Console console = console(daemon);
            final AgentWire.ConsoleReceipt first = console.send("smp", "save-all", Actor.STEWARD, "cmd-1");
            assertEquals(AgentWire.ConsoleReceiptStatus.HANDED_OFF, first.status());
            assertFalse(first.duplicate());
            assertEquals("c0ffee", first.containerId());
            assertEquals("2026-10-01T08:00:00Z", first.startedAt());
            assertEquals(1, daemon.execs.size());

            // Retrying same commandId after a lost HTTP reply returns the stored receipt without calling mc again.
            final AgentWire.ConsoleReceipt replay = console.send("smp", "save-all", Actor.STEWARD, "cmd-1");
            assertTrue(replay.duplicate());
            assertEquals(first.containerId(), replay.containerId());
            assertEquals(first.startedAt(), replay.startedAt());
            assertEquals(1, daemon.execs.size(), "same commandId must not execute mc twice");

            // Deliberate equal command with a fresh commandId executes normally.
            final AgentWire.ConsoleReceipt second = console.send("smp", "save-all", Actor.STEWARD, "cmd-2");
            assertFalse(second.duplicate());
            assertEquals(2, daemon.execs.size(), "distinct commandId must execute mc");

            // Reusing commandId for a different command is refused.
            assertThrows(IllegalArgumentException.class, () -> console.send("smp", "stop", Actor.STEWARD, "cmd-1"));
        }
    }

    @Test
    void transportFailureDuringExecMarksCommandUncertainAndRefusesSilentRetry() throws IOException {
        final Path socketPath = scratch.resolve("fail-exec.sock");
        try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
            server.bind(UnixDomainSocketAddress.of(socketPath));
            Thread.ofVirtual().start(() -> serveExecFailure(server));
            final Console console = new Console(
                    new Docker(new DockerSocket(socketPath, Duration.ofSeconds(5), TestScheduler.SHARED)),
                    FakeDaemon.PROJECT,
                    () -> Set.of("smp"));
            assertThrows(DockerException.class, () -> console.send("smp", "save-all", Actor.STEWARD, "cmd-uncertain"));
            assertThrows(
                    ConflictResponse.class,
                    () -> console.send("smp", "save-all", Actor.STEWARD, "cmd-uncertain"),
                    "uncertain delivery must refuse retry with 409 instead of double-executing");
        }
    }

    @Test
    void missingExecExitCodeOrMalformedExecJsonMarksCommandUncertainInsteadOfAllowingDoubleExecution()
            throws IOException {
        int idx = 0;
        for (final String execJsonBody : List.of("{\"ExitCode\":null,\"Running\":false}", "not-json")) {
            final Path socketPath = scratch.resolve("null-exit-" + idx++ + ".sock");
            try (ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
                server.bind(UnixDomainSocketAddress.of(socketPath));
                Thread.ofVirtual().start(() -> serveExecWithJson(server, execJsonBody));
                final Console console = new Console(
                        new Docker(new DockerSocket(socketPath, Duration.ofSeconds(5), TestScheduler.SHARED)),
                        FakeDaemon.PROJECT,
                        () -> Set.of("smp"));
                assertThrows(RuntimeException.class, () -> console.send("smp", "save-all", Actor.STEWARD, "cmd-x"));
                assertThrows(
                        ConflictResponse.class,
                        () -> console.send("smp", "save-all", Actor.STEWARD, "cmd-x"),
                        "missing exit code or parse failure must mark UNCERTAIN and refuse retry with 409");
            }
        }
    }

    private static void serveExecWithJson(final ServerSocketChannel server, final String execJsonBody) {
        while (server.isOpen()) {
            try (SocketChannel client = server.accept()) {
                final ByteBuffer buf = ByteBuffer.allocate(4096);
                final int n = client.read(buf);
                if (n <= 0) {
                    continue;
                }
                final String req = new String(buf.array(), 0, n, StandardCharsets.UTF_8);
                final String path = req.substring(0, req.indexOf('\r')).split(" ", -1)[1];
                final String body;
                final String status;
                if (path.startsWith("/containers/json")) {
                    status = "200 OK";
                    body = """
                            [{"Id":"c1","Names":["/nordtal-s2-smp-1"],"Image":"smp:1","ImageID":"sha256:1","State":"running","Status":"Up",
                              "Labels":{"com.docker.compose.project":"nordtal-s2","com.docker.compose.service":"smp"}}]""";
                } else if (path.equals("/containers/c1/json")) {
                    status = "200 OK";
                    body = """
                            {"Id":"c1","Name":"/nordtal-s2-smp-1","Image":"sha256:1","Config":{"Image":"smp:1","Tty":true},
                             "State":{"Status":"running","StartedAt":"2026-10-01T08:00:00Z","ExitCode":0}}""";
                } else if (path.equals("/containers/c1/exec")) {
                    status = "201 Created";
                    body = "{\"Id\":\"e9\"}";
                } else if (path.equals("/exec/e9/start")) {
                    status = "200 OK";
                    body = "";
                } else if (path.equals("/exec/e9/json")) {
                    status = "200 OK";
                    body = execJsonBody;
                } else {
                    status = "200 OK";
                    body = "{\"RepoDigests\":[]}";
                }
                final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                final String reply = "HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: "
                        + bytes.length + "\r\n\r\n" + body;
                client.write(ByteBuffer.wrap(reply.getBytes(StandardCharsets.UTF_8)));
            } catch (final IOException ignored) {
                return;
            }
        }
    }

    private static void serveExecFailure(final ServerSocketChannel server) {
        while (server.isOpen()) {
            try (SocketChannel client = server.accept()) {
                final ByteBuffer buf = ByteBuffer.allocate(4096);
                final int n = client.read(buf);
                if (n <= 0) {
                    continue;
                }
                final String req = new String(buf.array(), 0, n, StandardCharsets.UTF_8);
                final String path = req.substring(0, req.indexOf('\r')).split(" ", -1)[1];
                final String json;
                final String status;
                if (path.startsWith("/containers/json")) {
                    status = "200 OK";
                    json = """
                            [{"Id":"c1","Names":["/nordtal-s2-smp-1"],"Image":"smp:1","ImageID":"sha256:1","State":"running","Status":"Up",
                              "Labels":{"com.docker.compose.project":"nordtal-s2","com.docker.compose.service":"smp"}}]""";
                } else if (path.equals("/containers/c1/json")) {
                    status = "200 OK";
                    json = """
                            {"Id":"c1","Name":"/nordtal-s2-smp-1","Image":"sha256:1","Config":{"Image":"smp:1","Tty":true},
                             "State":{"Status":"running","StartedAt":"2026-10-01T08:00:00Z","ExitCode":0}}""";
                } else {
                    status = "500 Internal Server Error";
                    json = "{\"message\":\"daemon dropped connection during exec\"}";
                }
                final byte[] body = json.getBytes(StandardCharsets.UTF_8);
                final String reply = "HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length + "\r\n\r\n" + json;
                client.write(ByteBuffer.wrap(reply.getBytes(StandardCharsets.UTF_8)));
            } catch (final IOException ignored) {
                return;
            }
        }
    }

    private static Console console(final FakeDaemon daemon) {
        return new Console(
                new Docker(new DockerSocket(daemon.socket(), Duration.ofSeconds(5), TestScheduler.SHARED)),
                FakeDaemon.PROJECT,
                () -> Set.of("smp", "proxy"));
    }
}
