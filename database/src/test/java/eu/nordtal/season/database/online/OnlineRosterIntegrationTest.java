package eu.nordtal.season.database.online;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.TestDatabase;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Exercises the upsert and prune of {@link OnlineRoster} against PostgreSQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnlineRosterIntegrationTest {

    private static final UUID ADA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID BEN = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static DataSource dataSource;

    private OnlineRoster roster;

    @BeforeAll
    static void startDatabase() {
        dataSource = TestDatabase.fresh().dataSource();
    }

    @BeforeEach
    void freshTable() {
        execute("TRUNCATE TABLE online_player, player_last_seen");
        roster = OnlineRoster.using(dataSource, Clock.systemUTC());
    }

    @Test
    void aRosterNobodyHasWrittenIsEmptyNotAListOfNulls() {
        assertTrue(roster.current().isEmpty());
    }

    @Test
    void aWrittenPlayerComesBackWhole() {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));

        final List<OnlinePlayer> current = roster.current();
        assertEquals(1, current.size());
        assertEquals(ADA, current.getFirst().uuid());
        assertEquals("Ada", current.getFirst().name());
        assertEquals(Optional.of("smp"), current.getFirst().on());
    }

    @Test
    void aPlayerTheProxyHasAndNoBackendDoesYetKeepsANullSubjectNotAGuess() {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", null)));

        final OnlinePlayer player = roster.current().getFirst();
        assertEquals(Optional.empty(), player.on(), "no server is not the same as some server");
        assertTrue(player.name().equals("Ada"), "they are still online, and still have a name");
    }

    @Test
    void theNameThatCameWithTheSecondWriteWinsANameIsAnObservation() {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "limbo")));
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "AdaRenamed", "smp")));

        assertEquals(
                1,
                count("SELECT count(*) FROM online_player"),
                "one player is one row, whatever they are called this week");
        assertEquals("AdaRenamed", roster.current().getFirst().name());
        assertEquals(Optional.of("smp"), roster.current().getFirst().on());
    }

    @Test
    void aPlayerWhoLogsOffIsDeletedNotLeftWithAnAgeingTimestamp() {
        roster.replace(
                List.of(new OnlineRoster.Presence(ADA, "Ada", "smp"), new OnlineRoster.Presence(BEN, "Ben", "smp")));
        assertEquals(2, roster.current().size());

        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));

        assertEquals(
                List.of(ADA),
                roster.current().stream().map(OnlinePlayer::uuid).toList(),
                "Ben logged off, so Ben is gone - a reader must not have to age him out");
    }

    @Test
    void aPlayerWhoLeavesIsLastSeenAtTheirLastWrite() {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));
        final Instant online = roster.current().getFirst().updated();
        assertEquals(0, count("SELECT count(*) FROM player_last_seen"), "nobody has left yet");

        roster.replace(List.of());

        assertEquals(
                online.toEpochMilli(),
                count("SELECT floor(extract(epoch FROM seen) * 1000)::bigint FROM player_last_seen WHERE mc_uuid = '"
                        + ADA + "'"));
    }

    @Test
    void anEmptyWriteEmptiesTheTableNobodyOnlineIsAStatementNotANoOp() {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));

        roster.replace(List.of());

        assertTrue(roster.current().isEmpty());
        assertEquals(0, count("SELECT count(*) FROM online_player"));
    }

    @Test
    void updatedMovesForwardForEveryoneStillThere() throws InterruptedException {
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));
        final Instant first = roster.current().getFirst().updated();

        Thread.sleep(5);
        roster.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));

        assertFalse(
                roster.current().getFirst().updated().isBefore(first),
                "a player still connected must not carry a timestamp that ages towards stale");
    }

    @Test
    void oneWriteIsOneMomentEveryRowOfItCarriesTheSameInstant() {
        roster.replace(
                List.of(new OnlineRoster.Presence(ADA, "Ada", "smp"), new OnlineRoster.Presence(BEN, "Ben", null)));

        final List<Instant> stamps =
                roster.current().stream().map(OnlinePlayer::updated).toList();
        assertEquals(
                1,
                stamps.stream().distinct().count(),
                "two rows of one write must not be able to disagree about when it happened");
    }

    @Test
    void theSamePlayerTwiceInOneWriteIsRefusedBeforeAnythingIsWritten() {
        assertThrows(
                IllegalArgumentException.class,
                () -> roster.replace(List.of(
                        new OnlineRoster.Presence(ADA, "Ada", "smp"), new OnlineRoster.Presence(ADA, "Ada", "limbo"))));

        assertTrue(roster.current().isEmpty(), "the refused write must not have left half a roster");
    }

    @Test
    void aBlankNameIsRefusedByThePresenceItself() {
        assertThrows(IllegalArgumentException.class, () -> new OnlineRoster.Presence(ADA, " ", "smp"));
    }

    @Test
    void rowsOlderThanStaleAfterDropOutOfCurrent() {
        final Instant now = Instant.parse("2026-10-01T12:00:00Z");
        final OnlineRoster writer = OnlineRoster.using(dataSource, () -> now);
        writer.replace(List.of(new OnlineRoster.Presence(ADA, "Ada", "smp")));

        final OnlineRoster atEdge = OnlineRoster.using(dataSource, () -> now.plus(OnlineRoster.STALE_AFTER));
        assertEquals(
                List.of(ADA), atEdge.current().stream().map(OnlinePlayer::uuid).toList());

        final OnlineRoster pastEdge = OnlineRoster.using(
                dataSource, () -> now.plus(OnlineRoster.STALE_AFTER).plusSeconds(1));
        assertTrue(pastEdge.current().isEmpty(), "stale presence rows must not appear in current()");
    }

    private long count(final String sql) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet rs = statement.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getLong(1);
        } catch (final SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void execute(final String sql) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (final SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
