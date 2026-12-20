package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Tests the Router's season routes and the curves as the interface reads and writes them. */
class SeasonApiTest extends WebTestSupport {

    @Test
    void theRouterIsReadable() throws Exception {
        final JsonObject season = GSON.fromJson(get("/api/season").body(), JsonObject.class);
        assertFalse(season.get("opening").getAsString().isBlank(), season.toString());
        assertTrue(season.has("maintenance"), season.toString());

        final JsonObject players = GSON.fromJson(get("/api/season/players").body(), JsonObject.class);
        assertEquals(0, players.get("members").getAsInt(), players.toString());
    }

    /** A date that has passed is the database's refusal, and one that is no instant is the route's. */
    @Test
    void aLaunchDateLiesAhead() throws Exception {
        final HttpResponse<String> past = post("/api/season/launch", "{\"at\":\"2020-01-01T00:00:00Z\"}");
        assertEquals(409, past.statusCode(), past.body());
        assertEquals(
                "IN_THE_PAST",
                GSON.fromJson(past.body(), JsonObject.class).get("code").getAsString());
        assertEquals(400, post("/api/season/launch", "{\"at\":\"tomorrow\"}").statusCode());
        assertEquals(400, post("/api/season/launch", "{}").statusCode());

        final HttpResponse<String> set =
                post("/api/season/launch", "{\"at\":\"" + SOON + "\",\"reason\":\"the trailer is out\"}");
        assertEquals(200, set.statusCode(), set.body());
        final JsonObject season = GSON.fromJson(get("/api/season").body(), JsonObject.class);
        assertEquals(SOON, season.get("launch").getAsString());
        assertEquals("COUNTDOWN", season.get("opening").getAsString());

        final HttpResponse<String> closed = post("/api/season/close", "{}");
        assertEquals(409, closed.statusCode(), closed.body());
        assertEquals(
                "NOT_LAUNCHED",
                GSON.fromJson(closed.body(), JsonObject.class).get("code").getAsString());
    }

    @Test
    void maintenanceNamesItsSide() throws Exception {
        assertEquals(400, post("/api/season/maintenance", "{}").statusCode());
        try {
            assertEquals(200, post("/api/season/maintenance", "{\"on\":true}").statusCode());
            final JsonObject season = GSON.fromJson(get("/api/season").body(), JsonObject.class);
            assertTrue(season.get("maintenance").getAsBoolean(), season.toString());
            assertTrue(season.getAsJsonObject("lastMaintenance").has("on"), season.toString());
        } finally {
            post("/api/season/maintenance", "{\"on\":false}");
        }
    }

    @Test
    void enablingMaintenanceRequiresStepUpWhileDisablingDoesNot() throws Exception {
        try {
            assertEquals(204, delete(http, "/api/step-up").statusCode());
            assertEquals(403, post("/api/season/maintenance", "{\"on\":true}").statusCode());

            holdTheKey(http, authenticator);
            assertEquals(200, post("/api/season/maintenance", "{\"on\":true}").statusCode());

            assertEquals(204, delete(http, "/api/step-up").statusCode());
            assertEquals(200, post("/api/season/maintenance", "{\"on\":false}").statusCode());
        } finally {
            holdTheKey(http, authenticator);
            post("/api/season/maintenance", "{\"on\":false}");
        }
    }

    @Test
    void aSwitchIsNoOrdinaryRun() throws Exception {
        assertEquals(400, post("/api/updates", "{\"kind\":\"SWITCH_MODE\"}").statusCode());
    }

    @Test
    void theCurvesAreRead() throws Exception {
        final JsonObject answer = GSON.fromJson(
                get("/api/metrics?subject=host&metric=cpu_percent&minutes=360").body(), JsonObject.class);

        assertEquals("host", answer.get("subject").getAsString());
        assertTrue(answer.has("points"), answer.toString());
        assertEquals(0, answer.getAsJsonArray("points").size());
    }

    /** The shortest range of the page is two minutes, which a whole number of hours cannot ask for. */
    @Test
    void aCurveSpansTheMinutesAsked() throws Exception {
        final Instant before = Instant.now();
        final JsonObject answer = GSON.fromJson(
                get("/api/metrics?subject=host&metric=cpu_percent&minutes=2").body(), JsonObject.class);

        final Instant from = Instant.parse(answer.get("from").getAsString());
        assertFalse(from.isBefore(before.minus(Duration.ofMinutes(2)).minusSeconds(5)), from.toString());
        assertFalse(from.isAfter(Instant.now().minus(Duration.ofMinutes(2))), from.toString());
    }

    @Test
    void aCurveNeedsAName() throws Exception {
        assertEquals(400, get("/api/metrics?subject=host").statusCode());
    }
}
