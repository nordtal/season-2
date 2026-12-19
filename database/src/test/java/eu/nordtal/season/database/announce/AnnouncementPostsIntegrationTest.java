package eu.nordtal.season.database.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Covers Create effects, holder takeover, per-language cancellation, removal consequences and receipt retention. */
class AnnouncementPostsIntegrationTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("123456789012345678"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(2));
    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");

    private static Map<String, String> channels(final String... pairs) {
        final Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static AnnouncementBook.DeliveryDraft draft(final String source) {
        return new AnnouncementBook.DeliveryDraft(
                source,
                Map.of(
                        "de", "{\"components\":[{\"type\":10,\"content\":\"Hallo\"}]}",
                        "en", "{\"components\":[{\"type\":10,\"content\":\"Hello\"}]}"));
    }

    @Test
    void failedSendStaysDraftReusesAbsentPostOnRetryAndKeepsOpenChannelsEditable() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));

        final AnnouncementBook.Sent first =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        assertNull(steward.find(id).orElseThrow().sent(), "0 of 2 posted keeps the announcement a draft");

        final Request<BotRequest> deReq = bot.claim().orElseThrow();
        final Request<BotRequest> enReq = bot.claim().orElseThrow();
        final long dePost = ((BotRequest.PostAnnouncementLanguage) deReq.payload()).post();
        final long enPost = ((BotRequest.PostAnnouncementLanguage) enReq.payload()).post();
        assertTrue(botPosts.refuseWithoutIo(dePost, deReq.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS));
        assertTrue(botPosts.refuseWithoutIo(enPost, enReq.id(), BotRequest.DeliveryError.CHANNEL_NOT_FOUND));
        bot.settle(deReq.id(), Outcome.done(null));
        bot.settle(enReq.id(), Outcome.done(null));

        final AnnouncementBook.Announcement afterFail = steward.find(id).orElseThrow();
        assertNull(afterFail.sent(), "all absent stays a draft");
        assertEquals(
                AnnouncementBook.Delivery.NOT_POSTED, afterFail.targets().get(0).delivery());
        assertEquals(
                AnnouncementBook.Delivery.NOT_POSTED, afterFail.targets().get(1).delivery());

        // Retry of the same revision reuses the ABSENT post row and marker.
        final AnnouncementBook.Sent retry = steward.send(id, ADMIN, WITHIN, null, false, Set.of("de"), _ -> draft("v1"))
                .orElseThrow();
        assertEquals(List.of("de"), retry.languages());
        final Request<BotRequest> retryReq = bot.claim().orElseThrow();
        assertEquals(dePost, ((BotRequest.PostAnnouncementLanguage) retryReq.payload()).post());
        assertNotEquals(first.requests().get("de"), retry.requests().get("de"));

        // English has no open post so its channel stays editable while German is sending.
        assertTrue(steward.change(id, HELLO, channels("de", "111", "en", "333")));
        assertFalse(steward.change(id, HELLO, channels("de", "999", "en", "333")));
    }

    @Test
    void holderTakeOverOrphansDeadAttemptsClassifiesLegacyRunningAndCancelsLegacyPending() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> stewardInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.STEWARD), BotRequest.TABLE);
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);

        final long modernId = steward.create(HELLO, channels("en", "222"));
        final var _ = steward.send(modernId, ADMIN, WITHIN, null, false, _ -> draft("v1"))
                .orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        final UUID oldHolder = UUID.randomUUID();
        final long attemptId =
                botPosts.claimAttempt(postId, claimed.id(), oldHolder, "100").orElseThrow();

        final long legacyRunningId = steward.create(HELLO, channels("de", "111"));
        final long legacyRunReq = submitLegacy(stewardInbox, legacyRunningId, "de", "111");
        assertEquals(legacyRunReq, botInbox.claim().orElseThrow().id());
        final long legacyPendingId = steward.create(HELLO, channels("en", "222"));
        final long legacyPendReq = submitLegacy(stewardInbox, legacyPendingId, "en", "222");

        final AnnouncementPost.TakeOver taken = botPosts.takeOverHolder(UUID.randomUUID());
        assertEquals(new AnnouncementPost.TakeOver(1, 1, 1, 1), taken);

        final AnnouncementPost.Post modernPost = botPosts.find(postId).orElseThrow();
        assertEquals(AnnouncementPost.State.UNSETTLED, modernPost.state());
        assertEquals(BotRequest.DeliveryError.REQUEST_INTERRUPTED, modernPost.reason());
        assertEquals(attemptId, modernPost.attempts().getFirst().id());
        assertEquals(
                AnnouncementPost.AttemptResult.ORPHANED,
                modernPost.attempts().getFirst().result());

        final List<AnnouncementPost.Post> legacyPosts = steward.posts(legacyRunningId);
        assertEquals(1, legacyPosts.size());
        assertTrue(legacyPosts.getFirst().legacy());
        assertEquals(
                BotRequest.DeliveryError.LEGACY_UNVERIFIABLE,
                legacyPosts.getFirst().reason());
        assertEquals(
                InboxStatus.CANCELLED,
                botInbox.find(legacyPendReq).orElseThrow().status());
    }

    private static long submitLegacy(
            final Inbox<BotRequest> inbox, final long announcementId, final String language, final String channel) {
        return inbox.submit(
                        new BotRequest.PostAnnouncement(
                                announcementId, List.of(new BotRequest.PostAnnouncement.Target(language, channel))),
                        ADMIN,
                        WITHIN)
                .id();
    }

    @Test
    void perLanguageCancellationUsesInboxGuardAndRefusesAfterBotClaim() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));

        final AnnouncementBook.Sent sent =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        // Bot claims German, leaving English PENDING.
        final Request<BotRequest> deClaimed = bot.claim().orElseThrow();
        assertEquals(sent.requests().get("de"), deClaimed.id());

        // Cancelling English succeeds per language.
        final AnnouncementPost.CancelResult enCancel = steward.cancel(id, null, Set.of("en"));
        assertTrue(enCancel.found());
        assertFalse(enCancel.conflict());
        assertEquals(List.of("en"), enCancel.cancelled());
        assertEquals(
                InboxStatus.CANCELLED,
                bot.find(sent.requests().get("en")).orElseThrow().status());

        // Cancelling already-claimed German conflicts and rolls back.
        final AnnouncementPost.CancelResult deCancel = steward.cancel(id, null, Set.of("de"));
        assertTrue(deCancel.conflict());
        assertEquals(List.of(), deCancel.cancelled());
        assertEquals(InboxStatus.RUNNING, bot.find(deClaimed.id()).orElseThrow().status());
    }

    @Test
    void safeRemovalChecksConsequencesCancelsPendingKeepsReceiptsAndLinksJournal() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final AuditDirectory audit = AuditDirectory.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));

        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final AnnouncementPost.RemovalPlan initialPlan = steward.removalPlan(id).orElseThrow();
        assertEquals(
                List.of(
                        new AnnouncementPost.RemovalConsequence(
                                "de", "111", AnnouncementPost.Consequence.CANCEL_QUEUED),
                        new AnnouncementPost.RemovalConsequence(
                                "en", "222", AnnouncementPost.Consequence.CANCEL_QUEUED)),
                initialPlan.consequences());

        // Bot claims German and moves it IN_FLIGHT before admin confirms removal.
        final Request<BotRequest> deReq = bot.claim().orElseThrow();
        final long dePost = ((BotRequest.PostAnnouncementLanguage) deReq.payload()).post();
        assertTrue(botPosts.claimAttempt(dePost, deReq.id(), UUID.randomUUID(), "100")
                .isPresent());

        // Confirming stale initialPlan is refused with the fresh consequences.
        final AnnouncementPost.RemovalResult drifted = steward.remove(id, ADMIN, null, initialPlan);
        assertEquals(AnnouncementPost.RemovalResult.Status.CONSEQUENCES_CHANGED, drifted.status());
        assertNotNull(drifted.currentPlan());
        assertEquals(
                AnnouncementPost.Consequence.KEEP_IN_FLIGHT,
                drifted.currentPlan().consequences().get(0).consequence());
        assertEquals(
                AnnouncementPost.Consequence.CANCEL_QUEUED,
                drifted.currentPlan().consequences().get(1).consequence());

        // Confirming the refreshed consequences cancels English, keeps German IN_FLIGHT and soft-removes the draft.
        final AnnouncementPost.RemovalResult removed = steward.remove(id, ADMIN, null, drifted.currentPlan());
        assertEquals(AnnouncementPost.RemovalResult.Status.REMOVED, removed.status());
        assertEquals(List.of("en"), removed.cancelled());
        assertTrue(steward.find(id).isEmpty(), "removed announcement disappears from active reads");
        assertTrue(steward.all().stream().noneMatch(one -> one.id() == id));

        final AnnouncementBook.Announcement receipt =
                steward.findIncludingRemoved(id).orElseThrow();
        assertNotNull(receipt.removed());
        final List<AnnouncementPost.Post> posts = steward.posts(id);
        assertEquals(2, posts.size());
        assertEquals(AnnouncementPost.State.IN_FLIGHT, posts.get(0).state());
        assertEquals(AnnouncementPost.State.ABSENT, posts.get(1).state());
        assertEquals(BotRequest.DeliveryError.REQUEST_CANCELLED, posts.get(1).reason());

        assertTrue(
                audit.recent(10).stream()
                        .anyMatch(entry -> entry.action() == JournalAction.REMOVE_ANNOUNCEMENT
                                && Long.valueOf(id).equals(entry.announcement())),
                "removal writes a Journal entry linking to the removed announcement receipt");
    }

    @Test
    void settleRequestsMarksExpiredPendingPostsAbsentWithoutAttempts() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = steward.create(HELLO, channels("en", "222"));

        final var _ = steward.send(id, ADMIN, Schedule.within(Duration.ZERO), null, false, _ -> draft("v1"))
                .orElseThrow();
        final AnnouncementBook.Announcement beforeSettle = steward.find(id).orElseThrow();
        assertEquals(
                AnnouncementBook.Delivery.NOT_POSTED,
                beforeSettle.targets().getFirst().delivery());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_EXPIRED,
                beforeSettle.targets().getFirst().lastError());

        assertEquals(1, botPosts.settleRequests());
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, post.state());
        assertEquals(BotRequest.DeliveryError.REQUEST_EXPIRED, post.reason());
    }

    @Test
    void retriedPostWithPriorAttemptSettlesWhenSecondRequestExpiresAndAllowsNextRetry() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("en", "222"));

        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> firstReq = bot.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) firstReq.payload()).post();
        final long attemptId = botPosts.claimAttempt(postId, firstReq.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completeRefused(postId, attemptId, BotRequest.DeliveryError.MISSING_PERMISSIONS));
        bot.settle(firstReq.id(), Outcome.done(null));
        assertNotNull(steward.posts(id).getFirst().watchUntil(), "4xx refusal starts 24h watch");

        // Retry reuses the same post with an already-expired inbox request.
        final var _ = steward.send(id, ADMIN, Schedule.within(Duration.ZERO), null, false, _ -> draft("v1"))
                .orElseThrow();
        assertEquals(1, botPosts.settleRequests(), "retried post with prior finished attempt must settle");
        final AnnouncementPost.Post settled = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, settled.state());
        assertEquals(BotRequest.DeliveryError.REQUEST_EXPIRED, settled.reason());
        assertNotNull(settled.watchUntil(), "settling an expired retry must keep the earlier 24h watch");

        // A third send must cleanly reuse the post without unique-constraint failure.
        final AnnouncementBook.Sent third =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        assertEquals(List.of("en"), third.languages());
    }

    @Test
    void cancellingRetriedPostPreservesEarlierWatchAndEmptyCancelConflictsWhenClaimed() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("en", "222"));

        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> firstReq = bot.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) firstReq.payload()).post();
        final long attemptId = botPosts.claimAttempt(postId, firstReq.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completeRefused(postId, attemptId, BotRequest.DeliveryError.DISCORD_REJECTED));
        bot.settle(firstReq.id(), Outcome.done(null));

        // Retry same revision and cancel before bot claims -> earlier 24h watch survives.
        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final AnnouncementPost.CancelResult cancelled = steward.cancel(id, null, Set.of("en"));
        assertFalse(cancelled.conflict());
        assertEquals(List.of("en"), cancelled.cancelled());
        final AnnouncementPost.Post afterCancel = steward.posts(id).getFirst();
        assertNotNull(afterCancel.watchUntil(), "cancelling a retry must not erase an earlier attempt's 24h watch");
        assertNotNull(afterCancel.nextCheck());

        // Send again, claim IN_FLIGHT, and call cancel with no explicit languages -> must conflict (409).
        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> claimedReq = bot.claim().orElseThrow();
        assertTrue(botPosts.claimAttempt(postId, claimedReq.id(), UUID.randomUUID(), "100")
                .isPresent());
        final AnnouncementPost.CancelResult emptyCancel = steward.cancel(id, null, null);
        assertTrue(emptyCancel.found());
        assertTrue(emptyCancel.conflict());
        assertEquals(List.of(), emptyCancel.cancelled());
    }

    @Test
    void schedulingUnscheduledDraftAfterFailedSendAndEditFreezesEditedDocument() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("en", "222"));

        // First send pins revision v1 and fails without posting.
        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> req = bot.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) req.payload()).post();
        assertTrue(botPosts.refuseWithoutIo(postId, req.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS));
        bot.settle(req.id(), Outcome.done(null));

        // Admin edits the saved draft text to v2 and schedules it.
        final Document edited = Document.decode("""
                {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello v2", "de": "Hallo v2"}}]}]}""");
        assertTrue(steward.change(id, edited, channels("en", "222")));
        final java.time.Instant due = java.time.Instant.now().plusSeconds(60);
        assertTrue(steward.schedule(id, due, ADMIN, null, _ -> draft("v2")).isPresent());
        assertEquals("v2", steward.delivery(id).orElseThrow().source());

        // Dispatching the schedule uses v2 without re-freezing stale v1.
        final AnnouncementBook.Due dueRow = steward.dueScheduled(due).getFirst();
        assertTrue(steward.dispatch(dueRow, WITHIN, _ -> {
                    throw new AssertionError("schedule already froze v2");
                })
                .isPresent());
        assertEquals("v2", steward.delivery(id).orElseThrow().source());
    }

    @Test
    void lateWatchAdoptionUpdatesChangedChannelAndRecreatesRemovedChannelRow() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));

        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> firstReq = bot.claim().orElseThrow();
        final Request<BotRequest> secondReq = bot.claim().orElseThrow();
        final long dePost = ((BotRequest.PostAnnouncementLanguage) firstReq.payload()).post();
        final long enPost = ((BotRequest.PostAnnouncementLanguage) secondReq.payload()).post();
        final long deAttempt = botPosts.claimAttempt(dePost, firstReq.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        final long enAttempt = botPosts.claimAttempt(enPost, secondReq.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completeRefused(dePost, deAttempt, BotRequest.DeliveryError.DISCORD_REJECTED));
        assertTrue(botPosts.completeRefused(enPost, enAttempt, BotRequest.DeliveryError.DISCORD_REJECTED));
        bot.settle(firstReq.id(), Outcome.done(null));
        bot.settle(secondReq.id(), Outcome.done(null));

        // Admin moves German to channel 333 and drops English while both are ABSENT under 24h watch.
        assertTrue(steward.change(id, HELLO, channels("de", "333")));

        // Watch adopts late messages posted in original channels 111 and 222.
        assertTrue(botPosts.reconcilePosted(dePost, "99001", true));
        assertTrue(botPosts.reconcilePosted(enPost, "99002", true));

        final AnnouncementBook.Announcement adopted = steward.find(id).orElseThrow();
        assertNotNull(adopted.sent());
        assertEquals(2, adopted.targets().size());
        assertEquals("de", adopted.targets().get(0).language());
        assertEquals("111", adopted.targets().get(0).channel(), "adopted channel must match where message was posted");
        assertEquals("99001", adopted.targets().get(0).discordMessageId());
        assertEquals("en", adopted.targets().get(1).language());
        assertEquals("222", adopted.targets().get(1).channel(), "removed channel row must be recreated on adoption");
        assertEquals("99002", adopted.targets().get(1).discordMessageId());
    }

    @Test
    void partialSendOnScheduledDraftIsRefusedWithoutDroppingSchedule() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));
        final java.time.Instant due =
                java.time.Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertTrue(steward.schedule(id, due, ADMIN, null, _ -> draft("v1")).isPresent());

        assertTrue(
                steward.send(id, ADMIN, WITHIN, null, false, Set.of("en"), _ -> draft("v1"))
                        .isEmpty(),
                "partial send on a scheduled draft must be refused");
        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertEquals(due, after.scheduledAt(), "refused partial send must keep the schedule intact");
        assertTrue(steward.posts(id).isEmpty(), "refused partial send must queue no posts");
    }

    @Test
    void partialRetryPreservesPostedLanguagesInDeliveryRevision() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("de", "111", "en", "222"));

        final AnnouncementBook.Sent first =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> firstReq = bot.claim().orElseThrow();
        final Request<BotRequest> secondReq = bot.claim().orElseThrow();
        for (final Request<BotRequest> req : List.of(firstReq, secondReq)) {
            final long postId = ((BotRequest.PostAnnouncementLanguage) req.payload()).post();
            if (req.id() == first.requests().get("en")) {
                final long attempt = botPosts.claimAttempt(postId, req.id(), UUID.randomUUID(), "100")
                        .orElseThrow();
                assertTrue(botPosts.completePosted(postId, attempt, "77001"));
            } else {
                assertTrue(botPosts.refuseWithoutIo(postId, req.id(), BotRequest.DeliveryError.MISSING_PERMISSIONS));
            }
            bot.settle(req.id(), Outcome.done(null));
        }

        // Queue a live edit for English (pins v2 for all targets), then save v3 and retry German alone.
        final Document v2Doc = Document.decode("""
                {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello v2", "de": "Hallo v2"}}]}]}""");
        assertTrue(steward.submitEdit(
                        id,
                        new AnnouncementEdit.SubmitRequest(v2Doc, null, null, null, Map.of()),
                        ADMIN,
                        WITHIN,
                        null,
                        _ -> draft("v2"))
                .accepted());
        final Long editRevision = steward.find(id).orElseThrow().deliveryRevision();
        assertNotNull(editRevision);

        final AnnouncementBook.Sent retry = steward.send(id, ADMIN, WITHIN, null, false, Set.of("de"), _ -> draft("v3"))
                .orElseThrow();
        assertEquals(List.of("de"), retry.languages());

        assertEquals(
                editRevision,
                steward.find(id).orElseThrow().deliveryRevision(),
                "partial retry must not overwrite delivery_revision with a subset revision");
        final AnnouncementBook.FrozenDelivery delivery = steward.delivery(id).orElseThrow();
        assertTrue(
                delivery.targets().stream().anyMatch(target -> target.language().equals("en")),
                "posted language must remain in delivery_revision for queued live edits and previews");
    }

    @Test
    void reconcilePostedRefusesAdoptionWhenAnotherMessageIsAlreadyLinked() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> bot = Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, channels("en", "222"));

        final var _ =
                steward.send(id, ADMIN, WITHIN, null, false, _ -> draft("v1")).orElseThrow();
        final Request<BotRequest> req = bot.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) req.payload()).post();
        final long attempt = botPosts.claimAttempt(postId, req.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completeAmbiguous(postId, attempt, BotRequest.DeliveryError.TIMED_OUT));

        // Another delivery already linked 88001 on announcement_channel.
        org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .useHandle(handle -> handle.execute(
                        "UPDATE announcement_channel SET posted = now(), discord_message_id = '88001'"
                                + " WHERE announcement = ? AND language = 'en'",
                        id));

        assertFalse(
                botPosts.reconcilePosted(postId, "99002", true),
                "reconcilePosted must refuse adopting a different message when another message is already linked");
        assertEquals(
                AnnouncementPost.State.UNSETTLED,
                steward.posts(id).getFirst().state(),
                "losing post must not be marked POSTED while announcement_channel points elsewhere");
        assertEquals(
                "88001", steward.find(id).orElseThrow().targets().getFirst().discordMessageId());
    }

    @Test
    void v174MigrationClassifiesLegacyUncertainTargetsAndReturnsZeroOfNFailedToDrafts() {
        final TestDatabase database = TestDatabase.empty();
        final Map<String, String> placeholders = DatabaseRole.placeholders(DatabaseRole.PREFIX);
        database.migrate(placeholders, "173");

        final var jdbi = org.jdbi.v3.core.Jdbi.create(database.dataSource());
        final List<Long> ids = jdbi.inTransaction(handle -> List.of(
                seedLegacySent(handle, Map.of("en", "TIMED_OUT", "de", "MISSING_PERMISSIONS"), Map.of()),
                seedLegacySent(handle, Map.of("en", "MISSING_PERMISSIONS", "de", "CHANNEL_NOT_FOUND"), Map.of()),
                seedLegacySent(handle, Map.of("de", "DELIVERY_FAILED"), Map.of("en", "777"))));

        database.migrate(placeholders, "latest");

        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementBook.Announcement uncertain = steward.find(ids.get(0)).orElseThrow();
        assertNotNull(uncertain.sent(), "announcement with UNSETTLED legacy target stays out of clean drafts");
        final List<AnnouncementPost.Post> uncertainPosts = steward.posts(ids.get(0));
        assertEquals(1, uncertainPosts.size());
        assertEquals("en", uncertainPosts.getFirst().language());
        assertEquals(AnnouncementPost.State.UNSETTLED, uncertainPosts.getFirst().state());
        assertEquals(
                BotRequest.DeliveryError.LEGACY_UNVERIFIABLE,
                uncertainPosts.getFirst().reason());
        assertTrue(uncertainPosts.getFirst().legacy());

        final AnnouncementBook.Announcement allRefused =
                steward.find(ids.get(1)).orElseThrow();
        assertNull(allRefused.sent(), "0-of-N legacy failed announcement returns to Drafts");
        assertTrue(steward.posts(ids.get(1)).isEmpty());

        final AnnouncementBook.Announcement partial = steward.find(ids.get(2)).orElseThrow();
        assertNotNull(partial.sent());
        final List<AnnouncementPost.Post> partialPosts = steward.posts(ids.get(2));
        assertEquals(1, partialPosts.size());
        assertEquals("de", partialPosts.getFirst().language());
        assertEquals(
                BotRequest.DeliveryError.LEGACY_UNVERIFIABLE,
                partialPosts.getFirst().reason());
    }

    private static long seedLegacySent(
            final org.jdbi.v3.core.Handle handle,
            final Map<String, String> failedByLanguage,
            final Map<String, String> postedMessageByLanguage) {
        final long id = handle.createQuery("""
                        INSERT INTO announcement (document, changed, sent)
                        VALUES (CAST(:doc AS jsonb), now(), now()) RETURNING id""")
                .bind("doc", HELLO.json())
                .mapTo(Long.class)
                .one();
        failedByLanguage.forEach((lang, err) -> handle.execute(
                "INSERT INTO announcement_channel (announcement, language, channel, last_error) VALUES (?, ?, '222', ?)",
                id,
                lang,
                err));
        postedMessageByLanguage.forEach((lang, msgId) -> handle.execute(
                "INSERT INTO announcement_channel (announcement, language, channel, posted, discord_message_id)"
                        + " VALUES (?, ?, '222', now(), ?)",
                id,
                lang,
                msgId));
        return id;
    }
}
