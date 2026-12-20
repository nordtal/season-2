package eu.nordtal.season.steward.season;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.internalapi.agent.ProxyStatusWire;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tests proxy-applied gate proof, expiry/renewal, scoped transfer counts and limbo-standby. */
class GateEvaluatorTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");
    private static final Instant LAUNCHED = NOW.minusSeconds(3600);

    @Test
    void confirmsMaintenanceOnlyWhenProxyAppliesItAndExpiresAtExact30Seconds() {
        final SeasonState maintenance = new SeasonState(LAUNCHED, true);
        final ProxyStatusWire.ProxyStatus fresh = maintenanceProxy(NOW.minusSeconds(5), 4);
        final ProxyStatusWire.ProxyStatuses statuses =
                statuses(NOW, List.of("proxy"), List.of("limbo"), List.of(fresh));

        final GateEvaluator.GateStatus confirmed = GateEvaluator.evaluate(maintenance, statuses, NOW);
        assertEquals(GateEvaluator.ProofState.CONFIRMED, confirmed.proof());
        assertEquals(GateEvaluator.EffectiveGate.MAINTENANCE, confirmed.effectiveGate());
        assertTrue(confirmed.maintenanceApplied());
        assertEquals(NOW.minusSeconds(5).plusSeconds(30), confirmed.expiresAt());
        assertEquals(GateEvaluator.PresenceState.EXACT, confirmed.presence().state());
        assertEquals(4, confirmed.presence().total());
        assertAllPathsConfirmed(confirmed.paths());

        final GateEvaluator.GateStatus expired = GateEvaluator.evaluate(maintenance, statuses, NOW.plusSeconds(25));
        assertEquals(GateEvaluator.ProofState.UNAVAILABLE, expired.proof());
        assertFalse(expired.maintenanceApplied());
        assertEquals(GateEvaluator.PresenceState.UNAVAILABLE, expired.presence().state());
        assertNull(expired.presence().total());

        final ProxyStatusWire.ProxyStatus renewed = maintenanceProxy(NOW.plusSeconds(26), 3);
        final GateEvaluator.GateStatus afterRenew = GateEvaluator.evaluate(
                maintenance,
                statuses(NOW.plusSeconds(26), List.of("proxy"), List.of("limbo"), List.of(renewed)),
                NOW.plusSeconds(26));
        assertEquals(GateEvaluator.ProofState.CONFIRMED, afterRenew.proof());
        assertTrue(afterRenew.maintenanceApplied());
        assertEquals(3, afterRenew.presence().total());
    }

    private static void assertAllPathsConfirmed(final GateEvaluator.GatePaths paths) {
        assertEquals(GateEvaluator.PathState.CONFIRMED, paths.serverList().state());
        assertEquals(GateEvaluator.PathState.CONFIRMED, paths.knownLogin().state());
        assertEquals(GateEvaluator.PathState.CONFIRMED, paths.unknownLogin().state());
        assertEquals(GateEvaluator.PathState.CONFIRMED, paths.release().state());
    }

    private static ProxyStatusWire.ProxyStatus maintenanceProxy(final Instant observedAt, final int players) {
        return proxyStatus(
                "proxy",
                false,
                observedAt,
                true,
                players,
                Map.of("limbo", players),
                List.of("limbo"),
                "LAUNCHED",
                true,
                observedAt,
                false);
    }

    @Test
    void staleCachedPolicyDegradesToUnavailableAndFreshCachedPolicyClampsExpiryToSeasonObservedAt() {
        final SeasonState maintenance = new SeasonState(LAUNCHED, true);
        final ProxyStatusWire.ProxyStatus staleCached = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                true,
                10,
                Map.of("smp", 10),
                List.of("limbo"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(40),
                true);
        final GateEvaluator.GateStatus staleStatus = GateEvaluator.evaluate(
                maintenance, statuses(NOW, List.of("proxy"), List.of("limbo"), List.of(staleCached)), NOW);
        assertEquals(
                GateEvaluator.ProofState.UNAVAILABLE,
                staleStatus.proof(),
                "stale cached policy (>30s) must report UNAVAILABLE rather than UPDATING indefinitely");
        assertNull(staleStatus.expiresAt());
        assertNull(staleStatus.observedHold(), "stale cached policy must not keep an unexpirable observedHold");
        assertFalse(staleStatus.maintenanceApplied());
        assertTrue(staleStatus.cachedPolicy());

        // While seasonObservedAt is still within 30s and readFailed is true, expiresAt clamps to seasonObservedAt+30s.
        final Instant seasonObs = NOW.minusSeconds(18);
        final ProxyStatusWire.ProxyStatus freshCached = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                true,
                4,
                Map.of("limbo", 4),
                List.of("limbo"),
                "LAUNCHED",
                true,
                seasonObs,
                true);
        final GateEvaluator.GateStatus clamped = GateEvaluator.evaluate(
                maintenance, statuses(NOW, List.of("proxy"), List.of("limbo"), List.of(freshCached)), NOW);
        assertEquals(GateEvaluator.ProofState.CONFIRMED, clamped.proof());
        assertEquals(
                seasonObs.plusSeconds(30),
                clamped.expiresAt(),
                "expiresAt must clamp to seasonObservedAt + 30s when seasonReadFailed is true");
    }

    @Test
    void staleCachedMaintenanceSnapshotClearsObservedHoldWhenReleaseHasNoExpiry() {
        final SeasonState maintenance = new SeasonState(LAUNCHED, true);
        final ProxyStatusWire.ProxyStatus staleMaintenance = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                true,
                10,
                Map.of("limbo", 10),
                List.of("limbo"),
                "LAUNCHED",
                true,
                NOW.minusSeconds(40),
                true);
        final GateEvaluator.GateStatus status = GateEvaluator.evaluate(
                maintenance, statuses(NOW, List.of("proxy"), List.of("limbo"), List.of(staleMaintenance)), NOW);
        assertEquals(GateEvaluator.ProofState.UNAVAILABLE, status.proof());
        assertNull(status.paths().release().expiresAt());
        assertNull(status.observedHold(), "stale cached policy with no release expiry must clear observedHold");
    }

    @Test
    void unreachableDockerNeverReportsConfirmedGateOrExactPresenceEvenWithFreshProxySnapshot() {
        final SeasonState live = new SeasonState(LAUNCHED, false);
        final ProxyStatusWire.ProxyStatus fresh = singleProxy(3, Map.of("smp", 3, "limbo", 0));
        final ProxyStatusWire.ProxyStatuses unreachableDocker = new ProxyStatusWire.ProxyStatuses(
                NOW, false, false, "docker_unreadable", List.of(), List.of(), List.of(fresh));

        final GateEvaluator.GateStatus status = GateEvaluator.evaluate(live, unreachableDocker, NOW);
        assertEquals(GateEvaluator.ProofState.UNAVAILABLE, status.proof());
        assertEquals("docker_unreadable", status.detail());
        assertEquals(GateEvaluator.PresenceState.UNAVAILABLE, status.presence().state());
        assertNull(status.presence().total());
        assertEquals(
                GateEvaluator.WaitingRoomState.UNAVAILABLE, status.waitingRoom().state());
        assertNull(status.waitingRoom().players());
        assertEquals(1, status.presence().proxies().size(), "dated proxy snapshot remains available for diagnostics");
    }

    @Test
    void separatesKnownFallbackFromUnknownDbBlockAndKeepsProvenHoldVisible() {
        final SeasonState maintenance = new SeasonState(LAUNCHED, true);
        final Instant oldDbRead = NOW.minusSeconds(120);
        final ProxyStatusWire.ProxyStatus dbDownWithCache =
                proxyWithLoginAndHandshakes(true, true, 2, 0, oldDbRead, true, 7);

        final GateEvaluator.GateStatus status = GateEvaluator.evaluate(
                maintenance, statuses(NOW, List.of("proxy"), List.of("limbo"), List.of(dbDownWithCache)), NOW);
        assertEquals(GateEvaluator.ProofState.UNAVAILABLE, status.proof());
        assertEquals("login_db_unreachable", status.detail());
        assertEquals(GateEvaluator.EffectiveGate.MAINTENANCE, status.observedHold());
        assertTrue(status.maintenanceApplied(), "proven maintenance release hold must stay visible");
        assertEquals(
                GateEvaluator.PathState.CONFIRMED, status.paths().serverList().state());
        assertEquals(
                GateEvaluator.PathState.FALLBACK_ONLY,
                status.paths().knownLogin().state());
        assertEquals(
                GateEvaluator.PathState.BLOCKED, status.paths().unknownLogin().state());
        assertEquals(oldDbRead, status.paths().unknownLogin().observedAt());
        assertEquals(GateEvaluator.PathState.CONFIRMED, status.paths().release().state());
        assertEquals(7, status.paths().fallbackCache().activeEntries());
        assertEquals(900L, status.paths().fallbackCache().windowSeconds());
    }

    @Test
    void pendingPreLoginHandshakesKeepDrainingProxyInTransferScopeEvenAtZeroPlayers() {
        final SeasonState live = new SeasonState(LAUNCHED, false);
        final ProxyStatusWire.ProxyStatus drainingWithHandshake =
                proxyWithLoginAndHandshakes(false, false, 0, 1, NOW.minusSeconds(2), false, 0);
        final ProxyStatusWire.ProxyStatus standby = proxyStatus(
                "proxy-standby",
                true,
                NOW.minusSeconds(1),
                true,
                4,
                Map.of("limbo-standby", 4),
                List.of("limbo-standby"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(1),
                false);

        final GateEvaluator.GateStatus stillDraining = GateEvaluator.evaluate(
                live,
                statuses(
                        NOW,
                        List.of("proxy-standby"),
                        List.of("limbo-standby"),
                        List.of(drainingWithHandshake, standby)),
                NOW);
        assertEquals(
                GateEvaluator.PresenceState.TRANSFER,
                stillDraining.presence().state(),
                "pre-login handshake on old proxy must keep dual-proxy transfer state active");
        assertNull(stillDraining.presence().total());
    }

    private static ProxyStatusWire.ProxyStatus proxyWithLoginAndHandshakes(
            final boolean accepting,
            final boolean maintenance,
            final int players,
            final int pendingHandshakes,
            final Instant loginDbObservedAt,
            final boolean loginDbFailed,
            final int cacheEntries) {
        final Instant obs = NOW.minusSeconds(2);
        return new ProxyStatusWire.ProxyStatus(
                "inst-proxy",
                "proxy",
                false,
                obs,
                5L,
                accepting,
                players,
                pendingHandshakes,
                Map.of("limbo", players),
                List.of("limbo"),
                List.of(),
                "LAUNCHED",
                LAUNCHED,
                maintenance,
                true,
                obs,
                false,
                List.of(),
                List.of(),
                List.of(),
                true,
                loginDbObservedAt,
                loginDbFailed,
                loginDbFailed ? NOW.minusSeconds(1) : null,
                loginDbObservedAt,
                loginDbFailed,
                cacheEntries,
                900L,
                cacheEntries > 0 ? NOW.minusSeconds(300) : null);
    }

    @Test
    void dualProxyCoverageProducesScopedTransferStateWithNoUnprovedCombinedTotal() {
        final SeasonState live = new SeasonState(LAUNCHED, false);
        final ProxyStatusWire.ProxyStatus p1 = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                false,
                3,
                Map.of("smp", 3),
                List.of("limbo"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(2),
                false);
        final ProxyStatusWire.ProxyStatus p2 = proxyStatus(
                "proxy-standby",
                true,
                NOW.minusSeconds(1),
                true,
                7,
                Map.of("limbo-standby", 7),
                List.of("limbo-standby"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(1),
                false);

        final GateEvaluator.GateStatus status = GateEvaluator.evaluate(
                live,
                statuses(NOW, List.of("proxy", "proxy-standby"), List.of("limbo", "limbo-standby"), List.of(p1, p2)),
                NOW);
        assertEquals(GateEvaluator.ProofState.CONFIRMED, status.proof());
        assertEquals(GateEvaluator.PresenceState.TRANSFER, status.presence().state());
        assertNull(status.presence().total(), "dual proxy coverage must not invent a combined total");
        assertEquals(2, status.presence().proxies().size());
        assertEquals(
                GateEvaluator.WaitingRoomState.UNAVAILABLE, status.waitingRoom().state());
    }

    @Test
    void waitingRoomCountCoversLimboAndLimboStandbyAndInvalidatesWhenARunningRoomIsMissing() {
        final SeasonState live = new SeasonState(LAUNCHED, false);
        final ProxyStatusWire.ProxyStatus bothCovered = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                true,
                6,
                Map.of("smp", 1, "limbo", 2, "limbo-standby", 3),
                List.of("limbo", "limbo-standby"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(2),
                false);
        final GateEvaluator.GateStatus exact = GateEvaluator.evaluate(
                live, statuses(NOW, List.of("proxy"), List.of("limbo", "limbo-standby"), List.of(bothCovered)), NOW);
        assertEquals(GateEvaluator.WaitingRoomState.EXACT, exact.waitingRoom().state());
        assertEquals(5, exact.waitingRoom().players());
        assertEquals(List.of("limbo", "limbo-standby"), exact.waitingRoom().coveredRooms());

        // Missing limbo-standby from proxy report invalidates waiting room total.
        final ProxyStatusWire.ProxyStatus missingStandby = proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(2),
                true,
                3,
                Map.of("smp", 1, "limbo", 2),
                List.of("limbo"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(2),
                false);
        final GateEvaluator.GateStatus partial = GateEvaluator.evaluate(
                live, statuses(NOW, List.of("proxy"), List.of("limbo", "limbo-standby"), List.of(missingStandby)), NOW);
        assertEquals(
                GateEvaluator.WaitingRoomState.UNAVAILABLE,
                partial.waitingRoom().state());
        assertNull(partial.waitingRoom().players());
        assertEquals(List.of("limbo-standby"), partial.waitingRoom().missingRooms());
    }

    private static ProxyStatusWire.ProxyStatuses statuses(
            final Instant readAt,
            final List<String> runningProxies,
            final List<String> runningWaitingRooms,
            final List<ProxyStatusWire.ProxyStatus> proxies) {
        return new ProxyStatusWire.ProxyStatuses(
                readAt, true, true, null, runningProxies, runningWaitingRooms, proxies);
    }

    private static ProxyStatusWire.ProxyStatus singleProxy(final int players, final Map<String, Integer> counts) {
        return proxyStatus(
                "proxy",
                false,
                NOW.minusSeconds(1),
                true,
                players,
                counts,
                List.of("limbo"),
                "LAUNCHED",
                false,
                NOW.minusSeconds(1),
                false);
    }

    private static ProxyStatusWire.ProxyStatus proxyStatus(
            final String service,
            final boolean standby,
            final Instant observedAt,
            final boolean accepting,
            final int players,
            final Map<String, Integer> serverCounts,
            final List<String> waitingRooms,
            final String opening,
            final boolean maintenance,
            final Instant seasonObservedAt,
            final boolean seasonReadFailed) {
        return new ProxyStatusWire.ProxyStatus(
                "inst-" + service,
                service,
                standby,
                observedAt,
                1L,
                accepting,
                players,
                0,
                serverCounts,
                waitingRooms,
                List.of(),
                opening,
                LAUNCHED,
                maintenance,
                true,
                seasonObservedAt,
                seasonReadFailed,
                List.of(),
                List.of(),
                List.of(),
                true,
                observedAt,
                false,
                null,
                null,
                false,
                0,
                900L,
                null);
    }
}
