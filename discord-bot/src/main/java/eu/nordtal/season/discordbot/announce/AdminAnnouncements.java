package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.document.Document;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongFunction;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Posts and edits an admin's announcement in Discord channels with fenced per-language Create effects. */
public final class AdminAnnouncements {

    /** How long the inbox handler waits synchronously for Discord before handing completion to the async lane. */
    public static final Duration SYNC_WAIT = Duration.ofSeconds(30);

    /** Per-call REST deadline passed to JDA alongside the OkHttp 60-second call timeout. */
    public static final Duration CALL_DEADLINE = Duration.ofSeconds(60);

    /** Clock skew buffer subtracted when computing {@code history_floor} before any Discord I/O. */
    public static final Duration FLOOR_BUFFER = Duration.ofMinutes(15);

    private static final int COMPLETION_ATTEMPTS = 3;

    private final LongFunction<Optional<Document>> documents;
    private final BiFunction<Document, String, MessageCreateData> draw;
    private final Announcements channels;
    private final BiConsumer<Long, List<BotRequest.EditAnnouncement.Edited>> edited;
    private final Logger log;
    private final LongFunction<Optional<AnnouncementBook.FrozenDelivery>> frozen;
    private final Function<String, Optional<FileUpload>> uploads;
    private final @Nullable PostStore posts;
    private final UUID holder;
    private final Clock clock;
    private final Duration syncWait;
    private final Executor completionLane;
    private final BiConsumer<Long, Outcome> settleInbox;

    /** Persistence boundary used by per-language Create effects and marker-preserving edits. */
    public interface PostStore {

        Optional<AnnouncementPost.DeliveryPayload> readForDelivery(long postId);

        boolean refuseWithoutIo(long postId, long requestId, BotRequest.DeliveryError reason);

        Optional<Long> claimAttempt(long postId, long requestId, UUID holder, String historyFloor);

        boolean completePosted(long postId, long attemptId, String messageId);

        boolean completeRefused(long postId, long attemptId, BotRequest.DeliveryError error);

        boolean completeAmbiguous(long postId, long attemptId, BotRequest.DeliveryError error);

        default OptionalLong postedMarkerId(final long announcementId, final String language) {
            return OptionalLong.empty();
        }

        static PostStore of(final AnnouncementPosts store, final AnnouncementBook book) {
            Objects.requireNonNull(store, "store");
            Objects.requireNonNull(book, "book");
            return new PostStore() {
                @Override
                public Optional<AnnouncementPost.DeliveryPayload> readForDelivery(final long postId) {
                    return store.readForDelivery(postId);
                }

                @Override
                public boolean refuseWithoutIo(
                        final long postId, final long requestId, final BotRequest.DeliveryError reason) {
                    return store.refuseWithoutIo(postId, requestId, reason);
                }

                @Override
                public Optional<Long> claimAttempt(
                        final long postId, final long requestId, final UUID holder, final String historyFloor) {
                    return store.claimAttempt(postId, requestId, holder, historyFloor);
                }

                @Override
                public boolean completePosted(final long postId, final long attemptId, final String messageId) {
                    return store.completePosted(postId, attemptId, messageId);
                }

                @Override
                public boolean completeRefused(
                        final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                    return store.completeRefused(postId, attemptId, error);
                }

                @Override
                public boolean completeAmbiguous(
                        final long postId, final long attemptId, final BotRequest.DeliveryError error) {
                    return store.completeAmbiguous(postId, attemptId, error);
                }

                @Override
                public OptionalLong postedMarkerId(final long announcementId, final String language) {
                    return book.posts(announcementId).stream()
                            .filter(post ->
                                    post.language().equals(language) && post.state() == AnnouncementPost.State.POSTED)
                            .mapToLong(AnnouncementPost.Post::id)
                            .max();
                }
            };
        }
    }

    public AdminAnnouncements(
            final LongFunction<Optional<Document>> documents,
            final BiFunction<Document, String, MessageCreateData> draw,
            final Announcements channels,
            final BiConsumer<Long, List<BotRequest.EditAnnouncement.Edited>> edited,
            final Logger log,
            final LongFunction<Optional<AnnouncementBook.FrozenDelivery>> frozen,
            final Function<String, Optional<FileUpload>> uploads,
            final @Nullable PostStore posts,
            final UUID holder,
            final Clock clock,
            final Duration syncWait,
            final Executor completionLane,
            final BiConsumer<Long, Outcome> settleInbox) {
        this.documents = Objects.requireNonNull(documents, "documents");
        this.draw = Objects.requireNonNull(draw, "draw");
        this.channels = Objects.requireNonNull(channels, "channels");
        this.edited = Objects.requireNonNull(edited, "edited");
        this.log = Objects.requireNonNull(log, "log");
        this.frozen = Objects.requireNonNull(frozen, "frozen");
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.posts = posts;
        this.holder = Objects.requireNonNull(holder, "holder");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.syncWait = Objects.requireNonNull(syncWait, "syncWait");
        this.completionLane = Objects.requireNonNull(completionLane, "completionLane");
        this.settleInbox = Objects.requireNonNull(settleInbox, "settleInbox");
    }

    /** Refuses legacy batch {@code POST_ANNOUNCEMENT} requests without any Discord call. */
    public BotRequest.PostAnnouncement.Answer post(final BotRequest.PostAnnouncement request) {
        log.warn("legacy announcement request refused: announcement={}", request.announcement());
        final List<BotRequest.PostAnnouncement.Posted> refused = request.targets().stream()
                .map(target -> new BotRequest.PostAnnouncement.Posted(
                        target.language(), false, null, BotRequest.DeliveryError.REQUEST_CANCELLED))
                .toList();
        return new BotRequest.PostAnnouncement.Answer(refused);
    }

    /** Carries out one typed per-language Create effect with marker, nonce and fenced attempt persistence. */
    public Outcome postLanguage(final long requestId, final BotRequest.PostAnnouncementLanguage request) {
        if (posts == null) {
            throw new IllegalStateException("post store is required for POST_ANNOUNCEMENT_LANGUAGE");
        }
        final Optional<AnnouncementPost.DeliveryPayload> loaded = posts.readForDelivery(request.post());
        if (loaded.isEmpty()) {
            return Outcome.done(null);
        }
        final AnnouncementPost.Post post = loaded.get().post();
        if (post.state() != AnnouncementPost.State.PENDING || !Objects.equals(post.request(), requestId)) {
            return Outcome.done(null);
        }
        final MessageCreateData message = openMarked(post, loaded.get().payload(), requestId);
        if (message == null) {
            return Outcome.done(null);
        }
        final Optional<BotRequest.DeliveryError> dispatchError = channels.checkDispatch(post.channel());
        if (dispatchError.isPresent()) {
            closeQuietly(message);
            log.warn(
                    "announcement post refused before send: post={} language={} channel={} error={}",
                    post.id(),
                    post.language(),
                    post.channel(),
                    dispatchError.get());
            posts.refuseWithoutIo(post.id(), requestId, dispatchError.get());
            return Outcome.done(null);
        }
        final String floor = AnnouncementPost.snowflakeOf(clock.instant().minus(FLOOR_BUFFER));
        final Optional<Long> attempt = posts.claimAttempt(post.id(), requestId, holder, floor);
        if (attempt.isEmpty()) {
            closeQuietly(message);
            return Outcome.done(null);
        }
        return dispatchClaimed(requestId, post, attempt.get(), message);
    }

    private @Nullable MessageCreateData openMarked(
            final AnnouncementPost.Post post, final @Nullable String payload, final long requestId) {
        if (payload == null) {
            log.error("frozen announcement payload missing: post={} language={}", post.id(), post.language());
            Objects.requireNonNull(posts).refuseWithoutIo(post.id(), requestId, BotRequest.DeliveryError.RENDER_FAILED);
            return null;
        }
        try {
            return FrozenMessage.openWithMarker(payload, uploads, AnnouncementPost.markerOf(post.id()));
        } catch (final RuntimeException broken) {
            log.error(
                    "frozen announcement payload unreadable: post={} language={}", post.id(), post.language(), broken);
            Objects.requireNonNull(posts).refuseWithoutIo(post.id(), requestId, BotRequest.DeliveryError.RENDER_FAILED);
            return null;
        }
    }

    private Outcome dispatchClaimed(
            final long requestId,
            final AnnouncementPost.Post post,
            final long attemptId,
            final MessageCreateData message) {
        final long deadlineMillis = clock.instant().plus(CALL_DEADLINE).toEpochMilli();
        final CompletableFuture<String> future;
        try {
            future = channels.sendAsync(post.channel(), message, AnnouncementPost.nonceOf(post.id()), deadlineMillis);
        } catch (final RuntimeException syncFailure) {
            return finishSync(post, attemptId, message, null, syncFailure);
        }
        try {
            final String messageId = future.get(syncWait.toMillis(), TimeUnit.MILLISECONDS);
            return finishSync(post, attemptId, message, messageId, null);
        } catch (final ExecutionException failed) {
            return finishSync(post, attemptId, message, null, failed);
        } catch (final TimeoutException stillInFlight) {
            attachAsyncCompletion(requestId, post, attemptId, message, future);
            return Outcome.open();
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            attachAsyncCompletion(requestId, post, attemptId, message, future);
            return Outcome.open();
        }
    }

    private Outcome finishSync(
            final AnnouncementPost.Post post,
            final long attemptId,
            final MessageCreateData message,
            final @Nullable String messageId,
            final @Nullable Throwable failure) {
        final boolean recorded;
        try {
            recorded = tryFinishAttempt(post, attemptId, messageId, failure);
        } finally {
            closeQuietly(message);
        }
        return recorded ? Outcome.done(null) : Outcome.open();
    }

    private void attachAsyncCompletion(
            final long requestId,
            final AnnouncementPost.Post post,
            final long attemptId,
            final MessageCreateData message,
            final CompletableFuture<String> future) {
        final var _ = future.whenCompleteAsync(
                (messageId, failure) -> {
                    boolean finished = false;
                    try {
                        finished = tryFinishAttempt(post, attemptId, messageId, failure);
                    } finally {
                        closeQuietly(message);
                        if (finished) {
                            settleInbox.accept(requestId, Outcome.done(null));
                        }
                    }
                },
                completionLane);
    }

    private boolean tryFinishAttempt(
            final AnnouncementPost.Post post,
            final long attemptId,
            final @Nullable String messageId,
            final @Nullable Throwable failure) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= COMPLETION_ATTEMPTS; attempt++) {
            try {
                finishAttempt(post, attemptId, messageId, failure);
                return true;
            } catch (final RuntimeException dbFailure) {
                last = dbFailure;
                if (attempt < COMPLETION_ATTEMPTS) {
                    log.warn(
                            "announcement post completion write failed, retrying: post={} attempt={} try={} cause={}",
                            post.id(),
                            attemptId,
                            attempt,
                            dbFailure.getMessage());
                }
            }
        }
        log.error(
                "announcement post completion not recorded: post={} attempt={} cause={}",
                post.id(),
                attemptId,
                last == null ? "unknown" : last.getMessage(),
                last);
        return false;
    }

    private void finishAttempt(
            final AnnouncementPost.Post post,
            final long attemptId,
            final @Nullable String messageId,
            final @Nullable Throwable failure) {
        final PostStore store = Objects.requireNonNull(posts);
        if (failure == null && messageId != null) {
            log.info(
                    "announcement post confirmed: post={} announcement={} language={} channel={} message={}",
                    post.id(),
                    post.announcement(),
                    post.language(),
                    post.channel(),
                    messageId);
            if (!store.completePosted(post.id(), attemptId, messageId)) {
                log.warn("announcement post completion fence missed: post={} attempt={}", post.id(), attemptId);
            }
            return;
        }
        final Announcements.CreateFailure classified = Announcements.classifyCreateFailure(
                failure != null ? failure : new IllegalStateException("missing message id"));
        if (classified.refused()) {
            log.warn(
                    "announcement post refused: post={} language={} channel={} error={}",
                    post.id(),
                    post.language(),
                    post.channel(),
                    classified.error());
            if (!store.completeRefused(post.id(), attemptId, classified.error())) {
                log.warn("announcement refusal fence missed: post={} attempt={}", post.id(), attemptId);
            }
        } else {
            log.warn(
                    "announcement post ambiguous: post={} language={} channel={} error={}",
                    post.id(),
                    post.language(),
                    post.channel(),
                    classified.error());
            if (!store.completeAmbiguous(post.id(), attemptId, classified.error())) {
                log.warn("announcement ambiguous fence missed: post={} attempt={}", post.id(), attemptId);
            }
        }
    }

    /** Edits every target of a sent announcement in place and records outcomes per language. */
    public BotRequest.EditAnnouncement.Answer edit(final BotRequest.EditAnnouncement request) {
        final Optional<AnnouncementBook.FrozenDelivery> approval = frozen.apply(request.announcement());
        final Optional<Document> document =
                approval.isPresent() ? Optional.empty() : documents.apply(request.announcement());
        if (approval.isEmpty() && document.isEmpty()) {
            log.error("announcement missing, edit skipped: announcement={}", request.announcement());
        }
        final List<BotRequest.EditAnnouncement.Edited> answers = new ArrayList<>();
        for (final BotRequest.EditAnnouncement.Target target : request.targets()) {
            final Announcements.Delivery delivery = approval.isPresent()
                    ? editFrozen(request.announcement(), approval.get(), target)
                    : document.map(doc -> edit(doc, target))
                            .orElseGet(
                                    () -> Announcements.Delivery.failed(BotRequest.DeliveryError.ANNOUNCEMENT_MISSING));
            answers.add(new BotRequest.EditAnnouncement.Edited(target.language(), delivery.ok(), delivery.error()));
        }
        if (approval.isPresent() || document.isPresent()) {
            edited.accept(request.announcement(), answers);
        }
        return new BotRequest.EditAnnouncement.Answer(answers);
    }

    private Announcements.Delivery editFrozen(
            final long announcementId,
            final AnnouncementBook.FrozenDelivery approval,
            final BotRequest.EditAnnouncement.Target target) {
        final Optional<AnnouncementBook.FrozenTarget> payload = approval.targets().stream()
                .filter(each -> each.language().equals(target.language()))
                .findFirst();
        if (payload.isEmpty()) {
            log.error("approved announcement payload missing: language={}", target.language());
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        final MessageCreateData message;
        try {
            final OptionalLong markerPostId =
                    posts == null ? OptionalLong.empty() : posts.postedMarkerId(announcementId, target.language());
            message = markerPostId.isPresent()
                    ? FrozenMessage.openWithMarker(
                            payload.get().payload(), uploads, AnnouncementPost.markerOf(markerPostId.getAsLong()))
                    : FrozenMessage.open(payload.get().payload(), uploads);
        } catch (final RuntimeException broken) {
            log.error("approved announcement payload could not be opened: language={}", target.language(), broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        try {
            return channels.edit(target.channel(), target.messageId(), target.language(), message);
        } finally {
            closeQuietly(message);
        }
    }

    private Announcements.Delivery edit(final Document document, final BotRequest.EditAnnouncement.Target target) {
        final MessageCreateData message;
        try {
            message = draw.apply(document, target.language());
        } catch (final RuntimeException broken) {
            log.error("announcement edit not rendered: language={}", target.language(), broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        try {
            return channels.edit(target.channel(), target.messageId(), target.language(), message);
        } finally {
            closeQuietly(message);
        }
    }

    private static void closeQuietly(final MessageCreateData message) {
        try {
            message.close();
        } catch (final RuntimeException ignored) {
            // Closing uploaded streams is best-effort cleanup.
        }
    }
}
