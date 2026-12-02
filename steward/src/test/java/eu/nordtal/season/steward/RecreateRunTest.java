package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import eu.nordtal.season.steward.auth.TestAuthenticator;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/**
 * Tests that recreating a service is a run, that an update can confirm local builds and that a long actor is truncated.
 */
class RecreateRunTest extends WebTestSupport {

    @org.junit.jupiter.api.BeforeAll
    static void installAnnouncementTemplate() throws Exception {
        installAnnouncementFixture();
    }

    @Test
    void aRecreateIsEnteredAsARunAndNeverSentToTheAgent() throws Exception {
        final HttpResponse<String> accepted = post("/api/updates", "{\"kind\":\"RECREATE\",\"services\":[\"smp\"]}");
        try {
            assertEquals(202, accepted.statusCode(), accepted.body());
            assertEquals(
                    1,
                    count("select count(*) from steward_inbox where kind = 'RECREATE' and status = 'PENDING'"
                            + " and actor_id = '1'"),
                    "the recreate is a row the agent claims, written by the one who asked");
        } finally {
            forgetRuns();
        }
    }

    @Test
    void aRecreateOfNothingIsRefused() throws Exception {
        final HttpResponse<String> refused = post("/api/updates", "{\"kind\":\"RECREATE\"}");

        assertEquals(400, refused.statusCode(), refused.body());
        assertEquals(0, count("select count(*) from steward_inbox where kind = 'RECREATE'"));
    }

    @Test
    void anUpdateConfirmedToReplaceLocalBuildsCarriesItToTheAgent() throws Exception {
        final HttpResponse<String> accepted = post("/api/updates", "{\"kind\":\"UPDATE\",\"replaceLocal\":true}");
        try {
            assertEquals(202, accepted.statusCode(), accepted.body());
            assertEquals(
                    1,
                    count("select count(*) from steward_inbox join steward_update on request = id"
                            + " where kind = 'UPDATE' and replaces_local"));
        } finally {
            forgetRuns();
        }
    }

    @Test
    void onlyAnUpdateReplacesABuild() throws Exception {
        final HttpResponse<String> refused = post("/api/updates", "{\"kind\":\"RESTART\",\"replaceLocal\":true}");

        assertEquals(400, refused.statusCode(), refused.body());
        assertEquals(0, count("select count(*) from steward_inbox where kind = 'RESTART'"));
    }

    /**
     * Exercises every path into {@code journal_entry.actor_id} ({@code varchar(32)}) with a 32-character nickname.
     *
     * The season's writes journal the actor themselves, so that path asserts the value, not the status.
     */
    @Test
    void aLongDisplayNameIsNotAnOverflow() throws Exception {
        final String snowflake = "1234567890123456789";
        final String longName = "Archibald Fotheringay-Chumleighs";
        assertEquals(19, snowflake.length(), "a Discord snowflake is 17 to 19 digits");
        assertEquals(32, longName.length(), "32 is the longest nickname Discord accepts");
        assertEquals(54, (longName + " (" + snowflake + ")").length());

        memberId.set(snowflake);
        memberNick.set(longName);
        try {
            final HttpClient browser = browser();
            signIn(browser);
            assertLongNameSurvivesSignIn(browser, longName);
            registerAKey(browser, new TestAuthenticator(), "Archibald's key");
            assertAnnouncementAndRecreateNameTheirAsker(browser, snowflake);
            assertAccessGrantAndRevokeAreJournalled(browser, snowflake);
            assertSeasonChangesAreJournalled(browser, snowflake);
        } finally {
            memberId.set("1");
            memberNick.set("Ally");
        }
    }

    private void assertLongNameSurvivesSignIn(final HttpClient browser, final String longName) throws Exception {
        assertEquals(
                longName,
                GSON.fromJson(get(browser, "/api/me").body(), JsonObject.class)
                        .get("name")
                        .getAsString(),
                "the stand-in did not take the long name");
    }

    private void assertAnnouncementAndRecreateNameTheirAsker(final HttpClient browser, final String snowflake)
            throws Exception {
        // 1. An announcement: the request and its journal line are one transaction, so an overflow loses both.
        final var announcements =
                eu.nordtal.season.database.announce.AnnouncementBook.using(WebFixture.postgres.dataSource());
        final long draft = announcements.create(
                eu.nordtal.season.messages.document.Document.decode(
                        "{\"parts\": [{\"type\": \"TEXT\", \"lines\": [{\"text\": {\"en\": \"Tonight\"}}]}]}"),
                java.util.Map.of("en", "222", "de", "111"));
        final HttpResponse<String> asked = mutate(
                browser,
                "POST",
                "/api/announcements/" + draft + "/send",
                "",
                announcements.find(draft).orElseThrow().changed().toString());
        assertEquals(202, asked.statusCode(), asked.body());
        assertEquals(
                2,
                journalledBy(snowflake, "ANNOUNCE")
                        .getAsJsonObject("line")
                        .getAsJsonObject("args")
                        .getAsJsonObject("languages")
                        .getAsJsonArray("value")
                        .size(),
                "the line names the languages it went out in, never the asker's name");

        // 2. A recreate, which is a run: the row names who asked by the Discord id, never by "name (id)".
        try {
            assertEquals(
                    202,
                    post(browser, "/api/updates", "{\"kind\":\"RECREATE\",\"services\":[\"smp\"]}")
                            .statusCode());
            assertEquals(
                    1,
                    count("select count(*) from steward_inbox where kind = 'RECREATE' and actor_id = '" + snowflake
                            + "'"));
        } finally {
            forgetRuns();
        }
    }

    /** Picks the grant and the revoke of the test's grantee out of bot_inbox {@code i}. */
    private static final String FOR_THE_GRANTEE = " (exists (select 1 from bot_grant g where g.request = i.id"
            + " and g.person = '555000000000000001') or exists (select 1 from bot_revoke r where r.request = i.id"
            + " and r.person = '555000000000000001'))";

    private void assertAccessGrantAndRevokeAreJournalled(final HttpClient browser, final String snowflake)
            throws Exception {
        // 3. and 4. Giving and taking away access: the bot journals those, and this side writes the request.
        assertEquals(
                202,
                post(browser, "/api/access/grant", "{\"discordId\":\"555000000000000001\",\"days\":30}")
                        .statusCode());
        assertEquals(
                202,
                post(browser, "/api/access/revoke", "{\"discordId\":\"555000000000000001\"}")
                        .statusCode());
        assertEquals(
                2,
                count("select count(*) from bot_inbox i where" + FOR_THE_GRANTEE
                        + " and actor_kind = 'PERSON' and actor_id = '" + snowflake + "'"));
        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("delete from bot_inbox i where" + FOR_THE_GRANTEE);
        }
    }

    private void assertSeasonChangesAreJournalled(final HttpClient browser, final String snowflake) throws Exception {
        // 5. The launch date and maintenance, each journalled by the season's own write with the long actor.
        final JsonObject season = GSON.fromJson(get("/api/season").body(), JsonObject.class);
        final boolean maintenanceBefore = season.get("maintenance").getAsBoolean();
        assertEquals(
                200,
                post(browser, "/api/season/launch", "{\"at\":\"" + SOON + "\"}").statusCode());
        assertEquals(
                snowflake, actorOf("SET_LAUNCH_DATE"), "the season journal took a truncated actor and said nothing");
        try {
            assertEquals(
                    200,
                    post(
                                    browser,
                                    "/api/season/maintenance",
                                    "{\"on\":" + !maintenanceBefore + ",\"reason\":\"a long name should not matter\"}")
                            .statusCode());
            assertEquals(snowflake, actorOf("SET_MAINTENANCE"));
        } finally {
            post(
                    browser,
                    "/api/season/maintenance",
                    "{\"on\":" + maintenanceBefore + ",\"reason\":\"restoring the fixture\"}");
        }
    }

    private static void forgetRuns() throws Exception {
        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "delete from journal_entry where run in (select id from steward_inbox where kind in ('RECREATE', 'UPDATE'))");
            statement.execute("delete from steward_inbox where kind in ('RECREATE', 'UPDATE')");
        }
    }
}
