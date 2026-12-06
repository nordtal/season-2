package eu.nordtal.season.papercommon.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** World name lookups must not deadlock when called on Paper's primary thread during plugin startup. */
class WorldNamesTest {

    @Test
    void primaryThreadReadsDirectlyWithoutWaitingOnMainThreadQueue() {
        final Executor neverRuns = task -> {};
        final Set<String> loaded = WorldNames.read(() -> true, () -> Set.of("nordtal", "world_nether"), neverRuns, 1);
        assertEquals(Set.of("nordtal", "world_nether"), loaded);
    }

    @Test
    void offThreadDispatchesThroughMainThreadExecutor() {
        final AtomicBoolean dispatched = new AtomicBoolean(false);
        final Executor mainThread = task -> {
            dispatched.set(true);
            task.run();
        };
        final Set<String> loaded = WorldNames.read(() -> false, () -> Set.of("nordtal"), mainThread, 1);
        assertTrue(dispatched.get());
        assertEquals(Set.of("nordtal"), loaded);
    }

    @Test
    void offThreadTimeoutReportsUnlistedWorlds() {
        final Executor neverRuns = task -> {};
        final IllegalStateException error = assertThrows(
                IllegalStateException.class, () -> WorldNames.read(() -> false, () -> Set.of("nordtal"), neverRuns, 0));
        assertEquals("the worlds could not be listed", error.getMessage());
    }
}
