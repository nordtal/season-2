package eu.nordtal.season.steward.season;

import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonOpening;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.update.RunProgress;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.agent.ProxyStatusWire;
import eu.nordtal.season.steward.stack.ServiceRows;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Evaluates proxy-applied gate confirmation, per-path proof and scoped presence counts with 30s expiry. */
public final class GateEvaluator {

    /** Freshness window for proxy status and presence observations. */
    public static final Duration FRESH_WINDOW = Duration.ofSeconds(30);

    public enum ProofState {
        CONFIRMED,
        UPDATING,
        UNAVAILABLE
    }

    public enum EffectiveGate {
        CLOSED,
        COUNTDOWN,
        MAINTENANCE,
        SWITCH_HOLD,
        LIVE
    }

    public enum PresenceState {
        EXACT,
        TRANSFER,
        UNAVAILABLE
    }

    public enum WaitingRoomState {
        EXACT,
        UNAVAILABLE
    }

    /** Proof state for one separated gate path (server list, known login, unknown login or release). */
    public enum PathState {
        CONFIRMED,
        FALLBACK_ONLY,
        UPDATING,
        BLOCKED,
        UNAVAILABLE
    }

    /** Separated freshness, scope and outcome for one gate path. */
    public record PathProof(
            PathState state,
            @Nullable String detail,
            @Nullable Instant observedAt,
            @Nullable Instant expiresAt,
            int scopeProxies) {}

    /** Active known-player fallback cache scope reported by serving proxies. */
    public record FallbackScope(
            int activeEntries, long windowSeconds, @Nullable Instant oldestEntryAt) {}

    /** Separated server-list, known-login, unknown-login and waiting-room release proof. */
    public record GatePaths(
            PathProof serverList,
            PathProof knownLogin,
            PathProof unknownLogin,
            PathProof release,
            FallbackScope fallbackCache) {}

    public record ProxyPresence(
            String service,
            boolean standby,
            int players,
            int pendingHandshakes,
            boolean acceptingAdmissions,
            Instant observedAt,
            Instant expiresAt,
            boolean fresh) {}

    public record NetworkPresence(
            PresenceState state,
            @Nullable Integer total,
            @Nullable Instant observedAt,
            @Nullable Instant expiresAt,
            List<ProxyPresence> proxies,
            Map<String, Integer> serverCounts,
            List<ServiceRows.Connected> roster) {}

    public record WaitingRoomPresence(
            WaitingRoomState state,
            @Nullable Integer players,
            List<String> coveredRooms,
            List<String> missingRooms,
            @Nullable Instant observedAt,
            @Nullable Instant expiresAt) {}

    public record GateStatus(
            ProofState proof,
            @Nullable EffectiveGate effectiveGate,
            @Nullable EffectiveGate observedHold,
            EffectiveGate configuredGate,
            boolean maintenanceApplied,
            boolean switchHoldActive,
            @Nullable String switchTarget,
            boolean switchFailed,
            @Nullable Long failedSwitchRunId,
            boolean cachedPolicy,
            @Nullable String detail,
            Instant evaluatedAt,
            @Nullable Instant expiresAt,
            GatePaths paths,
            NetworkPresence presence,
            WaitingRoomPresence waitingRoom) {}

    public record SwitchContext(
            @Nullable UpdateRequest lastSwitch,
            @Nullable UpdateRequest lastStartedSwitch,
            List<RunProgress.Step> startedSteps,
            @Nullable SeasonMode startedTarget) {}

    private GateEvaluator() {}

    /** Evaluates proxy-applied gate proof, separated path proofs, scoped transfer counts and waiting rooms. */
    public static GateStatus evaluate(
            final SeasonState configured,
            final SwitchContext switchContext,
            final ProxyStatusWire.@Nullable ProxyStatuses proxyStatuses,
            final Instant now) {
        final ConfiguredContext ctx = configuredContext(configured, switchContext, now);
        if (proxyStatuses == null) {
            return unavailable(ctx, false, "proxy_unreported", now, emptyPresence(List.of()), emptyWaiting(List.of()));
        }
        final List<ProxyPresence> proxyList = toProxyPresences(proxyStatuses.proxies(), now);
        if (!proxyStatuses.dockerReachable()) {
            final String detail = Objects.requireNonNullElse(proxyStatuses.ingressDetail(), "docker_unreadable");
            return unavailable(ctx, false, detail, now, emptyPresence(proxyList), emptyWaiting(List.of()));
        }

        final Map<String, ProxyStatusWire.ProxyStatus> byService = indexByService(proxyStatuses.proxies());
        final Set<String> requiredProxies = requiredProxyScope(proxyStatuses, now);
        final NetworkPresence presence =
                evaluatePresence(requiredProxies, byService, proxyList, proxyStatuses.ingressAuthoritative(), now);
        final WaitingRoomPresence waitingRoom =
                evaluateWaitingRoom(proxyStatuses.runningWaitingRooms(), requiredProxies, byService, presence, now);

        if (requiredProxies.isEmpty()) {
            return unavailable(ctx, false, "proxy_unreported", now, presence, waitingRoom);
        }

        final List<ProxyStatusWire.ProxyStatus> freshRequired = new ArrayList<>();
        for (final String service : requiredProxies) {
            final ProxyStatusWire.@Nullable ProxyStatus snapshot = byService.get(service);
            if (snapshot == null || !isFresh(snapshot.observedAt(), now)) {
                final String detail = snapshot == null ? "proxy_unreported" : "proxy_stale";
                return unavailable(ctx, false, detail, now, presence, waitingRoom);
            }
            freshRequired.add(snapshot);
        }

        return evaluateFreshProxies(ctx, proxyStatuses, freshRequired, presence, waitingRoom, now);
    }

    private record ConfiguredContext(
            EffectiveGate gate,
            EffectiveGate serverListGate,
            boolean hold,
            @Nullable String target,
            boolean failed,
            @Nullable Long failedRunId) {}

    private static ConfiguredContext configuredContext(
            final SeasonState configured, final SwitchContext switchContext, final Instant now) {
        final boolean hold = configuredSwitchHolds(switchContext, now);
        final EffectiveGate gate = configuredGate(configured, hold, now);
        final EffectiveGate serverListGate = configuredGate(configured, false, now);
        final UpdateRequest lastSwitch = switchContext.lastSwitch();
        final boolean failed = lastSwitch != null && lastSwitch.status() == UpdateStatus.FAILED;
        final @Nullable Long failedRunId =
                lastSwitch != null && lastSwitch.status() == UpdateStatus.FAILED ? lastSwitch.id() : null;
        final @Nullable String target = switchContext.startedTarget() == null
                ? null
                : switchContext.startedTarget().server();
        return new ConfiguredContext(gate, serverListGate, hold, target, failed, failedRunId);
    }

    private record EvalInputs(
            ConfiguredContext ctx,
            ProxyStatusWire.ProxyStatuses statuses,
            @Nullable EffectiveGate agreed,
            @Nullable EffectiveGate observedHold,
            boolean proxySwitchHold,
            boolean cachedPolicy,
            boolean staleCachedPolicy,
            boolean unknownBlocked,
            Instant clampedExpiry,
            GatePaths paths,
            NetworkPresence presence,
            WaitingRoomPresence waitingRoom,
            Instant now) {}

    private static GateStatus evaluateFreshProxies(
            final ConfiguredContext ctx,
            final ProxyStatusWire.ProxyStatuses statuses,
            final List<ProxyStatusWire.ProxyStatus> freshRequired,
            final NetworkPresence presence,
            final WaitingRoomPresence waitingRoom,
            final Instant now) {
        for (final ProxyStatusWire.ProxyStatus snapshot : freshRequired) {
            if (!snapshot.seasonEverRead()) {
                return unavailable(ctx, false, "proxy_unread", now, presence, waitingRoom);
            }
        }
        final Instant clampedExpiry = clampedPolicyExpiry(freshRequired);
        final boolean cachedPolicy = freshRequired.stream()
                .anyMatch(p -> p.seasonReadFailed() || p.switchReadFailed() || p.loginDbReadFailed());
        final boolean staleCachedPolicy = freshRequired.stream().anyMatch(p -> isPolicyReadStale(p, now));
        final boolean unknownBlocked =
                freshRequired.stream().anyMatch(p -> p.loginDbReadFailed() || p.unknownLoginBlocked());
        final boolean proxySwitchHold = freshRequired.stream().anyMatch(ProxyStatusWire.ProxyStatus::switchHoldActive);
        final @Nullable EffectiveGate agreed = agreedGate(freshRequired);
        final @Nullable EffectiveGate observedHold = staleCachedPolicy ? null : observedHoldOf(freshRequired, agreed);
        final GatePaths paths = evaluatePaths(ctx, freshRequired, agreed, clampedExpiry, now);
        return resolveGateStatus(new EvalInputs(
                ctx,
                statuses,
                agreed,
                observedHold,
                proxySwitchHold,
                cachedPolicy,
                staleCachedPolicy,
                unknownBlocked,
                clampedExpiry,
                paths,
                presence,
                waitingRoom,
                now));
    }

    private static GateStatus resolveGateStatus(final EvalInputs in) {
        final boolean releaseConfirmed = in.paths().release().state() == PathState.CONFIRMED;
        final boolean holdMaint = releaseConfirmed && in.observedHold() == EffectiveGate.MAINTENANCE;
        final boolean holdSwitch =
                releaseConfirmed ? in.proxySwitchHold() : in.ctx().hold();
        if (!in.statuses().ingressAuthoritative()) {
            final String detail = Objects.requireNonNullElse(in.statuses().ingressDetail(), "ingress_unverified");
            return gateResult(in, ProofState.UNAVAILABLE, null, holdMaint, holdSwitch, in.cachedPolicy(), detail, null);
        }
        if (in.staleCachedPolicy()) {
            return gateResult(
                    in, ProofState.UNAVAILABLE, null, false, in.ctx().hold(), true, "proxy_cached_policy", null);
        }
        if (in.agreed() == null) {
            return gateResult(
                    in,
                    ProofState.UPDATING,
                    null,
                    false,
                    in.ctx().hold(),
                    in.cachedPolicy(),
                    "proxy_disagreement",
                    in.clampedExpiry());
        }
        if (in.unknownBlocked()) {
            return gateResult(
                    in, ProofState.UNAVAILABLE, in.agreed(), holdMaint, holdSwitch, true, "login_db_unreachable", null);
        }
        final boolean matches = in.agreed() == in.ctx().gate();
        final ProofState proof = matches ? ProofState.CONFIRMED : ProofState.UPDATING;
        final boolean maint = proof == ProofState.CONFIRMED && in.agreed() == EffectiveGate.MAINTENANCE;
        final boolean swHold =
                proof == ProofState.CONFIRMED ? in.proxySwitchHold() : in.ctx().hold();
        final @Nullable String detail = matches ? null : (in.cachedPolicy() ? "proxy_cached_policy" : "pending_apply");
        return gateResult(in, proof, in.agreed(), maint, swHold, in.cachedPolicy(), detail, in.clampedExpiry());
    }

    private static GateStatus gateResult(
            final EvalInputs in,
            final ProofState proof,
            final @Nullable EffectiveGate effectiveGate,
            final boolean maintenanceApplied,
            final boolean switchHoldActive,
            final boolean cachedPolicy,
            final @Nullable String detail,
            final @Nullable Instant expiresAt) {
        return new GateStatus(
                proof,
                effectiveGate,
                in.observedHold(),
                in.ctx().gate(),
                maintenanceApplied,
                switchHoldActive,
                in.ctx().target(),
                in.ctx().failed(),
                in.ctx().failedRunId(),
                cachedPolicy,
                detail,
                in.now(),
                expiresAt,
                in.paths(),
                in.presence(),
                in.waitingRoom());
    }

    private static GatePaths evaluatePaths(
            final ConfiguredContext ctx,
            final List<ProxyStatusWire.ProxyStatus> freshRequired,
            final @Nullable EffectiveGate agreedRelease,
            final Instant clampedExpiry,
            final Instant now) {
        final int scope = freshRequired.size();
        final Instant minSnap = minObservedAt(freshRequired);
        final Instant snapExpiry = minSnap.plus(FRESH_WINDOW);
        final Instant seasonExpiry = clampedSeasonExpiry(freshRequired);
        final boolean staleSeason = freshRequired.stream().anyMatch(p -> isSeasonReadStale(p, now));
        final boolean stalePolicy = freshRequired.stream().anyMatch(p -> isPolicyReadStale(p, now));

        final PathProof serverList = evaluateServerListPath(ctx, freshRequired, staleSeason, seasonExpiry, scope);
        final PathProof knownLogin =
                evaluateKnownLoginPath(freshRequired, staleSeason, snapExpiry, seasonExpiry, scope);
        final PathProof unknownLogin = evaluateUnknownLoginPath(freshRequired, staleSeason, seasonExpiry, scope);
        final PathProof release = evaluateReleasePath(ctx, agreedRelease, stalePolicy, minSnap, clampedExpiry, scope);
        final FallbackScope fallback = evaluateFallbackScope(freshRequired);
        return new GatePaths(serverList, knownLogin, unknownLogin, release, fallback);
    }

    private static PathProof evaluateServerListPath(
            final ConfiguredContext ctx,
            final List<ProxyStatusWire.ProxyStatus> freshRequired,
            final boolean staleSeason,
            final Instant seasonExpiry,
            final int scope) {
        final @Nullable Instant seasonObs = minSeasonObservedAt(freshRequired);
        if (staleSeason) {
            return new PathProof(PathState.UNAVAILABLE, "proxy_cached_policy", seasonObs, null, scope);
        }
        final @Nullable EffectiveGate agreedServerList = agreedServerListGate(freshRequired);
        if (agreedServerList == null) {
            return new PathProof(PathState.UPDATING, "proxy_disagreement", seasonObs, seasonExpiry, scope);
        }
        if (agreedServerList != ctx.serverListGate()) {
            return new PathProof(PathState.UPDATING, "pending_apply", seasonObs, seasonExpiry, scope);
        }
        return new PathProof(PathState.CONFIRMED, null, seasonObs, seasonExpiry, scope);
    }

    private static PathProof evaluateKnownLoginPath(
            final List<ProxyStatusWire.ProxyStatus> freshRequired,
            final boolean staleSeason,
            final Instant snapExpiry,
            final Instant seasonExpiry,
            final int scope) {
        final Instant snapAt = minObservedAt(freshRequired);
        final boolean dbFailed = freshRequired.stream().anyMatch(ProxyStatusWire.ProxyStatus::loginDbReadFailed);
        if (dbFailed) {
            return new PathProof(PathState.FALLBACK_ONLY, "known_cache_only", snapAt, snapExpiry, scope);
        }
        if (staleSeason) {
            return new PathProof(
                    PathState.UNAVAILABLE, "proxy_cached_policy", minSeasonObservedAt(freshRequired), null, scope);
        }
        return new PathProof(PathState.CONFIRMED, null, snapAt, seasonExpiry, scope);
    }

    private static PathProof evaluateUnknownLoginPath(
            final List<ProxyStatusWire.ProxyStatus> freshRequired,
            final boolean staleSeason,
            final Instant seasonExpiry,
            final int scope) {
        final boolean blocked = freshRequired.stream().anyMatch(p -> p.loginDbReadFailed() || p.unknownLoginBlocked());
        final @Nullable Instant dbAt = minLoginDbObservedAt(freshRequired);
        if (blocked) {
            return new PathProof(PathState.BLOCKED, "login_db_unreachable", dbAt, null, scope);
        }
        if (staleSeason) {
            return new PathProof(
                    PathState.UNAVAILABLE, "proxy_cached_policy", minSeasonObservedAt(freshRequired), null, scope);
        }
        return new PathProof(
                PathState.CONFIRMED, null, dbAt != null ? dbAt : minObservedAt(freshRequired), seasonExpiry, scope);
    }

    private static PathProof evaluateReleasePath(
            final ConfiguredContext ctx,
            final @Nullable EffectiveGate agreedRelease,
            final boolean stalePolicy,
            final Instant minSnap,
            final Instant clampedExpiry,
            final int scope) {
        if (stalePolicy) {
            return new PathProof(PathState.UNAVAILABLE, "proxy_cached_policy", minSnap, null, scope);
        }
        if (agreedRelease == null) {
            return new PathProof(PathState.UPDATING, "proxy_disagreement", minSnap, clampedExpiry, scope);
        }
        if (agreedRelease != ctx.gate()) {
            return new PathProof(PathState.UPDATING, "pending_apply", minSnap, clampedExpiry, scope);
        }
        return new PathProof(PathState.CONFIRMED, null, minSnap, clampedExpiry, scope);
    }

    private static FallbackScope evaluateFallbackScope(final List<ProxyStatusWire.ProxyStatus> freshRequired) {
        int entries = freshRequired.getFirst().fallbackCacheEntries();
        long window = freshRequired.getFirst().fallbackCacheWindowSeconds();
        @Nullable Instant oldest = freshRequired.getFirst().fallbackCacheOldestAt();
        for (int i = 1; i < freshRequired.size(); i++) {
            final ProxyStatusWire.ProxyStatus p = freshRequired.get(i);
            entries = Math.min(entries, p.fallbackCacheEntries());
            window = Math.min(window, p.fallbackCacheWindowSeconds());
            if (p.fallbackCacheOldestAt() != null
                    && (oldest == null || p.fallbackCacheOldestAt().isBefore(oldest))) {
                oldest = p.fallbackCacheOldestAt();
            }
        }
        return new FallbackScope(entries, window, oldest);
    }

    private static GateStatus unavailable(
            final ConfiguredContext ctx,
            final boolean cachedPolicy,
            final String detail,
            final Instant now,
            final NetworkPresence presence,
            final WaitingRoomPresence waitingRoom) {
        final PathProof path = new PathProof(PathState.UNAVAILABLE, detail, null, null, 0);
        final GatePaths paths = new GatePaths(path, path, path, path, new FallbackScope(0, 0L, null));
        return new GateStatus(
                ProofState.UNAVAILABLE,
                null,
                null,
                ctx.gate(),
                false,
                ctx.hold(),
                ctx.target(),
                ctx.failed(),
                ctx.failedRunId(),
                cachedPolicy,
                detail,
                now,
                null,
                paths,
                presence,
                waitingRoom);
    }

    /** Matches proxy {@code ModeSwitch#holds}: running, past countdown, target VERIFY not DONE/WARNING/SKIPPED. */
    public static boolean configuredSwitchHolds(final SwitchContext context, final Instant now) {
        final UpdateRequest run = context.lastStartedSwitch();
        if (run == null || run.status() != UpdateStatus.RUNNING) {
            return false;
        }
        final Instant end = run.countdownEnd();
        if (end == null || now.isBefore(end)) {
            return false;
        }
        final SeasonMode target = context.startedTarget();
        if (target == null) {
            return true;
        }
        final String targetServer = target.server();
        for (final RunProgress.Step step : context.startedSteps()) {
            if (step.kind() == RunStep.Kind.VERIFY
                    && targetServer.equals(step.service())
                    && (step.outcome() == RunStep.Outcome.DONE
                            || step.outcome() == RunStep.Outcome.WARNING
                            || step.outcome() == RunStep.Outcome.SKIPPED)) {
                return false;
            }
        }
        return true;
    }

    private static EffectiveGate configuredGate(final SeasonState state, final boolean switchHold, final Instant now) {
        final SeasonOpening opening = state.opening(now);
        return switch (opening) {
            case CLOSED -> EffectiveGate.CLOSED;
            case COUNTDOWN -> EffectiveGate.COUNTDOWN;
            case LAUNCHED -> {
                if (state.maintenance()) {
                    yield EffectiveGate.MAINTENANCE;
                }
                yield switchHold ? EffectiveGate.SWITCH_HOLD : EffectiveGate.LIVE;
            }
        };
    }

    private static @Nullable EffectiveGate agreedGate(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        EffectiveGate agreed = null;
        for (final ProxyStatusWire.ProxyStatus snapshot : snapshots) {
            final @Nullable EffectiveGate applied = appliedGate(snapshot);
            if (applied == null) {
                return null;
            }
            if (agreed == null) {
                agreed = applied;
            } else if (agreed != applied) {
                return null;
            }
        }
        return agreed;
    }

    private static @Nullable EffectiveGate agreedServerListGate(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        EffectiveGate agreed = null;
        for (final ProxyStatusWire.ProxyStatus snapshot : snapshots) {
            final @Nullable EffectiveGate applied = appliedServerListGate(snapshot);
            if (applied == null) {
                return null;
            }
            if (agreed == null) {
                agreed = applied;
            } else if (agreed != applied) {
                return null;
            }
        }
        return agreed;
    }

    private static @Nullable EffectiveGate observedHoldOf(
            final List<ProxyStatusWire.ProxyStatus> snapshots, final @Nullable EffectiveGate agreed) {
        if (agreed != null && agreed != EffectiveGate.LIVE) {
            return agreed;
        }
        if (snapshots.stream()
                .allMatch(p -> "LAUNCHED".equalsIgnoreCase(p.appliedOpening()) && p.appliedMaintenance())) {
            return EffectiveGate.MAINTENANCE;
        }
        if (snapshots.stream().allMatch(ProxyStatusWire.ProxyStatus::switchHoldActive)) {
            return EffectiveGate.SWITCH_HOLD;
        }
        return null;
    }

    private static @Nullable EffectiveGate appliedGate(final ProxyStatusWire.ProxyStatus proxy) {
        final @Nullable EffectiveGate serverList = appliedServerListGate(proxy);
        if (serverList == null) {
            return null;
        }
        if (serverList != EffectiveGate.LIVE) {
            return serverList;
        }
        return proxy.switchHoldActive() ? EffectiveGate.SWITCH_HOLD : EffectiveGate.LIVE;
    }

    private static @Nullable EffectiveGate appliedServerListGate(final ProxyStatusWire.ProxyStatus proxy) {
        if (!proxy.seasonEverRead()) {
            return null;
        }
        if ("CLOSED".equalsIgnoreCase(proxy.appliedOpening())) {
            return EffectiveGate.CLOSED;
        }
        if ("COUNTDOWN".equalsIgnoreCase(proxy.appliedOpening())) {
            return EffectiveGate.COUNTDOWN;
        }
        if (proxy.appliedMaintenance()) {
            return EffectiveGate.MAINTENANCE;
        }
        return EffectiveGate.LIVE;
    }

    private static NetworkPresence evaluatePresence(
            final Set<String> requiredProxies,
            final Map<String, ProxyStatusWire.ProxyStatus> byService,
            final List<ProxyPresence> allProxies,
            final boolean ingressAuthoritative,
            final Instant now) {
        if (requiredProxies.isEmpty()) {
            return emptyPresence(allProxies);
        }
        if (requiredProxies.size() == 1 && ingressAuthoritative) {
            final String only = requiredProxies.iterator().next();
            final ProxyStatusWire.@Nullable ProxyStatus snapshot = byService.get(only);
            if (snapshot == null || !isFresh(snapshot.observedAt(), now)) {
                return emptyPresence(allProxies);
            }
            final List<ServiceRows.Connected> roster = snapshot.roster().stream()
                    .map(entry -> new ServiceRows.Connected(entry.uuid().toString(), entry.name()))
                    .toList();
            return new NetworkPresence(
                    PresenceState.EXACT,
                    snapshot.players(),
                    snapshot.observedAt(),
                    snapshot.observedAt().plus(FRESH_WINDOW),
                    allProxies,
                    snapshot.serverCounts(),
                    roster);
        }
        final List<ProxyStatusWire.ProxyStatus> freshActive = requiredProxies.stream()
                .map(byService::get)
                .filter(snapshot -> snapshot != null && isFresh(snapshot.observedAt(), now))
                .toList();
        if (freshActive.isEmpty() || !ingressAuthoritative) {
            return emptyPresence(allProxies);
        }
        final Instant oldest = minObservedAt(freshActive);
        return new NetworkPresence(
                PresenceState.TRANSFER, null, oldest, oldest.plus(FRESH_WINDOW), allProxies, Map.of(), List.of());
    }

    private static WaitingRoomPresence evaluateWaitingRoom(
            final List<String> runningWaitingRooms,
            final Set<String> requiredProxies,
            final Map<String, ProxyStatusWire.ProxyStatus> byService,
            final NetworkPresence presence,
            final Instant now) {
        if (presence.state() != PresenceState.EXACT || requiredProxies.size() != 1 || runningWaitingRooms.isEmpty()) {
            return emptyWaiting(runningWaitingRooms);
        }
        final ProxyStatusWire.@Nullable ProxyStatus proxy =
                byService.get(requiredProxies.iterator().next());
        if (proxy == null || !isFresh(proxy.observedAt(), now)) {
            return emptyWaiting(runningWaitingRooms);
        }
        final List<String> covered = new ArrayList<>();
        final List<String> missing = new ArrayList<>();
        int total = 0;
        for (final String room : runningWaitingRooms) {
            final @Nullable Integer count = proxy.serverCounts().get(room);
            if (count == null) {
                missing.add(room);
            } else {
                covered.add(room);
                total += count;
            }
        }
        if (!missing.isEmpty()) {
            return new WaitingRoomPresence(WaitingRoomState.UNAVAILABLE, null, covered, missing, null, null);
        }
        return new WaitingRoomPresence(
                WaitingRoomState.EXACT,
                total,
                covered,
                List.of(),
                proxy.observedAt(),
                proxy.observedAt().plus(FRESH_WINDOW));
    }

    private static NetworkPresence emptyPresence(final List<ProxyPresence> proxies) {
        return new NetworkPresence(PresenceState.UNAVAILABLE, null, null, null, proxies, Map.of(), List.of());
    }

    private static WaitingRoomPresence emptyWaiting(final List<String> missing) {
        return new WaitingRoomPresence(WaitingRoomState.UNAVAILABLE, null, List.of(), missing, null, null);
    }

    private static Map<String, ProxyStatusWire.ProxyStatus> indexByService(
            final List<ProxyStatusWire.ProxyStatus> snapshots) {
        final Map<String, ProxyStatusWire.ProxyStatus> map = new LinkedHashMap<>();
        for (final ProxyStatusWire.ProxyStatus snapshot : snapshots) {
            map.put(snapshot.service(), snapshot);
        }
        return map;
    }

    private static Set<String> requiredProxyScope(final ProxyStatusWire.ProxyStatuses statuses, final Instant now) {
        final Set<String> scope = new LinkedHashSet<>(statuses.runningProxies());
        for (final ProxyStatusWire.ProxyStatus snapshot : statuses.proxies()) {
            final boolean busy =
                    snapshot.players() > 0 || snapshot.pendingHandshakes() > 0 || snapshot.acceptingAdmissions();
            if (isFresh(snapshot.observedAt(), now) && busy) {
                scope.add(snapshot.service());
            }
        }
        return scope;
    }

    private static List<ProxyPresence> toProxyPresences(
            final List<ProxyStatusWire.ProxyStatus> snapshots, final Instant now) {
        return snapshots.stream()
                .map(p -> new ProxyPresence(
                        p.service(),
                        p.standby(),
                        p.players(),
                        p.pendingHandshakes(),
                        p.acceptingAdmissions(),
                        p.observedAt(),
                        p.observedAt().plus(FRESH_WINDOW),
                        isFresh(p.observedAt(), now)))
                .toList();
    }

    private static boolean isFresh(final Instant observedAt, final Instant now) {
        return now.isBefore(observedAt.plus(FRESH_WINDOW));
    }

    private static boolean isSeasonReadStale(final ProxyStatusWire.ProxyStatus proxy, final Instant now) {
        return proxy.seasonReadFailed()
                && (proxy.seasonObservedAt() == null || !isFresh(proxy.seasonObservedAt(), now));
    }

    private static boolean isPolicyReadStale(final ProxyStatusWire.ProxyStatus proxy, final Instant now) {
        if (isSeasonReadStale(proxy, now)) {
            return true;
        }
        return proxy.switchReadFailed()
                && (proxy.switchObservedAt() == null || !isFresh(proxy.switchObservedAt(), now));
    }

    private static Instant clampedSeasonExpiry(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        Instant min = minObservedAt(snapshots).plus(FRESH_WINDOW);
        for (final ProxyStatusWire.ProxyStatus p : snapshots) {
            if (p.seasonReadFailed() && p.seasonObservedAt() != null) {
                min = earlier(min, p.seasonObservedAt().plus(FRESH_WINDOW));
            }
        }
        return min;
    }

    private static Instant clampedPolicyExpiry(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        Instant min = clampedSeasonExpiry(snapshots);
        for (final ProxyStatusWire.ProxyStatus p : snapshots) {
            if (p.switchReadFailed() && p.switchObservedAt() != null) {
                min = earlier(min, p.switchObservedAt().plus(FRESH_WINDOW));
            }
        }
        return min;
    }

    private static Instant minObservedAt(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        Instant min = snapshots.getFirst().observedAt();
        for (int i = 1; i < snapshots.size(); i++) {
            min = earlier(min, snapshots.get(i).observedAt());
        }
        return min;
    }

    private static @Nullable Instant minSeasonObservedAt(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        @Nullable Instant min = null;
        for (final ProxyStatusWire.ProxyStatus p : snapshots) {
            if (p.seasonObservedAt() != null
                    && (min == null || p.seasonObservedAt().isBefore(min))) {
                min = p.seasonObservedAt();
            }
        }
        return min;
    }

    private static @Nullable Instant minLoginDbObservedAt(final List<ProxyStatusWire.ProxyStatus> snapshots) {
        @Nullable Instant min = null;
        for (final ProxyStatusWire.ProxyStatus p : snapshots) {
            if (p.loginDbObservedAt() != null
                    && (min == null || p.loginDbObservedAt().isBefore(min))) {
                min = p.loginDbObservedAt();
            }
        }
        return min;
    }

    private static Instant earlier(final Instant first, final Instant second) {
        return second.isBefore(first) ? second : first;
    }
}
