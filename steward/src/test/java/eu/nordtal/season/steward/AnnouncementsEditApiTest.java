package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementEdit;
import eu.nordtal.season.database.announce.AnnouncementEdits;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.game.Announcements;
import eu.nordtal.season.steward.texts.RequestRefused;
import io.javalin.http.Context;
import java.lang.reflect.Proxy;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Tests live PATCH approval, unresolved-write acknowledgement, retries, inspect and deleted targets over HTTP. */
class AnnouncementsEditApiTest extends WebTestSupport {

    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");
    private static final Document DOC_A = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision A", "de": "Revision A DE"}}]}]}""");
    private static final Document DOC_B = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision B", "de": "Revision B DE"}}]}]}""");
    private static final Document DOC_C = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision C", "de": "Revision C DE"}}]}]}""");

    @BeforeAll
    static void installTemplate() throws Exception {
        installAnnouncementFixture();
    }

    private static AnnouncementBook book() {
        return AnnouncementBook.using(WebFixture.postgres.dataSource());
    }

    private static HttpResponse<String> change(
            final String method, final long id, final String action, final String body) throws Exception {
        return mutate(
                method,
                "/api/announcements/" + id + action,
                body,
                book().find(id).map(row -> row.changed().toString()).orElse(Instant.EPOCH.toString()));
    }

    private static JsonObject findSent(final long id) throws Exception {
        final HttpResponse<String> all = get("/api/announcements");
        assertEquals(200, all.statusCode(), all.body());
        final JsonArray sent = GSON.fromJson(all.body(), JsonObject.class).getAsJsonArray("sent");
        return sent.asList().stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(one -> one.get("id").getAsLong() == id)
                .findFirst()
                .orElseThrow();
    }

    private static long createAndPostEnglish(final String messageId) throws Exception {
        sql("UPDATE bot_inbox SET status = 'CANCELLED', finished = now() WHERE status = 'PENDING'");
        final long id = book().create(HELLO, Map.of("en", "222"));
        final HttpResponse<String> sent = change("POST", id, "/send", "");
        assertEquals(202, sent.statusCode(), sent.body());
        final long postReqId = commandId(sent, "en");
        final AnnouncementPosts botPosts = AnnouncementPosts.using(WebFixture.postgres.dataSource());
        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        botInbox.drain(request -> {
            if (request.id() == postReqId && request.payload() instanceof final BotRequest.PostAnnouncementLanguage l) {
                final long attempt = botPosts.claimAttempt(l.post(), request.id(), UUID.randomUUID(), "100")
                        .orElseThrow();
                botPosts.completePosted(l.post(), attempt, messageId);
                return Outcome.done(null);
            }
            return Outcome.failed(null);
        });
        return id;
    }

    private static long commandId(final HttpResponse<String> response, final String language) {
        return Long.parseLong(GSON.fromJson(response.body(), JsonObject.class)
                .getAsJsonObject("ids")
                .get(language)
                .getAsString()
                .split(":", -1)[1]);
    }

    private static String editBody(
            final Document doc, final String approvalKey, final String messageId, final String ackJson) {
        return "{\"document\":" + doc.json()
                + ",\"channels\":{\"en\":\"222\"}"
                + ",\"approvalKey\":\"" + approvalKey + "\""
                + ",\"expectedTargets\":[{\"language\":\"en\",\"channel\":\"222\",\"messageId\":\"" + messageId
                + "\"}]"
                + (ackJson == null ? "" : ",\"acknowledgements\":" + ackJson)
                + "}";
    }

    @Test
    void pinnedRevisionSurvivesLaterSaveAndTestBeforeBotConsumesEdit() throws Exception {
        final long id = createAndPostEnglish("987654321");
        final HttpResponse<String> editA = change("POST", id, "/edit", editBody(DOC_A, "pin-a", "987654321", null));
        assertEquals(202, editA.statusCode(), editA.body());
        final long editAReqId = commandId(editA, "en");

        assertEquals(
                204,
                change("PUT", id, "", "{\"document\":" + DOC_C.json() + ",\"channels\":{\"en\":\"222\"}}")
                        .statusCode());
        assertEquals(
                202,
                post("/api/announcements/" + id + "/test", "{\"language\":\"en\",\"document\":" + DOC_C.json() + "}")
                        .statusCode());

        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final var queued = (BotRequest.EditAnnouncement)
                botInbox.find(editAReqId).orElseThrow().payload();
        final String frozen = book().deliveryRevision(queued.revision())
                .orElseThrow()
                .targets()
                .getFirst()
                .payload();
        assertTrue(frozen.contains("Revision A"), frozen);
        assertFalse(frozen.contains("Revision C"), frozen);
    }

    @Test
    void unresolvedAcknowledgementAndApprovalKeyRetryWorkOverHttp() throws Exception {
        final long id = createAndPostEnglish("987654322");
        final HttpResponse<String> editA = change("POST", id, "/edit", editBody(DOC_A, "op1-a", "987654322", null));
        assertEquals(202, editA.statusCode(), editA.body());

        final HttpResponse<String> unacked = change("POST", id, "/edit", editBody(DOC_B, "op1-b", "987654322", null));
        assertEquals(409, unacked.statusCode(), unacked.body());
        final JsonObject conflictA = GSON.fromJson(unacked.body(), JsonObject.class);
        assertEquals("editAcknowledgementRequired", conflictA.get("code").getAsString());
        final long editAId = firstUnresolved(conflictA).get("id").getAsLong();

        final String changedBeforeB = book().find(id).orElseThrow().changed().toString();
        final String ackA = "{\"en\":{\"editId\":" + editAId + ",\"state\":\"PENDING\"}}";
        final String bodyB = editBody(DOC_B, "op1-b", "987654322", ackA);
        final HttpResponse<String> editB = mutate("POST", "/api/announcements/" + id + "/edit", bodyB, changedBeforeB);
        assertEquals(202, editB.statusCode(), editB.body());
        final HttpResponse<String> retryB = mutate("POST", "/api/announcements/" + id + "/edit", bodyB, changedBeforeB);
        assertEquals(202, retryB.statusCode(), retryB.body());
        assertEquals(editB.body(), retryB.body());
        assertEquals(2, book().edits(id).size());
        assertEquals(AnnouncementEdit.State.SUPERSEDED, book().edits(id).get(0).state());
    }

    @Test
    void concurrentOperatorsAndClaimBoundaryReturnRefreshedConflictOverHttp() throws Exception {
        final long id = createAndPostEnglish("987654324");
        assertEquals(
                202,
                change("POST", id, "/edit", editBody(DOC_A, "c-a", "987654324", null))
                        .statusCode());
        final long editAId = book().edits(id).getFirst().id();
        final String changedBeforeB = book().find(id).orElseThrow().changed().toString();
        final String ackA = "{\"en\":{\"editId\":" + editAId + ",\"state\":\"PENDING\"}}";
        final HttpResponse<String> editB = mutate(
                "POST",
                "/api/announcements/" + id + "/edit",
                editBody(DOC_B, "c-b", "987654324", ackA),
                changedBeforeB);
        assertEquals(202, editB.statusCode(), editB.body());
        final long editBId = book().edits(id).get(1).id();

        final HttpResponse<String> op2Stale = mutate(
                "POST",
                "/api/announcements/" + id + "/edit",
                editBody(DOC_C, "op2-c", "987654324", ackA),
                changedBeforeB);
        assertEquals(409, op2Stale.statusCode(), op2Stale.body());
        assertEquals(
                editBId,
                firstUnresolved(GSON.fromJson(op2Stale.body(), JsonObject.class))
                        .get("id")
                        .getAsLong());

        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final AnnouncementEdits botEdits = AnnouncementEdits.using(WebFixture.postgres.dataSource());
        final long editBReqId = commandId(editB, "en");
        assertEquals(editBReqId, botInbox.claim().orElseThrow().id());
        assertEquals(
                editBId, botEdits.claimEdit(editBReqId, "en", UUID.randomUUID()).orElseThrow());

        final String ackBPending = "{\"en\":{\"editId\":" + editBId + ",\"state\":\"PENDING\"}}";
        final HttpResponse<String> boundary =
                change("POST", id, "/edit", editBody(DOC_C, "op2-c2", "987654324", ackBPending));
        assertEquals(409, boundary.statusCode(), boundary.body());
        assertEquals(
                "IN_FLIGHT",
                firstUnresolved(GSON.fromJson(boundary.body(), JsonObject.class))
                        .get("state")
                        .getAsString());

        final String ackBInFlight = "{\"en\":{\"editId\":" + editBId + ",\"state\":\"IN_FLIGHT\"}}";
        final HttpResponse<String> editC =
                change("POST", id, "/edit", editBody(DOC_C, "op2-c3", "987654324", ackBInFlight));
        assertEquals(202, editC.statusCode(), editC.body());
    }

    private static JsonObject firstUnresolved(final JsonObject conflict) {
        return conflict.getAsJsonArray("unresolvedEdits").get(0).getAsJsonObject();
    }

    @Test
    void inspectQueuesReadbackAndDeletedTargetBlocksEditWhilePreservingSaveTestAndDuplicate() throws Exception {
        final long id = createAndPostEnglish("987654323");
        final HttpResponse<String> editA = change("POST", id, "/edit", editBody(DOC_A, "del-a", "987654323", null));
        assertEquals(202, editA.statusCode(), editA.body());

        final HttpResponse<String> inspected =
                post("/api/announcements/" + id + "/inspect", "{\"languages\":[\"en\"]}");
        assertEquals(202, inspected.statusCode(), inspected.body());
        assertTrue(findSent(id)
                .getAsJsonArray("targets")
                .get(0)
                .getAsJsonObject()
                .get("readbackRequested")
                .getAsBoolean());

        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final AnnouncementEdits botEdits = AnnouncementEdits.using(WebFixture.postgres.dataSource());
        final long reqId = commandId(editA, "en");
        assertEquals(reqId, botInbox.claim().orElseThrow().id());
        final long editId = botEdits.claimEdit(reqId, "en", UUID.randomUUID()).orElseThrow();
        final Instant now = Instant.now();
        assertTrue(botEdits.completeDeletedTarget(editId, now, now));

        final JsonObject target = findSent(id).getAsJsonArray("targets").get(0).getAsJsonObject();
        assertEquals("POSTED", target.get("delivery").getAsString());
        assertEquals("987654323", target.get("discordMessageId").getAsString());
        assertEquals("DELETED", target.get("observedState").getAsString());
        assertEquals("MESSAGE_NOT_FOUND", target.get("lastError").getAsString());

        final HttpResponse<String> blocked =
                change("POST", id, "/edit", "{\"document\":" + DOC_C.json() + ",\"channels\":{\"en\":\"222\"}}");
        assertEquals(409, blocked.statusCode(), blocked.body());
        assertTrue(blocked.body().contains("deleted in Discord"), blocked.body());
        assertEquals(
                204,
                change("PUT", id, "", "{\"document\":" + DOC_C.json() + ",\"channels\":{\"en\":\"222\"}}")
                        .statusCode());
        assertEquals(
                202,
                post("/api/announcements/" + id + "/test", "{\"language\":\"en\",\"document\":" + DOC_C.json() + "}")
                        .statusCode());
        assertEquals(201, post("/api/announcements/" + id + "/duplicate", "").statusCode());
    }

    @Test
    void revokedAdminIsRefusedOnLiveEdit() {
        final Announcements announcements = new Announcements(
                book(),
                _ -> new DiscordAuth.Account("700000000000000202", "Revoked"),
                _ -> false,
                _ -> {},
                Optional::empty,
                Map::of,
                List::of,
                Map::of,
                () -> "",
                Clock.systemUTC(),
                () -> {});
        final Context ctx = (Context) Proxy.newProxyInstance(
                Context.class.getClassLoader(),
                new Class<?>[] {Context.class},
                (_, method, _) -> switch (method.getName()) {
                    case "pathParam" -> "1";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        final RequestRefused refused = assertThrows(RequestRefused.class, () -> announcements.edit(ctx));
        assertEquals(403, refused.status());
        assertEquals("steward.answer.not-admin", refused.why().key());
    }

    @Test
    void commandStatusMapsUnsettledAndDeletedTargetEditsAccurately() throws Exception {
        final long id = createAndPostEnglish("987654330");
        final HttpResponse<String> editA = change("POST", id, "/edit", editBody(DOC_A, "cmd-a", "987654330", null));
        assertEquals(202, editA.statusCode(), editA.body());
        final String lineId = GSON.fromJson(editA.body(), JsonObject.class)
                .getAsJsonObject("ids")
                .get("en")
                .getAsString();
        final long reqId = commandId(editA, "en");

        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final AnnouncementEdits botEdits = AnnouncementEdits.using(WebFixture.postgres.dataSource());
        assertEquals(reqId, botInbox.claim().orElseThrow().id());
        final long editId = botEdits.claimEdit(reqId, "en", UUID.randomUUID()).orElseThrow();
        final Instant now = Instant.now();
        assertTrue(botEdits.completeAmbiguous(editId, BotRequest.DeliveryError.TIMED_OUT, now));
        botInbox.settle(
                reqId,
                Outcome.done(new BotRequest.EditAnnouncement.Answer(List.of(
                        new BotRequest.EditAnnouncement.Edited("en", false, BotRequest.DeliveryError.TIMED_OUT)))));

        final HttpResponse<String> unsettledCmd = get("/api/commands/" + lineId);
        assertEquals(200, unsettledCmd.statusCode(), unsettledCmd.body());
        final JsonObject unsettledJson = GSON.fromJson(unsettledCmd.body(), JsonObject.class);
        assertEquals("DONE", unsettledJson.get("status").getAsString(), unsettledCmd.body());
        assertFalse(unsettledJson.has("result"), unsettledCmd.body());

        assertTrue(botEdits.completeDeletedTarget(editId, now.plusSeconds(1), now.plusSeconds(1)));
        final HttpResponse<String> deletedCmd = get("/api/commands/" + lineId);
        assertEquals(200, deletedCmd.statusCode(), deletedCmd.body());
        final JsonObject deletedJson = GSON.fromJson(deletedCmd.body(), JsonObject.class);
        assertEquals("FAILED", deletedJson.get("status").getAsString(), deletedCmd.body());
        assertEquals(
                "steward.said.announcement-deleted",
                deletedJson.getAsJsonObject("result").get("key").getAsString());
    }

    @Test
    void testWithObservedFlagSendsObservedRevisionPayloadInsteadOfNewerApproval() throws Exception {
        final long id = createAndPostEnglish("987654331");
        final long initialRev =
                book().find(id).orElseThrow().targets().getFirst().observedRevision();
        final HttpResponse<String> editB = change("POST", id, "/edit", editBody(DOC_B, "obs-b", "987654331", null));
        assertEquals(202, editB.statusCode(), editB.body());

        final HttpResponse<String> tested =
                post("/api/announcements/" + id + "/test", "{\"language\":\"en\",\"observed\":true}");
        assertEquals(202, tested.statusCode(), tested.body());
        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final BotRequest.PreviewPayload preview = botInbox.claim()
                .map(req -> req.payload() instanceof BotRequest.PreviewPayload p ? p : null)
                .orElseGet(() -> botInbox.claim()
                        .map(req -> req.payload() instanceof BotRequest.PreviewPayload p ? p : null)
                        .orElseThrow());
        assertEquals(initialRev, preview.approval());
        assertTrue(preview.payload().contains("Hello"), preview.payload());
        assertFalse(preview.payload().contains("Revision B"), preview.payload());
    }
}
