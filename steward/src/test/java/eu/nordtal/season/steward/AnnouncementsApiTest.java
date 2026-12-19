package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.steward.game.Announcements;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Sends, edits, duplicates, schedules and templates announcements through Steward's HTTP routes. */
class AnnouncementsApiTest extends WebTestSupport {

    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");

    private static final Document UPDATED = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello updated", "de": "Hallo aktualisiert"}}]}]}""");

    @org.junit.jupiter.api.BeforeAll
    static void installAnnouncementTemplate() throws Exception {
        installAnnouncementFixture();
    }

    @org.junit.jupiter.api.BeforeEach
    void isolateAnnouncementState() throws Exception {
        sql("UPDATE bot_inbox SET status = 'CANCELLED', finished = now() WHERE status = 'PENDING'");
        sql("UPDATE announcement SET scheduled_at = NULL, scheduled_by_kind = NULL, scheduled_by_id = NULL"
                + " WHERE scheduled_at IS NOT NULL");
    }

    private static AnnouncementBook book() {
        return AnnouncementBook.using(WebFixture.postgres.dataSource());
    }

    private static Map<String, String> bothChannels() {
        final Map<String, String> channels = new LinkedHashMap<>();
        channels.put("de", "111");
        channels.put("en", "222");
        return channels;
    }

    private static String draftJson(final Document document, final Map<String, String> channels) {
        return "{\"document\": " + document.json() + ", \"channels\": " + GSON.toJson(channels) + "}";
    }

    private static JsonObject find(final String list, final long id) throws Exception {
        final HttpResponse<String> all = get("/api/announcements");
        assertEquals(200, all.statusCode(), all.body());
        final JsonArray announcements =
                GSON.fromJson(all.body(), JsonObject.class).getAsJsonArray(list);
        return announcements.asList().stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(one -> one.get("id").getAsLong() == id)
                .findFirst()
                .orElseThrow(() -> new AssertionError(id + " is not among the " + list + ": " + all.body()));
    }

    private static HttpResponse<String> change(
            final String method, final long id, final String action, final String body) throws Exception {
        return mutate(
                method,
                "/api/announcements/" + id + action,
                body,
                book().find(id).map(row -> row.changed().toString()).orElse(Instant.EPOCH.toString()));
    }

    private static List<String> deliveries(final JsonObject announcement) {
        return announcement.getAsJsonArray("targets").asList().stream()
                .map(target -> target.getAsJsonObject().get("language").getAsString() + " "
                        + target.getAsJsonObject().get("delivery").getAsString())
                .toList();
    }

    private static JsonObject line(final JsonObject ids, final String tag) throws Exception {
        return GSON.fromJson(get("/api/commands/" + ids.get(tag).getAsString()).body(), JsonObject.class);
    }

    private static void settleBotSend(
            final JsonObject ids, final String refusedLang, final String postedLang, final String messageId) {
        final AnnouncementPosts botPosts = AnnouncementPosts.using(WebFixture.postgres.dataSource());
        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final long refusedReq =
                Long.parseLong(ids.get(refusedLang).getAsString().split(":", -1)[1]);
        final long postedReq = Long.parseLong(ids.get(postedLang).getAsString().split(":", -1)[1]);
        botInbox.drain(request -> {
            if (request.payload() instanceof final BotRequest.PostAnnouncementLanguage lang) {
                if (request.id() == refusedReq) {
                    botPosts.refuseWithoutIo(lang.post(), request.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS);
                    return Outcome.done(null);
                }
                if (request.id() == postedReq) {
                    final long attempt = botPosts.claimAttempt(
                                    lang.post(), request.id(), java.util.UUID.randomUUID(), "100")
                            .orElseThrow();
                    botPosts.completePosted(lang.post(), attempt, messageId);
                    return Outcome.done(null);
                }
            }
            return Outcome.failed(null);
        });
    }

    @Test
    void aDraftWithAMalformedChannelOrUnconfiguredLanguageIsRefused() throws Exception {
        final long before = count("SELECT count(*) FROM announcement");
        assertEquals(400, post("/api/announcements", "not json").statusCode());
        assertEquals(
                400,
                post("/api/announcements", "{\"document\": {\"parts\": []}, \"channels\": {\"EN x\": \"222\"}}")
                        .statusCode());
        assertEquals(
                400,
                post("/api/announcements", "{\"document\": {\"parts\": []}, \"channels\": {\"en\": \"#news\"}}")
                        .statusCode());
        final HttpResponse<String> unconfiguredChannel =
                post("/api/announcements", draftJson(HELLO, Map.of("fr", "222")));
        assertEquals(400, unconfiguredChannel.statusCode(), unconfiguredChannel.body());
        assertTrue(
                unconfiguredChannel.body().contains("Language fr is not configured in network language settings."),
                unconfiguredChannel.body());
        final Document frenchDoc = Document.decode("""
                {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "fr": "Bonjour"}}]}]}""");
        final HttpResponse<String> unconfiguredDoc =
                post("/api/announcements", draftJson(frenchDoc, Map.of("en", "222")));
        assertEquals(400, unconfiguredDoc.statusCode(), unconfiguredDoc.body());
        assertTrue(
                unconfiguredDoc.body().contains("Language fr is not configured in network language settings."),
                unconfiguredDoc.body());
        final HttpResponse<String> unconfiguredTemplate =
                post("/api/announcement-templates", "{\"name\": \"French\", \"document\": " + frenchDoc.json() + "}");
        assertEquals(400, unconfiguredTemplate.statusCode(), unconfiguredTemplate.body());
        assertTrue(
                unconfiguredTemplate.body().contains("Language fr is not configured in network language settings."),
                unconfiguredTemplate.body());
        assertEquals(before, count("SELECT count(*) FROM announcement"), "a refused draft was written");
    }

    @Test
    void aMissingLineTextIsRefusedForDraftsAndTemplates() throws Exception {
        final String document = """
                {"parts": [{"type": "TEXT", "lines": [{}]}]}""";
        final HttpResponse<String> draft =
                post("/api/announcements", "{\"document\": " + document + ", \"channels\": {\"en\": \"222\"}}");
        assertEquals(400, draft.statusCode(), draft.body());
        final HttpResponse<String> template =
                post("/api/announcement-templates", "{\"name\": \"Update\", \"document\": " + document + "}");
        assertEquals(400, template.statusCode(), template.body());
    }

    @Test
    void aSendPostsEachChannelEditUpdatesPostedMessageAndRetryPostsOnlyTheLanguageThatFailed() throws Exception {
        final long id = book().create(HELLO, bothChannels());
        assertEquals(List.of("de UNSENT", "en UNSENT"), deliveries(find("drafts", id)));

        final HttpResponse<String> sent = change("POST", id, "/send", "");
        assertEquals(202, sent.statusCode(), sent.body());
        final JsonObject ids = GSON.fromJson(sent.body(), JsonObject.class).getAsJsonObject("ids");
        assertEquals(2, ids.size(), sent.body());
        assertEquals("PENDING", line(ids, "en").get("status").getAsString());
        assertEquals(List.of("de SENDING", "en SENDING"), deliveries(find("drafts", id)));

        // Stands in for the bot: posts English with message id and refuses German without I/O.
        settleBotSend(ids, "de", "en", "987654321");
        assertEquals("DONE", line(ids, "en").get("status").getAsString());
        assertFalse(line(ids, "en").has("result"));
        final JsonObject german = line(ids, "de");
        assertEquals("FAILED", german.get("status").getAsString(), german.toString());
        assertEquals(
                "steward.said.not-announced",
                german.getAsJsonObject("result").get("key").getAsString());
        assertEquals(List.of("de NOT_POSTED", "en POSTED"), deliveries(find("sent", id)));
        assertEquals(409, change("DELETE", id, "", "").statusCode(), "a sent announcement stays");

        final Map<String, String> movedPosted = new LinkedHashMap<>(bothChannels());
        movedPosted.put("en", "333");
        assertEquals(
                409,
                change("PUT", id, "", draftJson(UPDATED, movedPosted)).statusCode(),
                "a posted language keeps its channel");
        final Map<String, String> movedOpen = new LinkedHashMap<>(bothChannels());
        movedOpen.put("de", "333");
        assertEquals(
                204,
                change("PUT", id, "", draftJson(UPDATED, movedOpen)).statusCode(),
                "an open language allows a channel fix before retry");
        final Map<String, String> movedOpenOnEdit = new LinkedHashMap<>(bothChannels());
        movedOpenOnEdit.put("de", "444");
        final HttpResponse<String> editedViaHttp = change("POST", id, "/edit", draftJson(UPDATED, movedOpenOnEdit));
        assertEquals(202, editedViaHttp.statusCode(), editedViaHttp.body());
        assertEquals(
                "444",
                book().find(id).orElseThrow().targets().stream()
                        .filter(target -> target.language().equals("de"))
                        .findFirst()
                        .orElseThrow()
                        .channel(),
                "POST /edit must persist open-language channel overrides instead of dropping them");

        final HttpResponse<String> retried = change("POST", id, "/send", "");
        assertEquals(202, retried.statusCode(), retried.body());
        assertEquals(
                List.of("de"),
                List.copyOf(GSON.fromJson(retried.body(), JsonObject.class)
                        .getAsJsonObject("ids")
                        .keySet()),
                "the retry posts German alone");
    }

    @Test
    void cancelPerLanguageAndSafeRemovalKeepReceiptsReadableAndDetectConsequenceDrift() throws Exception {
        sql("UPDATE bot_inbox SET status = 'CANCELLED', finished = now() WHERE status = 'PENDING'");
        final long id = book().create(HELLO, bothChannels());
        final HttpResponse<String> sent = change("POST", id, "/send", "");
        assertEquals(202, sent.statusCode(), sent.body());
        final long deRequestId = Long.parseLong(GSON.fromJson(sent.body(), JsonObject.class)
                .getAsJsonObject("ids")
                .get("de")
                .getAsString()
                .split(":", -1)[1]);

        // Cancel English while both are queued.
        final HttpResponse<String> cancelled = change("POST", id, "/cancel", "{\"languages\":[\"en\"]}");
        assertEquals(200, cancelled.statusCode(), cancelled.body());
        assertEquals(
                List.of("en"),
                GSON.fromJson(cancelled.body(), JsonObject.class).getAsJsonArray("cancelled").asList().stream()
                        .map(com.google.gson.JsonElement::getAsString)
                        .toList());

        // Snapshot removal consequences while German is still QUEUED.
        final JsonObject beforeClaim = find("drafts", id);
        final String staleDeleteBody = "{\"consequences\":" + beforeClaim.getAsJsonArray("removalConsequences") + "}";

        // Bot claims German and moves it IN_FLIGHT -> cancelling German now returns 409, DELETE returns 409 drift.
        claimPostInFlight(deRequestId);

        assertEquals(
                409, change("POST", id, "/cancel", "{\"languages\":[\"de\"]}").statusCode());
        assertEquals(
                409,
                change("POST", id, "/cancel", "").statusCode(),
                "empty cancel body must also conflict when an open post is already claimed");

        final HttpResponse<String> drifted = change("DELETE", id, "", staleDeleteBody);
        assertEquals(409, drifted.statusCode(), drifted.body());
        final JsonObject driftBody = GSON.fromJson(drifted.body(), JsonObject.class);
        assertEquals("consequencesChanged", driftBody.get("code").getAsString());
        final JsonObject firstDrift =
                driftBody.getAsJsonArray("consequences").get(0).getAsJsonObject();
        assertEquals("KEEP_IN_FLIGHT", firstDrift.get("consequence").getAsString());

        // Confirming the refreshed consequences removes the draft and keeps receipts readable on GET /id.
        final String freshDeleteBody = "{\"consequences\":" + driftBody.getAsJsonArray("consequences") + "}";
        final HttpResponse<String> removed = mutate(
                "DELETE",
                "/api/announcements/" + id,
                freshDeleteBody,
                driftBody.get("changed").getAsString());
        assertEquals(204, removed.statusCode(), removed.body());

        final HttpResponse<String> receiptResp = get("/api/announcements/" + id);
        assertEquals(200, receiptResp.statusCode(), receiptResp.body());
        final JsonObject receipt = GSON.fromJson(receiptResp.body(), JsonObject.class);
        assertTrue(receipt.has("removed"), receiptResp.body());
        assertEquals(2, receipt.getAsJsonArray("posts").size(), receiptResp.body());
    }

    private static void claimPostInFlight(final long expectedRequestId) {
        final AnnouncementPosts botPosts = AnnouncementPosts.using(WebFixture.postgres.dataSource());
        final Inbox<BotRequest> botInbox = Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE);
        final var claimed = botInbox.claim().orElseThrow();
        assertEquals(expectedRequestId, claimed.id(), "bot must claim this test's German request");
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        assertTrue(botPosts.claimAttempt(postId, claimed.id(), java.util.UUID.randomUUID(), "100")
                .isPresent());
    }

    @Test
    void partialSendOnScheduledDraftReturns409AndKeepsSchedule() throws Exception {
        final long id = book().create(HELLO, bothChannels());
        final Instant future = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        try {
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\": \"" + future + "\"}")
                            .statusCode());
            final HttpResponse<String> refused = change("POST", id, "/send", "{\"languages\":[\"en\"]}");
            assertEquals(409, refused.statusCode(), refused.body());
            assertTrue(refused.body().contains("This announcement is scheduled."), refused.body());
            assertEquals(
                    future.toString(), find("drafts", id).get("scheduledAt").getAsString());
        } finally {
            change("PUT", id, "/schedule", "{\"scheduledAt\": null}");
            change("DELETE", id, "", "");
        }
    }

    @Test
    void duplicateScheduleAndTemplatesWorkOverHttp() throws Exception {
        final long id = book().create(HELLO, bothChannels());
        assertEquals(
                428,
                mutate("PUT", "/api/announcements/" + id, draftJson(UPDATED, bothChannels()), "")
                        .statusCode());
        assertEquals(
                409,
                mutate("PUT", "/api/announcements/" + id, draftJson(UPDATED, bothChannels()), Instant.EPOCH.toString())
                        .statusCode());
        final HttpResponse<String> duplicated = post("/api/announcements/" + id + "/duplicate", "");
        assertEquals(201, duplicated.statusCode(), duplicated.body());
        final long copyId =
                GSON.fromJson(duplicated.body(), JsonObject.class).get("id").getAsLong();
        assertTrue(copyId > 0 && copyId != id);

        final Instant future = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        final HttpResponse<String> scheduled = change("PUT", id, "/schedule", "{\"scheduledAt\": \"" + future + "\"}");
        assertEquals(204, scheduled.statusCode(), scheduled.body());
        assertEquals(
                "\"%s\"".formatted(book().find(id).orElseThrow().changed()),
                scheduled.headers().firstValue("ETag").orElse(null),
                "schedule returns the updated revision in ETag");
        assertEquals(future.toString(), find("drafts", id).get("scheduledAt").getAsString());
        final HttpResponse<String> unscheduled = change("PUT", id, "/schedule", "{\"scheduledAt\": null}");
        assertEquals(204, unscheduled.statusCode(), unscheduled.body());
        assertEquals(
                "\"%s\"".formatted(book().find(id).orElseThrow().changed()),
                unscheduled.headers().firstValue("ETag").orElse(null),
                "unschedule returns the updated revision in ETag");
        assertFalse(find("drafts", id).has("scheduledAt"));

        final long templateId = book().createTemplate("Weekly update", HELLO);
        final HttpResponse<String> listed = get("/api/announcements");
        assertEquals(200, listed.statusCode());
        final JsonObject body = GSON.fromJson(listed.body(), JsonObject.class);
        assertTrue(body.getAsJsonArray("templates").asList().stream()
                .anyMatch(el -> el.getAsJsonObject().get("id").getAsLong() == templateId));
        assertEquals(
                204,
                mutate(
                                "DELETE",
                                "/api/announcement-templates/" + templateId,
                                "",
                                book().templates().stream()
                                        .filter(row -> row.id() == templateId)
                                        .findFirst()
                                        .orElseThrow()
                                        .changed()
                                        .toString())
                        .statusCode());
    }

    @Test
    void aDraftWithoutAChannelIsNotSentAndADraftIsDeleted() throws Exception {
        final long id = book().create(HELLO, Map.of());
        assertEquals(400, change("POST", id, "/send", "").statusCode());
        assertEquals(404, post("/api/announcements/999999/send", "").statusCode());
        assertEquals(204, change("DELETE", id, "", "").statusCode());
        assertEquals(404, change("DELETE", id, "", "").statusCode());
    }

    @Test
    void scheduledPreviewsKeepTheirApprovedWordsWhenABuildingBlockChanges() throws Exception {
        final String key = "snippets.frozen-announcement";
        final String path = "/api/translation-blocks/" + key;
        assertEquals(
                200,
                put(path, "{\"name\":\"Greeting\",\"texts\":{\"en\":\"Original wording\"}}")
                        .statusCode());
        final Document source = Document.decode("""
                {"parts":[{"type":"TEXT","lines":[{"text":{"en":"{@snippets.frozen-announcement}"}}]}]}""");
        final long id = book().create(source, Map.of("en", "222"));
        final Instant when = Instant.now().plusSeconds(3600);
        try {
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\":\"" + when + "\"}")
                            .statusCode());
            final JsonObject approved = find("drafts", id);
            final JsonObject previews = approved.getAsJsonObject("frozenPreviews");
            assertTrue(previews.toString().contains("Original wording"), approved.toString());
            final JsonObject catalog =
                    GSON.fromJson(get("/api/translation-blocks").body(), JsonObject.class);
            final String revision = catalog.getAsJsonArray("blocks").asList().stream()
                    .map(com.google.gson.JsonElement::getAsJsonObject)
                    .filter(block -> block.get("key").getAsString().equals(key))
                    .findFirst()
                    .orElseThrow()
                    .get("revision")
                    .getAsString();

            assertEquals(
                    200,
                    mutate("PUT", path, "{\"name\":\"Greeting\",\"texts\":{\"en\":\"New wording\"}}", revision)
                            .statusCode());
            final JsonObject refreshed = find("drafts", id);
            assertEquals(previews, refreshed.getAsJsonObject("frozenPreviews"));
            assertTrue(refreshed.get("sourceChanged").getAsBoolean(), refreshed.toString());
        } finally {
            change("DELETE", id, "", "");
        }
    }

    @Test
    void savingAScheduledOrSentAnnouncementWritesTheDraftAndAsksTheBotForNothing() throws Exception {
        final long id = book().create(HELLO, bothChannels());
        final Instant future = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        try {
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\": \"" + future + "\"}")
                            .statusCode());
            final JsonObject approved = find("drafts", id).getAsJsonObject("frozenPreviews");
            final long inboxBefore = count("SELECT count(*) FROM bot_inbox");

            final HttpResponse<String> saved = change("PUT", id, "", draftJson(UPDATED, bothChannels()));

            assertEquals(204, saved.statusCode(), saved.body());
            assertEquals(UPDATED, book().find(id).orElseThrow().document());
            assertEquals(inboxBefore, count("SELECT count(*) FROM bot_inbox"), "a save asks the bot for nothing");
            final JsonObject after = find("drafts", id);
            assertEquals(future.toString(), after.get("scheduledAt").getAsString(), "the schedule stays");
            assertEquals(approved, after.getAsJsonObject("frozenPreviews"), "the approved message stays");
            assertTrue(after.get("sourceChanged").getAsBoolean(), "the saved draft differs from the approval");

            final Map<String, String> moved = new LinkedHashMap<>(bothChannels());
            moved.put("de", "333");
            final HttpResponse<String> refused = change("PUT", id, "", draftJson(UPDATED, moved));
            assertEquals(409, refused.statusCode(), refused.body());
            assertTrue(refused.body().contains("Cancel the schedule before changing its channels."), refused.body());
        } finally {
            change("DELETE", id, "", "");
        }
    }

    @Test
    void aPrivateTestSendsTheExactRenderedDraftPayloadAndKeepsItAfterABlockChange() throws Exception {
        final String key = "snippets.tested-announcement";
        final String path = "/api/translation-blocks/" + key;
        assertEquals(
                200,
                put(path, "{\"name\":\"Greeting\",\"texts\":{\"en\":\"Tested wording\"}}")
                        .statusCode());
        final Document source = Document.decode("""
                {"parts":[{"type":"TEXT","lines":[{"text":{"en":"{@snippets.tested-announcement}"}}]}]}""");
        final long id = book().create(HELLO, Map.of("en", "222"));
        try {
            final HttpResponse<String> drafted = post(
                    "/api/announcements/" + id + "/test", "{\"language\":\"en\",\"document\":" + source.json() + "}");
            assertEquals(202, drafted.statusCode(), drafted.body());
            final BotRequest.PreviewPayload sent = previewOf(drafted);
            assertEquals("en", sent.language());
            assertTrue(sent.payload().contains("Tested wording"), sent.payload());
            assertEquals(null, sent.revision(), "an unsaved stand names no saved revision");
            assertEquals(null, sent.approval());
            final JsonObject draftedRun = commandOf(drafted);
            assertEquals(
                    "en", draftedRun.getAsJsonObject("answer").get("language").getAsString());
            assertFalse(draftedRun.getAsJsonObject("answer").has("revision"));
            assertFalse(draftedRun.getAsJsonObject("answer").has("approval"));
            assertEquals(HELLO, book().find(id).orElseThrow().document(), "a test saves nothing");

            final Instant savedAt = book().find(id).orElseThrow().changed();
            final HttpResponse<String> savedDraft = post(
                    "/api/announcements/" + id + "/test",
                    "{\"language\":\"en\",\"document\":" + HELLO.json() + ",\"revision\":\"" + savedAt + "\"}");
            assertEquals(202, savedDraft.statusCode(), savedDraft.body());
            assertEquals(savedAt, previewOf(savedDraft).revision(), "a saved draft records its author revision");
            final JsonObject savedRun = commandOf(savedDraft);
            assertEquals(
                    savedAt.toString(),
                    savedRun.getAsJsonObject("answer").get("revision").getAsString());
            assertFalse(savedRun.getAsJsonObject("answer").has("approval"));

            final String revision = blockRevision(key);
            assertEquals(
                    200,
                    mutate("PUT", path, "{\"name\":\"Greeting\",\"texts\":{\"en\":\"Later wording\"}}", revision)
                            .statusCode());
            assertEquals(sent, previewOf(drafted), "the queued test keeps what it rendered");
        } finally {
            change("DELETE", id, "", "");
        }
    }

    @Test
    void aPrivateTestWithoutADocumentSendsTheApprovedFrozenPayload() throws Exception {
        final long id = book().create(HELLO, Map.of("en", "222"));
        try {
            assertEquals(
                    409,
                    post("/api/announcements/" + id + "/test", "{\"language\":\"en\"}")
                            .statusCode(),
                    "a draft without an approval has no approved message to test");
            final Instant when = Instant.now().plusSeconds(3600);
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\":\"" + when + "\"}")
                            .statusCode());
            final HttpResponse<String> frozen = post("/api/announcements/" + id + "/test", "{\"language\":\"en\"}");
            assertEquals(202, frozen.statusCode(), frozen.body());
            final BotRequest.PreviewPayload sent = previewOf(frozen);
            final AnnouncementBook.Announcement row = book().find(id).orElseThrow();
            assertEquals(
                    book().deliveryOf(row).orElseThrow().targets().getFirst().payload(),
                    sent.payload(),
                    "the test of an approved announcement sends its frozen payload");
            assertEquals(null, sent.revision());
            assertEquals(row.deliveryRevision(), sent.approval());
            final JsonObject frozenRun = commandOf(frozen);
            assertEquals(
                    "en", frozenRun.getAsJsonObject("answer").get("language").getAsString());
            assertEquals(
                    row.deliveryRevision().longValue(),
                    frozenRun.getAsJsonObject("answer").get("approval").getAsLong());
            assertFalse(frozenRun.getAsJsonObject("answer").has("revision"));
        } finally {
            change("PUT", id, "/schedule", "{\"scheduledAt\": null}");
            change("DELETE", id, "", "");
        }
    }

    @Test
    void aLiveEditPinsItsApprovalSoALaterSaveMarksSourceChangedWithoutAlteringThePendingEdit() throws Exception {
        final long id = book().create(HELLO, Map.of("en", "222"));
        final HttpResponse<String> sent = change("POST", id, "/send", "");
        assertEquals(202, sent.statusCode(), sent.body());
        final long asked = Long.parseLong(GSON.fromJson(sent.body(), JsonObject.class)
                .getAsJsonObject("ids")
                .get("en")
                .getAsString()
                .split(":", -1)[1]);
        final AnnouncementPosts botPosts = AnnouncementPosts.using(WebFixture.postgres.dataSource());
        Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE).drain(request -> {
            if (request.id() == asked && request.payload() instanceof final BotRequest.PostAnnouncementLanguage lang) {
                final long attempt = botPosts.claimAttempt(
                                lang.post(), request.id(), java.util.UUID.randomUUID(), "100")
                        .orElseThrow();
                botPosts.completePosted(lang.post(), attempt, "987654321");
                return Outcome.done(null);
            }
            return Outcome.failed(null);
        });

        final HttpResponse<String> edited = change("POST", id, "/edit", draftJson(UPDATED, Map.of("en", "222")));
        assertEquals(202, edited.statusCode(), edited.body());
        final String approvedPayload =
                book().delivery(id).orElseThrow().targets().getFirst().payload();
        assertTrue(approvedPayload.contains("Hello updated"), approvedPayload);
        assertFalse(find("sent", id).get("sourceChanged").getAsBoolean());

        final Document later = Document.decode("""
                {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Unapproved draft"}}]}]}""");
        final long inboxBefore = count("SELECT count(*) FROM bot_inbox");
        assertEquals(
                204,
                change("PUT", id, "", draftJson(later, Map.of("en", "222"))).statusCode());
        assertEquals(
                inboxBefore, count("SELECT count(*) FROM bot_inbox"), "a sent draft save asks the bot for nothing");
        assertEquals(later, book().find(id).orElseThrow().document());
        assertEquals(
                approvedPayload,
                book().delivery(id).orElseThrow().targets().getFirst().payload(),
                "a later draft save must not change the pending edit's approved payload");
        final JsonObject refreshed = find("sent", id);
        assertTrue(refreshed.get("sourceChanged").getAsBoolean(), refreshed.toString());
        assertTrue(refreshed.getAsJsonObject("frozenPreviews").toString().contains("Hello updated"));
    }

    @Test
    void aLegacyApprovalWithoutAnAuthorHashReportsSourceChangedAfterADraftSave() throws Exception {
        final long id = book().create(HELLO, Map.of("en", "222"));
        final Instant when = Instant.now().plusSeconds(3600);
        try {
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\":\"" + when + "\"}")
                            .statusCode());
            final long revision = book().find(id).orElseThrow().deliveryRevision();
            sql("UPDATE announcement_delivery_revision SET source = split_part(source, '#', 1) WHERE id = " + revision);
            assertFalse(find("drafts", id).get("sourceChanged").getAsBoolean());

            assertEquals(
                    204,
                    change("PUT", id, "", draftJson(UPDATED, Map.of("en", "222")))
                            .statusCode());
            assertTrue(
                    find("drafts", id).get("sourceChanged").getAsBoolean(),
                    "a literal draft edit must mark a legacy approval as changed");
        } finally {
            change("PUT", id, "/schedule", "{\"scheduledAt\": null}");
            change("DELETE", id, "", "");
        }
    }

    @Test
    void savingAScheduledDraftSucceedsAfterAnExistingTargetLanguageIsRemovedFromNetworkSettings() throws Exception {
        final long id = book().create(HELLO, bothChannels());
        final Instant future = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        final eu.nordtal.season.database.setting.SettingStore store =
                eu.nordtal.season.database.setting.SettingStore.using(WebFixture.postgres.dataSource());
        try {
            assertEquals(
                    204,
                    change("PUT", id, "/schedule", "{\"scheduledAt\": \"" + future + "\"}")
                            .statusCode());
            store.change(
                    eu.nordtal.season.database.setting.SettingStore.NETWORK,
                    "language-and-time",
                    Map.of("languages", "[\"en\"]"),
                    Actor.STEWARD,
                    _ -> true);

            final HttpResponse<String> saved = change("PUT", id, "", draftJson(UPDATED, bothChannels()));
            assertEquals(204, saved.statusCode(), saved.body());
            assertEquals(UPDATED, book().find(id).orElseThrow().document());

            final HttpResponse<String> dropped = change("PUT", id, "", draftJson(UPDATED, Map.of("en", "222")));
            assertEquals(409, dropped.statusCode(), dropped.body());
        } finally {
            store.change(
                    eu.nordtal.season.database.setting.SettingStore.NETWORK,
                    "language-and-time",
                    java.util.Collections.singletonMap("languages", null),
                    Actor.STEWARD,
                    _ -> true);
            change("PUT", id, "/schedule", "{\"scheduledAt\": null}");
            change("DELETE", id, "", "");
        }
    }

    @Test
    void aPrivateDocumentTestRefusesUnstoredUploadImagesAndReportsUndrawableWhenRendererReturnsNothing()
            throws Exception {
        final long id = book().create(HELLO, Map.of("en", "222"));
        try {
            final Document missingUpload = Document.decode("""
                    {"parts": [{"type": "GALLERY", "media": ["upload://999999"]}]}""");
            final long inboxBefore = count("SELECT count(*) FROM bot_inbox");
            final HttpResponse<String> refused = post(
                    "/api/announcements/" + id + "/test",
                    "{\"language\":\"en\",\"document\":" + missingUpload.json() + "}");
            assertEquals(400, refused.statusCode(), refused.body());
            assertTrue(refused.body().contains("upload://999999"), refused.body());
            assertEquals(inboxBefore, count("SELECT count(*) FROM bot_inbox"), "a refused test queues nothing");

            final Announcements noRenderer = new Announcements(
                    book(),
                    ctx -> {
                        throw new UnsupportedOperationException();
                    },
                    _ -> true,
                    _ -> {},
                    Optional::empty,
                    Map::of,
                    () -> List.of("en", "de"),
                    Map::of,
                    () -> "",
                    Clock.systemUTC(),
                    () -> {});
            final String body = "{\"language\":\"en\",\"document\":" + HELLO.json() + "}";
            final io.javalin.http.Context ctx = (io.javalin.http.Context) java.lang.reflect.Proxy.newProxyInstance(
                    io.javalin.http.Context.class.getClassLoader(),
                    new Class<?>[] {io.javalin.http.Context.class},
                    (_, method, args) -> switch (method.getName()) {
                        case "pathParam" -> Long.toString(id);
                        case "body" -> body;
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            final eu.nordtal.season.steward.texts.RequestRefused failed = org.junit.jupiter.api.Assertions.assertThrows(
                    eu.nordtal.season.steward.texts.RequestRefused.class, () -> noRenderer.test(ctx));
            assertEquals(422, failed.status());
            assertEquals("steward.answer.draft-undrawable", failed.why().key());
        } finally {
            change("DELETE", id, "", "");
        }
    }

    private static JsonObject commandOf(final HttpResponse<String> asked) throws Exception {
        final String commandId =
                GSON.fromJson(asked.body(), JsonObject.class).get("id").getAsString();
        final HttpResponse<String> status = get("/api/commands/" + commandId);
        assertEquals(200, status.statusCode(), status.body());
        return GSON.fromJson(status.body(), JsonObject.class);
    }

    private static String blockRevision(final String key) throws Exception {
        final JsonObject catalog = GSON.fromJson(get("/api/translation-blocks").body(), JsonObject.class);
        return catalog.getAsJsonArray("blocks").asList().stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(block -> block.get("key").getAsString().equals(key))
                .findFirst()
                .orElseThrow()
                .get("revision")
                .getAsString();
    }

    private static BotRequest.PreviewPayload previewOf(final HttpResponse<String> asked) {
        final long request = Long.parseLong(GSON.fromJson(asked.body(), JsonObject.class)
                .get("id")
                .getAsString()
                .replaceAll("\\D", ""));
        return (BotRequest.PreviewPayload) Inbox.over(WebFixture.postgres.dataSource(), BotRequest.TABLE)
                .find(request)
                .orElseThrow()
                .payload();
    }

    @Test
    void dispatchScheduledUnschedulesWhenSchedulerLostAdminAccess() throws Exception {
        final String revokedId = "700000000000000201";
        sql("INSERT INTO discord_user (discord_id, admin) VALUES ('" + revokedId + "', false)"
                + " ON CONFLICT (discord_id) DO UPDATE SET admin = false");
        final long revokedDraft = book().create(HELLO, bothChannels());
        final long activeDraft = book().create(UPDATED, bothChannels());
        // Keep due in the future for Web's real-clock 15 s dispatcher while past due for this test's fixed clock.
        final Instant now = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        final Instant due = now.minusSeconds(60);
        try {
            assertTrue(book().schedule(revokedDraft, due, Actor.person(DiscordId.of(revokedId))));
            assertTrue(book().schedule(activeDraft, due, Actor.person(DiscordId.of("1"))));

            final AtomicInteger notifications = new AtomicInteger();
            final Announcements announcements = new Announcements(
                    book(),
                    ctx -> {
                        throw new UnsupportedOperationException();
                    },
                    AdminTree.using(WebFixture.postgres.dataSource())::isAdmin,
                    doc -> {},
                    Optional::empty,
                    Map::of,
                    List::of,
                    Map::of,
                    () -> "",
                    Clock.fixed(now, ZoneOffset.UTC),
                    notifications::incrementAndGet);

            final long inboxBefore = count("SELECT count(*) FROM bot_inbox WHERE kind = 'POST_ANNOUNCEMENT_LANGUAGE'");
            assertEquals(1, announcements.dispatchScheduled());
            assertEquals(1, notifications.get());
            assertEquals(
                    inboxBefore + 2, count("SELECT count(*) FROM bot_inbox WHERE kind = 'POST_ANNOUNCEMENT_LANGUAGE'"));

            final AnnouncementBook.Announcement revokedAfter =
                    book().find(revokedDraft).orElseThrow();
            assertEquals(null, revokedAfter.sent(), "revoked scheduler announcement must not be sent");
            assertEquals(null, revokedAfter.scheduledAt(), "revoked scheduler announcement must be unscheduled");

            final AnnouncementBook.Announcement activeAfter =
                    book().find(activeDraft).orElseThrow();
            assertEquals(null, activeAfter.sent(), "sent stays null until Discord confirms a post");
            assertEquals(null, activeAfter.scheduledAt(), "dispatch consumes the schedule");
            assertEquals(
                    List.of(AnnouncementBook.Delivery.SENDING, AnnouncementBook.Delivery.SENDING),
                    activeAfter.targets().stream()
                            .map(AnnouncementBook.Target::delivery)
                            .toList());
        } finally {
            sql("DELETE FROM bot_inbox WHERE id IN (SELECT request FROM announcement_post" + " WHERE announcement IN ("
                    + revokedDraft + ", " + activeDraft + "))");
            sql("DELETE FROM announcement_post WHERE announcement IN (" + revokedDraft + ", " + activeDraft + ")");
            sql("DELETE FROM announcement WHERE id IN (" + revokedDraft + ", " + activeDraft + ")");
            sql("DELETE FROM discord_user WHERE discord_id = '" + revokedId + "'");
        }
    }
}
