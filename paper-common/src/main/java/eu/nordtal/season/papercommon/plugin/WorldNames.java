package eu.nordtal.season.papercommon.plugin;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Reads loaded world names directly on the primary thread or through the main-thread executor off-thread. */
final class WorldNames {

    /** How long an off-thread settings check waits for the main thread to list the worlds. */
    static final long WAIT_SECONDS = 5;

    private WorldNames() {}

    static Set<String> read(
            final BooleanSupplier isPrimaryThread, final Supplier<Set<String>> reader, final Executor mainThread) {
        return read(isPrimaryThread, reader, mainThread, WAIT_SECONDS);
    }

    static Set<String> read(
            final BooleanSupplier isPrimaryThread,
            final Supplier<Set<String>> reader,
            final Executor mainThread,
            final long waitSeconds) {
        if (isPrimaryThread.getAsBoolean()) {
            return reader.get();
        }
        final CompletableFuture<Set<String>> names = CompletableFuture.supplyAsync(reader, mainThread);
        try {
            return names.get(waitSeconds, TimeUnit.SECONDS);
        } catch (final ExecutionException | TimeoutException failed) {
            throw new IllegalStateException("the worlds could not be listed", failed);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
