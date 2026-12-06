package eu.nordtal.season.internalapi.agent;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Wire records for proxy-applied gate, routing and scoped presence observations. */
public final class ProxyStatusWire {

    private ProxyStatusWire() {}

    /** One connected player reported by a proxy instance. */
    public record RosterEntry(
            UUID uuid, String name, @Nullable String server) {}

    /** Last observed routing health of one backend server from one proxy instance. */
    public record RouteStatus(
            String server,
            boolean suspended,
            @Nullable Instant suspendedUntil,
            @Nullable Instant lastOutcomeAt,
            @Nullable String lastOutcome) {}

    /**
     * One proxy instance's atomic observation of its applied gate policy, login fallback scope and connected players.
     *
     * @param service compose service name ({@code proxy} or {@code proxy-standby})
     * @param observedAt when the proxy wrote this snapshot
     * @param seasonObservedAt when the proxy last read {@code season_state}, kept across failed reads
     * @param switchObservedAt when the proxy last read switch/update state, kept across failed reads
     */
    public record ProxyStatus(
            String instanceId,
            String service,
            boolean standby,
            Instant observedAt,
            long revision,
            boolean acceptingAdmissions,
            int players,
            int pendingHandshakes,
            Map<String, Integer> serverCounts,
            List<String> registeredWaitingRooms,
            List<RosterEntry> roster,
            String appliedOpening,
            @Nullable Instant appliedLaunch,
            boolean appliedMaintenance,
            String appliedMode,
            boolean seasonEverRead,
            @Nullable Instant seasonObservedAt,
            boolean seasonReadFailed,
            boolean switchHoldActive,
            @Nullable Long switchRunId,
            @Nullable String switchTargetServer,
            @Nullable Instant switchObservedAt,
            boolean switchReadFailed,
            List<String> movingServers,
            List<String> heldServers,
            List<RouteStatus> routes,
            boolean loginDbEverRead,
            @Nullable Instant loginDbObservedAt,
            boolean loginDbReadFailed,
            @Nullable Instant lastKnownFallbackAt,
            @Nullable Instant lastUnknownLoginAt,
            boolean unknownLoginBlocked,
            int fallbackCacheEntries,
            long fallbackCacheWindowSeconds,
            @Nullable Instant fallbackCacheOldestAt) {

        public ProxyStatus {
            serverCounts = serverCounts == null ? Map.of() : Map.copyOf(serverCounts);
            registeredWaitingRooms = registeredWaitingRooms == null ? List.of() : List.copyOf(registeredWaitingRooms);
            roster = roster == null ? List.of() : List.copyOf(roster);
            movingServers = movingServers == null ? List.of() : List.copyOf(movingServers);
            heldServers = heldServers == null ? List.of() : List.copyOf(heldServers);
            routes = routes == null ? List.of() : List.copyOf(routes);
        }
    }

    /**
     * All proxy status snapshots read by steward-agent together with Docker's running scope and ingress authority.
     *
     * @param readAt when steward-agent assembled this reading
     * @param dockerReachable false when Docker container inspection failed
     * @param ingressAuthoritative false when host ingress scope cannot certify a single authoritative proxy total
     * @param ingressDetail structured reason when {@code dockerReachable} or {@code ingressAuthoritative} is false
     * @param runningProxies compose proxy services currently running in Docker
     * @param runningWaitingRooms compose waiting-room services ({@code limbo}, {@code limbo-standby}) running in Docker
     * @param proxies snapshots read from each proxy volume
     */
    public record ProxyStatuses(
            Instant readAt,
            boolean dockerReachable,
            boolean ingressAuthoritative,
            @Nullable String ingressDetail,
            List<String> runningProxies,
            List<String> runningWaitingRooms,
            List<ProxyStatus> proxies) {

        public ProxyStatuses {
            runningProxies = runningProxies == null ? List.of() : List.copyOf(runningProxies);
            runningWaitingRooms = runningWaitingRooms == null ? List.of() : List.copyOf(runningWaitingRooms);
            proxies = proxies == null ? List.of() : List.copyOf(proxies);
        }
    }
}
