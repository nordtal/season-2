package eu.nordtal.season.database.message;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.Messages;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import javax.sql.DataSource;

/**
 * Stores message overrides network-wide, one row per bundle, key, language and variant.
 *
 * Every process reads the rows of its bundles. Steward writes them and signals the bundle.
 */
public interface MessageOverrideStore {

    /** Returns a store that borrows {@code dataSource}. */
    static MessageOverrideStore using(final DataSource dataSource) {
        return new JdbiMessageOverrideStore(dataSource);
    }

    /**
     * Layers the stored overrides over {@code messages} on connect and on every change.
     *
     * Call it before {@link SignalHub#start}. The first read runs on the hub's thread.
     */
    default void follow(final Messages messages, final SignalHub hub) {
        hub.watch(
                Channel.MESSAGES,
                "the message overrides",
                null,
                () -> overrides(messages.bundles()),
                messages::override);
    }

    List<MessageOverride> overrides(Collection<String> bundles);

    /** Returns the packaged texts that each override replaced, by {@code bundle/key/language}. */
    Map<String, List<String>> originals(Collection<String> bundles);

    /**
     * Replaces the texts of one key in one language and signals the bundle.
     *
     * @param texts the variants in order. Empty removes the override
     * @param original the packaged texts it replaces, in order
     */
    void change(String bundle, String key, String language, List<String> texts, List<String> original, Actor actor);

    /**
     * Applies every change in one transaction, recording a version per entry and signaling each distinct bundle once.
     * Returns {@code false} without writing when {@code expected} rejects the currently stored rows for those bundles.
     */
    default boolean changeAll(
            final List<Change> changes, final Actor actor, final Predicate<List<MessageOverride>> expected) {
        final List<String> bundles =
                changes.stream().map(Change::bundle).distinct().toList();
        if (!expected.test(overrides(bundles))) {
            return false;
        }
        for (final Change item : changes) {
            change(item.bundle(), item.key(), item.language(), item.texts(), item.original(), actor);
        }
        return true;
    }

    /** Returns every saved version of one key in one language, newest first. */
    default List<Version> versions(final String bundle, final String key, final String language) {
        return List.of();
    }

    /** One key-language override change inside a transactional batch save. */
    record Change(String bundle, String key, String language, List<String> texts, List<String> original) {

        public Change {
            texts = List.copyOf(texts);
            original = List.copyOf(original);
        }
    }

    /**
     * One saved version of a message override.
     *
     * @param texts the variants saved, or empty when this version reset the key to packaged
     */
    record Version(
            long id, String bundle, String key, String language, List<String> texts, Actor actor, Instant saved) {

        public Version {
            texts = List.copyOf(texts);
        }
    }
}
