package eu.nordtal.season.stewardagent.docker;

import com.google.gson.JsonParseException;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.ProxyStatusWire;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Reads atomic proxy status snapshots from mounted plugin volumes alongside Docker's running container scope. */
public final class ProxyStatusReader {

    private static final Logger log = LoggerFactory.getLogger(ProxyStatusReader.class);

    static final List<String> PROXY_SERVICES = List.of("proxy", "proxy-standby");
    static final List<String> WAITING_ROOMS = List.of("limbo", "limbo-standby");
    static final Path SNAPSHOT_RELATIVE = Path.of("plugins", "proxy", "tmp", "proxy-status.json");

    private final Docker docker;
    private final String project;
    private final @Nullable Path volumesRoot;
    private final Clock clock;

    public ProxyStatusReader(
            final Docker docker, final String project, final @Nullable Path volumesRoot, final Clock clock) {
        this.docker = Objects.requireNonNull(docker, "docker");
        this.project = Objects.requireNonNull(project, "project");
        this.volumesRoot = volumesRoot;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Reads running proxy and waiting-room scope from Docker and any published proxy status snapshots from disk. */
    public ProxyStatusWire.ProxyStatuses read() {
        final Instant readAt = clock.instant();
        final List<String> runningProxies = new ArrayList<>();
        final List<String> runningWaitingRooms = new ArrayList<>();
        boolean dockerReachable = true;
        boolean ingressAuthoritative = true;
        @Nullable String ingressDetail = null;
        try {
            final List<Docker.Container> runningContainers = docker.containers(project).stream()
                    .filter(Docker.Container::isRunning)
                    .toList();
            final java.util.Map<String, Integer> proxyCounts = new java.util.HashMap<>();
            final Set<String> running = new java.util.HashSet<>();
            for (final Docker.Container container : runningContainers) {
                final @Nullable String service = container.service();
                if (service == null) {
                    continue;
                }
                running.add(service);
                if (PROXY_SERVICES.contains(service)) {
                    proxyCounts.merge(service, 1, Integer::sum);
                }
            }
            for (final String service : PROXY_SERVICES) {
                final int count = proxyCounts.getOrDefault(service, 0);
                if (count > 0) {
                    runningProxies.add(service);
                }
                if (count > 1) {
                    ingressAuthoritative = false;
                    ingressDetail = "duplicate_proxy_container";
                }
            }
            for (final String room : WAITING_ROOMS) {
                if (running.contains(room)) {
                    runningWaitingRooms.add(room);
                }
            }
        } catch (final DockerException failure) {
            dockerReachable = false;
            ingressAuthoritative = false;
            ingressDetail = "docker_unreadable";
            log.warn("proxy scope unreadable from docker", failure);
        }
        return new ProxyStatusWire.ProxyStatuses(
                readAt,
                dockerReachable,
                ingressAuthoritative,
                ingressDetail,
                runningProxies,
                runningWaitingRooms,
                readSnapshots());
    }

    private List<ProxyStatusWire.ProxyStatus> readSnapshots() {
        final List<ProxyStatusWire.ProxyStatus> snapshots = new ArrayList<>();
        if (volumesRoot != null) {
            for (final String service : PROXY_SERVICES) {
                final ProxyStatusWire.@Nullable ProxyStatus parsed = readSnapshot(service, volumesRoot);
                if (parsed != null) {
                    snapshots.add(parsed);
                }
            }
        }
        return snapshots;
    }

    private static ProxyStatusWire.@Nullable ProxyStatus readSnapshot(final String service, final Path root) {
        final Path file = root.resolve(service).resolve(SNAPSHOT_RELATIVE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            final String content = Files.readString(file);
            final ProxyStatusWire.ProxyStatus status = Json.decode(content, ProxyStatusWire.ProxyStatus.class);
            if (status == null || status.service() == null || status.observedAt() == null) {
                return null;
            }
            return status;
        } catch (final IOException | JsonParseException failure) {
            log.debug("proxy status snapshot unreadable: service={} path={}", service, file, failure);
            return null;
        }
    }
}
