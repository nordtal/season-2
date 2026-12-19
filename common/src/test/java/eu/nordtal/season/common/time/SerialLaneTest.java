package eu.nordtal.season.common.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SerialLaneTest {

    @Test
    void aLaneRecoversWhenTheUnderlyingExecutorRejectsTheFirstSubmission() {
        final Queue<Runnable> submitted = new ArrayDeque<>();
        final AtomicInteger calls = new AtomicInteger();
        final Executor flaky = command -> {
            if (calls.incrementAndGet() == 1) {
                throw new RejectedExecutionException("busy");
            }
            submitted.add(command);
        };
        final SerialLane lane = new SerialLane(flaky);
        final List<String> ran = new ArrayList<>();

        assertThrows(RejectedExecutionException.class, () -> lane.execute(() -> ran.add("first")));
        lane.execute(() -> ran.add("second"));
        drain(submitted);

        assertEquals(List.of("second"), ran);
    }

    @Test
    void aLaneRecoversWhenReschedulingThrowsDuringDrain() {
        final Queue<Runnable> submitted = new ArrayDeque<>();
        final AtomicInteger calls = new AtomicInteger();
        final Executor flaky = command -> {
            if (calls.incrementAndGet() == 2) {
                throw new RejectedExecutionException("busy");
            }
            submitted.add(command);
        };
        final SerialLane lane = new SerialLane(flaky);
        final List<String> ran = new ArrayList<>();

        lane.execute(() -> ran.add("first"));
        lane.execute(() -> ran.add("second"));
        assertThrows(RejectedExecutionException.class, () -> submitted.remove().run());
        assertEquals(List.of("first"), ran);

        lane.execute(() -> ran.add("third"));
        drain(submitted);

        assertEquals(List.of("first", "second", "third"), ran);
    }

    @Test
    void aLaneSubmitsNoExtraDrainTaskWhenIdle() {
        final Queue<Runnable> submitted = new ArrayDeque<>();
        final AtomicInteger submissions = new AtomicInteger();
        final Executor counted = command -> {
            submissions.incrementAndGet();
            submitted.add(command);
        };
        final SerialLane lane = new SerialLane(counted);
        final AtomicInteger ran = new AtomicInteger();

        lane.execute(ran::incrementAndGet);
        drain(submitted);

        assertEquals(1, ran.get());
        assertEquals(1, submissions.get());
    }

    @Test
    void aLaneRunsOnADirectExecutorEvenWhenWorkThrows() {
        final SerialLane lane = new SerialLane(Runnable::run);
        final List<String> ran = new ArrayList<>();

        assertThrows(
                IllegalStateException.class,
                () -> lane.execute(() -> {
                    ran.add("first");
                    throw new IllegalStateException("boom");
                }));
        lane.execute(() -> ran.add("second"));

        assertEquals(List.of("first", "second"), ran);
    }

    private static void drain(final Queue<Runnable> submitted) {
        while (!submitted.isEmpty()) {
            submitted.remove().run();
        }
    }
}
