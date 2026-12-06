package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementEdit;
import eu.nordtal.season.database.announce.AnnouncementEdits;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.document.Document;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.Response;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/** Tests immutable PATCH execution, claim fencing, UNKNOWN_MESSAGE handling, async settlement and readback. */
class AnnouncementEditDeliveryTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("400000000000000001"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(5));
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC);
    private static final Document DOC_A = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Version A"}}]}]}""");
    private static final Document DOC_B = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Version B"}}]}]}""");
    private static final Document DOC_C = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Version C"}}]}]}""");
    private static final String PAYLOAD_A = "{\"components\":[{\"type\":10,\"content\":\"Version A\"}]}";
    private static final String PAYLOAD_B = "{\"components\":[{\"type\":10,\"content\":\"Version B\"}]}";
    private static final String PAYLOAD_C = "{\"components\":[{\"type\":10,\"content\":\"Version C\"}]}";

    private static final Logger LOG = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[] {Logger.class},
            (_, method, _) -> method.getName().startsWith("is") ? false : null);

    private record EditCall(String channelId, String messageId, String payloadJson, long deadlineMillis) {}

    private static AnnouncementBook.DeliveryDraft draftOf(final String source, final String payload) {
        return new AnnouncementBook.DeliveryDraft(source, Map.of("en", payload));
    }

    private static long createAndPost(final TestDatabase database, final String messageId) {
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(DOC_A, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draftOf("src-a", PAYLOAD_A))
                .orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        final long attempt = botPosts.claimAttempt(postId, claimed.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completePosted(postId, attempt, messageId));
        botInbox.settle(claimed.id(), Outcome.done(null));
        return id;
    }

    private static Announcements stubChannels(
            final Function<EditCall, CompletableFuture<Announcements.EditOutcome>> onEdit, final List<EditCall> calls) {
        return new Announcements(
                new Announcements.Channels() {
                    @Override
                    public Optional<String> name(final String channelId) {
                        return Optional.of("news");
                    }

                    @Override
                    public String send(final String channelId, final MessageCreateData message) {
                        throw new AssertionError("unexpected send");
                    }

                    @Override
                    public void edit(final String channelId, final String messageId, final MessageEditData message) {
                        throw new AssertionError("live PATCH must use editAsync");
                    }

                    @Override
                    public CompletableFuture<Announcements.EditOutcome> editAsync(
                            final String channelId,
                            final String messageId,
                            final MessageEditData message,
                            final long deadlineMillis) {
                        final EditCall call = new EditCall(
                                channelId, messageId, message.toData().toString(), deadlineMillis);
                        calls.add(call);
                        return onEdit.apply(call);
                    }
                },
                GuildLanguages.of(
                        List.of(new GuildLanguages.Language("en", "", "", "", "", "222")),
                        new Languages(List.of("en"))),
                LOG);
    }

    private static AdminAnnouncements service(
            final TestDatabase database,
            final Announcements channels,
            final Inbox<BotRequest> botInbox,
            final Duration syncWait) {
        final AnnouncementPosts posts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final AnnouncementEdits edits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final AnnouncementBook book = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        return new AdminAnnouncements(
                channels,
                LOG,
                _ -> Optional.empty(),
                AdminAnnouncements.PostStore.of(posts, book),
                AdminAnnouncements.EditStore.of(edits, book),
                UUID.randomUUID(),
                FIXED,
                syncWait,
                Runnable::run,
                botInbox::settle);
    }

    @Test
    void queueBSaveAndTestCBeforeBotConsumesBAlwaysEditsDiscordWithPinnedRevisionB() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPost(database, "9001");
        final long postId = steward.posts(id).getFirst().id();

        final AnnouncementEdit.SubmitResult editB = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-b", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, editB.status());
        assertTrue(
                steward.change(id, DOC_C, Map.of("en", "222"), editB.changed()).isPresent());
        Inbox.over(database.dataSourceAs(DatabaseRole.STEWARD), BotRequest.TABLE)
                .submit(
                        new BotRequest.PreviewPayload(
                                DiscordId.of("400000000000000001"), "en", PAYLOAD_C, Instant.now(), null),
                        ADMIN,
                        WITHIN);

        Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        if (!(claimed.payload() instanceof BotRequest.EditAnnouncement)) {
            claimed = botInbox.claim().orElseThrow();
        }
        final var editReq = assertInstanceOf(BotRequest.EditAnnouncement.class, claimed.payload());
        assertEquals(editB.revision(), editReq.revision());

        final List<EditCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(
                call -> CompletableFuture.completedFuture(new Announcements.EditOutcome(
                        call.messageId(), FIXED.instant().plusSeconds(5), FrozenMessage.contentFingerprint(PAYLOAD_B))),
                calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).edit(claimed.id(), editReq);
        final var answer = assertInstanceOf(
                BotRequest.EditAnnouncement.Answer.class,
                assertInstanceOf(Outcome.Done.class, outcome).answer());
        assertTrue(answer.targets().getFirst().edited());
        assertEquals(1, calls.size());
        final String sentJson = calls.getFirst().payloadJson();
        assertTrue(sentJson.contains("Version B") && !sentJson.contains("Version C"), sentJson);
        assertTrue(sentJson.contains("\"id\":" + AnnouncementPost.markerOf(postId)), "marker stays stamped");

        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertEquals(DOC_C, after.document());
        assertEquals(editB.revision(), after.targets().getFirst().observedRevision());
        assertEquals(editB.revision(), after.targets().getFirst().approvedEditRevision());
        assertEquals(
                AnnouncementEdit.State.APPLIED, steward.edits(id).getFirst().state());
    }

    @Test
    void supersededPendingEditFailsClaimFenceWithZeroDiscordCalls() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPost(database, "9001");

        final AnnouncementEdit.SubmitResult editA = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-a", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));
        final long editAId = steward.edits(id).getFirst().id();
        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(
                        DOC_C,
                        Map.of("en", "222"),
                        "key-c",
                        null,
                        Map.of("en", new AnnouncementEdit.Acknowledgement(editAId, AnnouncementEdit.State.PENDING))),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-c", PAYLOAD_C));

        final List<EditCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(
                call -> CompletableFuture.completedFuture(new Announcements.EditOutcome(call.messageId(), null, "")),
                calls);
        final Outcome outcome = service(database, channels, botInbox, Duration.ofSeconds(1))
                .edit(
                        editA.requests().get("en"),
                        new BotRequest.EditAnnouncement(
                                id,
                                editA.revision(),
                                List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9001"))));

        assertTrue(calls.isEmpty(), "superseded edit must never call Discord");
        final var done = assertInstanceOf(Outcome.Done.class, outcome);
        final var answer = assertInstanceOf(BotRequest.EditAnnouncement.Answer.class, done.answer());
        assertFalse(answer.targets().getFirst().edited());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_CANCELLED,
                answer.targets().getFirst().error());
        assertEquals(
                AnnouncementEdit.State.SUPERSEDED, steward.edits(id).getFirst().state());
    }

    @Test
    void unknownMessage10008RecordsDeletedTargetAndPreservesPostedReceipt() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPost(database, "9001");

        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-del", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var editReq = (BotRequest.EditAnnouncement) claimed.payload();

        final ErrorResponseException unknownMessage = ErrorResponseException.create(
                ErrorResponse.UNKNOWN_MESSAGE, new Response(null, 404, "Not Found", -1, Set.of()));
        final List<EditCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(_ -> CompletableFuture.failedFuture(unknownMessage), calls);

        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).edit(claimed.id(), editReq);
        final var done = assertInstanceOf(Outcome.Done.class, outcome);
        final var answer = assertInstanceOf(BotRequest.EditAnnouncement.Answer.class, done.answer());
        assertFalse(answer.targets().getFirst().edited());
        assertEquals(
                BotRequest.DeliveryError.MESSAGE_NOT_FOUND,
                answer.targets().getFirst().error());

        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNotNull(after.sent());
        assertEquals(
                AnnouncementBook.Delivery.POSTED, after.targets().getFirst().delivery());
        assertEquals("9001", after.targets().getFirst().discordMessageId());
        assertEquals(
                AnnouncementEdit.ObservedState.DELETED,
                after.targets().getFirst().observedState());
        assertEquals(
                AnnouncementEdit.State.DELETED_TARGET,
                steward.edits(id).getFirst().state());
    }

    @Test
    void ambiguousTimeoutRecordsUnsettledAndSlowFutureSettlesAsync() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPost(database, "9001");

        // 1. Timeout marks UNSETTLED + observed UNCERTAIN.
        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-t1", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));
        final Request<BotRequest> req1 = botInbox.claim().orElseThrow();
        final Announcements timeoutChannels =
                stubChannels(_ -> CompletableFuture.failedFuture(new TimeoutException("slow")), new ArrayList<>());
        final Outcome timeoutOutcome = service(database, timeoutChannels, botInbox, Duration.ofSeconds(1))
                .edit(req1.id(), (BotRequest.EditAnnouncement) req1.payload());
        botInbox.settle(req1.id(), timeoutOutcome);

        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        assertEquals(
                AnnouncementEdit.ObservedState.UNCERTAIN,
                steward.find(id).orElseThrow().targets().getFirst().observedState());

        // 2. Slow future exceeding syncWait returns Outcome.open() and settles DONE when it finishes.
        final long edit1Id = steward.edits(id).getFirst().id();
        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(
                        DOC_C,
                        Map.of("en", "222"),
                        "key-t2",
                        null,
                        Map.of("en", new AnnouncementEdit.Acknowledgement(edit1Id, AnnouncementEdit.State.UNSETTLED))),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-c", PAYLOAD_C));
        final Request<BotRequest> req2 = botInbox.claim().orElseThrow();
        final CompletableFuture<Announcements.EditOutcome> deferred = new CompletableFuture<>();
        final Announcements slowChannels = stubChannels(_ -> deferred, new ArrayList<>());
        final Outcome open = service(database, slowChannels, botInbox, Duration.ofMillis(20))
                .edit(req2.id(), (BotRequest.EditAnnouncement) req2.payload());
        assertEquals(Outcome.open(), open);
        assertEquals(InboxStatus.RUNNING, botInbox.find(req2.id()).orElseThrow().status());

        deferred.complete(new Announcements.EditOutcome(
                "9001", FIXED.instant().plusSeconds(10), FrozenMessage.contentFingerprint(PAYLOAD_C)));
        assertEquals(InboxStatus.DONE, botInbox.find(req2.id()).orElseThrow().status());
        assertEquals(AnnouncementEdit.State.APPLIED, steward.edits(id).get(1).state());
    }

    @Test
    void editReconcilerBacksOffOnFailureAndSettlesUnsettledEditOnMatchingReadback() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPost(database, "9001");
        final AnnouncementEdit.SubmitResult submitB = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-rec", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));
        final long editId = botEdits.claimEdit(botInbox.claim().orElseThrow().id(), "en", UUID.randomUUID())
                .orElseThrow();
        assertTrue(botEdits.completeAmbiguous(editId, BotRequest.DeliveryError.TIMED_OUT, FIXED.instant()));

        final AtomicReference<AnnouncementReconciler.History.ReadMessageResult> nextRead = new AtomicReference<>();
        final AtomicReference<Instant> clockNow =
                new AtomicReference<>(FIXED.instant().plusSeconds(30));
        final var reconciler =
                new AnnouncementEditReconciler(botEdits, readbackHistory(nextRead), mutableClock(clockNow), LOG);

        nextRead.set(new AnnouncementReconciler.History.ReadMessageResult.Failed(
                BotRequest.DeliveryError.DISCORD_UNAVAILABLE));
        reconciler.reconcile();
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        assertNotNull(steward.edits(id).getFirst().nextCheck());
        assertEquals(
                AnnouncementEdit.ObservedState.UNCERTAIN,
                steward.find(id).orElseThrow().targets().getFirst().observedState());

        org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .useHandle(h -> h.execute("UPDATE announcement_edit SET next_check = now() - interval '1 second'"));
        clockNow.set(FIXED.instant().plusSeconds(120));
        nextRead.set(new AnnouncementReconciler.History.ReadMessageResult.Present(
                FIXED.instant().plusSeconds(60), FrozenMessage.contentFingerprint(PAYLOAD_B)));
        reconciler.reconcile();
        assertEquals(
                AnnouncementEdit.State.APPLIED, steward.edits(id).getFirst().state());
        assertEquals(
                submitB.revision(),
                steward.find(id).orElseThrow().targets().getFirst().observedRevision());
    }

    @Test
    void editReconcilerExplicitInspectTracksOlderObservedRevisionAndDeletedMessage() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = createAndPost(database, "9001");
        final long revA = steward.find(id).orElseThrow().targets().getFirst().observedRevision();
        final AnnouncementEdit.SubmitResult submitB = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-ins", null, Map.of()),
                ADMIN,
                WITHIN,
                null,
                _ -> draftOf("src-b", PAYLOAD_B));

        final AtomicReference<AnnouncementReconciler.History.ReadMessageResult> nextRead = new AtomicReference<>();
        final AtomicReference<Instant> clockNow =
                new AtomicReference<>(FIXED.instant().plusSeconds(180));
        final var reconciler =
                new AnnouncementEditReconciler(botEdits, readbackHistory(nextRead), mutableClock(clockNow), LOG);

        assertTrue(steward.requestReadback(id, Set.of("en")));
        nextRead.set(new AnnouncementReconciler.History.ReadMessageResult.Present(
                FIXED.instant().plusSeconds(150), FrozenMessage.contentFingerprint(PAYLOAD_A)));
        reconciler.reconcile();
        final AnnouncementBook.Target diverged =
                steward.find(id).orElseThrow().targets().getFirst();
        assertEquals(revA, diverged.observedRevision());
        assertEquals(submitB.revision(), diverged.approvedEditRevision());
        assertFalse(diverged.readbackRequested());

        assertTrue(steward.requestReadback(id, Set.of("en")));
        clockNow.set(FIXED.instant().plusSeconds(240));
        nextRead.set(new AnnouncementReconciler.History.ReadMessageResult.Deleted());
        reconciler.reconcile();
        assertEquals(
                AnnouncementEdit.ObservedState.DELETED,
                steward.find(id).orElseThrow().targets().getFirst().observedState());
    }

    private static AnnouncementReconciler.History readbackHistory(
            final AtomicReference<AnnouncementReconciler.History.ReadMessageResult> nextRead) {
        return new AnnouncementReconciler.History() {
            @Override
            public Optional<String> selfUserId() {
                return Optional.of("900000000000000001");
            }

            @Override
            public PageResult pageAfter(final String channelId, final String afterSnowflake, final int limit) {
                return new PageResult.Page(List.of());
            }

            @Override
            public boolean deleteMessage(final String channelId, final String messageId) {
                return false;
            }

            @Override
            public ReadMessageResult readMessage(final String channelId, final String messageId) {
                return nextRead.get();
            }
        };
    }

    private static Clock mutableClock(final AtomicReference<Instant> now) {
        return new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(final java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
    }
}
