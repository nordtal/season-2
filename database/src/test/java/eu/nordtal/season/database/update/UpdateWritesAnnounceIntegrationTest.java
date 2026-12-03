package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.notify.Channel;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

/** Every write that the proxy reads the run row or the holds for is announced on the channel. */
class UpdateWritesAnnounceIntegrationTest {

    private static DataSource dataSource;

    @BeforeAll
    static void startDatabase() {
        dataSource = TestDatabase.fresh().dataSource();
    }

    /** Each test leaves its run open, and an open run refuses the next. */
    @BeforeEach
    void emptyTheQueue() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE service_hold, steward_inbox RESTART IDENTITY CASCADE");
        }
    }

    @Test
    void holdingReleasingAndPuttingARowBackAnnounceThemselves() throws Exception {
        final UpdateDirectory updates = UpdateDirectory.using(dataSource);
        final UpdateRequest down = updates.submit(UpdateKind.DOWN, Actor.HOST, Duration.ZERO, List.of("smp"));
        assertTrue(updates.claimNext().isPresent());
        final String carried = updates.carry(down.id()).orElseThrow();

        try (Connection listener = dataSource.getConnection()) {
            try (Statement statement = listener.createStatement()) {
                statement.execute("LISTEN " + Channel.UPDATE.sqlName());
            }
            final PGConnection pg = listener.unwrap(PGConnection.class);

            updates.hold("smp", Actor.HOST, down.id());
            assertTrue(heard(pg, 5000), "a hold was written without a word");

            updates.release("smp");
            assertTrue(heard(pg, 5000), "a hold was released without a word");

            updates.release("smp");
            assertFalse(heard(pg, 500), "releasing nothing announced a change that never happened");

            updates.putBack(carried);
            assertTrue(heard(pg, 5000), "a row put back after a restore was written without a word");
        }
    }

    @Test
    void anEndedVerifyIsAnnouncedAndAnotherEndedStepIsNot() throws Exception {
        final UpdateDirectory updates = UpdateDirectory.using(dataSource);
        final long run =
                updates.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO).id();
        final RunRecorder recorder = updates.recorder();
        final long stop = recorder.begin(run, RunStep.Kind.STOP, "limbo");
        final long verify = recorder.begin(run, RunStep.Kind.VERIFY, "limbo");

        try (Connection listener = dataSource.getConnection()) {
            try (Statement statement = listener.createStatement()) {
                statement.execute("LISTEN " + Channel.UPDATE.sqlName());
            }
            final PGConnection pg = listener.unwrap(PGConnection.class);

            recorder.end(run, stop, RunStep.Outcome.DONE, null, null);
            assertFalse(heard(pg, 500), "a stop woke every proxy although none routes on it");

            recorder.end(run, verify, RunStep.Outcome.DONE, null, null);
            assertTrue(heard(pg, 5000), "a passed health check was written without a word");

            recorder.end(run, verify, RunStep.Outcome.DONE, null, null);
            assertFalse(heard(pg, 500), "a step that had ended announced again");

            recorder.begin(run, RunStep.Kind.STOP, "smp");
            recorder.endOpen(run, RunStep.Outcome.FAILED, RunStep.Reason.INTERRUPTED);
            assertFalse(heard(pg, 500), "ending an open stop woke every proxy although none routes on it");

            recorder.begin(run, RunStep.Kind.VERIFY, "smp");
            recorder.endOpen(run, RunStep.Outcome.FAILED, RunStep.Reason.INTERRUPTED);
            assertTrue(heard(pg, 5000), "ending an open verify was written without a word");
        }
    }

    @Test
    void everyStepStartAndEndIsAnnouncedOnce() throws Exception {
        final UpdateDirectory updates = UpdateDirectory.using(dataSource);
        final long run =
                updates.submit(UpdateKind.RESTART, Actor.HOST, Duration.ZERO).id();
        final RunRecorder recorder = updates.recorder();

        try (Connection stepListener = dataSource.getConnection();
                Connection updateListener = dataSource.getConnection()) {
            try (Statement statement = stepListener.createStatement()) {
                statement.execute("LISTEN " + Channel.RUN_STEP.sqlName());
            }
            try (Statement statement = updateListener.createStatement()) {
                statement.execute("LISTEN " + Channel.UPDATE.sqlName());
            }
            final PGConnection stepPg = stepListener.unwrap(PGConnection.class);
            final PGConnection updatePg = updateListener.unwrap(PGConnection.class);

            final long stop = recorder.begin(run, RunStep.Kind.STOP, "limbo");
            assertTrue(heard(stepPg, 5000), "starting a step was written without a word");
            assertFalse(heard(updatePg, 500), "starting a step must not wake listeners on nordtal_update");

            final long verify = recorder.begin(run, RunStep.Kind.VERIFY, "limbo");
            assertTrue(heard(stepPg, 5000), "starting verify was written without a word");
            assertFalse(heard(updatePg, 500), "starting verify must not wake listeners on nordtal_update");

            recorder.end(run, stop, RunStep.Outcome.DONE, null, null);
            assertTrue(heard(stepPg, 5000), "ending stop was written without a word");
            assertFalse(heard(updatePg, 500), "ending stop must not wake listeners on nordtal_update");

            recorder.end(run, verify, RunStep.Outcome.DONE, null, null);
            assertTrue(heard(stepPg, 5000), "ending verify was written without a word");
            assertTrue(heard(updatePg, 5000), "ending verify must wake proxy listeners on nordtal_update");

            recorder.end(run, verify, RunStep.Outcome.DONE, null, null);
            assertFalse(heard(stepPg, 500), "a step that had ended announced again");
            assertFalse(heard(updatePg, 500), "a step that had ended announced again on nordtal_update");
        }
    }

    private static boolean heard(final PGConnection pg, final int millis) throws SQLException {
        final PGNotification[] received = pg.getNotifications(millis);
        return received != null && received.length > 0;
    }
}
