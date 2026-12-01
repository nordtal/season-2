package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.messages.Refused;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A run given to a temporary steward-agent, against PostgreSQL and the real migrations. The open row is the lock. */
class HandedRunIntegrationTest {

    private static final String ONE_SHOT = "nordtal-s2-steward-agent-run";

    private final UpdateDirectory updates =
            UpdateDirectory.using(TestDatabase.fresh().dataSource());

    /** Checks that a run survives the start of the agent while its temporary container runs. */
    @Test
    void aRunHandedToAOneShotThatStillRunsIsNoOrphan() {
        final UpdateRequest apply = updates.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO);
        assertTrue(updates.claimNext().isPresent());
        assertTrue(updates.handOver(apply.id(), ONE_SHOT));
        assertEquals(Optional.of(ONE_SHOT), updates.runnerOf(apply.id()));
        assertEquals(Optional.of(ONE_SHOT), updates.handedTo());

        assertEquals(0, updates.settleOrphans(ONE_SHOT::equals));
        assertEquals(
                UpdateStatus.RUNNING, updates.find(apply.id()).orElseThrow().status());
        assertThrows(
                Refused.class,
                () -> updates.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO),
                "the handed row still holds the lock");

        assertEquals(1, updates.settleOrphans(runner -> false));
        assertEquals(UpdateStatus.FAILED, updates.find(apply.id()).orElseThrow().status());
        assertEquals(Optional.empty(), updates.runnerOf(apply.id()), "a settled row has no runner");
        assertEquals(Optional.empty(), updates.handedTo(), "a settled row is handed to nobody");
        assertFalse(updates.handOver(apply.id(), "late"), "a settled row cannot be handed over");
    }

    @Test
    void lastHandStartReturnsTheLatestFinishedStartForTheServiceAndRespectsSince() {
        final UpdateRequest other = updates.record(
                UpdateKind.START.request(),
                java.util.List.of("limbo"),
                Actor.HOST,
                UpdateStatus.DONE,
                Duration.ofSeconds(1));
        final UpdateRequest failed = updates.record(
                UpdateKind.START.request(),
                java.util.List.of("smp"),
                Actor.HOST,
                UpdateStatus.FAILED,
                Duration.ofSeconds(1));
        final UpdateRequest done = updates.record(
                UpdateKind.START.request(),
                java.util.List.of("smp"),
                Actor.HOST,
                UpdateStatus.DONE,
                Duration.ofSeconds(2));

        assertEquals(Optional.of(done), updates.lastHandStart("smp", null));
        assertEquals(Optional.of(other), updates.lastHandStart("limbo", null));
        assertTrue(updates.lastHandStart("smp", done.finished().plusSeconds(1)).isEmpty());
        assertFalse(failed.id() == done.id());
    }
}
