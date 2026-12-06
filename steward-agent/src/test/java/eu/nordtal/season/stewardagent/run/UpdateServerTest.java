package eu.nordtal.season.stewardagent.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The loop, without a network, a database or four volumes.
 *
 * It checks when the loop wakes for a due restart and that a drain empties the queue.
 */
class UpdateServerTest {

    private static final Instant NOW = Instant.parse("2026-09-01T12:00:00Z");
    private static final Duration POLL = Duration.ofSeconds(15);

    private final FakeDirectory directory = new FakeDirectory();

    @Test
    void anEmptyInboxWaitsThePollInterval() {
        assertEquals(
                POLL, server((request, progress) -> Outcome.at(RunStage.DONE)).waitFor());
    }

    @Test
    void workFurtherAwayThanThePollIntervalStillWaitsThePollInterval() {
        directory.submit(UpdateKind.RESTART, Actor.HOST, Duration.ofMinutes(10));

        assertEquals(
                POLL, server((request, progress) -> Outcome.at(RunStage.DONE)).waitFor());
    }

    @Test
    void aCountdownEndingSoonerThanThePollShortensTheWaitToExactlyThat() {
        // A slow poll must not fire a restart seconds after the counter hit zero.
        directory.submit(UpdateKind.RESTART, Actor.HOST, Duration.ofSeconds(4));

        assertEquals(
                Duration.ofSeconds(4),
                server((request, progress) -> Outcome.at(RunStage.DONE)).waitFor());
    }

    @Test
    void workThatIsAlreadyOverdueStillWaitsASecond() {
        // A row that is due and cannot be claimed would make the loop spin.
        directory.at(NOW.minusSeconds(30));
        directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        directory.at(NOW);

        assertEquals(
                Duration.ofSeconds(1),
                server((request, progress) -> Outcome.at(RunStage.DONE)).waitFor());
    }

    @Test
    void everythingDueIsRunInOneDrain() {
        directory.submit(UpdateKind.BACKUP, Actor.HOST, Duration.ZERO);
        directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);

        final List<UpdateKind> ran = new ArrayList<>();
        server((request, progress) -> {
                    ran.add(request.kind());
                    return Outcome.at(RunStage.DONE);
                })
                .drain();

        assertEquals(List.of(UpdateKind.BACKUP, UpdateKind.UPDATE), ran);
        assertEquals(2, directory.finished().size());
        assertEquals(UpdateKind.BACKUP, directory.finished().get(0).kind());
    }

    @Test
    void aRequestThatIsNotDueIsLeftAlone() {
        directory.submit(UpdateKind.RESTART, Actor.HOST, Duration.ofSeconds(60));

        final AtomicInteger ran = new AtomicInteger();
        server((request, progress) -> {
                    ran.incrementAndGet();
                    return Outcome.at(RunStage.DONE);
                })
                .drain();

        assertEquals(0, ran.get());
        assertTrue(directory.countingDown().isPresent(), "still counting down");
    }

    @Test
    void theRunnersOwnVerdictIsWhatLandsInTheRow() {
        final UpdateRequest submitted = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);

        server((request, progress) -> Outcome.failed()).drain();

        final UpdateRequest row = directory.find(submitted.id()).orElseThrow();
        assertEquals(UpdateStatus.FAILED, row.status());
        assertEquals(RunStage.FAILED, row.stage());
    }

    @Test
    void aRunCancelledDuringItsCountdownStaysCancelled() {
        final UpdateRequest submitted = directory.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO);

        server((request, progress) -> {
                    directory.startCountdown(request.id(), Duration.ofSeconds(30), List.of("smp"));
                    directory.cancelCountdown();
                    return Runner.cancelled();
                })
                .drain();

        final UpdateRequest row = directory.find(submitted.id()).orElseThrow();
        assertEquals(UpdateStatus.CANCELLED, row.status());
        assertEquals(RunStage.CANCELLED, row.stage());
    }

    @Test
    void aWakeUpDrainsLongBeforeTheWaitRunsOut() throws Exception {
        // The hub rings on every signal and every reconnect. The wait is only the reconciliation.
        final CountDownLatch ran = new CountDownLatch(1);
        final UpdateServer server = new UpdateServer(
                directory,
                (request, progress) -> {
                    ran.countDown();
                    return Outcome.at(RunStage.DONE);
                },
                runner -> false,
                Duration.ofMinutes(10),
                fixedClock());

        final Thread thread = new Thread(server::serve, "test-update-server");
        thread.setDaemon(true);
        thread.start();
        try {
            // Parked on the doorbell first, so the row is found only through the wake-up.
            final long parked = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (thread.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < parked) {
                Thread.onSpinWait();
            }
            directory.submit(UpdateKind.BACKUP, Actor.HOST, Duration.ZERO);
            server.wake();
            assertTrue(ran.await(5, TimeUnit.SECONDS), "the request waited for the reconciliation, not the wake-up");
        } finally {
            server.close();
            thread.join(Duration.ofSeconds(5).toMillis());
        }
        assertFalse(thread.isAlive(), "close() has to end the wait, not only the next drain");
    }

    /**
     * A run handed to a one-shot stays open until the one-shot settles it, and keeps every other run out.
     */
    @Test
    void aRunHandedToAOneShotIsLeftOpenForIt() {
        final UpdateRequest submitted = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);

        server(
                        (request, progress) -> {
                            directory.handOver(request.id(), "nordtal-s2-steward-agent-run");
                            return Outcome.handedOver();
                        },
                        "nordtal-s2-steward-agent-run"::equals)
                .drain();

        assertEquals(
                UpdateStatus.RUNNING,
                directory.find(submitted.id()).orElseThrow().status());
        assertTrue(directory.finished().isEmpty(), directory.finished().toString());
    }

    /**
     * When the one-shot is gone without settling its row, the next wake-up fails the row and releases the lock.
     */
    @Test
    void aRunWhoseOneShotIsGoneIsFailedAtTheNextWakeUp() {
        final UpdateRequest submitted = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        final java.util.concurrent.atomic.AtomicBoolean alive = new java.util.concurrent.atomic.AtomicBoolean(true);
        final UpdateServer server = server(
                (request, progress) -> {
                    directory.handOver(request.id(), "nordtal-s2-steward-agent-run");
                    return Outcome.handedOver();
                },
                runner -> alive.get());
        server.drain();
        server.drain();
        assertEquals(
                UpdateStatus.RUNNING,
                directory.find(submitted.id()).orElseThrow().status());

        alive.set(false);
        server.drain();

        assertEquals(
                UpdateStatus.FAILED,
                directory.find(submitted.id()).orElseThrow().status());
    }

    /** While a run is handed to a one-shot, the agent claims nothing. */
    @Test
    void nothingIsClaimedUntilTheRunHandedToAOneShotIsSettled() {
        final UpdateRequest update = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        final UpdateRequest backup = directory.submit(UpdateKind.BACKUP, Actor.HOST, Duration.ZERO);
        final List<UpdateKind> ran = new ArrayList<>();
        final UpdateServer server = server(
                (request, progress) -> {
                    ran.add(request.kind());
                    if (request.kind() == UpdateKind.UPDATE) {
                        directory.handOver(request.id(), "nordtal-s2-steward-agent-run");
                        return Outcome.handedOver();
                    }
                    return Outcome.at(RunStage.DONE);
                },
                "nordtal-s2-steward-agent-run"::equals);

        server.drain();
        server.drain();
        assertEquals(List.of(UpdateKind.UPDATE), ran);
        assertEquals(
                UpdateStatus.PENDING, directory.find(backup.id()).orElseThrow().status());

        directory.finish(update.id(), RunStage.DONE);
        server.drain();

        assertEquals(List.of(UpdateKind.UPDATE, UpdateKind.BACKUP), ran);
    }

    /** The one-shot carries out only the run handed to it and settles the row itself. */
    @Test
    void theOneShotCarriesOutTheRunHandedToItAndSettlesIt() {
        final UpdateRequest handed = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        directory.claimNext();
        directory.handOver(handed.id(), "nordtal-s2-steward-agent-run");
        final UpdateServer oneShot = server((request, progress) -> Outcome.at(RunStage.DONE), runner -> true);

        assertFalse(oneShot.carryOutHanded(handed.id(), "someone-else"), "a run handed to another one-shot");
        assertTrue(oneShot.carryOutHanded(handed.id(), "nordtal-s2-steward-agent-run"));

        final UpdateRequest row = directory.find(handed.id()).orElseThrow();
        assertEquals(UpdateStatus.DONE, row.status());
        assertEquals(RunStage.DONE, row.stage());
        assertFalse(oneShot.carryOutHanded(handed.id(), "nordtal-s2-steward-agent-run"), "a settled run");
    }

    /** A run that changed only the pack stops nothing, so a live swap of its own brings the pack to the SMP. */
    @Test
    void aRunThatChangedOnlyThePackIsFollowedByALiveSwap() {
        final UpdateRequest update = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        final List<UpdateKind> ran = new ArrayList<>();

        server((request, progress) -> {
                    ran.add(request.kind());
                    return request.kind() == UpdateKind.UPDATE
                            ? Outcome.at(RunStage.DONE).swappingPack()
                            : Outcome.at(RunStage.DONE);
                })
                .drain();

        assertEquals(List.of(UpdateKind.UPDATE, UpdateKind.LIVE_SWAP), ran);
        assertEquals(
                UpdateStatus.DONE, directory.find(update.id()).orElseThrow().status());
    }

    @Test
    void aCancelledOrHandedOverRunIsFollowedByNoLiveSwap() {
        assertFalse(Runner.cancelled().swappingPack().swapsPack());
        assertFalse(Outcome.handedOver().swappingPack().swapsPack());
        assertTrue(Outcome.at(RunStage.FAILED).swappingPack().swapsPack(), "the pack changed even if a service failed");
    }

    @Test
    void secondAgentTakesOverAbandonedClaimAfterFirstStopsAndRunSettlesOnce() {
        final UpdateRequest first = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        final UpdateRequest second = directory.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO);
        // First agent claims run 1 and stops before settling it.
        final UpdateRequest claimedByFirst = directory.claimNext().orElseThrow();
        assertEquals(first.id(), claimedByFirst.id());

        final List<Long> executedBySecond = new ArrayList<>();
        final UpdateServer secondAgent = server((request, progress) -> {
            executedBySecond.add(request.id());
            return Outcome.at(RunStage.DONE);
        });
        secondAgent.drain();

        // Abandoned run 1 settled as FAILED; run 2 was claimed and completed by the second agent.
        assertEquals(
                UpdateStatus.FAILED, directory.find(first.id()).orElseThrow().status());
        assertEquals(List.of(second.id()), executedBySecond);
        assertEquals(
                UpdateStatus.DONE, directory.find(second.id()).orElseThrow().status());
        // Late finish attempt by the stopped first agent is ignored; run 1 settles once.
        assertTrue(directory.finish(first.id(), RunStage.DONE).isEmpty());
        assertEquals(
                UpdateStatus.FAILED, directory.find(first.id()).orElseThrow().status());
    }

    @Test
    void orphanSettlementPrunesBoundPreconditionFilesOfFailedRuns(
            @org.junit.jupiter.api.io.TempDir final java.nio.file.Path dir) {
        final PreconditionStore store = PreconditionStore.inDirectory(dir, () -> NOW);
        final UpdateRequest orphaned = directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        final String orphanToken = store.reserve(List.of("smp"), "plan-orphan", true, Actor.HOST, List.of());
        assertTrue(store.bind(orphanToken, orphaned.id()));

        final java.util.concurrent.atomic.AtomicBoolean alive = new java.util.concurrent.atomic.AtomicBoolean(true);
        final UpdateServer server = new UpdateServer(
                directory,
                (request, progress) -> {
                    directory.handOver(request.id(), "nordtal-s2-steward-agent-run");
                    return Outcome.handedOver();
                },
                runner -> alive.get(),
                POLL,
                fixedClock(),
                store);
        server.drain();
        assertTrue(store.findForRun(orphaned.id()).isPresent(), "live one-shot keeps its bound precondition");

        alive.set(false);
        server.drain();
        assertTrue(store.findForRun(orphaned.id()).isEmpty(), "settled orphan precondition must be cleaned up");
        assertFalse(java.nio.file.Files.exists(dir.resolve("run-" + orphaned.id() + ".json")));
    }

    private UpdateServer server(final RequestRunner runner) {
        return server(runner, oneShot -> false);
    }

    private UpdateServer server(final RequestRunner runner, final java.util.function.Predicate<String> stillRunning) {
        return new UpdateServer(directory, runner, stillRunning, POLL, fixedClock());
    }

    private static Clock fixedClock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }
}
