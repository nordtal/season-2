package eu.nordtal.season.database.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.TestDatabase;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Exercises batch identity lookup and search on {@link AccessReader} against the real migrations. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccessDirectoryLookupIntegrationTest {

    private static final DiscordId ALICE = DiscordId.of("100000000000000001");
    private static final DiscordId BOB = DiscordId.of("100000000000000002");
    private static final DiscordId CAROL = DiscordId.of("100000000000000003");
    private static final DiscordId UNKNOWN = DiscordId.of("100000000000000099");

    private static final UUID ALICE_MC = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB_MC = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID UNKNOWN_MC = UUID.fromString("99999999-9999-9999-9999-999999999999");

    private static DataSource dataSource;

    private AccessDirectory directory;

    @BeforeAll
    static void startDatabase() {
        dataSource = TestDatabase.fresh().dataSource();
    }

    @BeforeEach
    void freshDirectory() {
        execute("TRUNCATE TABLE online_player, player_name, account_link, discord_user CASCADE");
        directory = JdbiAccessDirectory.borrowing(dataSource, Clock.systemUTC());
    }

    @Test
    void emptyLookupReturnsEmptyWithoutError() {
        assertTrue(directory.lookupIdentities(List.of(), List.of()).isEmpty());
    }

    @Test
    void batchLookupResolvesDiscordIdsMinecraftUuidsAndMixedSets() {
        directory.ensureUser(ALICE);
        directory.setDiscordProfile(ALICE, "alice_u", "Alice", "https://cdn.example/alice.png");
        directory.link(ALICE, ALICE_MC);
        directory.setMinecraftName(ALICE_MC, "AliceMC");

        directory.ensureUser(BOB);
        directory.setDiscordProfile(BOB, "bob_u", "Bob", "https://cdn.example/bob.png");
        directory.link(BOB, BOB_MC);
        execute("INSERT INTO online_player (mc_uuid, mc_name, subject, updated)" + " VALUES ('" + BOB_MC
                + "', 'BobOnline', 'smp', now())");

        directory.ensureUser(CAROL);
        directory.setDiscordProfile(CAROL, "carol_u", "Carol", "");

        final List<PersonIdentity> byDiscord = directory.lookupIdentities(List.of(ALICE, UNKNOWN), List.of());
        assertEquals(1, byDiscord.size());
        assertEquals(ALICE, byDiscord.getFirst().discordId());
        assertEquals("Alice", byDiscord.getFirst().discordDisplayName());
        assertEquals("AliceMC", byDiscord.getFirst().mcName());

        final List<PersonIdentity> byMc = directory.lookupIdentities(List.of(), List.of(BOB_MC, UNKNOWN_MC));
        assertEquals(1, byMc.size());
        assertEquals(BOB, byMc.getFirst().discordId());
        assertEquals("BobOnline", byMc.getFirst().mcName());

        final List<PersonIdentity> mixed = directory.lookupIdentities(List.of(CAROL, ALICE), List.of(ALICE_MC, BOB_MC));
        assertEquals(
                List.of(ALICE, BOB, CAROL),
                mixed.stream().map(PersonIdentity::discordId).toList());
        assertNull(mixed.get(2).minecraftUuid());
    }

    @Test
    void searchIdentitiesOrdersPrefixMatchesBeforeSubstringsAndRespectsLimit() {
        directory.ensureUser(ALICE);
        directory.setDiscordProfile(ALICE, "z_alice", "xAlx", "");

        directory.ensureUser(BOB);
        directory.setDiscordProfile(BOB, "albert", "Albert", "");

        directory.ensureUser(CAROL);
        directory.setDiscordProfile(CAROL, "carol", "Alina", "");

        final List<PersonIdentity> matches = directory.searchIdentities("al", 2);
        assertEquals(
                List.of(BOB, CAROL),
                matches.stream().map(PersonIdentity::discordId).toList());

        final List<PersonIdentity> all = directory.searchIdentities("", 10);
        assertEquals(
                List.of(BOB, CAROL, ALICE),
                all.stream().map(PersonIdentity::discordId).toList());
    }

    @Test
    void searchIdentitiesRanksMinecraftUuidPrefixBeforeNameSubstring() {
        directory.ensureUser(ALICE);
        directory.setDiscordProfile(ALICE, "a11111111", "A11111111", "");

        directory.ensureUser(BOB);
        directory.setDiscordProfile(BOB, "zulu", "Zulu", "");
        directory.link(BOB, ALICE_MC);

        final List<PersonIdentity> matches = directory.searchIdentities("11111111", 10);
        assertEquals(
                List.of(BOB, ALICE),
                matches.stream().map(PersonIdentity::discordId).toList());
    }

    private static void execute(final String sql) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (final SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
