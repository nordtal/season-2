package eu.nordtal.season.stewardagent;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.stewardagent.run.Runner;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Checks that a handed-over one-shot constructs its pack builder lazily and never throws from it. */
class OneShotPreMigrationTest {

    @Test
    void lazyPackConstructsItsBuilderOnlyWhenBuildRuns() {
        final AtomicBoolean constructed = new AtomicBoolean();
        final AtomicBoolean built = new AtomicBoolean();
        final Runner.PackBuild deferred = StewardAgent.lazyPack(() -> {
            constructed.set(true);
            return runId -> built.set(true);
        });

        assertFalse(constructed.get());
        assertFalse(built.get());

        deferred.build(1L);

        assertTrue(constructed.get());
        assertTrue(built.get());
    }

    @Test
    void lazyPackSwallowsBuilderFailuresSoStoppedServersStillRestart() {
        final Runner.PackBuild failing = StewardAgent.lazyPack(() -> {
            throw new IllegalStateException("database unavailable");
        });

        assertDoesNotThrow(() -> failing.build(1L));
    }
}
