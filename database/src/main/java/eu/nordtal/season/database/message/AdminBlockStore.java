package eu.nordtal.season.database.message;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/**
 * Stores admin-defined plain-text building blocks network-wide, with version history.
 * Every service reads the live blocks and Steward writes and versions them.
 */
public interface AdminBlockStore {

    /** Returns a store that borrows {@code dataSource}. */
    static AdminBlockStore using(final DataSource dataSource) {
        return new JdbiAdminBlockStore(dataSource);
    }

    /** Passes the stored admin blocks to {@code messages} on connect and on every change. */
    default void follow(final Messages messages, final SignalHub hub) {
        hub.watch(Channel.MESSAGES, "the admin building blocks", null, this::blocks, messages::adminBlocks);
    }

    /** Returns every live admin building block, ordered by key. */
    List<AdminBlock> blocks();

    /** Returns the live admin building block for {@code key}, if present. */
    Optional<AdminBlock> block(String key);

    /** Creates or replaces {@code block}, records a version snapshot and signals {@link Channel#MESSAGES}. */
    void save(AdminBlock block, Actor actor);

    /** Deletes {@code key}, records a deletion version and signals {@link Channel#MESSAGES}. */
    void remove(String key, Actor actor);

    /** Returns the latest version id of each block, including removals. */
    Map<String, Long> revisions();

    /** Returns every version of {@code key}, newest first. */
    List<Version> versions(String key);

    /**
     * One saved state of an admin building block.
     *
     * @param block the block saved, or {@code null} when this version deleted it
     */
    record Version(long id, @Nullable AdminBlock block, Actor actor, Instant saved) {}
}
