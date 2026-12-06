package eu.nordtal.season.stewardagent.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.internalapi.agent.ProxyStatusWire;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies {@link ProxyStatusReader} reads snapshots for live and standby proxies alongside Docker container scope. */
class ProxyStatusReaderTest {

    @TempDir
    private Path tempDir;

    @Test
    void readsLiveAndStandbyProxySnapshotsAndRunningWaitingRooms() throws IOException {
        final Instant now = Instant.parse("2026-12-06T12:10:00Z");
        final Path volumes = tempDir.resolve("volumes");
        writeSnapshot(
                volumes.resolve("proxy").resolve(ProxyStatusReader.SNAPSHOT_RELATIVE),
                snapshot("inst-live", "proxy", false, now.minusSeconds(2), 5, Map.of("smp", 4, "limbo", 1), "limbo"));
        writeSnapshot(
                volumes.resolve("proxy-standby").resolve(ProxyStatusReader.SNAPSHOT_RELATIVE),
                snapshot(
                        "inst-standby",
                        "proxy-standby",
                        true,
                        now.minusSeconds(1),
                        2,
                        Map.of("limbo-standby", 2),
                        "limbo-standby"));

        try (FakeDaemon daemon = new FakeDaemon(tempDir)) {
            daemon.residents.add(resident("proxy", "proxy:1", 5));
            daemon.residents.add(resident("proxy-standby", "proxy:1", 2));
            daemon.residents.add(resident("limbo", "limbo:1", 5));
            daemon.residents.add(resident("limbo-standby", "limbo:1", 2));

            final ProxyStatusReader reader = new ProxyStatusReader(
                    new Docker(new DockerSocket(daemon.socket(), Duration.ofSeconds(5), TestScheduler.SHARED)),
                    FakeDaemon.PROJECT,
                    volumes,
                    Clock.fixed(now, ZoneOffset.UTC));
            final ProxyStatusWire.ProxyStatuses result = reader.read();
            assertTrue(result.dockerReachable());
            assertTrue(result.ingressAuthoritative());
            assertEquals(List.of("proxy", "proxy-standby"), result.runningProxies());
            assertEquals(List.of("limbo", "limbo-standby"), result.runningWaitingRooms());
            assertEquals(2, result.proxies().size());
            assertTrue(result.proxies().stream().anyMatch(p -> "proxy".equals(p.service()) && p.players() == 5));
            assertTrue(
                    result.proxies().stream().anyMatch(p -> "proxy-standby".equals(p.service()) && p.players() == 2));
        }
    }

    @Test
    void reportsDockerUnreachableExplicitlyWhenDaemonFailsEvenWithFreshDiskSnapshot() throws IOException {
        final Instant now = Instant.parse("2026-12-06T12:10:00Z");
        final Path volumes = tempDir.resolve("volumes");
        writeSnapshot(
                volumes.resolve("proxy").resolve(ProxyStatusReader.SNAPSHOT_RELATIVE),
                snapshot("inst-live", "proxy", false, now.minusSeconds(2), 5, Map.of("smp", 4, "limbo", 1), "limbo"));

        try (FakeDaemon daemon = new FakeDaemon(tempDir)) {
            daemon.broken.set(true);
            final ProxyStatusReader reader = new ProxyStatusReader(
                    new Docker(new DockerSocket(daemon.socket(), Duration.ofSeconds(5), TestScheduler.SHARED)),
                    FakeDaemon.PROJECT,
                    volumes,
                    Clock.fixed(now, ZoneOffset.UTC));
            final ProxyStatusWire.ProxyStatuses result = reader.read();
            assertFalse(result.dockerReachable(), "Docker failure must be reported explicitly");
            assertFalse(result.ingressAuthoritative());
            assertEquals("docker_unreadable", result.ingressDetail());
            assertTrue(result.runningProxies().isEmpty());
            assertEquals(1, result.proxies().size(), "disk snapshot stays readable as diagnostic context");
        }
    }

    private static void writeSnapshot(final Path path, final ProxyStatusWire.ProxyStatus status) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, Json.encode(status));
    }

    private static ProxyStatusWire.ProxyStatus snapshot(
            final String instanceId,
            final String service,
            final boolean standby,
            final Instant observedAt,
            final int players,
            final Map<String, Integer> counts,
            final String waitingRoom) {
        return new ProxyStatusWire.ProxyStatus(
                instanceId,
                service,
                standby,
                observedAt,
                10L,
                true,
                players,
                0,
                counts,
                List.of(waitingRoom),
                List.of(),
                "LAUNCHED",
                observedAt.minusSeconds(3600),
                false,
                "SMP",
                true,
                observedAt.minusSeconds(1),
                false,
                false,
                null,
                null,
                observedAt.minusSeconds(1),
                false,
                List.of(),
                List.of(),
                List.of(),
                true,
                observedAt.minusSeconds(1),
                false,
                null,
                null,
                false,
                0,
                900L,
                null);
    }

    private static Resident resident(final String service, final String image, final long ageMinutes) {
        return new Resident(
                service, image, true, "healthy", Duration.ofMinutes(ageMinutes), Duration.ZERO, 0, 100, 1.0, List.of());
    }
}
