package eu.nordtal.season.discordbot;

import eu.nordtal.season.common.time.Scheduler;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.JDA;
import org.jspecify.annotations.Nullable;

/** Startup cleanup and dynamic scheduling helpers for {@link AccessBot}. */
@Slf4j
final class BotLifecycle {

    private BotLifecycle() {}

    /** Closes every resource already opened when startup fails before the constructor finishes. */
    static void closeOnFailure(
            final @Nullable AutoCloseable signals,
            final AutoCloseable scheduler,
            final @Nullable JDA jda,
            final AutoCloseable database) {
        closeQuietly("signals", signals);
        closeQuietly("scheduler", scheduler);
        if (jda != null) {
            try {
                jda.shutdown();
            } catch (final RuntimeException failure) {
                log.warn("jda shutdown failed during startup cleanup", failure);
            }
        }
        closeQuietly("database", database);
    }

    private static void closeQuietly(final String name, final @Nullable AutoCloseable resource) {
        if (resource == null) {
            return;
        }
        try {
            resource.close();
        } catch (final Exception failure) {
            log.warn("startup cleanup failed: resource={}", name, failure);
        }
    }

    /** Runs {@code work} repeatedly, reading the next delay from {@code interval} after each run. */
    static void scheduleDynamic(final Scheduler scheduler, final Supplier<Duration> interval, final Runnable work) {
        final Runnable[] next = {null};
        next[0] = () -> {
            try {
                work.run();
            } finally {
                final var _ = scheduler.after(interval.get(), next[0]);
            }
        };
        final var _ = scheduler.after(interval.get(), next[0]);
    }
}
