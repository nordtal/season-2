package eu.nordtal.season.proxy.ping;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.network.NetworkSnapshot;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;

/**
 * The one query behind every MOTD placeholder, against PostgreSQL with the real migrations.
 *
 * Skips without Docker.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SnapshotStoreIntegrationTest {
    private static DataSource dataSource;

    private SnapshotStore store;

    @BeforeAll
    static void startDatabase() {
        dataSource = TestDatabase.fresh().dataSource();
    }

    @BeforeEach
    void emptyDatabase() {
        execute("TRUNCATE TABLE smp_contribution, smp_objective, smp_milestone, smp_player, discord_user CASCADE");
        store = SnapshotStore.using(dataSource, LoggerFactory.getLogger(SnapshotStoreIntegrationTest.class));
    }

    @Test
    void anEmptyDatabaseAnswersZeroesRatherThanFailing() {
        // The state a fresh season is in for weeks: no milestones, nobody registered.
        store.refresh();

        assertEquals(
                NetworkSnapshot.EMPTY,
                store.current(),
                "an empty database must produce exactly the snapshot a proxy that has never queried "
                        + "shows, or the MOTD changes appearance the first time the query succeeds");
    }

    @Test
    void theActiveMilestoneAndItsProgressAreWhatTheSmpMotdShows() {
        execute("""
                INSERT INTO smp_milestone (key, state) VALUES
                    ('first-steps', 'UNLOCKED'),
                    ('the-nether', 'ACTIVE'),
                    ('the-end', 'LOCKED')
                """);
        // Half of one objective and all of another: 150 of 300 is 50%.
        execute("""
                INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES
                    ('the-nether', 'blaze-rods', 'HAND_IN', 50, 200),
                    ('the-nether', 'obsidian', 'HAND_IN', 100, 100)
                """);

        store.refresh();
        final NetworkSnapshot snapshot = store.current();

        assertEquals("the-nether", snapshot.smpMilestone());
        assertEquals(50, snapshot.smpProgress());
        assertEquals(1, snapshot.smpMilestonesDone());
        assertEquals(3, snapshot.smpMilestones());
    }

    @Test
    void anOvershootingObjectiveCannotCarryTheOthersPastWhatWasAsked() {
        // least(amount, target) per objective, else an overshoot completes the milestone early.
        execute("INSERT INTO smp_milestone (key, state) VALUES ('the-nether', 'ACTIVE')");
        execute("""
                INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES
                    ('the-nether', 'blaze-rods', 'HAND_IN', 10000, 100),
                    ('the-nether', 'obsidian', 'HAND_IN', 0, 100)
                """);

        store.refresh();

        assertEquals(50, store.current().smpProgress());
    }

    @Test
    void auraIsSummedSignedBecauseDeathsCostIt() {
        execute("""
                INSERT INTO discord_user (discord_id) VALUES
                    ('100000000000000001'), ('100000000000000002')
                """);
        execute("""
                INSERT INTO smp_player (discord_id, aura) VALUES
                    ('100000000000000001', 400), ('100000000000000002', -150)
                """);

        store.refresh();

        assertEquals(250, store.current().smpAuraTotal());
        assertEquals(2, store.current().smpPlayers());
    }

    @Test
    void aFailedRefreshKeepsTheNumbersThatWereAlreadyThere() {
        // Refuses connections instead of dropping tables, which would break the schema for the next test.
        final AtomicBoolean unreachable = new AtomicBoolean();
        final SnapshotStore overAnOutage = SnapshotStore.using(
                failingWhen(unreachable), LoggerFactory.getLogger(SnapshotStoreIntegrationTest.class));

        execute("INSERT INTO smp_milestone (key, state) VALUES ('first-steps', 'UNLOCKED'), ('the-nether', 'ACTIVE')");
        overAnOutage.refresh();
        assertEquals(2, overAnOutage.current().smpMilestones());

        // The MOTD keeps what it last knew, so a failure is caught, not thrown.
        unreachable.set(true);
        overAnOutage.refresh();

        assertEquals(
                2, overAnOutage.current().smpMilestones(), "a database hiccup must cost freshness and nothing else");

        unreachable.set(false);
        overAnOutage.refresh();
        assertEquals(2, overAnOutage.current().smpMilestones(), "and the next tick is the retry");
    }

    /** The real pool, until the flag makes every {@code getConnection} fail like an unreachable database. */
    private static DataSource failingWhen(final AtomicBoolean unreachable) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(), new Class<?>[] {DataSource.class}, (instance, method, arguments) -> {
                    if (unreachable.get() && method.getName().equals("getConnection")) {
                        throw new SQLException("the database is unreachable");
                    }
                    try {
                        return method.invoke(dataSource, arguments);
                    } catch (final InvocationTargetException wrapped) {
                        throw wrapped.getCause();
                    }
                });
    }

    private static void execute(final String sql) {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (final SQLException failure) {
            throw new IllegalStateException(sql, failure);
        }
    }
}
