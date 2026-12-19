package eu.nordtal.season.smp.wheel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.Scheduler;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class WheelPlayTest {

    @Test
    void synchronousImmediateStopCancelsReturnedTaskWithoutNullPointer() {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicInteger ended = new AtomicInteger();
        final AtomicInteger ticked = new AtomicInteger();

        final Scheduler.Task task = Wheel.play(
                step -> {
                    // Simulate a scheduler that runs tick 0 synchronously before returning the handle.
                    step.run();
                    return () -> cancelled.set(true);
                },
                () -> false,
                5,
                _ -> ticked.incrementAndGet(),
                ended::incrementAndGet,
                Runnable::run);

        assertTrue(cancelled.get(), "the returned task is cancelled once available");
        assertEquals(1, ended.get());
        assertEquals(0, ticked.get());
        task.cancel();
    }
}
