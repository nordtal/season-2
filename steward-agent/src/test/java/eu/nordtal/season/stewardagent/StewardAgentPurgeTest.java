package eu.nordtal.season.stewardagent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.common.time.Scheduler;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Tests that ephemeral inbox pruning is scheduled daily. */
class StewardAgentPurgeTest {

    @Test
    void ephemeralInboxPurgeRunsEveryDayUntilCancelled() {
        final ManualScheduler scheduler = new ManualScheduler();
        final AtomicInteger runs = new AtomicInteger();

        final Scheduler.Task task = StewardAgent.scheduleRequestPurge(scheduler, runs::incrementAndGet);
        assertEquals(1, scheduler.pending().size());
        assertEquals(Duration.ofDays(1), scheduler.pending().getFirst().delay());

        scheduler.runPending();
        scheduler.runPending();
        assertEquals(2, runs.get(), "daily purge repeats on every tick");

        task.cancel();
        scheduler.runPending();
        assertEquals(2, runs.get(), "cancelled purge stops running");
    }
}
