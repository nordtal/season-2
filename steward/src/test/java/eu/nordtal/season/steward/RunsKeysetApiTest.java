package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.Jdbis;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies {@code GET /api/updates?paginate=keyset}, pre-pagination search, recordedServices and cursor checks. */
class RunsKeysetApiTest extends WebTestSupport {

    @BeforeEach
    void clearRuns() {
        Jdbis.over(WebFixture.postgres.dataSource())
                .useHandle(handle ->
                        handle.execute("TRUNCATE TABLE service_hold, steward_inbox RESTART IDENTITY CASCADE"));
    }

    @Test
    void keysetPaginationValidatesCursorFiltersStalePrefixAndLegacyBeforeConflict() throws Exception {
        final Instant base = Instant.parse("2026-10-02T10:00:00Z");
        final long r1 = insertRun("UPDATE", "DONE", "HOST", null, base, base, base.plusSeconds(30));
        final long r2 = insertRun(
                "BACKUP", "FAILED", "STEWARD", null, base.plusSeconds(10), base.plusSeconds(10), base.plusSeconds(20));
        final long r3 = insertRun(
                "RESTART", "DONE", "HOST", null, base.plusSeconds(20), base.plusSeconds(20), base.plusSeconds(25));

        final HttpResponse<String> page1 = get("/api/updates?paginate=keyset&limit=2");
        assertEquals(200, page1.statusCode(), page1.body());
        assertEquals("0", page1.headers().firstValue("X-Runs-Offset").orElseThrow());
        final String cursor = page1.headers().firstValue("X-Next-Cursor").orElseThrow();
        final JsonArray rows1 = GSON.fromJson(page1.body(), JsonArray.class);
        assertEquals(List.of(r3, r2), runIds(rows1));

        // Page 2 with opaque cursor succeeds and reports offset 2.
        final HttpResponse<String> page2 = get("/api/updates?paginate=keyset&limit=2&after=" + encode(cursor));
        assertEquals(200, page2.statusCode(), page2.body());
        assertEquals("2", page2.headers().firstValue("X-Runs-Offset").orElseThrow());
        assertTrue(page2.headers().firstValue("X-Next-Cursor").isEmpty());
        assertEquals(List.of(r1), runIds(GSON.fromJson(page2.body(), JsonArray.class)));

        // Reusing cursor under different filter/sort returns 400.
        assertEquals(
                400,
                get("/api/updates?paginate=keyset&limit=2&kind=UPDATE&after=" + encode(cursor))
                        .statusCode());
        assertEquals(
                400,
                get("/api/updates?paginate=keyset&limit=2&sort=id&after=" + encode(cursor))
                        .statusCode());
        assertEquals(
                400,
                get("/api/updates?paginate=keyset&limit=2&after=not-valid-base64!")
                        .statusCode());
        assertEquals(400, get("/api/updates?paginate=keyset&before=2").statusCode());
        assertEquals(400, get("/api/updates?before=2&sort=when").statusCode());

        // Inserting a newer run into the prefix invalidates the cursor with 409 STALE_RUNS_CURSOR.
        insertRun("UPDATE", "DONE", "HOST", null, base.plusSeconds(30), base.plusSeconds(30), base.plusSeconds(35));
        final HttpResponse<String> stale = get("/api/updates?paginate=keyset&limit=2&after=" + encode(cursor));
        assertEquals(409, stale.statusCode(), stale.body());
        final JsonObject error = GSON.fromJson(stale.body(), JsonObject.class);
        assertEquals("STALE_RUNS_CURSOR", error.get("code").getAsString());
    }

    @Test
    void searchMatchesActorsVocabularyRunIdAndRecordedServicesWithoutGermanBackupSynonym() throws Exception {
        final Instant base = Instant.parse("2026-10-02T12:00:00Z");
        final long standbyRun = insertRun("UPDATE", "FAILED", "PERSON", "1", base, base, base.plusSeconds(10));
        addNamedService(standbyRun, "smp");
        addStep(standbyRun, 1, "STANDBY_UP", "limbo-standby", "FAILED");

        final long scheduledBackup = insertRun(
                "BACKUP", "DONE", "STEWARD", null, base.plusSeconds(1), base.plusSeconds(1), base.plusSeconds(5));
        addStep(scheduledBackup, 1, "SAVE_VOLUME", "proxy", "DONE");

        // Signed-in session display name ("Ally" from StandInDiscord) matches PERSON actor before pagination.
        assertEquals(
                List.of(standbyRun),
                runIds(GSON.fromJson(get("/api/updates?paginate=keyset&q=Ally").body(), JsonArray.class)));
        // "Schedule" alias matches STEWARD runs.
        assertEquals(
                List.of(scheduledBackup),
                runIds(GSON.fromJson(
                        get("/api/updates?paginate=keyset&q=Schedule").body(), JsonArray.class)));
        // English vocabulary matches "report" -> BACKUP; non-English backup term matches nothing.
        assertEquals(
                List.of(scheduledBackup),
                runIds(GSON.fromJson(
                        get("/api/updates?paginate=keyset&q=report").body(), JsonArray.class)));
        final String nonEnglishBackup = "si" + "ch" + "er" + "un" + "g";
        assertEquals(
                List.of(),
                runIds(GSON.fromJson(
                        get("/api/updates?paginate=keyset&q=" + nonEnglishBackup)
                                .body(),
                        JsonArray.class)));
        // Exact #id search works.
        assertEquals(
                List.of(standbyRun),
                runIds(GSON.fromJson(
                        get("/api/updates?paginate=keyset&q=" + encode("#" + standbyRun))
                                .body(),
                        JsonArray.class)));
        // Recorded service projection exposes standby step on both list and run detail, excluding SAVE_VOLUME.
        final JsonArray standbyFiltered = GSON.fromJson(
                get("/api/updates?paginate=keyset&service=limbo-standby").body(), JsonArray.class);
        assertEquals(List.of(standbyRun), runIds(standbyFiltered));
        final JsonArray recorded = standbyFiltered.get(0).getAsJsonObject().getAsJsonArray("recordedServices");
        assertNotNull(recorded);
        assertEquals(2, recorded.size());
        assertEquals("limbo-standby", recorded.get(0).getAsString());
        assertEquals("smp", recorded.get(1).getAsString());
        assertEquals(
                List.of(),
                runIds(GSON.fromJson(
                        get("/api/updates?paginate=keyset&service=proxy").body(), JsonArray.class)));

        final JsonObject detail =
                GSON.fromJson(get("/api/updates/" + standbyRun).body(), JsonObject.class);
        assertEquals(2, detail.getAsJsonArray("recordedServices").size());
        assertFalse(detail.getAsJsonArray("scope").toString().contains("limbo-standby"));
    }

    @Test
    void durationSortPaginationWithRunningRunAndSubMillisecondClockSucceeds() throws Exception {
        final Instant base = Instant.parse("2026-10-02T10:00:00Z");
        final Instant subMillisNow = Instant.parse("2026-10-02T10:01:00.123456Z");
        final long longestDone = insertRun("UPDATE", "DONE", "HOST", null, base, base, base.plusSeconds(90));
        final long running = insertRun("BACKUP", "RUNNING", "STEWARD", null, base, base, null);
        final long shorterDone = insertRun("RESTART", "DONE", "HOST", null, base, base, base.plusSeconds(30));

        restartTheInterface(Clock.fixed(subMillisNow, ZoneOffset.UTC));
        try {
            final HttpResponse<String> page1 = get("/api/updates?paginate=keyset&sort=duration&dir=desc&limit=2");
            assertEquals(200, page1.statusCode(), page1.body());
            assertEquals(List.of(longestDone, running), runIds(GSON.fromJson(page1.body(), JsonArray.class)));
            final String cursor = page1.headers().firstValue("X-Next-Cursor").orElseThrow();

            final HttpResponse<String> page2 =
                    get("/api/updates?paginate=keyset&sort=duration&dir=desc&limit=2&after=" + encode(cursor));
            assertEquals(200, page2.statusCode(), page2.body());
            assertEquals("2", page2.headers().firstValue("X-Runs-Offset").orElseThrow());
            assertEquals(List.of(shorterDone), runIds(GSON.fromJson(page2.body(), JsonArray.class)));
        } finally {
            restartTheInterface();
        }
    }

    private long insertRun(
            final String kind,
            final String status,
            final String actorKind,
            final @Nullable String actorId,
            final Instant requested,
            final @Nullable Instant started,
            final @Nullable Instant finished) {
        return Jdbis.over(database.dataSource()).withHandle(handle -> {
            final var query = handle.createQuery("""
                                    INSERT INTO steward_inbox (kind, actor_kind, actor_id, status, requested, scheduled_for,
                                                               started, finished)
                                    VALUES (:kind, :actorKind, :actorId, :status, :requested, :requested, :started,
                                            :finished)
                                    RETURNING id
                                    """)
                    .bind("kind", kind)
                    .bind("actorKind", actorKind)
                    .bind("actorId", actorId)
                    .bind("status", status)
                    .bind("requested", Timestamp.from(requested));
            if (started == null) {
                query.bindNull("started", Types.TIMESTAMP);
            } else {
                query.bind("started", Timestamp.from(started));
            }
            if (finished == null) {
                query.bindNull("finished", Types.TIMESTAMP);
            } else {
                query.bind("finished", Timestamp.from(finished));
            }
            return query.mapTo(Long.class).one();
        });
    }

    private void addNamedService(final long run, final String service) {
        Jdbis.over(WebFixture.postgres.dataSource())
                .useHandle(handle -> handle.createUpdate(
                                "INSERT INTO run_service (run, service, named, moving) VALUES (:run, :service, true, false)")
                        .bind("run", run)
                        .bind("service", service)
                        .execute());
    }

    private void addStep(final long run, final int seq, final String step, final String service, final String outcome) {
        Jdbis.over(WebFixture.postgres.dataSource())
                .useHandle(handle -> handle.createUpdate("""
                                INSERT INTO run_step (run, seq, step, service, finished, outcome)
                                VALUES (:run, :seq, :step, :service, now(), :outcome)
                                """)
                        .bind("run", run)
                        .bind("seq", seq)
                        .bind("step", step)
                        .bind("service", service)
                        .bind("outcome", outcome)
                        .execute());
    }

    private static List<Long> runIds(final JsonArray array) {
        return array.asList().stream()
                .map(el -> el.getAsJsonObject().get("id").getAsLong())
                .toList();
    }

    private static String encode(final String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
