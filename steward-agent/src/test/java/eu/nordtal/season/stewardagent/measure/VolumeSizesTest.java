package eu.nordtal.season.stewardagent.measure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The real {@code du}, interrupt cleanup, TTL caching and single-flight coalescing. */
class VolumeSizesTest {

    @TempDir
    Path root;

    @Test
    void theRealDuCountsWhatIsOnTheDisk() throws IOException {
        Files.write(root.resolve("world.dat"), new byte[256 * 1024]);
        final long bytes = VolumeSizes.du(root).orElseThrow();
        assertTrue(bytes >= 256 * 1024, "du said " + bytes);
    }

    @Test
    void interruptingAwaitDuDestroysTheSubprocessAndRestoresInterruptFlag() throws Exception {
        final Process sleeper = new ProcessBuilder("sleep", "60")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean interruptedAfter = new AtomicBoolean();
        final Thread worker = new Thread(() -> {
            started.countDown();
            final OptionalLong result = VolumeSizes.awaitDu(sleeper, root, Duration.ofSeconds(30));
            assertTrue(result.isEmpty());
            interruptedAfter.set(Thread.currentThread().isInterrupted());
        });
        try {
            worker.start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            Thread.sleep(100);
            worker.interrupt();
            worker.join(5_000);
            assertTrue(interruptedAfter.get(), "interrupt status must be restored");
            assertTrue(sleeper.waitFor(5, TimeUnit.SECONDS), "child process must be destroyed on interrupt");
        } finally {
            sleeper.destroyForcibly();
        }
    }

    @Test
    void measureCachesWithinTtlAndCoalescesConcurrentRequestsForTheSameService() throws Exception {
        final AtomicLong clockNanos = new AtomicLong(1_000_000_000L);
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final VolumeSizes sizes = new VolumeSizes(
                root,
                path -> {
                    final int call = calls.incrementAndGet();
                    if (call == 1) {
                        entered.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (final InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return OptionalLong.of(4096L * call);
                },
                clockNanos::get,
                Duration.ofSeconds(30));

        final ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            final List<Future<OptionalLong>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> sizes.measure("smp", root)));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            futures.add(pool.submit(() -> sizes.measure("smp", root)));
            futures.add(pool.submit(() -> sizes.measure("smp", root)));
            release.countDown();
            for (final Future<OptionalLong> future : futures) {
                assertEquals(OptionalLong.of(4096L), future.get(5, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, calls.get(), "concurrent callers must coalesce into one measurement");

        // Still cached inside TTL.
        clockNanos.addAndGet(Duration.ofSeconds(10).toNanos());
        assertEquals(OptionalLong.of(4096L), sizes.measure("smp", root));
        assertEquals(1, calls.get());

        // Expired after TTL triggers a fresh measurement.
        clockNanos.addAndGet(Duration.ofSeconds(25).toNanos());
        assertEquals(OptionalLong.of(8192L), sizes.measure("smp", root));
        assertEquals(2, calls.get());
    }
}
