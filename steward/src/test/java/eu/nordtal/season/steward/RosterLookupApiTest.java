package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.JournalAction;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Tests targeted identity lookup, journal identity enrichment and avatar base URL on {@code /api/me}. */
class RosterLookupApiTest extends WebTestSupport {

    @Test
    void peopleLookupRoutesBeforePersonIdAndValidatesInput() throws Exception {
        final String u1 = "710000000000000101";
        final String u2 = "710000000000000102";
        final UUID mc2 = UUID.fromString("22222222-3333-4444-5555-666666666666");
        sql("INSERT INTO discord_user (discord_id, discord_username, discord_display_name) VALUES"
                + " ('" + u1 + "', 'lookup_alpha', 'LookupAlpha'),"
                + " ('" + u2 + "', 'lookup_beta', 'LookupBeta')");
        sql("INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES" + " ('" + u2 + "', '" + mc2
                + "', 'BetaMC')");
        try {
            final HttpResponse<String> empty = get("/api/people/lookup");
            assertEquals(200, empty.statusCode(), empty.body());
            assertEquals(
                    0,
                    GSON.fromJson(empty.body(), JsonObject.class)
                            .getAsJsonArray("items")
                            .size());

            final String undashed = mc2.toString().replace("-", "");
            final HttpResponse<String> batch = get("/api/people/lookup?discord=" + u1 + "&mc=" + undashed);
            assertEquals(200, batch.statusCode(), batch.body());
            final JsonArray items =
                    GSON.fromJson(batch.body(), JsonObject.class).getAsJsonArray("items");
            assertEquals(2, items.size(), batch.body());

            final HttpResponse<String> search = get("/api/people/lookup?q=LookupAl&limit=5");
            assertEquals(200, search.statusCode(), search.body());
            final JsonArray hits =
                    GSON.fromJson(search.body(), JsonObject.class).getAsJsonArray("items");
            assertEquals(1, hits.size(), search.body());
            assertEquals(u1, hits.get(0).getAsJsonObject().get("discordId").getAsString());

            final String tooMany = IntStream.range(0, 51)
                    .mapToObj(i -> String.format("71000000000000%04d", i))
                    .collect(Collectors.joining(","));
            assertEquals(400, get("/api/people/lookup?discord=" + tooMany).statusCode());
            assertEquals(400, get("/api/people/lookup?discord=not-an-id").statusCode());
            assertEquals(400, get("/api/people/lookup?mc=not-a-uuid").statusCode());
        } finally {
            sql("DELETE FROM account_link WHERE discord_id IN ('" + u1 + "', '" + u2 + "')");
            sql("DELETE FROM discord_user WHERE discord_id IN ('" + u1 + "', '" + u2 + "')");
        }
    }

    @Test
    void journalPageIncludesIdentitiesForActorSubjectMcUuidAndMentions() throws Exception {
        final String actorId = "710000000000000201";
        final String subjectId = "710000000000000202";
        final String mentionedId = "710000000000000203";
        final UUID mcUuid = UUID.fromString("33333333-4444-5555-6666-777777777777");
        sql("INSERT INTO discord_user (discord_id, discord_username, discord_display_name) VALUES"
                + " ('" + actorId + "', 'j_actor', 'JournalActor'),"
                + " ('" + subjectId + "', 'j_subject', 'JournalSubject'),"
                + " ('" + mentionedId + "', 'j_mentioned', 'JournalMentioned')");
        sql("INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES" + " ('" + subjectId + "', '" + mcUuid
                + "', 'SubjectMC')");
        final AuditDirectory audit = AuditDirectory.using(WebFixture.postgres.dataSource());
        final String marker = "lookup-mention-marker";
        audit.record(new AuditLine(
                JournalAction.RESET_TRACK,
                Actor.person(DiscordId.of(actorId)),
                DiscordId.of(subjectId),
                mcUuid,
                new JournalDetail.TrackReset(marker + " @" + mentionedId)));
        try {
            final HttpResponse<String> response = get("/api/journal?q=" + actorId);
            assertEquals(200, response.statusCode(), response.body());
            final JsonObject body = GSON.fromJson(response.body(), JsonObject.class);
            final JsonObject identities = body.getAsJsonObject("identities");
            assertEquals(
                    "JournalActor",
                    identities
                            .getAsJsonObject(actorId)
                            .get("discordDisplayName")
                            .getAsString());
            assertEquals(
                    "JournalSubject",
                    identities
                            .getAsJsonObject(subjectId)
                            .get("discordDisplayName")
                            .getAsString());
            assertEquals(
                    "SubjectMC",
                    identities.getAsJsonObject(mcUuid.toString()).get("mcName").getAsString());
            assertEquals(
                    "JournalMentioned",
                    identities
                            .getAsJsonObject(mentionedId)
                            .get("discordDisplayName")
                            .getAsString());
        } finally {
            sql("DELETE FROM journal_entry WHERE actor_id = '" + actorId + "'");
            sql("DELETE FROM account_link WHERE discord_id = '" + subjectId + "'");
            sql("DELETE FROM discord_user WHERE discord_id IN ('" + actorId + "', '" + subjectId + "', '" + mentionedId
                    + "')");
        }
    }

    @Test
    void meIncludesMinecraftHeadBaseUrlOnlyWhenSignedIn() throws Exception {
        final HttpResponse<String> signedIn = get("/api/me");
        assertEquals(200, signedIn.statusCode(), signedIn.body());
        final JsonObject signedInBody = GSON.fromJson(signedIn.body(), JsonObject.class);
        assertTrue(!signedInBody.get("minecraftHeadBaseUrl").getAsString().isBlank(), signedIn.body());

        final HttpResponse<String> signedOut = get(browser(), "/api/me");
        assertEquals(200, signedOut.statusCode(), signedOut.body());
        final JsonObject signedOutBody = GSON.fromJson(signedOut.body(), JsonObject.class);
        assertEquals("", signedOutBody.get("minecraftHeadBaseUrl").getAsString(), signedOut.body());
    }
}
