package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.TestDatabase;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Proves claim takeover and single settlement across two agents sharing PostgreSQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClaimTakeoverIntegrationTest {

    private Jdbi jdbi;
    private UpdateDirectory firstAgent;
    private UpdateDirectory secondAgent;

    @BeforeAll
    void startDatabase() {
        final var database = TestDatabase.fresh().dataSource();
        jdbi = Jdbi.create(database);
        firstAgent = UpdateDirectory.using(database);
        secondAgent = UpdateDirectory.using(database);
    }

    @BeforeEach
    void freshInbox() {
        jdbi.useHandle(handle -> handle.execute("TRUNCATE TABLE service_hold, steward_inbox RESTART IDENTITY CASCADE"));
    }

    @Test
    void secondAgentSettlesAbandonedClaimOnceAndRefusesLateSettlementFromFirstAgent() {
        final UpdateRequest queued = firstAgent.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO, List.of("smp"));
        final UpdateRequest claimed = firstAgent.claimNext().orElseThrow();
        assertEquals(queued.id(), claimed.id());
        final long openStep = firstAgent.recorder().begin(claimed.id(), RunStep.Kind.INSTALL, "smp");
        assertTrue(openStep > 0);
        assertTrue(firstAgent.progress(claimed.id(), RunStage.INSTALLING));

        // First agent stops without settling. Second agent takes over.
        assertEquals(1, secondAgent.settleOrphans(runner -> false));
        final UpdateRequest settled = secondAgent.find(claimed.id()).orElseThrow();
        assertEquals(UpdateStatus.FAILED, settled.status());
        assertEquals(RunStage.FAILED, settled.stage());
        assertNotNull(settled.finished());

        final RunRecord record = secondAgent.recordOf(claimed.id());
        assertEquals(1, record.steps().size());
        assertEquals(RunStep.Outcome.FAILED, record.steps().getFirst().outcome());
        assertEquals(RunStep.Reason.INTERRUPTED, record.steps().getFirst().reason());

        // Late writes from the stopped first agent cannot reopen or overwrite the settled run.
        assertFalse(firstAgent.progress(claimed.id(), RunStage.VERIFYING));
        assertTrue(firstAgent
                .startCountdown(claimed.id(), Duration.ofSeconds(10), List.of("smp"))
                .isEmpty());
        assertFalse(firstAgent.commitCountdown(claimed.id()));
        assertTrue(firstAgent.finish(claimed.id(), RunStage.DONE).isEmpty());
        assertEquals(0, secondAgent.settleOrphans(runner -> false));

        final UpdateRequest afterLateWrites = secondAgent.find(claimed.id()).orElseThrow();
        assertEquals(UpdateStatus.FAILED, afterLateWrites.status());
        assertEquals(RunStage.FAILED, afterLateWrites.stage());
        assertEquals(settled.finished(), afterLateWrites.finished());

        // Lock is released: the second agent can submit, claim and settle a subsequent run cleanly.
        final UpdateRequest next = secondAgent.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO, List.of("smp"));
        final UpdateRequest nextClaimed = secondAgent.claimNext().orElseThrow();
        assertEquals(next.id(), nextClaimed.id());
        final UpdateRequest nextDone =
                secondAgent.finish(next.id(), RunStage.DONE).orElseThrow();
        assertEquals(UpdateStatus.DONE, nextDone.status());
        assertEquals(RunStage.DONE, nextDone.stage());
    }

    @Test
    void twoAgentsRacingToClaimTheSamePendingRunClaimItExactlyOnce() throws Exception {
        final UpdateRequest queued = firstAgent.submit(UpdateKind.BACKUP, Actor.HOST, Duration.ZERO);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final Callable<Optional<UpdateRequest>> claimA = () -> firstAgent.claimNext();
            final Callable<Optional<UpdateRequest>> claimB = () -> secondAgent.claimNext();
            final Future<Optional<UpdateRequest>> resultA = pool.submit(claimA);
            final Future<Optional<UpdateRequest>> resultB = pool.submit(claimB);
            final Optional<UpdateRequest> a = resultA.get();
            final Optional<UpdateRequest> b = resultB.get();
            assertEquals(1, (a.isPresent() ? 1 : 0) + (b.isPresent() ? 1 : 0));
            assertEquals(queued.id(), a.or(() -> b).orElseThrow().id());
        }
    }
}
