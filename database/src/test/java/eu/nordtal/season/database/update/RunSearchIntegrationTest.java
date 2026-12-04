package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.TestDatabase;
import java.util.List;
import java.util.Set;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Exercises the search, order and cursor of {@link UpdateDirectory#searchRuns} against PostgreSQL. */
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

    /** Writes a finished run of {@code kind} that names {@code service}. */
    private long finished(final UpdateKind kind, final String service) {
        return jdbi.withHandle(handle -> {
            final long id = handle.createQuery("""
                            INSERT INTO steward_inbox (kind, actor_kind, actor_id, status, finished)
                            VALUES (:kind, 'HOST', NULL, 'DONE', now()) RETURNING id
                            """)
                    .bind("kind", kind.name())
                    .mapTo(Long.class)
                    .one();
            handle.createUpdate(
                            "INSERT INTO run_service (run, service, named, moving) VALUES (:run, :service, true, false)")
                    .bind("run", id)
                    .bind("service", service)
                    .execute();
            return id;
        });
    }

    private static List<Long> ids(final List<UpdateRequest> requests) {
        return requests.stream().map(UpdateRequest::id).toList();
    }
}
