package eu.nordtal.season.database.mode;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.Journal;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.mode.JdbiModeStateStore.Presence;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.mode.ModeStateStore.Stack;
import eu.nordtal.season.database.mode.ModeStateStore.Stored;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.StatementContext;
import org.jdbi.v3.core.transaction.TransactionIsolationLevel;
import org.jspecify.annotations.Nullable;

/** Removes a stack from a stored snapshot and keeps the accepted operation with its Journal entry. */
public final class InventoryRemovals {

    private static final String RECEIPTS = """
            SELECT r.*, e.actor_kind, e.actor_id
            FROM inventory_removal r JOIN journal_entry e ON e.id = r.entry
            """;

    private final Jdbi db;

    public InventoryRemovals(final DataSource source) {
        db = Jdbis.over(source);
    }

    public record Binding(PlayerId player, UUID revision) {}

    /** Binding, presence and slots as observed in the same database snapshot. */
    public record Observation(
            Binding binding, boolean present, @Nullable String server, List<Stored> states) {}

    public record Target(
            UUID operation,
            UUID binding,
            UUID revision,
            String server,
            Mode mode,
            Container container,
            int slot,
            String fingerprint) {}

    public record Receipt(
            UUID entry, DiscordId person, PlayerId player, Actor actor, Target target, Stack stack, Instant settled) {}

    public enum Refusal {
        CHANGED,
        HELD,
        FORBIDDEN
    }

    public sealed interface Result {
        record Confirmed(Receipt receipt) implements Result {}

        record Refused(Refusal reason) implements Result {}
    }

    public Optional<Observation> observe(final DiscordId person) {
        return db.inTransaction(
                TransactionIsolationLevel.REPEATABLE_READ,
                handle -> binding(handle, person).map(binding -> {
                    final Optional<Presence> present = JdbiModeStateStore.presence(handle, binding.player());
                    return new Observation(
                            binding,
                            present.isPresent(),
                            present.map(Presence::server).orElse(null),
                            JdbiModeStateStore.states(handle, binding.player()));
                }));
    }

    public List<Receipt> recent(final DiscordId person, final Instant since) {
        return db.withHandle(handle -> handle.createQuery(RECEIPTS
                        + "WHERE r.person = :person AND r.settled >= :since "
                        + "ORDER BY r.settled DESC, r.operation_key LIMIT 20")
                .bind("person", person)
                .bind("since", since.atOffset(ZoneOffset.UTC))
                .map(InventoryRemovals::receipt)
                .list());
    }

    public Optional<Receipt> entry(final UUID entry) {
        return db.withHandle(handle -> handle.createQuery(RECEIPTS + "WHERE r.entry = :entry")
                .bind("entry", entry)
                .map(InventoryRemovals::receipt)
                .findOne());
    }

    /** A replay can read the original receipt even after the slot or link has changed. */
    public Result remove(final DiscordId person, final Actor actor, final Target target) {
        return db.inTransaction(handle -> {
            if (actor.person() == null
                    || handle.createQuery("""
                            SELECT discord_id FROM discord_user WHERE discord_id = :actor AND admin FOR SHARE
                            """)
                            .bind("actor", actor.person())
                            .mapTo(String.class)
                            .findOne()
                            .isEmpty()) {
                return new Result.Refused(Refusal.FORBIDDEN);
            }
            handle.createQuery(
                            "SELECT pg_advisory_xact_lock(hashtextextended('inventory-removal:' || :key, 0)) IS NULL")
                    .bind("key", target.operation().toString())
                    .mapTo(Boolean.class)
                    .one();
            final Optional<Receipt> prior = handle.createQuery(RECEIPTS + "WHERE r.operation_key = :operation")
                    .bind("operation", target.operation())
                    .map(InventoryRemovals::receipt)
                    .findOne();
            if (prior.isPresent()) {
                final Receipt receipt = prior.get();
                return receipt.person().equals(person)
                                && receipt.actor().equals(actor)
                                && receipt.target().equals(target)
                        ? new Result.Confirmed(receipt)
                        : new Result.Refused(Refusal.CHANGED);
            }
            return removeStored(handle, person, actor, target);
        });
    }

    private static Result removeStored(
            final Handle handle, final DiscordId person, final Actor actor, final Target target) {
        final Optional<Binding> link = binding(handle, person);
        if (link.isEmpty() || !link.get().revision().equals(target.binding())) {
            return new Result.Refused(Refusal.CHANGED);
        }
        final PlayerId player = link.get().player();
        JdbiModeStateStore.lockPlayer(handle, player);
        final boolean bound = handle.createQuery("SELECT lock_inventory_binding(:person)")
                .bind("person", person)
                .mapTo(UUID.class)
                .findOne()
                .filter(target.binding()::equals)
                .isPresent();
        if (!bound) {
            return new Result.Refused(Refusal.CHANGED);
        }
        if (JdbiModeStateStore.presence(handle, player).isPresent()
                || handle.createQuery("""
                        SELECT EXISTS (SELECT 1 FROM game_mode_state WHERE player_uuid = :player AND status = 'HELD')
                        """)
                        .bind("player", player)
                        .mapTo(Boolean.class)
                        .one()) {
            return new Result.Refused(Refusal.HELD);
        }
        final Optional<UUID> revision = handle.createQuery("""
                        SELECT inventory_revision FROM game_mode_state
                        WHERE server = :server AND player_uuid = :player AND mode = :mode FOR UPDATE
                        """)
                .bind("server", target.server())
                .bind("player", player)
                .bind("mode", target.mode().name())
                .mapTo(UUID.class)
                .findOne();
        if (revision.isEmpty() || !revision.get().equals(target.revision())) {
            return new Result.Refused(Refusal.CHANGED);
        }
        return deleteStack(handle, player, target)
                .<Result>map(stack -> new Result.Confirmed(confirm(handle, person, actor, target, player, stack)))
                .orElseGet(() -> new Result.Refused(Refusal.CHANGED));
    }

    private static Optional<Stack> deleteStack(final Handle handle, final PlayerId player, final Target target) {
        return handle.createQuery("""
                        DELETE FROM game_mode_state_item
                        WHERE server = :server AND player_uuid = :player AND mode = :mode
                          AND container = :container AND slot = :slot AND encode(sha256(data), 'hex') = :fingerprint
                        RETURNING item, amount, data
                        """)
                .bind("server", target.server())
                .bind("player", player)
                .bind("mode", target.mode().name())
                .bind("container", target.container().name())
                .bind("slot", target.slot())
                .bind("fingerprint", target.fingerprint())
                .map((row, context) -> new Stack(
                        target.container(),
                        target.slot(),
                        row.getString("item"),
                        row.getInt("amount"),
                        row.getBytes("data")))
                .findOne();
    }

    private static Receipt confirm(
            final Handle handle,
            final DiscordId person,
            final Actor actor,
            final Target target,
            final PlayerId player,
            final Stack stack) {
        JdbiModeStateStore.touch(handle, target.server(), player, target.mode());
        final UUID entry = Journal.write(handle, new AuditLine(JournalAction.REMOVE_STACK, actor, person, null, null));
        final Instant settled = handle.createQuery("""
                        INSERT INTO inventory_removal (operation_key, entry, person, player, binding, revision,
                            server, mode, container, slot, item, amount, stack)
                        VALUES (:operation, :entry, :person, :player, :binding, :revision,
                            :server, :mode, :container, :slot, :item, :amount, :stack)
                        RETURNING settled
                        """)
                .bind("operation", target.operation())
                .bind("entry", entry)
                .bind("person", person)
                .bind("player", player)
                .bind("binding", target.binding())
                .bind("revision", target.revision())
                .bind("server", target.server())
                .bind("mode", target.mode().name())
                .bind("container", target.container().name())
                .bind("slot", target.slot())
                .bind("item", stack.item())
                .bind("amount", stack.amount())
                .bind("stack", stack.data())
                .mapTo(Instant.class)
                .one();
        return new Receipt(entry, person, player, actor, target, stack, settled);
    }

    private static Optional<Binding> binding(final Handle handle, final DiscordId person) {
        return handle.createQuery("SELECT mc_uuid, inventory_binding FROM account_link WHERE discord_id = :person")
                .bind("person", person)
                .map((row, context) -> new Binding(
                        PlayerId.of(row.getObject("mc_uuid", UUID.class)),
                        row.getObject("inventory_binding", UUID.class)))
                .findOne();
    }

    public static String fingerprint(final byte[] stack) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stack));
        } catch (final NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private static Receipt receipt(final ResultSet row, final StatementContext context) throws SQLException {
        final byte[] bytes = row.getBytes("stack");
        final Target target = new Target(
                row.getObject("operation_key", UUID.class),
                row.getObject("binding", UUID.class),
                row.getObject("revision", UUID.class),
                row.getString("server"),
                Mode.valueOf(row.getString("mode")),
                Container.valueOf(row.getString("container")),
                row.getInt("slot"),
                fingerprint(bytes));
        return new Receipt(
                row.getObject("entry", UUID.class),
                DiscordId.of(row.getString("person")),
                PlayerId.of(row.getObject("player", UUID.class)),
                Actor.of(row.getString("actor_kind"), row.getString("actor_id")),
                target,
                new Stack(target.container(), target.slot(), row.getString("item"), row.getInt("amount"), bytes),
                Objects.requireNonNull(row.getTimestamp("settled")).toInstant());
    }
}
