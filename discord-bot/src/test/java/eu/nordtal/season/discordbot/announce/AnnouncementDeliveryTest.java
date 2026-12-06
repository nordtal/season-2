package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.exceptions.InsufficientPermissionException;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/** Tests per-language Create effects, markers, nonces, cache checks and async completion handoff. */
class AnnouncementDeliveryTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("400000000000000001"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(2));
    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");
    private static final String V2_EN = "{\"components\":[{\"type\":10,\"content\":\"Hello\"}]}";
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC);

    private static final Logger LOG = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[] {Logger.class},
            (proxy, method, arguments) -> method.getName().startsWith("is") ? false : null);

    private record SentCall(String channelId, String nonce, long deadlineMillis, int marker) {}

    private static AnnouncementBook.DeliveryDraft draft() {
        return new AnnouncementBook.DeliveryDraft("src", Map.of("en", V2_EN));
    }

    private static Announcements stubChannels(
            final Function<String, Optional<BotRequest.DeliveryError>> dispatchCheck,
            final Function<SentCall, CompletableFuture<String>> onSend,
            final List<SentCall> calls) {
        return new Announcements(
                new Announcements.Channels() {
                    @Override
                    public Optional<String> name(final String channelId) {
                        return Optional.of("news");
                    }

                    @Override
                    public Optional<BotRequest.DeliveryError> checkDispatch(final String channelId) {
                        return dispatchCheck.apply(channelId);
                    }

                    @Override
                    public String send(final String channelId, final MessageCreateData message) {
                        throw new AssertionError("Create effects must use sendAsync");
                    }

                    @Override
                    public CompletableFuture<String> sendAsync(
                            final String channelId,
                            final MessageCreateData message,
                            final String nonce,
                            final long deadlineMillis) {
                        final int marker =
                                FrozenMessage.markerOf(message.getComponents()).orElse(-1);
                        final SentCall call = new SentCall(channelId, nonce, deadlineMillis, marker);
                        calls.add(call);
                        return onSend.apply(call);
                    }

                    @Override
                    public void edit(final String channelId, final String messageId, final MessageEditData message) {}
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
        final AnnouncementBook book = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        return new AdminAnnouncements(
                _ -> Optional.empty(),
                (_, _) -> MessageCreateData.fromContent("unused"),
                channels,
                book::edited,
                LOG,
                book::delivery,
                _ -> Optional.empty(),
                AdminAnnouncements.PostStore.of(posts, book),
                UUID.randomUUID(),
                FIXED,
                syncWait,
                Runnable::run,
                botInbox::settle);
    }

    @Test
    void stampsMarkerAndNonceOnCreateAndSetsAnnouncementSentOnSuccess() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final List<SentCall> calls = new ArrayList<>();
        final Announcements channels =
                stubChannels(_ -> Optional.empty(), _ -> CompletableFuture.completedFuture("88001"), calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.done(null), outcome);
        assertEquals(1, calls.size());
        assertEquals(AnnouncementPost.markerOf(payload.post()), calls.getFirst().marker());
        assertEquals(AnnouncementPost.nonceOf(payload.post()), calls.getFirst().nonce());
        assertEquals(
                FIXED.instant().plus(AdminAnnouncements.CALL_DEADLINE).toEpochMilli(),
                calls.getFirst().deadlineMillis());

        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNotNull(after.sent());
        assertEquals(
                AnnouncementBook.Delivery.POSTED, after.targets().getFirst().delivery());
        assertEquals("88001", after.targets().getFirst().discordMessageId());
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.POSTED, post.state());
        assertEquals(1, post.attempts().size());
        assertEquals(
                AnnouncementPost.AttemptResult.POSTED,
                post.attempts().getFirst().result());
    }

    @Test
    void dispatchCacheRefusalRecordsAbsentWithoutAttemptOrDiscordIo() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final List<SentCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(
                _ -> Optional.of(BotRequest.DeliveryError.MISSING_PERMISSIONS),
                _ -> CompletableFuture.completedFuture("never"),
                calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.done(null), outcome);
        assertTrue(calls.isEmpty(), "dispatch cache refusal must perform zero Discord REST I/O");
        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNull(after.sent(), "0 of 1 posted must stay a draft");
        assertEquals(
                AnnouncementBook.Delivery.NOT_POSTED, after.targets().getFirst().delivery());
        assertEquals(
                BotRequest.DeliveryError.MISSING_PERMISSIONS,
                after.targets().getFirst().lastError());
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, post.state());
        assertTrue(post.attempts().isEmpty());
        assertNull(post.watchUntil());
    }

    @Test
    void fourXxRefusalMarksPostAbsentWith24HourWatch() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final List<SentCall> calls = new ArrayList<>();
        final net.dv8tion.jda.api.entities.Guild fakeGuild =
                (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                        (_, method, _) -> switch (method.getName()) {
                            case "getIdLong" -> 1L;
                            case "getId" -> "1";
                            default -> null;
                        });
        final InsufficientPermissionException perm =
                new InsufficientPermissionException(fakeGuild, Permission.MESSAGE_SEND);
        final Announcements channels =
                stubChannels(_ -> Optional.empty(), _ -> CompletableFuture.failedFuture(perm), calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.done(null), outcome);
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, post.state());
        assertEquals(BotRequest.DeliveryError.MISSING_PERMISSIONS, post.reason());
        assertNotNull(post.watchUntil(), "4xx refusal opens a 24h watch for JDA retry races");
        assertEquals(
                AnnouncementPost.AttemptResult.REFUSED,
                post.attempts().getFirst().result());
    }

    @Test
    void timeoutMarksPostUnsettledAndKeepsDraftLockedWithoutSettingSent() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final List<SentCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(
                _ -> Optional.empty(), _ -> CompletableFuture.failedFuture(new TimeoutException("slow")), calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.done(null), outcome);
        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNull(after.sent());
        assertEquals(
                AnnouncementBook.Delivery.SENDING, after.targets().getFirst().delivery());
        assertEquals(AnnouncementPost.Lock.CHECKING, after.targets().getFirst().lock());
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.UNSETTLED, post.state());
        assertEquals(BotRequest.DeliveryError.TIMED_OUT, post.reason());
        assertEquals(
                AnnouncementPost.AttemptResult.AMBIGUOUS,
                post.attempts().getFirst().result());
    }

    @Test
    void slowFutureExceedingSyncWaitReturnsOpenAndSettlesInboxWhenItCompletes() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final CompletableFuture<String> deferred = new CompletableFuture<>();
        final List<SentCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(_ -> Optional.empty(), _ -> deferred, calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofMillis(20)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.open(), outcome, "handler leaves slow request RUNNING");
        assertEquals(
                InboxStatus.RUNNING, botInbox.find(claimed.id()).orElseThrow().status());
        assertEquals(
                AnnouncementPost.State.IN_FLIGHT, steward.posts(id).getFirst().state());

        deferred.complete("99123");
        assertEquals(InboxStatus.DONE, botInbox.find(claimed.id()).orElseThrow().status());
        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNotNull(after.sent());
        assertEquals("99123", after.targets().getFirst().discordMessageId());
        assertEquals(AnnouncementPost.State.POSTED, steward.posts(id).getFirst().state());
        assertEquals(1, calls.size(), "must not send a second time");
    }

    @Test
    void synchronousSendAsyncExceptionSettlesAttemptAndDoesNotLeavePostInFlight() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final var payload = (BotRequest.PostAnnouncementLanguage) claimed.payload();

        final net.dv8tion.jda.api.entities.Guild fakeGuild =
                (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                        (_, method, _) -> switch (method.getName()) {
                            case "getIdLong" -> 1L;
                            case "getId" -> "1";
                            default -> null;
                        });
        final List<SentCall> calls = new ArrayList<>();
        final Announcements channels = stubChannels(
                _ -> Optional.empty(),
                _ -> {
                    throw new InsufficientPermissionException(fakeGuild, Permission.MESSAGE_SEND);
                },
                calls);
        final Outcome outcome =
                service(database, channels, botInbox, Duration.ofSeconds(1)).postLanguage(claimed.id(), payload);

        assertEquals(Outcome.done(null), outcome);
        final AnnouncementPost.Post post = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, post.state());
        assertEquals(BotRequest.DeliveryError.MISSING_PERMISSIONS, post.reason());
        assertEquals(
                AnnouncementPost.AttemptResult.REFUSED,
                post.attempts().getFirst().result());
        assertNotNull(post.attempts().getFirst().finished());
    }

    @Test
    void asyncCompletionDatabaseFailureDoesNotSettleInboxDone() {
        final AnnouncementPost.Post post = pendingPost();
        final CompletableFuture<String> deferred = new CompletableFuture<>();
        final List<Outcome> settled = new ArrayList<>();
        final Announcements channels = stubChannels(_ -> Optional.empty(), _ -> deferred, new ArrayList<>());
        final AdminAnnouncements admin = new AdminAnnouncements(
                _ -> Optional.empty(),
                (_, _) -> MessageCreateData.fromContent("unused"),
                channels,
                (_, _) -> {},
                LOG,
                _ -> Optional.empty(),
                _ -> Optional.empty(),
                failingCompletePostedStore(post),
                UUID.randomUUID(),
                FIXED,
                Duration.ofMillis(10),
                Runnable::run,
                (_, out) -> settled.add(out));

        assertEquals(Outcome.open(), admin.postLanguage(5L, new BotRequest.PostAnnouncementLanguage(10L)));
        deferred.complete("99123");
        assertTrue(settled.isEmpty(), "inbox must not settle DONE when DB persistence threw");
    }

    @Test
    void transientCompletionDatabaseFailureRetriesWithoutResendingToDiscord() {
        final AnnouncementPost.Post post = pendingPost();
        final java.util.concurrent.atomic.AtomicInteger syncWriteCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        final List<SentCall> syncCalls = new ArrayList<>();
        final AdminAnnouncements syncAdmin = stubbedAdmin(
                stubChannels(_ -> Optional.empty(), _ -> CompletableFuture.completedFuture("99123"), syncCalls),
                flakyCompletePostedStore(post, syncWriteCalls, 1),
                Duration.ofSeconds(1),
                (_, _) -> {});

        assertEquals(Outcome.done(null), syncAdmin.postLanguage(5L, new BotRequest.PostAnnouncementLanguage(10L)));
        assertEquals(1, syncCalls.size(), "completion DB retry must never resend to Discord");
        assertEquals(2, syncWriteCalls.get(), "completion DB write must retry after a transient failure");

        final java.util.concurrent.atomic.AtomicInteger asyncWriteCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        final List<SentCall> asyncCalls = new ArrayList<>();
        final CompletableFuture<String> deferred = new CompletableFuture<>();
        final List<Outcome> settled = new ArrayList<>();
        final AdminAnnouncements asyncAdmin = stubbedAdmin(
                stubChannels(_ -> Optional.empty(), _ -> deferred, asyncCalls),
                flakyCompletePostedStore(post, asyncWriteCalls, 1),
                Duration.ofMillis(10),
                (_, out) -> settled.add(out));

        assertEquals(Outcome.open(), asyncAdmin.postLanguage(5L, new BotRequest.PostAnnouncementLanguage(10L)));
        deferred.complete("99124");
        assertEquals(1, asyncCalls.size(), "async completion DB retry must never resend to Discord");
        assertEquals(2, asyncWriteCalls.get());
        assertEquals(List.of(Outcome.done(null)), settled);
    }

    @Test
    void persistentSyncCompletionDatabaseFailureReturnsOpenInsteadOfThrowing() {
        final AnnouncementPost.Post post = pendingPost();
        final List<SentCall> calls = new ArrayList<>();
        final AdminAnnouncements admin = stubbedAdmin(
                stubChannels(_ -> Optional.empty(), _ -> CompletableFuture.completedFuture("99125"), calls),
                failingCompletePostedStore(post),
                Duration.ofSeconds(1),
                (_, _) -> {});

        assertEquals(
                Outcome.open(),
                admin.postLanguage(5L, new BotRequest.PostAnnouncementLanguage(10L)),
                "persistent completion DB failure must leave inbox open for live recovery rather than settling FAILED");
        assertEquals(1, calls.size());
    }

    private static AnnouncementPost.Post pendingPost() {
        return new AnnouncementPost.Post(
                10L,
                1L,
                "en",
                "222",
                1L,
                5L,
                AnnouncementPost.State.PENDING,
                null,
                null,
                null,
                null,
                FIXED.instant(),
                null,
                false,
                List.of());
    }

    private static AdminAnnouncements stubbedAdmin(
            final Announcements channels,
            final AdminAnnouncements.PostStore store,
            final Duration syncWait,
            final java.util.function.BiConsumer<Long, Outcome> settleInbox) {
        return new AdminAnnouncements(
                _ -> Optional.empty(),
                (_, _) -> MessageCreateData.fromContent("unused"),
                channels,
                (_, _) -> {},
                LOG,
                _ -> Optional.empty(),
                _ -> Optional.empty(),
                store,
                UUID.randomUUID(),
                FIXED,
                syncWait,
                Runnable::run,
                settleInbox);
    }

    private static AdminAnnouncements.PostStore flakyCompletePostedStore(
            final AnnouncementPost.Post post,
            final java.util.concurrent.atomic.AtomicInteger calls,
            final int failuresBeforeSuccess) {
        return new AdminAnnouncements.PostStore() {
            @Override
            public Optional<AnnouncementPost.DeliveryPayload> readForDelivery(final long postId) {
                return Optional.of(new AnnouncementPost.DeliveryPayload(post, V2_EN));
            }

            @Override
            public boolean refuseWithoutIo(
                    final long postId, final long requestId, final BotRequest.DeliveryError reason) {
                return true;
            }

            @Override
            public Optional<Long> claimAttempt(
                    final long postId, final long requestId, final UUID holder, final String historyFloor) {
                return Optional.of(99L);
            }

            @Override
            public boolean completePosted(final long postId, final long attemptId, final String messageId) {
                if (calls.incrementAndGet() <= failuresBeforeSuccess) {
                    throw new IllegalStateException("transient db failure");
                }
                return true;
            }

            @Override
            public boolean completeRefused(
                    final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                return true;
            }

            @Override
            public boolean completeAmbiguous(
                    final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                return true;
            }
        };
    }

    private static AdminAnnouncements.PostStore failingCompletePostedStore(final AnnouncementPost.Post post) {
        return new AdminAnnouncements.PostStore() {
            @Override
            public Optional<AnnouncementPost.DeliveryPayload> readForDelivery(final long postId) {
                return Optional.of(new AnnouncementPost.DeliveryPayload(post, V2_EN));
            }

            @Override
            public boolean refuseWithoutIo(
                    final long postId, final long requestId, final BotRequest.DeliveryError reason) {
                return true;
            }

            @Override
            public Optional<Long> claimAttempt(
                    final long postId, final long requestId, final UUID holder, final String historyFloor) {
                return Optional.of(99L);
            }

            @Override
            public boolean completePosted(final long postId, final long attemptId, final String messageId) {
                throw new IllegalStateException("transient db failure");
            }

            @Override
            public boolean completeRefused(
                    final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                return true;
            }

            @Override
            public boolean completeAmbiguous(
                    final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                return true;
            }
        };
    }
}
