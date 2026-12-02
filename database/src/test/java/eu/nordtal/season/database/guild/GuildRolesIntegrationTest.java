package eu.nordtal.season.database.guild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import java.util.List;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.Test;

/** The roles of the guild against PostgreSQL and the real migrations. */
class GuildRolesIntegrationTest {

    private static final String GUILD = "100000000000000001";

    private static final List<GuildRole> ROLES = List.of(
            new GuildRole("200000000000000001", "Admin", 0xE74C3C),
            new GuildRole("200000000000000002", "Donor", 0xF1C40F),
            new GuildRole("200000000000000003", "Access", 0x2ECC71));

    @Test
    void theBotReplacesTheListUnderItsOwnLoginAndStewardReadsItInTheGuildsOrder() {
        final TestDatabase database = TestDatabase.fresh();
        final GuildRoles bot = GuildRoles.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        bot.publish(GUILD, List.of(new GuildRole("200000000000000009", "Gone", 0)));
        bot.publish(GUILD, ROLES);

        final GuildRoles steward = GuildRoles.using(database.dataSourceAs(DatabaseRole.STEWARD));
        assertEquals(ROLES, steward.roles(GUILD).orElseThrow());
        assertTrue(steward.roles("100000000000000002").isEmpty());
    }

    @Test
    void anEmptyGuildIsAListAndNotNothing() {
        final TestDatabase database = TestDatabase.fresh();
        GuildRoles.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT)).publish(GUILD, List.of());

        assertEquals(
                List.of(),
                GuildRoles.using(database.dataSourceAs(DatabaseRole.STEWARD))
                        .roles(GUILD)
                        .orElseThrow());
    }

    @Test
    void stewardReadsTheListAndNeverWritesIt() {
        final GuildRoles steward = GuildRoles.using(TestDatabase.fresh().dataSourceAs(DatabaseRole.STEWARD));

        assertThrows(UnableToExecuteStatementException.class, () -> steward.publish(GUILD, ROLES));
    }
}
