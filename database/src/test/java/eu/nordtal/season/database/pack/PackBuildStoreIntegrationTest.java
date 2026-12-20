package eu.nordtal.season.database.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.AttemptState;
import eu.nordtal.season.database.pack.PackBuildStore.LaneLease;
import eu.nordtal.season.database.pack.PackBuildStore.OwnerKind;
import eu.nordtal.season.database.pack.PackBuildStore.PackBuild;
import eu.nordtal.season.database.pack.PackBuildStore.PublishOutcome;
import eu.nordtal.season.database.pack.PackBuildStore.State;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.Test;

/** The record of the pack builds against PostgreSQL and the real migrations. */
class PackBuildStoreIntegrationTest {

    private static final Instant AT = Instant.parse("2026-11-13T10:00:00Z");
    private static final String PRIZES = "[{\"item\": \"minecraft:cooked_beef\", \"amount\": 32}]";
    private static final String ARTWORKS =
            "{\"00000000-0000-0000-0000-0000000000aa\": \"00000000-0000-0000-0000-0000000000bb\"}";
    private static final String SHA1 = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void aGoodBuildBecomesTheActivePackAndSupersedesTheOneBefore() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final UUID owner = UUID.randomUUID();
        final LaneLease lease = store.claimLane(owner, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT)
                .orElseThrow();
        final long first = publish(store, owner, lease.fencingEpoch(), AT, AT.plusSeconds(4), "{}", SHA1, 1234);
        final long second = publish(
                store,
                owner,
                lease.fencingEpoch(),
                AT.plusSeconds(60),
                AT.plusSeconds(62),
                ARTWORKS,
                "f".repeat(40),
                99);

        final List<PackBuild> builds = store.recent(5);
        assertEquals(List.of(second, first), builds.stream().map(PackBuild::id).toList());
        assertEquals(
                List.of(State.ACTIVE, State.SUPERSEDED),
                builds.stream().map(PackBuild::state).toList());
        final PackBuild active = store.active().orElseThrow();
        assertEquals("f".repeat(40), active.sha1());
        assertEquals(99L, active.sizeBytes());
        assertEquals(Duration.ofSeconds(2), active.duration());
        assertEquals(Map.of(), active.label());
        // jsonb spaces the text and orders the keys anew, so the prizes come back equal as JSON, not as text.
        assertEquals(JsonParser.parseString(PRIZES), JsonParser.parseString(active.prizes()));
        assertEquals(JsonParser.parseString(ARTWORKS), JsonParser.parseString(active.artworks()));
        assertEquals("{}", builds.getLast().artworks());
    }

    @Test
    void aFailedBuildLeavesTheActivePackAsItWas() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final UUID owner = UUID.randomUUID();
        final LaneLease lease = store.claimLane(owner, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT)
                .orElseThrow();
        final long good = publish(store, owner, lease.fencingEpoch(), AT, AT.plusSeconds(4), "{}", SHA1, 1234);
        final Attempt bad = store.startAttempt(owner, lease.fencingEpoch(), "1:1:", AT.plusSeconds(60), null)
                .orElseThrow();
        assertTrue(store.failAttempt(
                bad.id(),
                owner,
                lease.fencingEpoch(),
                AT.plusSeconds(60),
                AT.plusSeconds(61),
                PRIZES,
                "{}",
                "{}",
                null,
                "the child process ended with 1"));

        assertEquals(good, store.active().orElseThrow().id());
        final PackBuild failed = store.recent(1).getFirst();
        assertEquals(State.FAILED, failed.state());
        assertEquals("the child process ended with 1", failed.error());
        assertNull(failed.sha1());
    }

    @Test
    void aBuildTheAgentLeftRunningEndsAsFailedAtTheNextStart() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final UUID crashed = UUID.randomUUID();
        final LaneLease lease = store.claimLane(crashed, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT)
                .orElseThrow();
        assertTrue(store.startAttempt(crashed, lease.fencingEpoch(), "1:1:", AT, null)
                .isPresent());

        final UUID restarted = UUID.randomUUID();
        assertTrue(store.reconcileAndClaimLane(
                        restarted,
                        OwnerKind.RESIDENT,
                        null,
                        Duration.ofMinutes(5),
                        AT.plusSeconds(30),
                        "steward-agent stopped during the build")
                .isPresent());

        final Attempt attempt = store.currentAttempt().orElseThrow();
        assertEquals(AttemptState.FAILED, attempt.state());
        assertEquals("steward-agent stopped during the build", attempt.error());
        assertEquals(AT.plusSeconds(30), attempt.finishedAt());
    }

    @Test
    void stewardReadsTheBuildsAndWritesNone() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final UUID owner = UUID.randomUUID();
        final LaneLease lease = store.claimLane(owner, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT)
                .orElseThrow();
        publish(store, owner, lease.fencingEpoch(), AT, AT.plusSeconds(1), "{}", SHA1, 1);

        final PackBuildStore steward = PackBuildStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        assertEquals(1, steward.recent(5).size());
        final Jdbi asSteward = Jdbi.create(database.dataSourceAs(DatabaseRole.STEWARD));
        assertThrows(
                UnableToExecuteStatementException.class,
                () -> asSteward.useHandle(handle -> handle.execute("DELETE FROM pack_build")));
    }

    @Test
    void askedReturnsEmptyBeforeARowExistsAndReadsAnExistingAsk() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore agent = PackBuildStore.using(database.dataSource());
        assertEquals(Optional.empty(), agent.asked());

        Jdbi.create(database.dataSource())
                .useHandle(handle -> handle.execute("INSERT INTO pack_build_ask (asked) VALUES (clock_timestamp())"));
        assertTrue(agent.asked().isPresent());
    }

    @Test
    void aSecondActiveBuildIsRefused() {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final UUID owner = UUID.randomUUID();
        final LaneLease lease = store.claimLane(owner, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT)
                .orElseThrow();
        publish(store, owner, lease.fencingEpoch(), AT, AT.plusSeconds(1), "{}", SHA1, 1);
        final Jdbi jdbi = Jdbi.create(database.dataSource());
        assertThrows(
                UnableToExecuteStatementException.class,
                () -> jdbi.useHandle(handle -> handle.execute(
                        "INSERT INTO pack_build (state, started, finished, prizes, label, npcs, artworks, sha1) "
                                + "VALUES ('ACTIVE', now(), now(), '[]'::jsonb, '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, ?)",
                        SHA1)));
    }

    @Test
    void concurrentClaimsOnAnEmptyLaneNeverThrowAndLeaveOneWinner() throws Exception {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final Jdbi owner = Jdbi.create(database.dataSource());
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                owner.useHandle(handle -> handle.execute("DELETE FROM pack_build_lane"));
                final CyclicBarrier start = new CyclicBarrier(2);
                final UUID first = UUID.randomUUID();
                final UUID second = UUID.randomUUID();
                final Future<Optional<LaneLease>> claimA = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return store.claimLane(first, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT);
                });
                final Future<Optional<LaneLease>> claimB = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return store.claimLane(second, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT);
                });
                final List<LaneLease> winners = new ArrayList<>();
                claimA.get(10, TimeUnit.SECONDS).ifPresent(winners::add);
                claimB.get(10, TimeUnit.SECONDS).ifPresent(winners::add);
                assertEquals(1, winners.size(), "exactly one resident should claim an empty lane");
                assertEquals(
                        winners.getFirst().ownerToken(),
                        store.lane().orElseThrow().ownerToken());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aOneShotRacingAResidentOnAnEmptyLaneEndsUpOwningTheLane() throws Exception {
        final TestDatabase database = TestDatabase.fresh();
        final PackBuildStore store = PackBuildStore.using(database.dataSource());
        final Jdbi owner = Jdbi.create(database.dataSource());
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                owner.useHandle(handle -> handle.execute("DELETE FROM pack_build_lane"));
                final CyclicBarrier start = new CyclicBarrier(2);
                final UUID resident = UUID.randomUUID();
                final UUID oneShot = UUID.randomUUID();
                final Future<Optional<LaneLease>> resClaim = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return store.claimLane(resident, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), AT);
                });
                final Future<Optional<LaneLease>> oneShotClaim = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return store.claimLane(oneShot, OwnerKind.ONE_SHOT, null, Duration.ofMinutes(5), AT);
                });
                resClaim.get(10, TimeUnit.SECONDS);
                final LaneLease won = oneShotClaim.get(10, TimeUnit.SECONDS).orElseThrow();
                assertEquals(oneShot, won.ownerToken());
                assertEquals(oneShot, store.lane().orElseThrow().ownerToken());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static long publish(
            final PackBuildStore store,
            final UUID owner,
            final long epoch,
            final Instant started,
            final Instant finished,
            final String artworks,
            final String sha1,
            final long sizeBytes) {
        final Attempt attempt =
                store.startAttempt(owner, epoch, "1:1:", started, null).orElseThrow();
        final PublishOutcome outcome = store.commitPublishedAttempt(
                attempt.id(),
                owner,
                epoch,
                started,
                finished,
                PRIZES,
                "{}",
                artworks,
                "https://pack/" + sha1 + ".zip",
                sha1,
                sizeBytes,
                null,
                null);
        assertTrue(outcome.committed());
        return outcome.buildId();
    }
}
