package eu.nordtal.season.database.guild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import java.time.Instant;
import java.util.List;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.Test;

/** The roles of the guild against PostgreSQL and the real migrations. */
class GuildRolesIntegrationTest {

    private static final String GUILD = "100000000000000001";

    private static final List<GuildRole> ROLES = List.of(
            new GuildRole("200000000000000001", "Admin", 0xE74C3C, true),
            new GuildRole("200000000000000002", "Donor", 0xF1C40F, false),
            new GuildRole("200000000000000003", "Access", 0x2ECC71, true));

    @Test
    void theBotReplacesTheListUnderItsOwnLoginAndStewardReadsItInTheGuildsOrder() {
        final TestDatabase database = TestDatabase.fresh();
        final GuildRoles bot = GuildRoles.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        bot.publish(GUILD, List.of(new GuildRole("200000000000000009", "Gone", 0, false)));
        final GuildRoles steward = GuildRoles.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Instant before = steward.catalogue(GUILD).orElseThrow().published();
        bot.publish(GUILD, ROLES);

        final GuildRoles.Catalogue catalogue = steward.catalogue(GUILD).orElseThrow();
        assertEquals(ROLES, catalogue.roles());
        assertFalse(catalogue.published().isBefore(before));
        assertTrue(steward.catalogue("100000000000000002").isEmpty());
    }

    @Test
    void anEmptyGuildIsAListAndNotNothing() {
        final TestDatabase database = TestDatabase.fresh();
        GuildRoles.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT)).publish(GUILD, List.of());

        assertEquals(
                List.of(),
                GuildRoles.using(database.dataSourceAs(DatabaseRole.STEWARD))
                        .catalogue(GUILD)
                        .orElseThrow()
                        .roles());
    }

    @Test
    void stewardReadsTheListAndNeverWritesIt() {
        final GuildRoles steward = GuildRoles.using(TestDatabase.fresh().dataSourceAs(DatabaseRole.STEWARD));

        assertThrows(UnableToExecuteStatementException.class, () -> steward.publish(GUILD, ROLES));
    }
}
