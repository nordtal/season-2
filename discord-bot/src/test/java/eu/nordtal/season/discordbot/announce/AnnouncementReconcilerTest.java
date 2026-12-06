package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

/** Tests bounded history reconciliation, quiet-period absence proof, stray cleanup and blocker recovery. */
class AnnouncementReconcilerTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("400000000000000001"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(2));
    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello"}}]}]}""");
    private static final String V2_EN = "{\"components\":[{\"type\":10,\"content\":\"Hello\"}]}";
    private static final String BOT_ID = "900000000000000001";

    private static final Logger LOG = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[] {Logger.class},
            (proxy, method, arguments) -> method.getName().startsWith("is") ? false : null);

    private static AnnouncementBook.DeliveryDraft draft() {
        return new AnnouncementBook.DeliveryDraft("src", Map.of("en", V2_EN));
    }

    private static long makeUnsettledPost(
            final TestDatabase database, final String channel, final BotRequest.DeliveryError error) {
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", channel));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        final String floor = AnnouncementPost.snowflakeOf(Instant.now().minus(Duration.ofMinutes(15)));
        final long attemptId = botPosts.claimAttempt(postId, claimed.id(), UUID.randomUUID(), floor)
                .orElseThrow();
        assertTrue(botPosts.completeAmbiguous(postId, attemptId, error));
        return id;
    }

    private static final class FakeHistory implements AnnouncementReconciler.History {

        private final List<ObservedMessage> messages = new ArrayList<>();
        private final List<String> deleted = new ArrayList<>();
        private final java.util.Set<String> missingMessages = new java.util.HashSet<>();
        private final java.util.Set<String> unknownMessages = new java.util.HashSet<>();
        private boolean channelGone;
        private boolean missingPermissions;
        private int pagesRead;

        void add(final String id, final String authorId, final OptionalInt marker) {
            messages.add(new ObservedMessage(id, authorId, marker));
        }

        @Override
        public Optional<String> selfUserId() {
            return Optional.of(BOT_ID);
        }

        @Override
        public PageResult pageAfter(final String channelId, final String afterSnowflake, final int limit) {
            pagesRead++;
            if (channelGone) {
                return new PageResult.ChannelGone();
            }
            if (missingPermissions) {
                return new PageResult.MissingPermissions();
            }
            final long after = Long.parseUnsignedLong(afterSnowflake);
            final List<ObservedMessage> page = messages.stream()
                    .filter(msg -> Long.compareUnsigned(Long.parseUnsignedLong(msg.id()), after) > 0)
                    .sorted(Comparator.comparingLong(msg -> Long.parseUnsignedLong(msg.id())))
                    .limit(limit)
                    .toList();
            return new PageResult.Page(page.reversed());
        }

        @Override
        public boolean deleteMessage(final String channelId, final String messageId) {
            deleted.add(channelId + "/" + messageId);
            messages.removeIf(msg -> msg.id().equals(messageId));
            return true;
        }

        @Override
        public MessagePresence checkMessage(final String channelId, final String messageId) {
            if (unknownMessages.contains(messageId)) {
                return MessagePresence.UNKNOWN;
            }
            if (missingMessages.contains(messageId)) {
                return MessagePresence.MISSING;
            }
            return MessagePresence.EXISTS;
        }

        @Override
        public Optional<String> channelName(final String channelId) {
            return Optional.of("announcements");
        }
    }

    @Test
    void twoIdenticalAnnouncementsInSameChannelAdoptOnlyTheirOwnMarker() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long firstId = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long secondId = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long firstPost = steward.posts(firstId).getFirst().id();
        final long secondPost = steward.posts(secondId).getFirst().id();

        final FakeHistory history = new FakeHistory();
        final Instant now = Instant.now();
        history.add(
                AnnouncementPost.snowflakeOf(now.plusSeconds(1)),
                BOT_ID,
                OptionalInt.of(AnnouncementPost.markerOf(firstPost)));

        final Clock afterQuiet = Clock.fixed(now.plus(Duration.ofMinutes(15)), ZoneOffset.UTC);
        new AnnouncementReconciler(botPosts, history, afterQuiet, LOG).reconcile();

        assertEquals(
                AnnouncementPost.State.POSTED, steward.posts(firstId).getFirst().state());
        assertNotNull(steward.find(firstId).orElseThrow().sent());
        assertEquals(
                AnnouncementPost.State.ABSENT,
                steward.posts(secondId).getFirst().state());
        assertNull(steward.find(secondId).orElseThrow().sent());
        assertEquals(
                BotRequest.DeliveryError.TIMED_OUT,
                steward.posts(secondId).getFirst().reason());
        assertNotNull(steward.posts(secondId).getFirst().watchUntil(), "absent post enters 24h watch");
        assertTrue(secondPost != firstPost);
    }

    @Test
    void quietPeriodHoldsUnsettledUntilTenMinutesPassThenProvesAbsentAndWatchAdoptsLateMessage() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = makeUnsettledPost(database, "222", BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
        final long postId = steward.posts(id).getFirst().id();
        final FakeHistory history = new FakeHistory();
        final Instant base = Instant.now();

        // Five minutes after finish: quiet period has not passed, stays UNSETTLED.
        new AnnouncementReconciler(
                        botPosts, history, Clock.fixed(base.plus(Duration.ofMinutes(5)), ZoneOffset.UTC), LOG)
                .reconcile();
        assertEquals(
                AnnouncementPost.State.UNSETTLED, steward.posts(id).getFirst().state());

        // Force next_check due and advance past 10-minute quiet period.
        botPosts.deferCheck(postId, null, base.minusSeconds(1));
        new AnnouncementReconciler(
                        botPosts, history, Clock.fixed(base.plus(Duration.ofMinutes(12)), ZoneOffset.UTC), LOG)
                .reconcile();
        final AnnouncementPost.Post absent = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, absent.state());
        assertEquals(BotRequest.DeliveryError.DISCORD_UNAVAILABLE, absent.reason());
        assertNotNull(absent.watchUntil());

        // Late message appears during 24h watch: reconciler adopts it and sets announcement.sent.
        final String lateId = AnnouncementPost.snowflakeOf(base.plusSeconds(3));
        history.add(lateId, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));
        botPosts.advanceWatch(postId, base.minusSeconds(1), false);
        new AnnouncementReconciler(
                        botPosts, history, Clock.fixed(base.plus(Duration.ofMinutes(20)), ZoneOffset.UTC), LOG)
                .reconcile();
        final AnnouncementPost.Post posted = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.POSTED, posted.state());
        assertEquals(lateId, posted.messageId());
        assertNotNull(steward.find(id).orElseThrow().sent());
    }

    @Test
    void strayDuplicateIsDeletedAndJournaledKeepingLinkedMessage() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final AuditDirectory audit = AuditDirectory.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long postId = steward.posts(id).getFirst().id();

        final FakeHistory history = new FakeHistory();
        final Instant now = Instant.now();
        final String firstMsg = AnnouncementPost.snowflakeOf(now.plusSeconds(1));
        final String secondMsg = AnnouncementPost.snowflakeOf(now.plusSeconds(2));
        history.add(firstMsg, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));
        history.add(secondMsg, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));

        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(5), ZoneOffset.UTC), LOG).reconcile();

        assertEquals(
                firstMsg, steward.find(id).orElseThrow().targets().getFirst().discordMessageId());
        assertEquals(List.of("222/" + secondMsg), history.deleted);
        final var strayEntry = audit.recent(10).stream()
                .filter(entry -> entry.action() == JournalAction.DELETE_STRAY_ANNOUNCEMENT
                        && Long.valueOf(id).equals(entry.announcement()))
                .findFirst()
                .orElseThrow();
        final var adminTexts = eu.nordtal.season.messages.Messages.load(
                AnnouncementReconcilerTest.class.getClassLoader(), "messages/admin");
        assertEquals(
                "Deleted a second copy of “Hello” in #announcements.",
                adminTexts.format(java.util.Locale.ENGLISH, strayEntry.line()));
    }

    @Test
    void missingPermissionsBlocksUntilRestoredAndChannelGoneProvesAbsent() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long blockedId = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long blockedPost = steward.posts(blockedId).getFirst().id();
        final FakeHistory history = new FakeHistory();
        history.missingPermissions = true;
        final Instant now = Instant.now();

        new AnnouncementReconciler(botPosts, history, Clock.fixed(now, ZoneOffset.UTC), LOG).reconcile();
        assertEquals(
                AnnouncementPost.Lock.BLOCKED,
                steward.find(blockedId).orElseThrow().targets().getFirst().lock());
        assertEquals(
                BotRequest.DeliveryError.MISSING_PERMISSIONS,
                steward.posts(blockedId).getFirst().reason());

        // Restore permissions and make channel deleted -> settles ABSENT with CHANNEL_GONE.
        history.missingPermissions = false;
        history.channelGone = true;
        botPosts.deferCheck(blockedPost, null, now.minusSeconds(1));
        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC), LOG)
                .reconcile();
        assertEquals(
                AnnouncementPost.State.ABSENT,
                steward.posts(blockedId).getFirst().state());
        assertEquals(
                BotRequest.DeliveryError.CHANNEL_GONE,
                steward.posts(blockedId).getFirst().reason());
    }

    @Test
    void pagingReadsAcrossMultiplePagesAndCapsAt50PagesWithHistoryTooLong() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long multiId = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long multiPost = steward.posts(multiId).getFirst().id();
        final Instant now = Instant.now();

        final FakeHistory multiHistory = new FakeHistory();
        final long baseSnowflake = Long.parseUnsignedLong(AnnouncementPost.snowflakeOf(now.minusSeconds(30)));
        for (int i = 1; i <= 140; i++) {
            multiHistory.add(Long.toUnsignedString(baseSnowflake + i), "12345", OptionalInt.empty());
        }
        final String targetMsg = Long.toUnsignedString(baseSnowflake + 141);
        multiHistory.add(targetMsg, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(multiPost)));

        new AnnouncementReconciler(botPosts, multiHistory, Clock.fixed(now, ZoneOffset.UTC), LOG).reconcile();
        assertEquals(2, multiHistory.pagesRead, "must page past 100 messages");
        assertEquals(
                targetMsg,
                steward.find(multiId).orElseThrow().targets().getFirst().discordMessageId());

        // Now test >5000 messages hitting the 50-page budget.
        final long hugeId = makeUnsettledPost(database, "333", BotRequest.DeliveryError.TIMED_OUT);
        final AtomicReference<Long> cursorCounter = new AtomicReference<>(baseSnowflake);
        final AnnouncementReconciler.History endless = new AnnouncementReconciler.History() {
            @Override
            public Optional<String> selfUserId() {
                return Optional.of(BOT_ID);
            }

            @Override
            public PageResult pageAfter(final String channelId, final String afterSnowflake, final int limit) {
                final List<ObservedMessage> page = new ArrayList<>();
                for (int i = 0; i < limit; i++) {
                    final long next = cursorCounter.updateAndGet(v -> v + 1L);
                    page.add(new ObservedMessage(Long.toUnsignedString(next), "12345", OptionalInt.empty()));
                }
                return new PageResult.Page(page.reversed());
            }

            @Override
            public boolean deleteMessage(final String channelId, final String messageId) {
                return true;
            }
        };
        new AnnouncementReconciler(botPosts, endless, Clock.fixed(now, ZoneOffset.UTC), LOG).reconcile();
        final AnnouncementPost.Post capped = steward.posts(hugeId).getFirst();
        assertEquals(AnnouncementPost.State.UNSETTLED, capped.state());
        assertEquals(BotRequest.DeliveryError.HISTORY_TOO_LONG, capped.reason());
        assertEquals(
                AnnouncementPost.Lock.BLOCKED,
                steward.find(hugeId).orElseThrow().targets().getFirst().lock());
    }

    @Test
    void jdaHistoryCacheMissVerifiesChannelByRestBeforeProvingChannelGone() {
        final net.dv8tion.jda.api.entities.Guild fakeGuild =
                (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                        (_, method, _) -> switch (method.getName()) {
                            case "getGuildChannelById" -> null;
                            case "getId" -> "1";
                            default -> null;
                        });
        final net.dv8tion.jda.api.JDA fakeJda = (net.dv8tion.jda.api.JDA) Proxy.newProxyInstance(
                net.dv8tion.jda.api.JDA.class.getClassLoader(),
                new Class<?>[] {net.dv8tion.jda.api.JDA.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getStatus" -> net.dv8tion.jda.api.JDA.Status.CONNECTED;
                    case "getGuildById" -> fakeGuild;
                    default -> null;
                });

        // REST 200 OK during cache lag must NOT prove CHANNEL_GONE.
        final var cacheLag = new AnnouncementReconciler.JdaHistory(
                fakeJda, "1", LOG, _ -> java.util.concurrent.CompletableFuture.completedFuture(null));
        assertEquals(
                new AnnouncementReconciler.History.PageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE),
                cacheLag.pageAfter("222", "100", 100));

        // REST UNKNOWN_CHANNEL (10003) proves CHANNEL_GONE.
        final var unknownChannel = net.dv8tion.jda.api.exceptions.ErrorResponseException.create(
                net.dv8tion.jda.api.requests.ErrorResponse.UNKNOWN_CHANNEL,
                new net.dv8tion.jda.api.requests.Response(null, 404, "Not Found", -1, java.util.Set.of()));
        final var deletedChannel = new AnnouncementReconciler.JdaHistory(
                fakeJda, "1", LOG, _ -> java.util.concurrent.CompletableFuture.failedFuture(unknownChannel));
        assertEquals(
                new AnnouncementReconciler.History.PageResult.ChannelGone(),
                deletedChannel.pageAfter("222", "100", 100));

        // REST MISSING_ACCESS keeps post UNSETTLED as MissingPermissions.
        final var missingAccess = net.dv8tion.jda.api.exceptions.ErrorResponseException.create(
                net.dv8tion.jda.api.requests.ErrorResponse.MISSING_ACCESS,
                new net.dv8tion.jda.api.requests.Response(null, 403, "Forbidden", -1, java.util.Set.of()));
        final var deniedChannel = new AnnouncementReconciler.JdaHistory(
                fakeJda, "1", LOG, _ -> java.util.concurrent.CompletableFuture.failedFuture(missingAccess));
        assertEquals(
                new AnnouncementReconciler.History.PageResult.MissingPermissions(),
                deniedChannel.pageAfter("222", "100", 100));
    }

    @Test
    void unsettledPostWithDifferentLinkedMessageDeletesStrayAndSettlesAbsent() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long postId = steward.posts(id).getFirst().id();

        // Simulate announcement_channel already linking M2 from another delivery while postId stays UNSETTLED.
        org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .useHandle(handle -> handle.execute(
                        "UPDATE announcement_channel SET posted = now(), discord_message_id = '900002'"
                                + " WHERE announcement = ? AND language = 'en'",
                        id));

        final FakeHistory history = new FakeHistory();
        final Instant now = Instant.now();
        final String strayId = AnnouncementPost.snowflakeOf(now.plusSeconds(1));
        history.add(strayId, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));

        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(5), ZoneOffset.UTC), LOG).reconcile();

        assertEquals(List.of("222/" + strayId), history.deleted);
        assertEquals(
                "900002", steward.find(id).orElseThrow().targets().getFirst().discordMessageId());
        final AnnouncementPost.Post settled = steward.posts(id).getFirst();
        assertEquals(AnnouncementPost.State.ABSENT, settled.state(), "UNSETTLED post must not remain stuck");
        assertNotNull(settled.watchUntil());
        assertNotNull(settled.nextCheck());
    }

    @Test
    void staleInFlightAttemptPastCallDeadlineIsRecoveredAndReconciledWithoutRestart() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(HELLO, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN, WITHIN, null, false, _ -> draft()).orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        final Instant now = Instant.now();
        final String floor = AnnouncementPost.snowflakeOf(now.minus(Duration.ofMinutes(15)));
        assertTrue(botPosts.claimAttempt(postId, claimed.id(), UUID.randomUUID(), floor)
                .isPresent());

        final FakeHistory history = new FakeHistory();
        final String confirmedId = AnnouncementPost.snowflakeOf(now.plusSeconds(1));
        history.add(confirmedId, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));

        // Still fresh (30s old): must NOT be recovered yet.
        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(30), ZoneOffset.UTC), LOG)
                .reconcile();
        assertEquals(
                AnnouncementPost.State.IN_FLIGHT, steward.posts(id).getFirst().state());

        // Past stale deadline (3 minutes old): recovered and adopted from Discord history without bot restart.
        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plus(Duration.ofMinutes(3)), ZoneOffset.UTC), LOG)
                .reconcile();
        assertEquals(AnnouncementPost.State.POSTED, steward.posts(id).getFirst().state());
        assertEquals(
                confirmedId, steward.find(id).orElseThrow().targets().getFirst().discordMessageId());
        assertEquals(
                eu.nordtal.season.database.inbox.InboxStatus.DONE,
                botInbox.find(claimed.id()).orElseThrow().status());
    }

    @Test
    void watchScanAdoptsSurvivingCopyWhenLinkedMessageWasDeletedOnDiscord() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = makeUnsettledPost(database, "222", BotRequest.DeliveryError.TIMED_OUT);
        final long postId = steward.posts(id).getFirst().id();
        final Instant now = Instant.now();
        final String deletedLinkedId = AnnouncementPost.snowflakeOf(now.plusSeconds(1));
        final String survivingCopyId = AnnouncementPost.snowflakeOf(now.plusSeconds(2));

        // Linked message M1 was adopted, then a moderator deleted M1 on Discord while duplicate M2 survived.
        assertTrue(botPosts.reconcilePosted(postId, deletedLinkedId, true));
        botPosts.advanceWatch(postId, now.minusSeconds(1), false);

        final FakeHistory history = new FakeHistory();
        history.add(survivingCopyId, BOT_ID, OptionalInt.of(AnnouncementPost.markerOf(postId)));
        history.unknownMessages.add(deletedLinkedId);

        // When Discord cannot verify whether M1 still exists, M2 must NOT be deleted.
        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(10), ZoneOffset.UTC), LOG)
                .reconcile();
        assertTrue(history.deleted.isEmpty(), "must not delete M2 while M1 presence is unknown");
        assertEquals(
                deletedLinkedId,
                steward.find(id).orElseThrow().targets().getFirst().discordMessageId());

        // Once Discord proves M1 is gone (UNKNOWN_MESSAGE), M2 is adopted instead of deleted.
        history.unknownMessages.clear();
        history.missingMessages.add(deletedLinkedId);
        botPosts.advanceWatch(postId, now.minusSeconds(1), false);
        new AnnouncementReconciler(botPosts, history, Clock.fixed(now.plusSeconds(20), ZoneOffset.UTC), LOG)
                .reconcile();

        assertTrue(history.deleted.isEmpty(), "surviving copy must not be deleted when linked message is gone");
        assertEquals(
                survivingCopyId,
                steward.find(id).orElseThrow().targets().getFirst().discordMessageId(),
                "announcement_channel must adopt the surviving copy");
        assertEquals(survivingCopyId, steward.posts(id).getFirst().messageId());
    }

    @Test
    void jdaHistoryDeleteMessageIgnoresChannelsOutsideConfiguredGuild() {
        final java.util.concurrent.atomic.AtomicBoolean deleteCalled = new java.util.concurrent.atomic.AtomicBoolean();
        final net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel foreignChannel =
                (net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                                .getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                        },
                        (_, method, _) -> {
                            if ("deleteMessageById".equals(method.getName())) {
                                deleteCalled.set(true);
                            }
                            return null;
                        });
        final net.dv8tion.jda.api.entities.Guild configuredGuild =
                (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                        (_, method, _) -> switch (method.getName()) {
                            case "getGuildChannelById" -> null;
                            case "getId" -> "1";
                            default -> null;
                        });
        final net.dv8tion.jda.api.JDA fakeJda = (net.dv8tion.jda.api.JDA) Proxy.newProxyInstance(
                net.dv8tion.jda.api.JDA.class.getClassLoader(),
                new Class<?>[] {net.dv8tion.jda.api.JDA.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getStatus" -> net.dv8tion.jda.api.JDA.Status.CONNECTED;
                    case "getGuildById" -> configuredGuild;
                    case "getChannelById" -> foreignChannel;
                    default -> null;
                });

        final var history = new AnnouncementReconciler.JdaHistory(
                fakeJda, "1", LOG, _ -> java.util.concurrent.CompletableFuture.completedFuture(null));
        org.junit.jupiter.api.Assertions.assertFalse(history.deleteMessage("999", "555"));
        org.junit.jupiter.api.Assertions.assertFalse(
                deleteCalled.get(), "deleteMessage must not delete in a foreign guild");
    }

    @Test
    void jdaHistoryCheckMessageDistinguishesExistsMissingAndUnknown() {
        final java.util.concurrent.atomic.AtomicReference<
                        java.util.concurrent.CompletableFuture<net.dv8tion.jda.api.entities.Message>>
                retrieveResult = new java.util.concurrent.atomic.AtomicReference<>();
        final net.dv8tion.jda.api.requests.RestAction<net.dv8tion.jda.api.entities.Message> action =
                (net.dv8tion.jda.api.requests.RestAction<net.dv8tion.jda.api.entities.Message>) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.requests.RestAction.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.requests.RestAction.class},
                        (_, method, _) -> "submit".equals(method.getName()) ? retrieveResult.get() : null);
        final net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel channel =
                (net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                                .getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                        },
                        (_, method, _) -> "retrieveMessageById".equals(method.getName()) ? action : null);
        final net.dv8tion.jda.api.entities.Guild guild = (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                (_, method, _) -> "getGuildChannelById".equals(method.getName()) ? channel : null);
        final net.dv8tion.jda.api.JDA fakeJda = (net.dv8tion.jda.api.JDA) Proxy.newProxyInstance(
                net.dv8tion.jda.api.JDA.class.getClassLoader(),
                new Class<?>[] {net.dv8tion.jda.api.JDA.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getStatus" -> net.dv8tion.jda.api.JDA.Status.CONNECTED;
                    case "getGuildById" -> guild;
                    default -> null;
                });

        final var history = new AnnouncementReconciler.JdaHistory(
                fakeJda, "1", LOG, _ -> java.util.concurrent.CompletableFuture.completedFuture(null));

        retrieveResult.set(java.util.concurrent.CompletableFuture.completedFuture(null));
        assertEquals(AnnouncementReconciler.History.MessagePresence.EXISTS, history.checkMessage("222", "100"));

        final var unknownMessage = net.dv8tion.jda.api.exceptions.ErrorResponseException.create(
                net.dv8tion.jda.api.requests.ErrorResponse.UNKNOWN_MESSAGE,
                new net.dv8tion.jda.api.requests.Response(null, 404, "Not Found", -1, java.util.Set.of()));
        retrieveResult.set(java.util.concurrent.CompletableFuture.failedFuture(unknownMessage));
        assertEquals(AnnouncementReconciler.History.MessagePresence.MISSING, history.checkMessage("222", "100"));

        retrieveResult.set(
                java.util.concurrent.CompletableFuture.failedFuture(new java.util.concurrent.TimeoutException("slow")));
        assertEquals(AnnouncementReconciler.History.MessagePresence.UNKNOWN, history.checkMessage("222", "100"));
    }
}
