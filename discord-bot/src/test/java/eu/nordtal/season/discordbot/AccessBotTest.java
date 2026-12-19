package eu.nordtal.season.discordbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.Scheduler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.dv8tion.jda.api.JDA;
import org.junit.jupiter.api.Test;

class AccessBotTest {

    @Test
    void closeOnFailureClosesEveryOpenedResourceEvenWhenOneThrows() {
        final AtomicBoolean signalsClosed = new AtomicBoolean();
        final AtomicBoolean schedulerClosed = new AtomicBoolean();
        final AtomicBoolean jdaShutdown = new AtomicBoolean();
        final AtomicBoolean databaseClosed = new AtomicBoolean();

        final JDA jda =
                (JDA) Proxy.newProxyInstance(JDA.class.getClassLoader(), new Class<?>[] {JDA.class}, (_, method, _) -> {
                    if ("shutdown".equals(method.getName())) {
                        jdaShutdown.set(true);
                        throw new IllegalStateException("jda failure");
                    }
                    throw new UnsupportedOperationException("JDA." + method.getName());
                });

        BotLifecycle.closeResources(
                () -> {
                    signalsClosed.set(true);
                    throw new IllegalStateException("signals failure");
                },
                () -> schedulerClosed.set(true),
                jda,
                () -> databaseClosed.set(true));

        assertTrue(signalsClosed.get());
        assertTrue(schedulerClosed.get());
        assertTrue(jdaShutdown.get());
        assertTrue(databaseClosed.get());
    }

    @Test
    void scheduleDynamicReadsTheUpdatedIntervalAfterEachRun() {
        final List<Duration> delays = new ArrayList<>();
        final AtomicReference<Runnable> nextTask = new AtomicReference<>();
        final Scheduler scheduler = new Scheduler() {
            @Override
            public void execute(final Runnable work) {
                work.run();
            }

            @Override
            public Task after(final Duration delay, final Runnable work) {
                delays.add(delay);
                nextTask.set(work);
                return () -> {};
            }
        };
        final AtomicReference<Duration> interval = new AtomicReference<>(Duration.ofMinutes(5));
        final AtomicInteger runs = new AtomicInteger();

        final Scheduler.Task task = scheduler.every(interval::get, runs::incrementAndGet);
        assertEquals(1, delays.size());
        assertTrue(delays.getFirst().toMillis() <= Duration.ofMinutes(5).toMillis());

        interval.set(Duration.ofMinutes(15));
        nextTask.get().run();

        assertEquals(1, runs.get());
        assertEquals(2, delays.size());
        assertTrue(delays.getLast().toMinutes() >= 14, "next delay uses the updated 15-minute interval");
        task.cancel();
    }
}
