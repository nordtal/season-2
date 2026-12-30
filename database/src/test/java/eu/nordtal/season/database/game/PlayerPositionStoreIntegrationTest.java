package eu.nordtal.season.database.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifications;
import eu.nordtal.season.database.notify.PostgresNotifications;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Exercises {@link PlayerPositionStore} persistence, freshness joins and notifications against PostgreSQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlayerPositionStoreIntegrationTest {

    private static final UUID ADA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID BEN = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID CARA = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID DAN = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    private TestDatabase database;
    private PlayerPositionStore smpStore;
    private PlayerPositionStore readerStore;

    @BeforeAll
    void startDatabase() {
        database = TestDatabase.fresh();
        smpStore = PlayerPositionStore.using(database.dataSourceAs(DatabaseRole.SMP));
        readerStore = PlayerPositionStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
    }

    @BeforeEach
    void resetTables() throws SQLException {
        execute("TRUNCATE TABLE smp_player_position, online_player, player_name, account_link, discord_user CASCADE");
    }

    @Test
    void readFreshResolvesNamesFlagsWorldAndCutoff() throws SQLException {
        execute("""
                INSERT INTO discord_user (discord_id, flag) VALUES ('101', 'flag-germany'), ('102', NULL);
                INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES
                    ('101', '%s', 'AdaOld'),
                    ('102', '%s', 'BenLinked');
                INSERT INTO online_player (mc_uuid, mc_name, subject, updated)
                VALUES ('%s', 'AdaLive', 'smp', now());
                INSERT INTO player_name (mc_uuid, mc_name, seen)
                VALUES ('%s', 'CaraSeen', now());
                """.formatted(ADA, BEN, ADA, CARA));

        smpStore.upsertBatch(List.of(
                new PlayerPositionStore.PlayerPosition(ADA, "world", 10.5, -20.25, NOW),
                new PlayerPositionStore.PlayerPosition(BEN, "world", 1.0, 2.0, NOW.minusSeconds(10)),
                new PlayerPositionStore.PlayerPosition(CARA, "world", 3.0, 4.0, NOW.minusSeconds(11)),
                new PlayerPositionStore.PlayerPosition(DAN, "world", 5.0, 6.0, NOW)));
        smpStore.upsertBatch(List.of(
                new PlayerPositionStore.PlayerPosition(ADA, "world", 14.0, -18.5, NOW.plusSeconds(1)),
                new PlayerPositionStore.PlayerPosition(CARA, "world_nether", 30.0, 40.0, NOW)));

        final List<PlayerPositionStore.LivePlayerRow> overworld = readerStore.readFresh("world", NOW.minusSeconds(10));
        assertEquals(
                List.of(
                        new PlayerPositionStore.LivePlayerRow(DAN, DAN.toString(), 5.0, 6.0, null, NOW),
                        new PlayerPositionStore.LivePlayerRow(
                                ADA, "AdaLive", 14.0, -18.5, "flag-germany", NOW.plusSeconds(1)),
                        new PlayerPositionStore.LivePlayerRow(BEN, "BenLinked", 1.0, 2.0, null, NOW.minusSeconds(10))),
                overworld);

        final List<PlayerPositionStore.LivePlayerRow> nether =
                readerStore.readFresh("world_nether", NOW.minusSeconds(10));
        assertEquals(List.of(new PlayerPositionStore.LivePlayerRow(CARA, "CaraSeen", 30.0, 40.0, null, NOW)), nether);
    }

    @Test
    void deleteAndDeleteAllRemoveRows() {
        smpStore.upsertBatch(List.of(
                new PlayerPositionStore.PlayerPosition(ADA, "world", 1.0, 2.0, NOW),
                new PlayerPositionStore.PlayerPosition(BEN, "world", 3.0, 4.0, NOW)));

        smpStore.delete(ADA);
        assertEquals(
                List.of(BEN),
                readerStore.readFresh("world", NOW.minusSeconds(10)).stream()
                        .map(PlayerPositionStore.LivePlayerRow::mcUuid)
                        .toList());

        smpStore.deleteAll();
        assertTrue(readerStore.readFresh("world", NOW.minusSeconds(10)).isEmpty());
    }

    @Test
    void upsertDeleteAndDeleteAllNotifyOnPlayerPositionChannel() throws Exception {
        try (Notifications listening = PostgresNotifications.connector(
                        database.jdbcUrl(), database.username(), database.password(), 5, "player-position-test")
                .listen(Set.of(Channel.PLAYER_POSITION))) {
            smpStore.upsertBatch(List.of());
            assertTrue(listening.awaitNotification(Duration.ofMillis(100)).isEmpty());

            smpStore.upsertBatch(List.of(new PlayerPositionStore.PlayerPosition(ADA, "world", 1.0, 2.0, NOW)));
            assertTrue(listening.awaitNotification(Duration.ofSeconds(10)).contains(Channel.PLAYER_POSITION));

            smpStore.delete(ADA);
            assertTrue(listening.awaitNotification(Duration.ofSeconds(10)).contains(Channel.PLAYER_POSITION));

            smpStore.deleteAll();
            assertTrue(listening.awaitNotification(Duration.ofSeconds(10)).contains(Channel.PLAYER_POSITION));
        }
    }

    private void execute(final String sql) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
