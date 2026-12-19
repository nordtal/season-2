package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentRequests;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/** Tests the CSRF token, health, the service table, and the run and access rows. */
class WebRoutesTest extends WebTestSupport {

    @Test
    void theServiceTableIsReadFromTheDaemon() throws Exception {
        final HttpResponse<String> response = get("/api/services");

        assertEquals(200, response.statusCode(), response.body());
        final JsonArray services =
                GSON.fromJson(response.body(), JsonObject.class).getAsJsonArray("services");
        assertEquals("smp", services.get(0).getAsJsonObject().get("service").getAsString());
        assertTrue(services.get(0).getAsJsonObject().get("hasConsole").getAsBoolean());
    }

    @Test
    void theCookieAloneIsNotEnough() throws Exception {
        // A form posted from another site carries the cookie but cannot read /api/me.
        final HttpResponse<String> refused = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + "/api/services/smp/console"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"command\":\"list\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(403, refused.statusCode(), refused.body());
    }

    @Test
    void theTokenFromMeWorks() throws Exception {
        final JsonObject me = GSON.fromJson(get("/api/me").body(), JsonObject.class);
        final String csrf = me.get("csrf").getAsString();

        final HttpResponse<String> accepted = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + "/api/services/smp/console"))
                        .header("Content-Type", "application/json")
                        .header("X-Steward-CSRF", csrf)
                        .POST(HttpRequest.BodyPublishers.ofString("{\"command\":\"list\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(202, accepted.statusCode(), accepted.body());
        assertTrue(
                daemon.execs.stream().anyMatch(exec -> exec.contains("\"mc\"") && exec.contains("\"list\"")),
                "the line never reached the container's console: " + daemon.execs);
        final JsonObject line = newestJournalRow("CONSOLE");
        assertEquals("1", line.getAsJsonObject("actor").get("person").getAsString(), "the admin, as a column");
        final JsonObject args = line.getAsJsonObject("line").getAsJsonObject("args");
        assertEquals("list", args.getAsJsonObject("command").get("value").getAsString());
        assertEquals("smp", args.getAsJsonObject("service").get("value").getAsString());
    }

    @Test
    void aDaemonThatDoesNotAnswerIsASentenceNamingDocker() throws Exception {
        daemon.broken.set(true);
        try {
            final HttpResponse<String> response = get("/api/services");

            assertEquals(502, response.statusCode(), response.body());
            final JsonObject error = GSON.fromJson(response.body(), JsonObject.class);
            assertEquals(
                    "docker",
                    error.get("where").getAsString(),
                    "an empty table would look like a stack with nothing running");
            assertFalse(error.get("error").getAsString().isBlank());
        } finally {
            daemon.broken.set(false);
        }
    }

    @Test
    void healthIsOpen() throws Exception {
        final HttpResponse<String> answer = get(browser(), "/api/health");
        final JsonObject health = GSON.fromJson(answer.body(), JsonObject.class);

        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(health.get("database").getAsBoolean(), "the test database is up");
        assertTrue(health.get("agent").getAsBoolean(), "the stand-in agent is up");
        assertEquals(2, health.size(), "a route open to anyone says nothing beyond the two booleans: " + health);
    }

    /**
     * Checks that a {@code HEAD} against the health route answers like its {@code GET}, which a monitor sends first.
     *
     * The gate looks up roles by exact method, so an unrouted {@code HEAD} reads as undecided.
     */
    @Test
    void headOnHealthIsNotUndecided() throws Exception {
        final HttpResponse<Void> head = browser()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + "/api/health"))
                                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.discarding());

        assertEquals(200, head.statusCode(), "HEAD on an ANYONE route must not be refused as undecided");
    }

    @Test
    void askingIsARow() throws Exception {
        settleOpenRuns();
        final JsonObject me = GSON.fromJson(get("/api/me").body(), JsonObject.class);
        final HttpResponse<String> asked = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + "/api/updates"))
                        .header("Content-Type", "application/json")
                        .header("X-Steward-CSRF", me.get("csrf").getAsString())
                        .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"BACKUP\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(202, asked.statusCode(), asked.body());
        final JsonObject row = GSON.fromJson(asked.body(), JsonObject.class);
        assertEquals("BACKUP", row.get("kind").getAsString());
        assertEquals("PENDING", row.get("status").getAsString());
        assertEquals("PERSON", row.get("actorKind").getAsString(), row.toString());
        assertEquals("1", row.get("actorId").getAsString(), row.toString());
        assertEquals("Ally", row.getAsJsonObject("actor").get("name").getAsString(), row.toString());

        final JsonArray recent = GSON.fromJson(get("/api/updates").body(), JsonArray.class);
        assertTrue(recent.size() >= 1);
        assertEquals(
                row.get("id").getAsLong(),
                recent.get(0).getAsJsonObject().get("id").getAsLong());
    }

    @Test
    void aSecondPressIsRefused() throws Exception {
        settleOpenRuns();
        final HttpResponse<String> first = post("/api/updates", "{\"kind\":\"DOWN\",\"services\":[\"smp\"]}");
        assertEquals(202, first.statusCode(), first.body());
        final long id = GSON.fromJson(first.body(), JsonObject.class).get("id").getAsLong();

        final HttpResponse<String> second = post("/api/updates", "{\"kind\":\"DOWN\",\"services\":[\"smp\"]}");

        assertEquals(409, second.statusCode(), second.body());
        assertTrue(second.body().contains("Run #" + id + " (down) is still waiting"), second.body());
        settleOpenRuns();
    }

    @Test
    void theActiveRunCarriesItsScope() throws Exception {
        settleOpenRuns();
        final JsonObject none = GSON.fromJson(get("/api/updates/active").body(), JsonObject.class);
        assertFalse(none.has("run"), none.toString());

        final HttpResponse<String> asked = post("/api/updates", "{\"kind\":\"DOWN\",\"services\":[\"smp\"]}");
        assertEquals(202, asked.statusCode(), asked.body());
        assertEquals(
                "[\"smp\"]",
                GSON.fromJson(asked.body(), JsonObject.class).get("scope").toString());

        final JsonObject run = GSON.fromJson(get("/api/updates/active").body(), JsonObject.class)
                .getAsJsonObject("run");
        assertEquals("DOWN", run.get("kind").getAsString());
        assertEquals("[\"smp\"]", run.get("scope").toString());
        settleOpenRuns();
    }

    @Test
    void theIncidentShowsTheFailedRunAndCanQueueItsPublishedRollback() throws Exception {
        settleOpenRuns();
        final HttpResponse<String> original = post("/api/updates", "{\"kind\":\"UPDATE\",\"services\":[\"smp\"]}");
        assertEquals(202, original.statusCode(), original.body());
        final long id =
                GSON.fromJson(original.body(), JsonObject.class).get("id").getAsLong();
        sql(
                "UPDATE steward_inbox SET status = 'FAILED', stage = 'FAILED', started = now(), finished = now() WHERE id = "
                        + id);
        sql("INSERT INTO run_step (run, seq, step, service, outcome, finished) VALUES (" + id
                + ", 1, 'INSTALL', 'smp', 'DONE', now())");
        sql("INSERT INTO run_change (step, artefact, version_from, version_to) "
                + "SELECT id, 'smp', '0.1.0', '0.2.0' FROM run_step WHERE run = " + id + " AND seq = 1");

        final HttpResponse<String> incident = get("/api/updates/failed/smp");
        assertEquals(200, incident.statusCode(), incident.body());
        final JsonObject details = GSON.fromJson(incident.body(), JsonObject.class);
        assertEquals(id, details.getAsJsonObject("failed").get("id").getAsLong());
        assertEquals(
                "0.1.0",
                details.getAsJsonArray("rollback")
                        .get(0)
                        .getAsJsonObject()
                        .get("from")
                        .getAsString());

        final HttpResponse<String> rollback = post("/api/updates/" + id + "/rollback/smp", "{}");
        assertEquals(202, rollback.statusCode(), rollback.body());
        assertEquals(
                "ROLLBACK",
                GSON.fromJson(rollback.body(), JsonObject.class).get("kind").getAsString());
        settleOpenRuns();
    }

    @Test
    void aFailedRunCanBeAskedForAgainWithItsOriginalScope() throws Exception {
        settleOpenRuns();
        final HttpResponse<String> original = post("/api/updates", "{\"kind\":\"RESTART\",\"services\":[\"smp\"]}");
        assertEquals(202, original.statusCode(), original.body());
        final long id =
                GSON.fromJson(original.body(), JsonObject.class).get("id").getAsLong();
        final String retry = "/api/updates/" + id + "/retry";
        try {
            assertEquals(409, post(retry, "").statusCode());
            sql("update steward_inbox set status = 'FAILED', started = now(), finished = now(), stage = 'FAILED'"
                    + " where id = " + id);

            final HttpResponse<String> requested = post(retry, "");
            assertEquals(202, requested.statusCode(), requested.body());
            final JsonObject run = GSON.fromJson(requested.body(), JsonObject.class);
            assertTrue(run.get("id").getAsLong() > id, run.toString());
            assertEquals("RESTART", run.get("kind").getAsString());
            assertEquals("[\"smp\"]", run.get("scope").toString());
            assertEquals(409, post(retry, "").statusCode());
        } finally {
            settleOpenRuns();
        }
    }

    @Test
    void nonsenseIsNotARun() throws Exception {
        final JsonObject me = GSON.fromJson(get("/api/me").body(), JsonObject.class);
        final HttpResponse<String> refused = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + "/api/updates"))
                        .header("Content-Type", "application/json")
                        .header("X-Steward-CSRF", me.get("csrf").getAsString())
                        .POST(HttpRequest.BodyPublishers.ofString("{\"kind\":\"DELETE_EVERYTHING\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(400, refused.statusCode(), refused.body());
    }

    @Test
    void updatesListFiltersByKindsAndPaginatesByCursor() throws Exception {
        settleOpenRuns();
        final HttpResponse<String> first = post("/api/updates", "{\"kind\":\"BACKUP\"}");
        assertEquals(202, first.statusCode(), first.body());
        final long firstId =
                GSON.fromJson(first.body(), JsonObject.class).get("id").getAsLong();
        settleOpenRuns();

        final HttpResponse<String> second = post("/api/updates", "{\"kind\":\"START\",\"services\":[\"smp\"]}");
        assertEquals(202, second.statusCode(), second.body());
        final long secondId =
                GSON.fromJson(second.body(), JsonObject.class).get("id").getAsLong();
        settleOpenRuns();

        final JsonArray backupsOnly =
                GSON.fromJson(get("/api/updates?kind=BACKUP").body(), JsonArray.class);
        assertTrue(backupsOnly.size() >= 1);
        for (final var item : backupsOnly) {
            assertEquals("BACKUP", item.getAsJsonObject().get("kind").getAsString());
        }

        final HttpResponse<String> pageOne = get("/api/updates?limit=1");
        assertEquals(200, pageOne.statusCode());
        final JsonArray firstPageRows = GSON.fromJson(pageOne.body(), JsonArray.class);
        assertEquals(1, firstPageRows.size());
        assertEquals(secondId, firstPageRows.get(0).getAsJsonObject().get("id").getAsLong());
        final String nextCursor = pageOne.headers().firstValue("X-Next-Cursor").orElseThrow();

        final JsonArray pageTwo = GSON.fromJson(
                get("/api/updates?limit=1&after="
                                + java.net.URLEncoder.encode(nextCursor, java.nio.charset.StandardCharsets.UTF_8))
                        .body(),
                JsonArray.class);
        assertEquals(1, pageTwo.size());
        assertEquals(firstId, pageTwo.get(0).getAsJsonObject().get("id").getAsLong());

        assertEquals(400, get("/api/updates?kind=NO_SUCH_KIND").statusCode());
        assertEquals(400, get("/api/updates?kind=BACKUP,START").statusCode());
        assertEquals(400, get("/api/updates?before=" + secondId).statusCode());
        assertEquals(400, get("/api/updates?before=not-a-number").statusCode());
    }

    /** A grant of six million years is refused as a slip of the keyboard, and the cap is a decade. */
    @Test
    void anAbsurdGrantIsRefused() throws Exception {
        final HttpResponse<String> refused = post("/api/access/grant", "{\"discordId\":\"1\",\"days\":2147483647}");
        assertEquals(400, refused.statusCode(), refused.body());

        final HttpResponse<String> decade = post("/api/access/grant", "{\"discordId\":\"1\",\"days\":3650}");
        assertEquals(400, decade.statusCode(), decade.body());
        assertTrue(decade.body().contains("1 to 365 days"), decade.body());
    }

    /**
     * A grant from here is a row in the bot's inbox that the bot carries out, answered 202 with its id.
     *
     * Only the bot sets the role, messages the member and journals, so this side writes no journal line.
     */
    @Test
    void accessChangesAskTheBot() throws Exception {
        final long journalBefore = count("select count(*) from journal_entry");
        final String[][] asks = {
            {
                "/api/access/grant",
                "{\"discordId\":\"700000000000000007\",\"days\":30}",
                "GRANT",
                "{\"person\":\"700000000000000007\",\"days\":30}"
            },
            {
                "/api/access/revoke",
                "{\"discordId\":\"700000000000000007\"}",
                "REVOKE",
                "{\"person\":\"700000000000000007\"}"
            },
            {
                "/api/access/unlink",
                "{\"discordId\":\"700000000000000007\"}",
                "UNLINK",
                "{\"person\":\"700000000000000007\"}"
            },
            {
                "/api/people/700000000000000007/playtime",
                "{\"seconds\":3600}",
                "SET_PLAYTIME",
                "{\"person\":\"700000000000000007\",\"seconds\":3600}"
            },
        };
        for (final String[] ask : asks) {
            final HttpResponse<String> asked = post(ask[0], ask[1]);
            assertEquals(202, asked.statusCode(), ask[0] + ": " + asked.body());
            final JsonObject answer = GSON.fromJson(asked.body(), JsonObject.class);
            final String name = answer.get("id").getAsString();

            assertAsked(Long.parseLong(name.substring("bot:".length())), ask);

            final JsonObject polled = GSON.fromJson(get("/api/commands/" + name).body(), JsonObject.class);
            assertEquals("PENDING", polled.get("status").getAsString());
        }
        assertEquals(
                journalBefore,
                count("select count(*) from journal_entry"),
                "steward journalled an access change the bot will journal itself");

        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("delete from bot_inbox");
        }
    }

    private void assertAsked(final long id, final String[] ask) throws Exception {
        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.prepareStatement("select kind, written = cast(? AS jsonb) AS asked,"
                        + " written AS payload, actor_kind, actor_id from (select i.*, jsonb_strip_nulls(coalesce("
                        + " (select to_jsonb(t) from bot_grant t where t.request = i.id),"
                        + " (select to_jsonb(t) from bot_revoke t where t.request = i.id),"
                        + " (select to_jsonb(t) from bot_unlink t where t.request = i.id),"
                        + " (select to_jsonb(t) from bot_set_playtime t where t.request = i.id),"
                        + " i.payload)) - 'request' AS written from bot_inbox i) AS asked_rows"
                        + " where id = ?")) {
            statement.setString(1, ask[3]);
            statement.setLong(2, id);
            try (var row = statement.executeQuery()) {
                assertTrue(row.next(), ask[0] + " wrote no row into the bot's inbox");
                assertEquals(ask[2], row.getString("kind"));
                assertTrue(row.getBoolean("asked"), ask[0] + " asked for " + row.getString("payload"));
                assertEquals("PERSON", row.getString("actor_kind"));
                assertEquals("1", row.getString("actor_id"));
            }
        }
    }

    @Test
    void cancellingAnOverdueRequestClosesItAndAsksBunqOnce() throws Exception {
        final PaymentRequests payments = new PaymentRequests(WebFixture.postgres.dataSource());
        final PaymentRequest request = payments.open(DiscordId.of("700000000000000010"), 30, 500, 0, 24);
        sql("UPDATE payment_request SET expires = now() - interval '1 hour' WHERE id = '" + request.id() + "'");
        try {
            final String body = "{\"reference\":\"" + request.reference() + "\"}";
            final HttpResponse<String> answer = post("/api/payments/cancel", body);
            assertEquals(200, answer.statusCode(), answer.body());
            assertEquals(
                    "CANCELLED",
                    GSON.fromJson(answer.body(), JsonObject.class)
                            .get("outcome")
                            .getAsString());
            assertEquals(
                    PaymentRequestStatus.CANCELLED,
                    payments.byId(request.id()).orElseThrow().status());

            final HttpResponse<String> again = post("/api/payments/cancel", body);
            assertEquals(
                    "NOT_OPEN",
                    GSON.fromJson(again.body(), JsonObject.class).get("outcome").getAsString());
            assertEquals(
                    1,
                    count("SELECT count(*) FROM bank_cancel_tab cancel JOIN bank_inbox inbox"
                            + " ON inbox.id = cancel.request WHERE cancel.payment = '" + request.id() + "'"
                            + " AND inbox.actor_kind = 'PERSON' AND inbox.actor_id = '1'"));
            assertEquals(
                    1,
                    count("SELECT count(*) FROM journal_entry WHERE action = 'CANCEL_PAYMENT'" + " AND payment = '"
                            + request.id() + "' AND actor_id = '1'"));
            assertTrue(journalledBy("1", "CANCEL_PAYMENT").toString().contains(request.reference()));
        } finally {
            sql("DELETE FROM bank_inbox WHERE id IN (SELECT request FROM bank_cancel_tab WHERE payment = '"
                    + request.id() + "')");
            sql("DELETE FROM journal_entry WHERE payment = '" + request.id() + "'");
            sql("DELETE FROM payment_request WHERE id = '" + request.id() + "'");
        }
    }

    /** A booking by hand is booked here in one answer. The bot is only told, and the admin is the actor. */
    @Test
    void aBookingByHandIsBookedHereAndTheBotIsOnlyTold() throws Exception {
        final PaymentRequest request = new PaymentRequests(WebFixture.postgres.dataSource())
                .open(DiscordId.of("700000000000000009"), 30, 300, 0, 24);

        final String settlement = "{\"reference\":\"%s\",\"receivedCents\":300,\"note\":\"Bank transfer verified\"}";
        final JsonObject unknown = GSON.fromJson(
                post("/api/access/settle", settlement.formatted("NT-ZZZZZZ")).body(), JsonObject.class);
        assertEquals(
                400,
                post("/api/access/settle", "{\"reference\":\"%s\"}".formatted(request.reference()))
                        .statusCode());
        final HttpResponse<String> asked = post("/api/access/settle", settlement.formatted(request.reference()));
        final JsonObject booked = GSON.fromJson(asked.body(), JsonObject.class);
        final JsonObject again = GSON.fromJson(
                post("/api/access/settle", settlement.formatted(request.reference()))
                        .body(),
                JsonObject.class);

        assertEquals("UNKNOWN", unknown.get("outcome").getAsString());
        assertEquals(200, asked.statusCode(), asked.body());
        assertEquals("BOOKED", booked.get("outcome").getAsString());
        assertEquals(30, booked.get("days").getAsInt());
        assertEquals("NOT_OPEN", again.get("outcome").getAsString());
        assertEquals("PAID", again.get("was").getAsString());
        assertEquals(
                1,
                count("select count(*) from bot_inbox where kind = 'PAYMENT_BOOKED' and actor_kind = 'PERSON'"
                        + " and actor_id = '1'"));
        assertEquals(1, count("select count(*) from access_grant where source = 'PURCHASE'"));

        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("delete from bot_inbox");
        }
    }

    @Test
    void theBotsAnswerIsRead() throws Exception {
        final String name = GSON.fromJson(
                        post("/api/access/revoke", "{\"discordId\":\"700000000000000008\"}")
                                .body(),
                        JsonObject.class)
                .get("id")
                .getAsString();
        final long id = Long.parseLong(name.substring("bot:".length()));
        // Stands in for the bot, as the owner: claims everything waiting and answers this one.
        eu.nordtal.season.database.inbox.Inbox.over(
                        WebFixture.postgres.dataSource(), eu.nordtal.season.database.inbox.BotRequest.TABLE)
                .drain(request -> request.id() == id
                        ? eu.nordtal.season.database.inbox.Outcome.done(
                                new eu.nordtal.season.database.inbox.BotRequest.Revoke.Answer(2))
                        : eu.nordtal.season.database.inbox.Outcome.failed(null));

        final JsonObject polled = GSON.fromJson(get("/api/commands/" + name).body(), JsonObject.class);
        assertEquals("DONE", polled.get("status").getAsString());
        assertEquals(2, polled.getAsJsonObject("answer").get("revoked").getAsInt());

        assertEquals(404, get("/api/commands/bot:999999999").statusCode());
        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("delete from bot_inbox");
        }
    }

    @Test
    void malformedPathIdsAndOverlongMetricsWindowAnswerBadRequest() throws Exception {
        assertEquals(400, get("/api/updates/not-a-number").statusCode());
        assertEquals(400, get("/api/people/not-a-discord-id/grants").statusCode());
        assertEquals(400, get("/api/people/not-a-discord-id/payments").statusCode());
        assertEquals(
                400,
                post("/api/people/not-a-discord-id/playtime", "{\"seconds\":60}")
                        .statusCode());
        assertEquals(400, delete(http, "/api/announcements/not-a-number").statusCode());
        assertEquals(
                400,
                get("/api/metrics?subject=host&metric=load1&minutes=999999").statusCode());
    }

    @Test
    void unknownApiAndAuthRoutesAnswerJson404ForAllMethods() throws Exception {
        for (final String path : java.util.List.of("/api/does-not-exist", "/auth/does-not-exist")) {
            for (final String method : java.util.List.of("GET", "POST", "PUT", "PATCH", "DELETE")) {
                final HttpResponse<String> response = http.send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + path))
                                .method(method, HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, response.statusCode(), method + " " + path + ": " + response.body());
                final JsonObject body = GSON.fromJson(response.body(), JsonObject.class);
                assertTrue(body.has("error"), method + " " + path + " did not return JSON error: " + response.body());
            }
        }
    }
}
