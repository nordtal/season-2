package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.TestDatabase;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Exercises legacy search and keyset paging with boundary validation against PostgreSQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RunSearchIntegrationTest {

    private Jdbi jdbi;
    private UpdateDirectory updates;

    @BeforeAll
    void startDatabase() {
        final var database = TestDatabase.fresh().dataSource();
        jdbi = Jdbi.create(database);
        updates = UpdateDirectory.using(database);
    }

    @BeforeEach
    void freshInbox() {
        jdbi.useHandle(handle -> handle.execute("TRUNCATE TABLE service_hold, steward_inbox RESTART IDENTITY CASCADE"));
    }

    @Test
    void searchesNamedServicesBeforePagingInEitherOrder() {
        final long older = finished(UpdateKind.UPDATE, "smp");
        finished(UpdateKind.RESTART, "proxy");
        final long newer = finished(UpdateKind.UPDATE, "smp");
        final Set<UpdateKind> updatesOnly = Set.of(UpdateKind.UPDATE);

        assertEquals(List.of(older), ids(updates.searchRuns(updatesOnly, null, "SMP", true, 1)));
        assertEquals(List.of(newer), ids(updates.searchRuns(updatesOnly, older, "smp", true, 1)));
        assertEquals(List.of(older), ids(updates.searchRuns(updatesOnly, newer, "smp", false, 1)));
        assertEquals(List.of(), ids(updates.searchRuns(updatesOnly, null, "%", false, 1)));
    }

    @Test
    void keysetWhenSortPagesReorderedStartTimesAndTiesWithoutSkipsOrDuplicates() {
        final Instant t1 = Instant.parse("2026-10-01T10:00:00Z");
        final Instant t2 = Instant.parse("2026-10-01T11:00:00Z");
        final long id1 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, t1, t2, t2.plusSeconds(5));
        final long id2 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, t1, t1, t1.plusSeconds(5));
        final long id3 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, t1, t2, t2.plusSeconds(10));

        final RunQuery.KeysetPage p1 = updates.queryRuns(
                new RunQuery(null, null, null, RunQuery.Search.NONE, RunQuery.Sort.WHEN, false, 2, null, null));
        assertEquals(List.of(id3, id1), ids(p1.items()));
        assertEquals(0, p1.offset());
        assertNotNull(p1.nextBoundary());

        final RunQuery.KeysetPage p2 = updates.queryRuns(new RunQuery(
                null, null, null, RunQuery.Search.NONE, RunQuery.Sort.WHEN, false, 2, null, p1.nextBoundary()));
        assertEquals(List.of(id2), ids(p2.items()));
        assertEquals(2, p2.offset());
        assertNull(p2.nextBoundary());
    }

    @Test
    void durationSortFreezesAsOfAcrossPagesAndPlacesNullDurationsLastInBothDirections() {
        final Instant base = Instant.parse("2026-10-01T12:00:00Z");
        final long longDone =
                insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(120));
        final long running =
                insertRun(UpdateKind.BACKUP, UpdateStatus.RUNNING, Actor.STEWARD, base, base.plusSeconds(60), null);
        final long shortDone =
                insertRun(UpdateKind.RESTART, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(10));
        final long cancelledUnstartedA =
                insertRun(UpdateKind.UPDATE, UpdateStatus.CANCELLED, Actor.HOST, base, null, base.plusSeconds(5));
        final long cancelledUnstartedB =
                insertRun(UpdateKind.UPDATE, UpdateStatus.CANCELLED, Actor.HOST, base, null, base.plusSeconds(6));

        // At base+100s, running has elapsed 40s (between 120s and 10s).
        final Instant asOf = base.plusSeconds(100);
        final RunQuery.KeysetPage desc1 = updates.queryRuns(
                new RunQuery(null, null, null, RunQuery.Search.NONE, RunQuery.Sort.DURATION, false, 2, asOf, null));
        assertEquals(List.of(longDone, running), ids(desc1.items()));
        final RunQuery.KeysetPage desc2 = updates.queryRuns(new RunQuery(
                null, null, null, RunQuery.Search.NONE, RunQuery.Sort.DURATION, false, 2, asOf, desc1.nextBoundary()));
        assertEquals(List.of(shortDone, cancelledUnstartedB), ids(desc2.items()));
        final RunQuery.KeysetPage desc3 = updates.queryRuns(new RunQuery(
                null, null, null, RunQuery.Search.NONE, RunQuery.Sort.DURATION, false, 2, asOf, desc2.nextBoundary()));
        assertEquals(List.of(cancelledUnstartedA), ids(desc3.items()));
        assertNull(desc3.nextBoundary());

        final RunQuery.KeysetPage asc = updates.queryRuns(
                new RunQuery(null, null, null, RunQuery.Search.NONE, RunQuery.Sort.DURATION, true, 10, asOf, null));
        assertEquals(List.of(shortDone, running, longDone, cancelledUnstartedA, cancelledUnstartedB), ids(asc.items()));
    }

    @Test
    void boundaryPrefixValidationRejectsPrefixChangesAndAllowsAfterBoundaryChanges() {
        final Instant base = Instant.parse("2026-10-01T12:00:00Z");
        final long id1 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(10));
        final long id2 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(10));
        final long id3 = insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(10));

        final RunQuery.KeysetPage p1 = updates.queryRuns(
                new RunQuery(null, null, null, RunQuery.Search.NONE, RunQuery.Sort.ID, false, 1, null, null));
        assertEquals(List.of(id3), ids(p1.items()));
        final RunQuery.Boundary boundary = p1.nextBoundary();
        assertNotNull(boundary);

        // Changing a row after the boundary keeps the boundary valid and refreshes page 2 in place.
        jdbi.useHandle(handle -> handle.createUpdate("UPDATE steward_inbox SET status = 'FAILED' WHERE id = :id")
                .bind("id", id2)
                .execute());
        final RunQuery.KeysetPage p2 = updates.queryRuns(
                new RunQuery(null, null, null, RunQuery.Search.NONE, RunQuery.Sort.ID, false, 1, null, boundary));
        assertEquals(List.of(id2), ids(p2.items()));
        assertEquals(UpdateStatus.FAILED, p2.items().getFirst().status());

        // Inserting a higher-ID row before the boundary invalidates the prefix even with rows remaining.
        insertRun(UpdateKind.UPDATE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(10));
        assertThrows(
                RunQuery.StaleCursorException.class,
                () -> updates.queryRuns(new RunQuery(
                        null, null, null, RunQuery.Search.NONE, RunQuery.Sort.ID, false, 1, null, boundary)));
        assertEquals(id1, id1);
    }

    @Test
    void serviceFilterUsesSharedRecordedServicesProjectionAndExcludesRestoreSubjects() {
        final Instant base = Instant.parse("2026-10-01T12:00:00Z");
        final long standby =
                insertRun(UpdateKind.UPDATE, UpdateStatus.FAILED, Actor.HOST, base, base, base.plusSeconds(5));
        addStep(standby, 1, "STANDBY_UP", "limbo-standby");
        final long restore =
                insertRun(UpdateKind.RESTORE, UpdateStatus.DONE, Actor.HOST, base, base, base.plusSeconds(5));
        addStep(restore, 1, "SCOPE", "limbo-standby");
        addStep(restore, 2, "RESTORE", "limbo-standby");
        addStep(restore, 3, "SAVE_VOLUME", "limbo-standby");

        final RunQuery.KeysetPage page = updates.queryRuns(new RunQuery(
                null, null, "limbo-standby", RunQuery.Search.NONE, RunQuery.Sort.ID, false, 10, null, null));
        assertEquals(List.of(standby), ids(page.items()));
        assertEquals(List.of("limbo-standby"), page.recordedServices().get(standby));
        assertEquals(List.of(), updates.recordedServicesOf(restore));
    }

    /** Writes a finished run of {@code kind} that names {@code service}. */
    private long finished(final UpdateKind kind, final String service) {
        final Instant now = Instant.now();
        final long id = insertRun(kind, UpdateStatus.DONE, Actor.HOST, now, now, now);
        jdbi.useHandle(handle -> handle.createUpdate(
                        "INSERT INTO run_service (run, service, named, moving) VALUES (:run, :service, true, false)")
                .bind("run", id)
                .bind("service", service)
                .execute());
        return id;
    }

    private long insertRun(
            final UpdateKind kind,
            final UpdateStatus status,
            final Actor actor,
            final Instant requested,
            final @Nullable Instant started,
            final @Nullable Instant finished) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        INSERT INTO steward_inbox (kind, actor_kind, actor_id, status, requested, scheduled_for,
                                                   started, finished)
                        VALUES (:kind, :actorKind, :actorId, :status, :requested, :requested, :started, :finished)
                        RETURNING id
                        """)
                .bind("kind", kind.name())
                .bind("actorKind", actor.kind().name())
                .bind("actorId", actor.id())
                .bind("status", status.name())
                .bind("requested", Timestamp.from(requested))
                .bind("started", started == null ? null : Timestamp.from(started))
                .bind("finished", finished == null ? null : Timestamp.from(finished))
                .mapTo(Long.class)
                .one());
    }

    private void addStep(final long run, final int seq, final String step, final String service) {
        jdbi.useHandle(handle -> handle.createUpdate("""
                        INSERT INTO run_step (run, seq, step, service, finished, outcome)
                        VALUES (:run, :seq, :step, :service, now(), 'DONE')
                        """)
                .bind("run", run)
                .bind("seq", seq)
                .bind("step", step)
                .bind("service", service)
                .execute());
    }

    private static List<Long> ids(final List<UpdateRequest> requests) {
        return requests.stream().map(UpdateRequest::id).toList();
    }
}
