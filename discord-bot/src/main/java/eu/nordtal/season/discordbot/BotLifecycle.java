package eu.nordtal.season.discordbot;

import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.JDA;
import org.jspecify.annotations.Nullable;

/** Resource shutdown helper shared by {@link AccessBot} startup cleanup and {@link AccessBot#close()}. */
@Slf4j
final class BotLifecycle {

    private BotLifecycle() {}

    /** Closes every opened resource in shutdown order without letting one failure skip the rest. */
    static void closeResources(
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
                log.warn("jda shutdown failed", failure);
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
            log.warn("resource close failed: resource={}", name, failure);
        }
    }
}
