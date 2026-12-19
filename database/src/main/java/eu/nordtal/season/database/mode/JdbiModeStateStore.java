package eu.nordtal.season.database.mode;

import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.online.OnlineRoster;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.PreparedBatch;
import org.jdbi.v3.core.transaction.TransactionIsolationLevel;
import org.jspecify.annotations.Nullable;

/** Implements {@link ModeStateStore} with JDBI. */
final class JdbiModeStateStore implements ModeStateStore {

    private static final State EMPTY = new State(0, 0f, List.of());

    private final Jdbi jdbi;

    JdbiModeStateStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Optional<State> swap(
            final String server, final PlayerId player, final Mode left, final State leaving, final Mode entered) {
        return jdbi.inTransaction(handle -> {
            lockPlayer(handle, player);
            store(handle, server, player, left, leaving, Status.STORED);
            final Optional<State> back = read(handle, server, player, entered, true);
            // The empty state of a mode never left is the server's too, so Steward shows it as held.
            handle.createUpdate("""
                            INSERT INTO game_mode_state (server, player_uuid, mode, level, experience, saved, status)
                            VALUES (:server, :player, :mode, 0, 0, now(), 'HELD')
                            ON CONFLICT (server, player_uuid, mode) DO UPDATE SET status = 'HELD'""")
                    .bind("server", server)
                    .bind("player", player)
                    .bind("mode", entered.name())
                    .execute();
            return back;
        });
    }

    @Override
    public void leave(final String server, final PlayerId player, final Mode held, final State state) {
        jdbi.useTransaction(handle -> {
            lockPlayer(handle, player);
            handle.createUpdate("""
                            UPDATE game_mode_state SET status = 'STORED'
                            WHERE server = :server AND player_uuid = :player AND mode <> :mode
                              AND status <> 'STORED'""")
                    .bind("server", server)
                    .bind("player", player)
                    .bind("mode", held.name())
                    .execute();
            store(handle, server, player, held, state, Status.AWAY);
        });
    }

    @Override
    public Optional<Held> arrive(final String server, final PlayerId player) {
        return jdbi.inTransaction(handle -> {
            lockPlayer(handle, player);
            return handle.createQuery("""
                        UPDATE game_mode_state SET status = 'HELD'
                        WHERE server = :server AND player_uuid = :player AND status = 'AWAY'
                        RETURNING mode""")
                    .bind("server", server)
                    .bind("player", player)
                    .mapTo(String.class)
                    .findOne()
                    .map(Mode::valueOf)
                    .map(mode -> new Held(
                            mode, read(handle, server, player, mode, false).orElseThrow()));
        });
    }

    @Override
    public boolean release(final String server, final PlayerId player) {
        return jdbi.inTransaction(handle -> {
            lockPlayer(handle, player);
            return handle.createUpdate("""
                            UPDATE game_mode_state SET status = 'AWAY'
                            WHERE server = :server AND player_uuid = :player AND status = 'HELD'""")
                            .bind("server", server)
                            .bind("player", player)
                            .execute()
                    > 0;
        });
    }

    @Override
    public Optional<Captured> capture(final String server, final PlayerId player, final Mode held, final State state) {
        return copy(server, player, held, state, true);
    }

    @Override
    public boolean copy(final String server, final PlayerId player, final Mode held, final State state) {
        return copy(server, player, held, state, false).isPresent();
    }

    private Optional<Captured> copy(
            final String server, final PlayerId player, final Mode held, final State state, final boolean refresh) {
        return jdbi.inTransaction(handle -> {
            lockPlayer(handle, player);
            if (refresh
                    && presence(handle, player)
                            .map(Presence::server)
                            .filter(server::equals)
                            .isEmpty()) {
                return Optional.empty();
            }
            final boolean holds = handle.createQuery("""
                            SELECT status FROM game_mode_state
                            WHERE server = :server AND player_uuid = :player AND mode = :mode AND status = 'HELD'
                            FOR UPDATE""")
                    .bind("server", server)
                    .bind("player", player)
                    .bind("mode", held.name())
                    .mapTo(String.class)
                    .findOne()
                    .isPresent();
            if (!holds && !(refresh && firstCapture(handle, server, player))) {
                return Optional.empty();
            }
            store(handle, server, player, held, state, Status.HELD);
            return handle.createQuery("""
                            SELECT inventory_revision, saved FROM game_mode_state
                            WHERE server = :server AND player_uuid = :player AND mode = :mode
                            """)
                    .bind("server", server)
                    .bind("player", player)
                    .bind("mode", held.name())
                    .map((row, context) -> new Captured(
                            held,
                            row.getObject("inventory_revision", UUID.class),
                            row.getTimestamp("saved").toInstant()))
                    .findOne();
        });
    }

    record Presence(@Nullable String server) {}

    static Optional<Presence> presence(final Handle handle, final PlayerId player) {
        return handle.createQuery("""
                        SELECT subject FROM online_player
                        WHERE mc_uuid = :player AND updated >= statement_timestamp() - make_interval(secs => :fresh)
                        """)
                .bind("player", player)
                .bind("fresh", OnlineRoster.STALE_AFTER.toSeconds())
                .map((row, context) -> new Presence(row.getString("subject")))
                .findOne();
    }

    /** A player who has never had a snapshot here can still be inspected via the observed holder. */
    private static boolean firstCapture(final Handle handle, final String server, final PlayerId player) {
        return handle.createQuery("""
                        SELECT NOT EXISTS (
                            SELECT 1 FROM game_mode_state
                            WHERE player_uuid = :player AND (server = :server OR status = 'HELD')
                        )
                        """)
                .bind("player", player)
                .bind("server", server)
                .mapTo(Boolean.class)
                .one();
    }

    @Override
    public List<Stored> states(final PlayerId player) {
        return jdbi.inTransaction(TransactionIsolationLevel.REPEATABLE_READ, handle -> states(handle, player));
    }

    static List<Stored> states(final Handle handle, final PlayerId player) {
        return handle
                .createQuery("""
                        SELECT server, mode, status, saved, inventory_revision FROM game_mode_state
                        WHERE player_uuid = :player ORDER BY server, mode""")
                .bind("player", player)
                .map((row, context) -> new Stored(
                        row.getString("server"),
                        Mode.valueOf(row.getString("mode")),
                        Status.valueOf(row.getString("status")),
                        EMPTY,
                        row.getTimestamp("saved").toInstant(),
                        row.getObject("inventory_revision", UUID.class)))
                .list()
                .stream()
                .map(row -> new Stored(
                        row.server(),
                        row.mode(),
                        row.status(),
                        read(handle, row.server(), player, row.mode(), false).orElseThrow(),
                        row.saved(),
                        row.revision()))
                .toList();
    }

    @Override
    public Set<Integer> edit(
            final String server,
            final PlayerId player,
            final Mode mode,
            final Container container,
            final List<SlotChange> changes) {
        return jdbi.inTransaction(handle -> {
            lockPlayer(handle, player);
            final Set<Integer> refused = new TreeSet<>();
            final Optional<Status> status = lock(handle, server, player, mode);
            if (status.isEmpty() || status.get() == Status.HELD) {
                changes.forEach(change -> refused.add(change.slot()));
                return Collections.unmodifiableSet(refused);
            }
            changes.stream()
                    .filter(change -> !holds(handle, server, player, mode, container, change))
                    .forEach(change -> refused.add(change.slot()));
            if (!refused.isEmpty()) {
                return Collections.unmodifiableSet(refused);
            }
            for (final SlotChange change : changes) {
                handle.createUpdate("""
                                DELETE FROM game_mode_state_item
                                WHERE server = :server AND player_uuid = :player AND mode = :mode
                                  AND container = :container AND slot = :slot""")
                        .bind("server", server)
                        .bind("player", player)
                        .bind("mode", mode.name())
                        .bind("container", container.name())
                        .bind("slot", change.slot())
                        .execute();
                final Stack after = change.after();
                if (after != null) {
                    handle.createUpdate("""
                                    INSERT INTO game_mode_state_item
                                        (server, player_uuid, mode, container, slot, item, amount, data)
                                    VALUES (:server, :player, :mode, :container, :slot, :item, :amount, :data)""")
                            .bind("server", server)
                            .bind("player", player)
                            .bind("mode", mode.name())
                            .bind("container", container.name())
                            .bind("slot", change.slot())
                            .bind("item", after.item())
                            .bind("amount", after.amount())
                            .bind("data", after.data())
                            .execute();
                }
            }
            if (!changes.isEmpty()) {
                touch(handle, server, player, mode);
            }
            return Set.of();
        });
    }

    /** Returns whether a slot still holds the stack the admin was shown before {@code change}. */
    private static boolean holds(
            final Handle handle,
            final String server,
            final PlayerId player,
            final Mode mode,
            final Container container,
            final SlotChange change) {
        final Optional<byte[]> now = handle.createQuery("""
                        SELECT data FROM game_mode_state_item
                        WHERE server = :server AND player_uuid = :player AND mode = :mode
                          AND container = :container AND slot = :slot""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .bind("container", container.name())
                .bind("slot", change.slot())
                .mapTo(byte[].class)
                .findOne();
        final Stack before = change.before();
        return before == null ? now.isEmpty() : now.isPresent() && Arrays.equals(now.get(), before.data());
    }

    /** Locks a state, so a server's switch or arrival waits for Steward's change, and the change for theirs. */
    private static Optional<Status> lock(
            final Handle handle, final String server, final PlayerId player, final Mode mode) {
        return handle.createQuery("""
                        SELECT status FROM game_mode_state
                        WHERE server = :server AND player_uuid = :player AND mode = :mode FOR UPDATE""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .mapTo(String.class)
                .findOne()
                .map(Status::valueOf);
    }

    static void lockPlayer(final Handle handle, final PlayerId player) {
        handle.createQuery("SELECT lock_inventory_player(:player) IS NULL")
                .bind("player", player)
                .mapTo(Boolean.class)
                .one();
    }

    static void touch(final Handle handle, final String server, final PlayerId player, final Mode mode) {
        handle.createUpdate("""
                        UPDATE game_mode_state SET saved = now()
                        WHERE server = :server AND player_uuid = :player AND mode = :mode""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .execute();
    }

    private static void store(
            final Handle handle,
            final String server,
            final PlayerId player,
            final Mode mode,
            final State state,
            final Status status) {
        handle.createUpdate("""
                        INSERT INTO game_mode_state (server, player_uuid, mode, level, experience, saved, status)
                        VALUES (:server, :player, :mode, :level, :experience, now(), :status)
                        ON CONFLICT (server, player_uuid, mode) DO UPDATE
                            SET level = excluded.level, experience = excluded.experience, saved = excluded.saved,
                                status = excluded.status""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .bind("level", state.level())
                .bind("experience", state.experience())
                .bind("status", status.name())
                .execute();
        handle.createUpdate("""
                        DELETE FROM game_mode_state_item
                        WHERE server = :server AND player_uuid = :player AND mode = :mode""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .execute();
        if (state.stacks().isEmpty()) {
            return;
        }
        final PreparedBatch insert = handle.prepareBatch("""
                INSERT INTO game_mode_state_item (server, player_uuid, mode, container, slot, item, amount, data)
                VALUES (:server, :player, :mode, :container, :slot, :item, :amount, :data)""");
        for (final Stack stack : state.stacks()) {
            insert.bind("server", server)
                    .bind("player", player)
                    .bind("mode", mode.name())
                    .bind("container", stack.container().name())
                    .bind("slot", stack.slot())
                    .bind("item", stack.item())
                    .bind("amount", stack.amount())
                    .bind("data", stack.data())
                    .add();
        }
        insert.execute();
    }

    private static Optional<State> read(
            final Handle handle, final String server, final PlayerId player, final Mode mode, final boolean lock) {
        final Optional<State> stored = handle.createQuery("""
                        SELECT level, experience FROM game_mode_state
                        WHERE server = :server AND player_uuid = :player AND mode = :mode""" + (lock ? " FOR UPDATE" : ""))
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .map((rows, context) -> new State(rows.getInt("level"), rows.getFloat("experience"), List.of()))
                .findOne();
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        final List<Stack> stacks = handle.createQuery("""
                        SELECT container, slot, item, amount, data FROM game_mode_state_item
                        WHERE server = :server AND player_uuid = :player AND mode = :mode
                        ORDER BY container, slot""")
                .bind("server", server)
                .bind("player", player)
                .bind("mode", mode.name())
                .map((rows, context) -> new Stack(
                        Container.valueOf(rows.getString("container")),
                        rows.getInt("slot"),
                        rows.getString("item"),
                        rows.getInt("amount"),
                        rows.getBytes("data")))
                .list();
        return Optional.of(new State(stored.get().level(), stored.get().experience(), stacks));
    }
}
