package eu.nordtal.season.database.message;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.messages.AdminBlock;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.Test;

/** Stores admin building blocks and their versions against PostgreSQL and the real migrations. */
class AdminBlockStoreIntegrationTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("123456789012345678"));

    @Test
    void stewardSavesVersionsAndDeletesAdminBlocksAndServicesReadThem() {
        final TestDatabase database = TestDatabase.fresh();
        final AdminBlockStore steward = AdminBlockStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AdminBlockStore bot = AdminBlockStore.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final AdminBlock first = new AdminBlock(
                "snippets.try-again",
                "Try again",
                List.of(),
                Map.of("en", "Try again in a few minutes.", "de", "Versuche es in ein paar Minuten erneut."));
        final AdminBlock second = new AdminBlock(
                "snippets.try-again",
                "Try again later",
                List.of(new AdminBlock.Parameter("minutes", "number", "5")),
                Map.of("en", "Try again in {minutes} minutes.", "de", "Versuche es in {minutes} Minuten erneut."));

        steward.save(first, ADMIN);
        steward.save(second, Actor.STEWARD);
        assertEquals(List.of(second), bot.blocks());

        steward.remove("snippets.try-again", ADMIN);
        assertEquals(List.of(), bot.blocks());

        final List<AdminBlockStore.Version> versions = steward.versions("snippets.try-again");
        assertEquals(
                Arrays.asList(null, second, first),
                versions.stream().map(AdminBlockStore.Version::block).toList());
        assertEquals(
                List.of(ADMIN, Actor.STEWARD, ADMIN),
                versions.stream().map(AdminBlockStore.Version::actor).toList());
    }

    @Test
    void onlyStewardWritesOrReadsVersions() {
        final TestDatabase database = TestDatabase.fresh();
        final AdminBlockStore smp = AdminBlockStore.using(database.dataSourceAs(DatabaseRole.SMP));
        final AdminBlock block = new AdminBlock("snippets.note", "Note", List.of(), Map.of("en", "Hi"));
        assertThrows(UnableToExecuteStatementException.class, () -> smp.save(block, ADMIN));
        assertThrows(UnableToExecuteStatementException.class, () -> smp.versions("snippets.note"));
    }

    @Test
    void savingAnAdminBlockSignalsMessagesChannel() throws SQLException {
        final TestDatabase database = TestDatabase.fresh();
        try (Connection listener = database.dataSource().getConnection();
                Statement statement = listener.createStatement()) {
            statement.execute("LISTEN nordtal_messages");
            AdminBlockStore.using(database.dataSourceAs(DatabaseRole.STEWARD))
                    .save(new AdminBlock("snippets.note", "Note", List.of(), Map.of("en", "Hi")), ADMIN);
            final org.postgresql.PGNotification[] notes =
                    listener.unwrap(org.postgresql.PGConnection.class).getNotifications(5000);
            assertEquals("snippets", notes[0].getParameter());
        }
    }
}
