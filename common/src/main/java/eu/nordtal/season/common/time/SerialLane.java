package eu.nordtal.season.common.time;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/** {@link Scheduler#serial()}: runs one task at a time on {@code threads}. */
public final class SerialLane implements Executor {

    private final Executor threads;
    private final Queue<Runnable> waiting = new ArrayDeque<>();
    private boolean running;

    public SerialLane(final Executor threads) {
        this.threads = Objects.requireNonNull(threads, "threads");
    }

    @Override
    public void execute(final Runnable work) {
        Objects.requireNonNull(work, "work");
        final boolean start;
        synchronized (this) {
            waiting.add(work);
            if (!running) {
                running = true;
                start = true;
            } else {
                start = false;
            }
        }
        if (start) {
            schedule(work);
        }
    }

    private void schedule(final @Nullable Runnable rejectedWork) {
        final AtomicBoolean entered = new AtomicBoolean();
        try {
            threads.execute(() -> {
                entered.set(true);
                runNext();
            });
        } catch (final Throwable failed) {
            if (!entered.get()) {
                synchronized (this) {
                    if (rejectedWork != null) {
                        waiting.remove(rejectedWork);
                    }
                    running = false;
                }
            }
            throw failed;
        }
    }

    private void runNext() {
        final Runnable next;
        synchronized (this) {
            next = waiting.poll();
            if (next == null) {
                running = false;
                return;
            }
        }
        boolean more = false;
        try {
            next.run();
        } finally {
            synchronized (this) {
                if (waiting.isEmpty()) {
                    running = false;
                } else {
                    more = true;
                }
            }
            if (more) {
                schedule(null);
            }
        }
    }
}
