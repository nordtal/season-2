package eu.nordtal.season.stewardagent.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.internalapi.agent.AgentWire;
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
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies typed healthcheck observations, probe sequences and unreadable inspections in {@link Containers}. */
class ContainersHealthTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:05:00Z");

    @TempDir
    private Path directory;

    private final ExecutorService server = Executors.newCachedThreadPool();
    private ServerSocketChannel channel;

    @AfterEach
    void close() throws IOException {
        server.shutdownNow();
        if (channel != null) {
            channel.close();
        }
    }

    @Test
    void parsesCheckedAbsentAndUnreadableHealthObservationsWithMonotonicProbeSequence() throws IOException {
        final AtomicReference<String> smpInspect = new AtomicReference<>(inspectChecked(
                "c-smp",
                "2026-12-06T10:00:00Z",
                "healthy",
                0,
                "2026-12-06T10:04:55Z",
                0,
                15_000_000_000L,
                5_000_000_000L));
        final Containers containers = containersOn(healthDaemon(smpInspect));

        final AgentWire.Containers first = containers.list(Map.of());
        assertTrue(first.reached());
        final AgentWire.Container smp = byService(first, "smp");
        assertNotNull(smp.healthObservation());
        assertEquals(AgentWire.HealthCheckKind.CHECKED, smp.healthObservation().kind());
        assertEquals(
                Instant.parse("2026-12-06T10:04:55Z"), smp.healthObservation().probeCompletedAt());
        assertEquals(0, smp.healthObservation().probeExitCode());
        assertEquals(1L, smp.healthObservation().probeSequence());
        assertEquals(15_000L, smp.healthObservation().intervalMillis());
        assertEquals(5_000L, smp.healthObservation().timeoutMillis());
        assertEquals(1L, smp.healthObservation().readSequence());

        final AgentWire.Container plain = byService(first, "plain");
        assertNotNull(plain.healthObservation());
        assertEquals(AgentWire.HealthCheckKind.ABSENT, plain.healthObservation().kind());
        assertNull(plain.healthObservation().probeCompletedAt());

        final AgentWire.Container bad = byService(first, "bad");
        assertNotNull(bad.healthObservation());
        assertEquals(
                AgentWire.HealthCheckKind.UNREADABLE, bad.healthObservation().kind());
        assertNull(bad.healthObservation().inspectedAt());
        assertEquals(NOW, bad.healthObservation().listReadAt());

        smpInspect.set(inspectChecked(
                "c-smp",
                "2026-12-06T10:00:00Z",
                "healthy",
                1,
                "2026-12-06T10:05:10Z",
                1,
                15_000_000_000L,
                5_000_000_000L));
        final AgentWire.Container second = byService(containers.list(Map.of()), "smp");
        assertNotNull(second.healthObservation());
        assertEquals(2L, second.healthObservation().probeSequence());
        assertEquals(1, second.healthObservation().probeExitCode());
        assertEquals(1, second.healthObservation().failingStreak());
        assertEquals(2L, second.healthObservation().readSequence());
    }

    @Test
    void staleOlderProbeDoesNotInheritNewerProbeSequence() throws IOException {
        final AtomicReference<String> smpInspect = new AtomicReference<>(inspectChecked(
                "c-smp",
                "2026-12-06T10:00:00Z",
                "healthy",
                1,
                "2026-12-06T10:05:10Z",
                1,
                15_000_000_000L,
                5_000_000_000L));
        final Containers containers = containersOn(healthDaemon(smpInspect));
        assertEquals(
                1L,
                byService(containers.list(Map.of()), "smp").healthObservation().probeSequence());

        smpInspect.set(inspectChecked(
                "c-smp",
                "2026-12-06T10:00:00Z",
                "healthy",
                0,
                "2026-12-06T10:04:55Z",
                0,
                15_000_000_000L,
                5_000_000_000L));
        final AgentWire.Container stale = byService(containers.list(Map.of()), "smp");
        assertNotNull(stale.healthObservation());
        assertNull(
                stale.healthObservation().probeSequence(),
                "stale probe older than previous cursor must not inherit newer probe sequence");
    }

    private Path healthDaemon(final AtomicReference<String> smpInspect) throws IOException {
        return listening(path -> {
            if (path.startsWith("/containers/json")) {
                return ok("""
                        [
                          {"Id":"c-smp","Names":["/nordtal-s2-smp-1"],"Image":"smp:1","ImageID":"sha256:1","State":"running","Status":"Up",
                           "Labels":{"com.docker.compose.project":"nordtal-s2","com.docker.compose.service":"smp"}},
                          {"Id":"c-plain","Names":["/nordtal-s2-plain-1"],"Image":"plain:1","ImageID":"sha256:2","State":"running","Status":"Up",
                           "Labels":{"com.docker.compose.project":"nordtal-s2","com.docker.compose.service":"plain"}},
                          {"Id":"c-bad","Names":["/nordtal-s2-bad-1"],"Image":"bad:1","ImageID":"sha256:3","State":"running","Status":"Up",
                           "Labels":{"com.docker.compose.project":"nordtal-s2","com.docker.compose.service":"bad"}}
                        ]""");
            }
            if (path.equals("/containers/c-smp/json")) {
                return ok(smpInspect.get());
            }
            if (path.equals("/containers/c-plain/json")) {
                return ok("""
                        {"Id":"c-plain","Name":"/nordtal-s2-plain-1","Image":"sha256:2","RestartCount":0,
                         "Config":{"Image":"plain:1","Tty":false},
                         "State":{"Status":"running","StartedAt":"2026-09-14T10:00:00Z","ExitCode":0}}""");
            }
            return "HTTP/1.1 500 Internal Server Error\r\nContent-Type: application/json\r\nContent-Length: 22\r\n\r\n{\"message\":\"io error\"}";
        });
    }

    private Containers containersOn(final Path socket) {
        return new Containers(
                new Docker(new DockerSocket(socket, Duration.ofSeconds(5), TestScheduler.SHARED)),
                "nordtal-s2",
                Containers.Definitions.NONE,
                Containers.Jars.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static AgentWire.Container byService(final AgentWire.Containers list, final String service) {
        return list.containers().stream()
                .filter(entry -> service.equals(entry.service()))
                .findFirst()
                .orElseThrow();
    }

    private static String inspectChecked(
            final String id,
            final String startedAt,
            final String healthStatus,
            final int failingStreak,
            final String probeEnd,
            final int probeExit,
            final long intervalNanos,
            final long timeoutNanos) {
        return """
                {"Id":"%s","Name":"/nordtal-s2-smp-1","Image":"sha256:1","RestartCount":0,
                 "Config":{"Image":"smp:1","Tty":true,"Healthcheck":{"Test":["CMD","true"],"Interval":%d,"Timeout":%d}},
                 "State":{"Status":"running","StartedAt":"%s","ExitCode":0,
                  "Health":{"Status":"%s","FailingStreak":%d,
                   "Log":[{"Start":"%s","End":"%s","ExitCode":%d,"Output":""}]}}}""".formatted(
                id, intervalNanos, timeoutNanos, startedAt, healthStatus, failingStreak, probeEnd, probeEnd, probeExit);
    }

    private static String ok(final String json) {
        final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        return "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + bytes.length + "\r\n\r\n"
                + json;
    }

    private Path listening(final Function<String, String> handler) throws IOException {
        final Path socket = directory.resolve("docker.sock");
        channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        channel.bind(UnixDomainSocketAddress.of(socket));
        final var _ = server.submit(() -> {
            while (channel.isOpen()) {
                try (SocketChannel client = channel.accept()) {
                    final ByteBuffer buffer = ByteBuffer.allocate(4096);
                    final int read = client.read(buffer);
                    if (read <= 0) {
                        continue;
                    }
                    final String request = new String(buffer.array(), 0, read, StandardCharsets.UTF_8);
                    final String path =
                            request.substring(0, request.indexOf('\r')).split(" ", -1)[1];
                    final byte[] reply = handler.apply(path).getBytes(StandardCharsets.UTF_8);
                    client.write(ByteBuffer.wrap(reply));
                } catch (final IOException closed) {
                    return;
                }
            }
        });
        return socket;
    }
}
