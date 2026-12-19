package eu.nordtal.season.database.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Drafts, schedules, sends, edits, duplicates and templates announcements against PostgreSQL and real migrations. */
class AnnouncementBookIntegrationTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("123456789012345678"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(1));
    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");
    private static final Document BYE = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Bye", "de": "Tschüss"}}]}]}""");

    private static Map<String, String> channels(final String... pairs) {
        final Map<String, String> channels = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            channels.put(pairs[i], pairs[i + 1]);
        }
        return channels;
    }

    private static List<AnnouncementBook.Delivery> deliveries(final AnnouncementBook.Announcement announcement) {
        return announcement.targets().stream()
                .map(AnnouncementBook.Target::delivery)
                .toList();
    }

    private static AnnouncementEdit.SubmitResult submitEdit(
            final AnnouncementBook steward, final long id, final Document document) {
        return steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(document, null, null, null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> null);
    }

    @Test
    void aDraftChangesUntilItIsSentAndASendPostsEachOfItsChannels() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));
        assertTrue(steward.change(id, BYE, channels("de", "333", "en", "222")), "a draft changes");
        final AnnouncementBook.Announcement draft = steward.find(id).orElseThrow();
        assertEquals(BYE, draft.document());
        assertEquals(
                List.of(
                        new AnnouncementBook.Target(
                                "de", "333", AnnouncementBook.Delivery.UNSENT, null, null, null, false),
                        new AnnouncementBook.Target(
                                "en", "222", AnnouncementBook.Delivery.UNSENT, null, null, null, false)),
                draft.targets());

        final AnnouncementBook.Sent sent = steward.send(id, ADMIN, WITHIN).orElseThrow();
        assertEquals(List.of("de", "en"), sent.languages());
        assertEquals(2, sent.requests().size());
        assertFalse(steward.change(id, HELLO, channels("en", "222")), "locked open-post channels cannot be dropped");
        assertTrue(steward.change(id, HELLO, null, null).isPresent(), "draft text remains saveable while sending");
        assertFalse(steward.delete(id), "an announcement with posts requires confirmed consequences");
        assertEquals(
                List.of(AnnouncementBook.Delivery.SENDING, AnnouncementBook.Delivery.SENDING),
                deliveries(steward.find(id).orElseThrow()));

        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final Request<BotRequest> first = bot.claim().orElseThrow();
        final Request<BotRequest> second = bot.claim().orElseThrow();
        assertEquals(sent.requests().get("de"), first.id());
        assertEquals(sent.requests().get("en"), second.id());
        final List<AnnouncementPost.Post> posts = steward.posts(id);
        assertEquals(2, posts.size());
        assertEquals(new BotRequest.PostAnnouncementLanguage(posts.get(0).id()), first.payload());
        assertEquals(new BotRequest.PostAnnouncementLanguage(posts.get(1).id()), second.payload());
    }

    @Test
    void postedRecordsMessageIdsAndErrorsAndSubmitEditDispatchesEditAnnouncement() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));
        final AnnouncementBook.Sent sent = steward.send(id, ADMIN, WITHIN).orElseThrow();
        final Request<BotRequest> deReq = bot.claim().orElseThrow();
        final Request<BotRequest> enReq = bot.claim().orElseThrow();
        final long dePost = ((BotRequest.PostAnnouncementLanguage) deReq.payload()).post();
        final long enPost = ((BotRequest.PostAnnouncementLanguage) enReq.payload()).post();

        assertTrue(botPosts.refuseWithoutIo(dePost, deReq.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS));
        bot.settle(deReq.id(), Outcome.done(null));
        final long attemptId = botPosts.claimAttempt(enPost, enReq.id(), java.util.UUID.randomUUID(), "1000")
                .orElseThrow();
        assertTrue(botPosts.completePosted(enPost, attemptId, "9900112233"));
        bot.settle(enReq.id(), Outcome.done(null));

        final AnnouncementBook.Announcement afterPost = steward.find(id).orElseThrow();
        assertNotNull(afterPost.sent(), "first confirmed Discord post sets sent");
        assertEquals(
                List.of(AnnouncementBook.Delivery.NOT_POSTED, AnnouncementBook.Delivery.POSTED), deliveries(afterPost));
        assertEquals(
                BotRequest.DeliveryError.MISSING_PERMISSIONS,
                afterPost.targets().get(0).lastError());
        assertEquals("9900112233", afterPost.targets().get(1).discordMessageId());
        assertNull(afterPost.targets().get(1).lastError());
        assertEquals(sent.requests().size(), 2);

        final AnnouncementEdit.SubmitResult edited = submitEdit(steward, id, BYE);
        assertTrue(edited.accepted());
        assertEquals(List.of("en"), List.copyOf(edited.requests().keySet()));
        assertTrue(steward.find(id).orElseThrow().targets().get(1).editing(), "queued edit shows before claim");
        assertFalse(steward.find(id).orElseThrow().targets().get(0).editing(), "unposted language is not edited");
        final Request<BotRequest> editReq = bot.claim().orElseThrow();
        final Long pinnedRevision = steward.edits(id).getFirst().revision();
        assertNotNull(pinnedRevision, "submitEdit pins an immutable delivery revision");
        assertEquals(
                new BotRequest.EditAnnouncement(
                        id, pinnedRevision, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9900112233"))),
                editReq.payload());

        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long editId = botEdits.claimEdit(editReq.id(), "en", java.util.UUID.randomUUID())
                .orElseThrow();
        final Instant now = Instant.now();
        assertTrue(botEdits.completeApplied(editId, now, now, now, pinnedRevision));
        final var editOutcomes = List.of(new BotRequest.EditAnnouncement.Edited("en", true, null));
        bot.settle(editReq.id(), Outcome.done(new BotRequest.EditAnnouncement.Answer(editOutcomes)));

        final AnnouncementBook.Announcement afterEdit = steward.find(id).orElseThrow();
        assertEquals(BYE, afterEdit.document());
        assertNotNull(afterEdit.targets().get(1).editedAt());
        assertFalse(afterEdit.targets().get(1).editing(), "a settled edit no longer waits");
        assertNull(afterEdit.targets().get(1).lastError());
    }

    @Test
    void retryAfterEditingAPartialSendFreezesTheEditedDocument() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final var botSource = database.dataSourceAs(DatabaseRole.DISCORD_BOT);
        final AnnouncementBook asBot = AnnouncementBook.using(botSource);
        final AnnouncementPosts botPosts = AnnouncementPosts.using(botSource);
        final Inbox<BotRequest> bot = Inbox.over(botSource, BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, row -> {
                    assertEquals(HELLO, row.document());
                    return new AnnouncementBook.DeliveryDraft(
                            "original", Map.of("de", "{\"content\":\"Hallo\"}", "en", "{\"content\":\"Hello\"}"));
                })
                .orElseThrow();
        final Request<BotRequest> deReq = bot.claim().orElseThrow();
        final Request<BotRequest> enReq = bot.claim().orElseThrow();
        final long dePost = ((BotRequest.PostAnnouncementLanguage) deReq.payload()).post();
        final long enPost = ((BotRequest.PostAnnouncementLanguage) enReq.payload()).post();
        assertTrue(botPosts.refuseWithoutIo(dePost, deReq.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS));
        bot.settle(deReq.id(), Outcome.done(null));
        final long attemptId = botPosts.claimAttempt(enPost, enReq.id(), java.util.UUID.randomUUID(), "1000")
                .orElseThrow();
        assertTrue(botPosts.completePosted(enPost, attemptId, "9900112233"));
        bot.settle(enReq.id(), Outcome.done(null));
        assertEquals("original", asBot.delivery(id).orElseThrow().source());

        final AnnouncementEdit.SubmitResult edited = submitEdit(steward, id, BYE);
        assertTrue(edited.accepted());
        assertEquals(List.of("en"), List.copyOf(edited.requests().keySet()));
        final AnnouncementBook.Sent retry = steward.send(id, ADMIN, WITHIN, null, false, row -> {
                    assertEquals(BYE, row.document());
                    return new AnnouncementBook.DeliveryDraft(
                            "edited", Map.of("de", "{\"content\":\"Tschüss\"}", "en", "{\"content\":\"Bye\"}"));
                })
                .orElseThrow();

        assertEquals(List.of("de"), retry.languages());
        final AnnouncementPost.Post deRetryPost = steward.posts(id).stream()
                .filter(post -> post.language().equals("de") && post.state() == AnnouncementPost.State.PENDING)
                .findFirst()
                .orElseThrow();
        final AnnouncementBook.FrozenDelivery delivery =
                asBot.deliveryRevision(deRetryPost.revision()).orElseThrow();
        assertEquals("edited", delivery.source());
        final AnnouncementBook.FrozenTarget target = delivery.targets().getFirst();
        assertEquals("de", target.language());
        assertEquals("111", target.channel());
        assertEquals(
                "Tschüss",
                JsonParser.parseString(target.payload())
                        .getAsJsonObject()
                        .get("content")
                        .getAsString());
    }

    @Test
    void dispatchRequiresTheObservedScheduleEvenAfterReplacingItWithTheSameTimeAndActor() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = steward.create(HELLO, channels("en", "222"));
        final Instant dueAt = Instant.parse("2026-12-01T12:00:00Z");
        final var pending = Schedule.within(Duration.ofMinutes(1));

        assertTrue(steward.schedule(id, dueAt, ADMIN));
        final AnnouncementBook.Due observed = steward.dueScheduled(dueAt).getFirst();
        assertTrue(steward.unschedule(id));
        assertTrue(steward.schedule(
                        id,
                        dueAt,
                        ADMIN,
                        steward.find(id).orElseThrow().changed(),
                        row -> new AnnouncementBook.DeliveryDraft("approved", Map.of("en", "{\"content\":\"Hello\"}")))
                .isPresent());

        assertTrue(steward.dispatch(observed, pending, _ -> null).isEmpty());
        assertFalse(steward.unscheduleIf(observed));
        final AnnouncementBook.Due replacement = steward.dueScheduled(dueAt).getFirst();
        assertTrue(steward.dispatch(replacement, pending, _ -> {
                    throw new AssertionError("A scheduled delivery is already approved");
                })
                .orElseThrow()
                .request()
                .isPresent());
        assertEquals("approved", steward.delivery(id).orElseThrow().source());
    }

    @Test
    void schedulingDuplicatingAndTemplatesWorkAsExpected() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long draftId = steward.create(HELLO, channels("en", "222"));
        final Instant due = Instant.parse("2026-12-01T12:00:00Z");

        assertTrue(steward.schedule(draftId, due, ADMIN));
        assertFalse(steward.change(draftId, BYE, channels("en", "222")), "a scheduled draft cannot change");
        final AnnouncementBook.Announcement scheduled = steward.find(draftId).orElseThrow();
        assertEquals(due, scheduled.scheduledAt());
        assertEquals(ADMIN, scheduled.scheduledBy());
        assertEquals(List.of(), steward.dueScheduled(due.minusSeconds(1)));
        assertEquals(
                List.of(new AnnouncementBook.Due(draftId, due, ADMIN, scheduled.changed())), steward.dueScheduled(due));

        assertTrue(steward.unschedule(draftId));
        assertNull(steward.find(draftId).orElseThrow().scheduledAt());
        assertTrue(steward.change(draftId, HELLO, channels("en", "222")), "an unscheduled draft can change again");

        final long copyId = steward.duplicate(draftId).orElseThrow();
        assertEquals(HELLO, steward.find(copyId).orElseThrow().document());
        assertEquals(1, steward.find(copyId).orElseThrow().targets().size());

        final long templateId = steward.createTemplate("Maintenance", HELLO);
        assertEquals(1, steward.templates().size());
        assertEquals("Maintenance", steward.templates().getFirst().name());
        assertTrue(steward.changeTemplate(templateId, "Downtime", BYE));
        assertEquals("Downtime", steward.findTemplate(templateId).orElseThrow().name());
        assertEquals(BYE, steward.findTemplate(templateId).orElseThrow().document());
        assertTrue(steward.deleteTemplate(templateId));
        assertTrue(steward.templates().isEmpty());
    }

    @Test
    void unscheduleIfPreservesANewerScheduleFromAnotherAdmin() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long draftId = steward.create(HELLO, channels("en", "222"));
        final Instant firstDue = Instant.parse("2026-12-01T12:00:00Z");
        final Instant secondDue = Instant.parse("2026-12-01T13:00:00Z");
        final Actor otherAdmin = Actor.person(DiscordId.of("987654321098765432"));

        assertTrue(steward.schedule(draftId, firstDue, ADMIN));
        assertTrue(steward.schedule(draftId, secondDue, otherAdmin));

        assertFalse(
                steward.unscheduleIf(draftId, firstDue, ADMIN),
                "stale schedule expectation must not clear a newer schedule");
        assertFalse(
                steward.unscheduleIf(draftId, secondDue, ADMIN),
                "mismatched scheduler must not clear another admin's schedule");
        final AnnouncementBook.Announcement preserved = steward.find(draftId).orElseThrow();
        assertEquals(secondDue, preserved.scheduledAt());
        assertEquals(otherAdmin, preserved.scheduledBy());

        assertTrue(steward.unscheduleIf(draftId, secondDue, otherAdmin));
        assertNull(steward.find(draftId).orElseThrow().scheduledAt());
        assertNull(steward.find(draftId).orElseThrow().scheduledBy());
    }

    @Test
    void createAndChangeRejectMissingUploadImagesAndAcceptStoredOnes() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final DocumentStore documents = DocumentStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Document missingImage = Document.decode("""
                {"parts": [{"type": "GALLERY", "media": ["upload://999999"]}]}""");
        assertThrows(IllegalArgumentException.class, () -> steward.create(missingImage, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> steward.createTemplate("Bad", missingImage));

        final long draftId = steward.create(HELLO, Map.of());
        assertThrows(IllegalArgumentException.class, () -> steward.change(draftId, missingImage, Map.of()));

        final long imageId = documents.upload("image/png", new byte[] {1, 2, 3, 4}, ADMIN);
        final Document validImage =
                Document.decode("{\"parts\": [{\"type\": \"GALLERY\", \"media\": [\"upload://" + imageId + "\"]}]}");
        assertTrue(steward.change(draftId, validImage, Map.of()));
        assertEquals(validImage, steward.find(draftId).orElseThrow().document());
    }
}
