package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordrendering.FrozenMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageHistory;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.exceptions.InsufficientPermissionException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.requests.Route;
import net.dv8tion.jda.internal.requests.RestActionImpl;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Reconciles unsettled and watched announcement posts against bounded Discord channel history. */
public final class AnnouncementReconciler {

    /** Quiet period after the latest attempt finished before zero matches prove absence. */
    public static final Duration QUIET_PERIOD = Duration.ofMinutes(10);

    /** Upper timestamp bound added to the latest attempt's start to keep history scans bounded. */
    public static final Duration CEILING_BUFFER = Duration.ofMinutes(15);

    /** Interval between 24-hour stray watch scans. */
    public static final Duration WATCH_INTERVAL = Duration.ofMinutes(5);

    /** Age after which an open {@code IN_FLIGHT} attempt is recovered into reconciliation without restart. */
    public static final Duration STALE_IN_FLIGHT = AdminAnnouncements.CALL_DEADLINE.multipliedBy(2);

    /** Maximum pages read per scan before recording {@code HISTORY_TOO_LONG}. */
    public static final int MAX_PAGES = 50;

    /** Discord page size for {@code getHistoryAfter}. */
    public static final int PAGE_SIZE = 100;

    private static final List<Duration> BACKOFF_STEPS = List.of(
            Duration.ofMinutes(1),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5),
            Duration.ofMinutes(10),
            Duration.ofMinutes(30));

    private static final Duration REST_TIMEOUT = Duration.ofSeconds(30);

    private final AnnouncementPosts posts;
    private final History history;
    private final Clock clock;
    private final Logger log;
    private final @Nullable AnnouncementEditReconciler editReconciler;
    private final Map<Long, Integer> blockerSteps = new HashMap<>();

    public AnnouncementReconciler(
            final AnnouncementPosts posts, final History history, final Clock clock, final Logger log) {
        this(posts, null, history, clock, log);
    }

    public AnnouncementReconciler(
            final AnnouncementPosts posts,
            final @Nullable AnnouncementEditReconciler editReconciler,
            final History history,
            final Clock clock,
            final Logger log) {
        this.posts = Objects.requireNonNull(posts, "posts");
        this.editReconciler = editReconciler;
        this.history = Objects.requireNonNull(history, "history");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Settles unclaimed inbox outcomes, recovers stale in-flight attempts, scans due posts and reads back edits. */
    public void reconcile() {
        posts.settleRequests();
        posts.recoverStaleInFlight(clock.instant().minus(STALE_IN_FLIGHT));
        if (history.selfUserId().isPresent()) {
            final String selfId = history.selfUserId().get();
            for (final AnnouncementPost.Post post : posts.dueForReconcile()) {
                reconcileOne(post, selfId);
            }
        }
        if (editReconciler != null) {
            editReconciler.reconcile();
        }
    }

    private void reconcileOne(final AnnouncementPost.Post post, final String selfId) {
        if (post.attempts().isEmpty()) {
            if (post.state() == AnnouncementPost.State.UNSETTLED) {
                final BotRequest.DeliveryError reason =
                        post.reason() != null ? post.reason() : BotRequest.DeliveryError.REQUEST_INTERRUPTED;
                posts.reconcileAbsent(post.id(), reason, false);
                blockerSteps.remove(post.id());
            } else {
                advanceWatch(post);
            }
            return;
        }
        final ScanOutcome scanned = scan(post, selfId);
        switch (scanned) {
            case ScanOutcome.Complete complete -> applyVerdict(post, complete.matches());
            case ScanOutcome.ChannelGone _ -> handleChannelGone(post);
            case ScanOutcome.Blocked blocked -> handleBlocked(post, blocked.reason());
        }
    }

    private ScanOutcome scan(final AnnouncementPost.Post post, final String selfId) {
        final int expectedMarker = AnnouncementPost.markerOf(post.id());
        String cursor = smallestFloor(post.attempts());
        final String ceiling =
                AnnouncementPost.snowflakeOf(latestStart(post.attempts()).plus(CEILING_BUFFER));
        final List<String> matches = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            final History.PageResult result = history.pageAfter(post.channel(), cursor, PAGE_SIZE);
            switch (result) {
                case History.PageResult.ChannelGone _ -> {
                    return new ScanOutcome.ChannelGone();
                }
                case History.PageResult.MissingPermissions _ -> {
                    return new ScanOutcome.Blocked(BotRequest.DeliveryError.MISSING_PERMISSIONS);
                }
                case History.PageResult.Failed failed -> {
                    return new ScanOutcome.Blocked(failed.error());
                }
                case History.PageResult.Page fetched -> {
                    String maxId = cursor;
                    for (final History.ObservedMessage msg : fetched.messages()) {
                        if (msg.authorId().equals(selfId)
                                && msg.marker().isPresent()
                                && msg.marker().getAsInt() == expectedMarker) {
                            matches.add(msg.id());
                        }
                        if (compareSnowflakes(msg.id(), maxId) > 0) {
                            maxId = msg.id();
                        }
                    }
                    if (fetched.messages().size() < PAGE_SIZE || compareSnowflakes(maxId, ceiling) > 0) {
                        matches.sort(AnnouncementReconciler::compareSnowflakes);
                        return new ScanOutcome.Complete(matches);
                    }
                    if (maxId.equals(cursor)) {
                        matches.sort(AnnouncementReconciler::compareSnowflakes);
                        return new ScanOutcome.Complete(matches);
                    }
                    cursor = maxId;
                }
            }
        }
        return new ScanOutcome.Blocked(BotRequest.DeliveryError.HISTORY_TOO_LONG);
    }

    private void applyVerdict(final AnnouncementPost.Post post, final List<String> matches) {
        blockerSteps.remove(post.id());
        if (!matches.isEmpty()) {
            applyMatches(post, matches);
            return;
        }
        if (post.state() == AnnouncementPost.State.UNSETTLED) {
            applyAbsenceCheck(post);
        } else {
            advanceWatch(post);
        }
    }

    private void applyMatches(final AnnouncementPost.Post post, final List<String> matches) {
        final @Nullable KeepDecision kept = resolveKeep(post, matches);
        if (kept == null) {
            return;
        }
        boolean allStraysDeleted = true;
        for (final String matchId : matches) {
            if (!matchId.equals(kept.messageId()) && !deleteStray(post, matchId)) {
                allStraysDeleted = false;
            }
        }
        if (post.state() == AnnouncementPost.State.UNSETTLED && !kept.settledNow()) {
            if (allStraysDeleted) {
                posts.reconcileAbsent(post.id(), latestError(post), true);
            } else {
                posts.deferCheck(post.id(), null, clock.instant().plus(BACKOFF_STEPS.getFirst()));
            }
        } else if (!kept.settledNow()) {
            advanceWatch(post);
        }
    }

    private @Nullable KeepDecision resolveKeep(final AnnouncementPost.Post post, final List<String> matches) {
        final Optional<AnnouncementPosts.LinkedMessage> linked =
                posts.currentLinkedMessage(post.announcement(), post.language());
        if (linked.isEmpty()) {
            return adoptMatch(post, matches.getFirst(), null);
        }
        final String linkedId = linked.get().messageId();
        if (matches.contains(linkedId)) {
            final boolean settled = post.state() == AnnouncementPost.State.UNSETTLED
                    && posts.reconcilePosted(post.id(), linkedId, true, null);
            return new KeepDecision(linkedId, settled);
        }
        return switch (history.checkMessage(linked.get().channel(), linkedId)) {
            case EXISTS -> new KeepDecision(linkedId, false);
            case UNKNOWN -> {
                handleBlocked(post, BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
                yield null;
            }
            case MISSING -> adoptMatch(post, matches.getFirst(), linkedId);
        };
    }

    private @Nullable KeepDecision adoptMatch(
            final AnnouncementPost.Post post, final String keepId, final @Nullable String replacedLinkedId) {
        if (!posts.reconcilePosted(post.id(), keepId, true, replacedLinkedId)) {
            if (post.state() == AnnouncementPost.State.UNSETTLED) {
                posts.deferCheck(post.id(), null, clock.instant().plus(BACKOFF_STEPS.getFirst()));
            } else {
                advanceWatch(post);
            }
            return null;
        }
        log.info(
                "announcement post adopted: post={} announcement={} language={} message={}",
                post.id(),
                post.announcement(),
                post.language(),
                keepId);
        return new KeepDecision(keepId, true);
    }

    private boolean deleteStray(final AnnouncementPost.Post post, final String strayId) {
        if (!history.deleteMessage(post.channel(), strayId)) {
            return false;
        }
        final @Nullable String channelName = history.channelName(post.channel()).orElse(null);
        posts.recordStrayDeleted(post.announcement(), post.channel(), channelName, strayId);
        log.warn(
                "stray announcement message deleted: announcement={} channel={} message={}",
                post.announcement(),
                post.channel(),
                strayId);
        return true;
    }

    private void applyAbsenceCheck(final AnnouncementPost.Post post) {
        final boolean allFinished = post.attempts().stream().allMatch(attempt -> attempt.finished() != null);
        final Instant now = clock.instant();
        if (allFinished) {
            final Instant latestFinished = post.attempts().stream()
                    .map(AnnouncementPost.Attempt::finished)
                    .filter(Objects::nonNull)
                    .max(Comparator.naturalOrder())
                    .orElseThrow();
            final Instant quietEnd = latestFinished.plus(QUIET_PERIOD);
            if (!now.isBefore(quietEnd)) {
                final BotRequest.DeliveryError reason = latestError(post);
                posts.reconcileAbsent(post.id(), reason, true);
                log.info(
                        "announcement post settled absent: post={} announcement={} language={} reason={}",
                        post.id(),
                        post.announcement(),
                        post.language(),
                        reason);
                return;
            }
            posts.deferCheck(post.id(), null, quietEnd);
            return;
        }
        posts.deferCheck(post.id(), null, now.plus(BACKOFF_STEPS.getFirst()));
    }

    private void handleChannelGone(final AnnouncementPost.Post post) {
        blockerSteps.remove(post.id());
        if (post.state() == AnnouncementPost.State.UNSETTLED) {
            posts.reconcileAbsent(post.id(), BotRequest.DeliveryError.CHANNEL_GONE, false);
            log.info(
                    "announcement channel missing, post settled absent: post={} announcement={} channel={}",
                    post.id(),
                    post.announcement(),
                    post.channel());
        } else {
            posts.advanceWatch(post.id(), null, true);
        }
    }

    private void handleBlocked(final AnnouncementPost.Post post, final BotRequest.DeliveryError reason) {
        final int step = blockerSteps.getOrDefault(post.id(), 0);
        final Duration delay = BACKOFF_STEPS.get(Math.min(step, BACKOFF_STEPS.size() - 1));
        blockerSteps.put(post.id(), step + 1);
        if (post.state() == AnnouncementPost.State.UNSETTLED) {
            posts.deferCheck(post.id(), reason, clock.instant().plus(delay));
            log.warn(
                    "reconciliation deferred: post={} channel={} reason={} next_minutes={}",
                    post.id(),
                    post.channel(),
                    reason,
                    delay.toMinutes());
        } else {
            advanceWatch(post);
        }
    }

    private void advanceWatch(final AnnouncementPost.Post post) {
        final @Nullable Instant until = post.watchUntil();
        final Instant now = clock.instant();
        if (until == null || !now.isBefore(until)) {
            posts.advanceWatch(post.id(), null, true);
            return;
        }
        final Instant next = now.plus(WATCH_INTERVAL);
        posts.advanceWatch(post.id(), next.isAfter(until) ? until : next, false);
    }

    private static BotRequest.DeliveryError latestError(final AnnouncementPost.Post post) {
        for (int index = post.attempts().size() - 1; index >= 0; index--) {
            final BotRequest.@Nullable DeliveryError error =
                    post.attempts().get(index).error();
            if (error != null) {
                return error;
            }
        }
        return post.reason() != null ? post.reason() : BotRequest.DeliveryError.DELIVERY_FAILED;
    }

    private static String smallestFloor(final List<AnnouncementPost.Attempt> attempts) {
        return attempts.stream()
                .map(AnnouncementPost.Attempt::historyFloor)
                .min(AnnouncementReconciler::compareSnowflakes)
                .orElseThrow();
    }

    private static Instant latestStart(final List<AnnouncementPost.Attempt> attempts) {
        return attempts.stream()
                .map(AnnouncementPost.Attempt::started)
                .max(Comparator.naturalOrder())
                .orElseThrow();
    }

    private static int compareSnowflakes(final String left, final String right) {
        return Long.compareUnsigned(Long.parseUnsignedLong(left), Long.parseUnsignedLong(right));
    }

    private record KeepDecision(String messageId, boolean settledNow) {}

    private sealed interface ScanOutcome {
        record Complete(List<String> matches) implements ScanOutcome {}

        record ChannelGone() implements ScanOutcome {}

        record Blocked(BotRequest.DeliveryError reason) implements ScanOutcome {}
    }

    /** Discord history read and stray-delete boundary for reconciliation. */
    public interface History {

        /** Result of checking whether a linked Discord message still exists. */
        enum MessagePresence {
            EXISTS,
            MISSING,
            UNKNOWN
        }

        /** One observed Discord message needed for marker matching. */
        record ObservedMessage(String id, String authorId, OptionalInt marker) {}

        /** Result of fetching one forward history page. */
        sealed interface PageResult {
            record Page(List<ObservedMessage> messages) implements PageResult {}

            record ChannelGone() implements PageResult {}

            record MissingPermissions() implements PageResult {}

            record Failed(BotRequest.DeliveryError error) implements PageResult {}
        }

        /** Result of fetching a single posted message for independent Discord readback. */
        sealed interface ReadMessageResult {
            record Present(@Nullable Instant editedAt, String contentFingerprint) implements ReadMessageResult {}

            record Deleted() implements ReadMessageResult {}

            record Failed(BotRequest.DeliveryError error) implements ReadMessageResult {}
        }

        Optional<String> selfUserId();

        PageResult pageAfter(String channelId, String afterSnowflake, int limit);

        boolean deleteMessage(String channelId, String messageId);

        default MessagePresence checkMessage(final String channelId, final String messageId) {
            return MessagePresence.EXISTS;
        }

        default ReadMessageResult readMessage(final String channelId, final String messageId) {
            return new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
        }

        default Optional<String> channelName(final String channelId) {
            return Optional.empty();
        }

        static History of(final JDA jda, final String guildId, final Logger log) {
            return new JdaHistory(jda, guildId, log);
        }
    }

    static final class JdaHistory implements History {

        private final JDA jda;
        private final String guildId;
        private final Logger log;
        private final Function<String, CompletableFuture<?>> channelProbe;

        private JdaHistory(final JDA jda, final String guildId, final Logger log) {
            this(
                    jda,
                    guildId,
                    log,
                    channelId -> new RestActionImpl<Void>(
                                    jda, Route.Channels.GET_CHANNEL.compile(channelId), (_, _) -> null)
                            .submit());
        }

        JdaHistory(
                final JDA jda,
                final String guildId,
                final Logger log,
                final Function<String, CompletableFuture<?>> channelProbe) {
            this.jda = Objects.requireNonNull(jda, "jda");
            this.guildId = Objects.requireNonNull(guildId, "guildId");
            this.log = Objects.requireNonNull(log, "log");
            this.channelProbe = Objects.requireNonNull(channelProbe, "channelProbe");
        }

        @Override
        public Optional<String> selfUserId() {
            return jda.getStatus() == JDA.Status.CONNECTED
                    ? Optional.of(jda.getSelfUser().getId())
                    : Optional.empty();
        }

        @Override
        public PageResult pageAfter(final String channelId, final String afterSnowflake, final int limit) {
            if (jda.getStatus() != JDA.Status.CONNECTED) {
                return new PageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                return new PageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final GuildChannel cached = guild.getGuildChannelById(channelId);
            if (cached == null) {
                return verifyChannelByRest(channelId);
            }
            if (!(cached instanceof StandardGuildMessageChannel channel)) {
                return new PageResult.Failed(BotRequest.DeliveryError.CHANNEL_NOT_POSTABLE);
            }
            if (!guild.getSelfMember().hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)) {
                return new PageResult.MissingPermissions();
            }
            return fetchPage(channel, afterSnowflake, limit);
        }

        private PageResult verifyChannelByRest(final String channelId) {
            try {
                channelProbe.apply(channelId).get(REST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                return new PageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return new PageResult.Failed(BotRequest.DeliveryError.REQUEST_INTERRUPTED);
            } catch (final TimeoutException timedOut) {
                return new PageResult.Failed(BotRequest.DeliveryError.TIMED_OUT);
            } catch (final ExecutionException failed) {
                return mapFailure(failed);
            }
        }

        @Override
        public Optional<String> channelName(final String channelId) {
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(guild.getGuildChannelById(channelId)).map(GuildChannel::getName);
        }

        private PageResult fetchPage(
                final StandardGuildMessageChannel channel, final String afterSnowflake, final int limit) {
            try {
                final MessageHistory fetched = channel.getHistoryAfter(afterSnowflake, limit)
                        .submit()
                        .get(REST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                final List<ObservedMessage> observed = fetched.getRetrievedHistory().stream()
                        .map(AnnouncementReconciler::observe)
                        .toList();
                return new PageResult.Page(observed);
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return new PageResult.Failed(BotRequest.DeliveryError.REQUEST_INTERRUPTED);
            } catch (final TimeoutException timedOut) {
                return new PageResult.Failed(BotRequest.DeliveryError.TIMED_OUT);
            } catch (final ExecutionException failed) {
                return mapFailure(failed);
            }
        }

        @Override
        public MessagePresence checkMessage(final String channelId, final String messageId) {
            if (jda.getStatus() != JDA.Status.CONNECTED) {
                return MessagePresence.UNKNOWN;
            }
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null
                    || !(guild.getGuildChannelById(channelId) instanceof StandardGuildMessageChannel channel)) {
                return MessagePresence.UNKNOWN;
            }
            try {
                channel.retrieveMessageById(messageId).submit().get(REST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                return MessagePresence.EXISTS;
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return MessagePresence.UNKNOWN;
            } catch (final TimeoutException timedOut) {
                return MessagePresence.UNKNOWN;
            } catch (final ExecutionException failed) {
                if (failed.getCause() instanceof ErrorResponseException err
                        && (err.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE
                                || err.getErrorResponse() == ErrorResponse.UNKNOWN_CHANNEL)) {
                    return MessagePresence.MISSING;
                }
                return MessagePresence.UNKNOWN;
            }
        }

        @Override
        public ReadMessageResult readMessage(final String channelId, final String messageId) {
            if (jda.getStatus() != JDA.Status.CONNECTED) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final GuildChannel cached = guild.getGuildChannelById(channelId);
            if (cached == null) {
                return verifyChannelByRest(channelId) instanceof PageResult.ChannelGone
                        ? new ReadMessageResult.Deleted()
                        : new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            if (!(cached instanceof StandardGuildMessageChannel channel)) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.CHANNEL_NOT_POSTABLE);
            }
            if (!guild.getSelfMember().hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_HISTORY)) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.MISSING_PERMISSIONS);
            }
            try {
                final Message msg =
                        channel.retrieveMessageById(messageId).submit().get(REST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                return new ReadMessageResult.Present(
                        msg.getTimeEdited() == null ? null : msg.getTimeEdited().toInstant(),
                        FrozenMessage.contentFingerprint(msg.getContentRaw(), msg.getComponents()));
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.REQUEST_INTERRUPTED);
            } catch (final TimeoutException timedOut) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.TIMED_OUT);
            } catch (final ExecutionException failed) {
                return mapReadFailure(failed);
            }
        }

        private static ReadMessageResult mapReadFailure(final ExecutionException failed) {
            final Throwable cause = failed.getCause() != null ? failed.getCause() : failed;
            if (cause instanceof InsufficientPermissionException) {
                return new ReadMessageResult.Failed(BotRequest.DeliveryError.MISSING_PERMISSIONS);
            }
            if (cause instanceof ErrorResponseException err) {
                if (err.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE
                        || err.getErrorResponse() == ErrorResponse.UNKNOWN_CHANNEL) {
                    return new ReadMessageResult.Deleted();
                }
                if (err.getErrorResponse() == ErrorResponse.MISSING_ACCESS
                        || err.getErrorResponse() == ErrorResponse.MISSING_PERMISSIONS) {
                    return new ReadMessageResult.Failed(BotRequest.DeliveryError.MISSING_PERMISSIONS);
                }
                final int status = err.getResponse() == null ? 0 : err.getResponse().code;
                return status >= 500
                        ? new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE)
                        : new ReadMessageResult.Failed(BotRequest.DeliveryError.DISCORD_REJECTED);
            }
            return new ReadMessageResult.Failed(BotRequest.DeliveryError.DELIVERY_FAILED);
        }

        @Override
        public boolean deleteMessage(final String channelId, final String messageId) {
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null
                    || !(guild.getGuildChannelById(channelId) instanceof StandardGuildMessageChannel channel)) {
                return false;
            }
            try {
                channel.deleteMessageById(messageId).submit().get(REST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                return true;
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            } catch (final ExecutionException failed) {
                if (failed.getCause() instanceof ErrorResponseException err
                        && err.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE) {
                    return true;
                }
                log.warn("stray announcement delete failed: channel={} message={}", channelId, messageId, failed);
                return false;
            } catch (final TimeoutException timedOut) {
                log.warn("stray announcement delete timed out: channel={} message={}", channelId, messageId);
                return false;
            }
        }
    }

    private static History.ObservedMessage observe(final Message message) {
        return new History.ObservedMessage(
                message.getId(), message.getAuthor().getId(), FrozenMessage.markerOf(message.getComponents()));
    }

    private static History.PageResult mapFailure(final ExecutionException failed) {
        final Throwable cause = failed.getCause() != null ? failed.getCause() : failed;
        if (cause instanceof InsufficientPermissionException) {
            return new History.PageResult.MissingPermissions();
        }
        if (cause instanceof ErrorResponseException response) {
            final ErrorResponse code = response.getErrorResponse();
            if (code == ErrorResponse.UNKNOWN_CHANNEL) {
                return new History.PageResult.ChannelGone();
            }
            if (code == ErrorResponse.MISSING_ACCESS || code == ErrorResponse.MISSING_PERMISSIONS) {
                return new History.PageResult.MissingPermissions();
            }
            final int status = response.getResponse() == null ? 0 : response.getResponse().code;
            if (status >= 500) {
                return new History.PageResult.Failed(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            return new History.PageResult.Failed(BotRequest.DeliveryError.DISCORD_REJECTED);
        }
        return new History.PageResult.Failed(BotRequest.DeliveryError.DELIVERY_FAILED);
    }
}
