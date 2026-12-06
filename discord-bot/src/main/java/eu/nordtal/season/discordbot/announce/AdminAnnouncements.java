package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementEdits;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.discordrendering.FrozenMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Posts and edits an admin's announcement in Discord channels with fenced per-language Create and PATCH effects. */
public final class AdminAnnouncements {

    /** How long the inbox handler waits synchronously for Discord before handing completion to the async lane. */
    public static final Duration SYNC_WAIT = Duration.ofSeconds(30);

    /** Per-call REST deadline passed to JDA alongside the OkHttp 60-second call timeout. */
    public static final Duration CALL_DEADLINE = Duration.ofSeconds(60);

    /** Clock skew buffer subtracted when computing {@code history_floor} before any Discord I/O. */
    public static final Duration FLOOR_BUFFER = Duration.ofMinutes(15);

    private static final int COMPLETION_ATTEMPTS = 3;

    private final Announcements channels;
    private final Logger log;
    private final Function<String, Optional<FileUpload>> uploads;
    private final @Nullable PostStore posts;
    private final @Nullable EditStore edits;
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

    /** Persistence boundary used by immutable live PATCH operations. */
    public interface EditStore {

        Optional<AnnouncementBook.FrozenDelivery> deliveryRevision(long revision);

        Optional<Long> claimEdit(long requestId, String language, UUID holder);

        boolean completeApplied(
                long editId,
                @Nullable Instant discordEditedAt,
                Instant observedStarted,
                Instant observedAt,
                @Nullable Long observedRevision);

        boolean completeDeletedTarget(long editId, Instant observedStarted, Instant observedAt);

        boolean completeFailed(long editId, BotRequest.DeliveryError error);

        boolean completeAmbiguous(long editId, BotRequest.DeliveryError error, Instant observedAt);

        static EditStore of(final AnnouncementEdits store, final AnnouncementBook book) {
            Objects.requireNonNull(store, "store");
            Objects.requireNonNull(book, "book");
            return new EditStore() {
                @Override
                public Optional<AnnouncementBook.FrozenDelivery> deliveryRevision(final long revision) {
                    return book.deliveryRevision(revision);
                }

                @Override
                public Optional<Long> claimEdit(final long requestId, final String language, final UUID holder) {
                    return store.claimEdit(requestId, language, holder);
                }

                @Override
                public boolean completeApplied(
                        final long editId,
                        final @Nullable Instant discordEditedAt,
                        final Instant observedStarted,
                        final Instant observedAt,
                        final @Nullable Long observedRevision) {
                    return store.completeApplied(
                            editId, discordEditedAt, observedStarted, observedAt, observedRevision);
                }

                @Override
                public boolean completeDeletedTarget(
                        final long editId, final Instant observedStarted, final Instant observedAt) {
                    return store.completeDeletedTarget(editId, observedStarted, observedAt);
                }

                @Override
                public boolean completeFailed(final long editId, final BotRequest.DeliveryError error) {
                    return store.completeFailed(editId, error);
                }

                @Override
                public boolean completeAmbiguous(
                        final long editId, final BotRequest.DeliveryError error, final Instant observedAt) {
                    return store.completeAmbiguous(editId, error, observedAt);
                }
            };
        }
    }

    public AdminAnnouncements(
            final Announcements channels,
            final Logger log,
            final Function<String, Optional<FileUpload>> uploads,
            final @Nullable PostStore posts,
            final @Nullable EditStore edits,
            final UUID holder,
            final Clock clock,
            final Duration syncWait,
            final Executor completionLane,
            final BiConsumer<Long, Outcome> settleInbox) {
        this.channels = Objects.requireNonNull(channels, "channels");
        this.log = Objects.requireNonNull(log, "log");
        this.uploads = Objects.requireNonNull(uploads, "uploads");
        this.posts = posts;
        this.edits = edits;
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

    /**
     * Carries out an approved live PATCH using only the immutable revision pinned on {@code request}.
     * Never reads the mutable announcement document or a later {@code delivery_revision}.
     */
    public Outcome edit(final long requestId, final BotRequest.EditAnnouncement request) {
        if (request.revision() == null) {
            log.warn(
                    "legacy revisionless announcement edit refused: request={} announcement={}",
                    requestId,
                    request.announcement());
            return Outcome.done(refuseAll(request, BotRequest.DeliveryError.REQUEST_CANCELLED));
        }
        if (edits == null) {
            throw new IllegalStateException("edit store is required for EDIT_ANNOUNCEMENT");
        }
        final long revision = request.revision();
        final Optional<AnnouncementBook.FrozenDelivery> approval = edits.deliveryRevision(revision);
        if (approval.isEmpty()) {
            log.error(
                    "pinned edit revision missing: request={} announcement={} revision={}",
                    requestId,
                    request.announcement(),
                    revision);
            return failAllUnclaimed(requestId, request, BotRequest.DeliveryError.ANNOUNCEMENT_MISSING);
        }
        final List<BotRequest.EditAnnouncement.Edited> answers = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger pending = new AtomicInteger(1);
        final AtomicBoolean anyUnrecorded = new AtomicBoolean(false);
        for (final BotRequest.EditAnnouncement.Target target : request.targets()) {
            editTarget(
                    requestId,
                    request.announcement(),
                    revision,
                    approval.get(),
                    target,
                    answers,
                    pending,
                    anyUnrecorded);
        }
        if (pending.decrementAndGet() == 0) {
            return anyUnrecorded.get()
                    ? Outcome.open()
                    : Outcome.done(new BotRequest.EditAnnouncement.Answer(List.copyOf(answers)));
        }
        return Outcome.open();
    }

    private void editTarget(
            final long requestId,
            final long announcementId,
            final long revision,
            final AnnouncementBook.FrozenDelivery approval,
            final BotRequest.EditAnnouncement.Target target,
            final List<BotRequest.EditAnnouncement.Edited> answers,
            final AtomicInteger pending,
            final AtomicBoolean anyUnrecorded) {
        final EditStore store = Objects.requireNonNull(edits);
        final Optional<Long> editId = store.claimEdit(requestId, target.language(), holder);
        if (editId.isEmpty()) {
            answers.add(new BotRequest.EditAnnouncement.Edited(
                    target.language(), false, BotRequest.DeliveryError.REQUEST_CANCELLED));
            return;
        }
        final @Nullable MessageCreateData message = openEditMessage(announcementId, approval, target);
        if (message == null) {
            store.completeFailed(editId.get(), BotRequest.DeliveryError.RENDER_FAILED);
            answers.add(new BotRequest.EditAnnouncement.Edited(
                    target.language(), false, BotRequest.DeliveryError.RENDER_FAILED));
            return;
        }
        final Optional<BotRequest.DeliveryError> dispatchError =
                channels.checkEditDispatch(target.channel(), !message.getFiles().isEmpty());
        if (dispatchError.isPresent()) {
            closeQuietly(message);
            store.completeFailed(editId.get(), dispatchError.get());
            answers.add(new BotRequest.EditAnnouncement.Edited(target.language(), false, dispatchError.get()));
            return;
        }
        dispatchClaimedEdit(requestId, editId.get(), revision, target, message, answers, pending, anyUnrecorded);
    }

    private void dispatchClaimedEdit(
            final long requestId,
            final long editId,
            final long revision,
            final BotRequest.EditAnnouncement.Target target,
            final MessageCreateData message,
            final List<BotRequest.EditAnnouncement.Edited> answers,
            final AtomicInteger pending,
            final AtomicBoolean anyUnrecorded) {
        final Instant started = clock.instant();
        final CompletableFuture<Announcements.EditOutcome> future;
        try {
            future = channels.editAsync(
                    target.channel(),
                    target.messageId(),
                    message,
                    started.plus(CALL_DEADLINE).toEpochMilli());
        } catch (final RuntimeException syncFailure) {
            recordSyncEdit(editId, revision, target, started, message, null, syncFailure, answers, anyUnrecorded);
            return;
        }
        try {
            final Announcements.EditOutcome outcome = future.get(syncWait.toMillis(), TimeUnit.MILLISECONDS);
            recordSyncEdit(editId, revision, target, started, message, outcome, null, answers, anyUnrecorded);
        } catch (final ExecutionException failed) {
            recordSyncEdit(editId, revision, target, started, message, null, failed, answers, anyUnrecorded);
        } catch (final TimeoutException stillInFlight) {
            pending.incrementAndGet();
            attachAsyncEditCompletion(
                    requestId, editId, revision, target, started, message, future, answers, pending, anyUnrecorded);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            pending.incrementAndGet();
            attachAsyncEditCompletion(
                    requestId, editId, revision, target, started, message, future, answers, pending, anyUnrecorded);
        }
    }

    private void recordSyncEdit(
            final long editId,
            final long revision,
            final BotRequest.EditAnnouncement.Target target,
            final Instant started,
            final MessageCreateData message,
            final Announcements.@Nullable EditOutcome outcome,
            final @Nullable Throwable failure,
            final List<BotRequest.EditAnnouncement.Edited> answers,
            final AtomicBoolean anyUnrecorded) {
        final BotRequest.EditAnnouncement.@Nullable Edited recorded;
        try {
            recorded = tryFinishEdit(editId, revision, target, started, outcome, failure);
        } finally {
            closeQuietly(message);
        }
        if (recorded == null) {
            anyUnrecorded.set(true);
        } else {
            answers.add(recorded);
        }
    }

    private void attachAsyncEditCompletion(
            final long requestId,
            final long editId,
            final long revision,
            final BotRequest.EditAnnouncement.Target target,
            final Instant started,
            final MessageCreateData message,
            final CompletableFuture<Announcements.EditOutcome> future,
            final List<BotRequest.EditAnnouncement.Edited> answers,
            final AtomicInteger pending,
            final AtomicBoolean anyUnrecorded) {
        final var _ = future.whenCompleteAsync(
                (outcome, failure) -> {
                    boolean recorded = false;
                    try {
                        final BotRequest.EditAnnouncement.@Nullable Edited result =
                                tryFinishEdit(editId, revision, target, started, outcome, failure);
                        if (result != null) {
                            answers.add(result);
                            recorded = true;
                        }
                    } finally {
                        if (!recorded) {
                            anyUnrecorded.set(true);
                        }
                        closeQuietly(message);
                        if (pending.decrementAndGet() == 0 && !anyUnrecorded.get()) {
                            settleInbox.accept(
                                    requestId,
                                    Outcome.done(new BotRequest.EditAnnouncement.Answer(List.copyOf(answers))));
                        }
                    }
                },
                completionLane);
    }

    private BotRequest.EditAnnouncement.@Nullable Edited tryFinishEdit(
            final long editId,
            final long revision,
            final BotRequest.EditAnnouncement.Target target,
            final Instant started,
            final Announcements.@Nullable EditOutcome outcome,
            final @Nullable Throwable failure) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= COMPLETION_ATTEMPTS; attempt++) {
            try {
                return finishEdit(editId, revision, target, started, outcome, failure);
            } catch (final RuntimeException dbFailure) {
                last = dbFailure;
                if (attempt < COMPLETION_ATTEMPTS) {
                    log.warn(
                            "announcement edit completion write failed, retrying: edit={} try={} cause={}",
                            editId,
                            attempt,
                            dbFailure.getMessage());
                }
            }
        }
        log.error(
                "announcement edit completion not recorded: edit={} cause={}",
                editId,
                last == null ? "unknown" : last.getMessage(),
                last);
        return null;
    }

    private BotRequest.EditAnnouncement.Edited finishEdit(
            final long editId,
            final long revision,
            final BotRequest.EditAnnouncement.Target target,
            final Instant started,
            final Announcements.@Nullable EditOutcome outcome,
            final @Nullable Throwable failure) {
        final EditStore store = Objects.requireNonNull(edits);
        final Instant now = clock.instant();
        if (failure == null && outcome != null) {
            log.info(
                    "announcement edit applied: edit={} revision={} language={} channel={} message={}",
                    editId,
                    revision,
                    target.language(),
                    target.channel(),
                    target.messageId());
            store.completeApplied(editId, outcome.discordEditedAt(), started, now, revision);
            return new BotRequest.EditAnnouncement.Edited(target.language(), true, null);
        }
        final Announcements.EditFailure classified = Announcements.classifyEditFailure(
                failure != null ? failure : new IllegalStateException("missing edit outcome"));
        switch (classified.kind()) {
            case DELETED_TARGET -> {
                log.warn(
                        "announcement edit target deleted on discord: edit={} channel={} message={}",
                        editId,
                        target.channel(),
                        target.messageId());
                store.completeDeletedTarget(editId, started, now);
            }
            case REFUSED -> {
                log.warn(
                        "announcement edit refused: edit={} channel={} message={} error={}",
                        editId,
                        target.channel(),
                        target.messageId(),
                        classified.error());
                store.completeFailed(editId, classified.error());
            }
            case AMBIGUOUS -> {
                log.warn(
                        "announcement edit ambiguous: edit={} channel={} message={} error={}",
                        editId,
                        target.channel(),
                        target.messageId(),
                        classified.error());
                store.completeAmbiguous(editId, classified.error(), now);
            }
        }
        return new BotRequest.EditAnnouncement.Edited(target.language(), false, classified.error());
    }

    private @Nullable MessageCreateData openEditMessage(
            final long announcementId,
            final AnnouncementBook.FrozenDelivery approval,
            final BotRequest.EditAnnouncement.Target target) {
        final Optional<AnnouncementBook.FrozenTarget> payload = approval.targets().stream()
                .filter(each -> each.language().equals(target.language()))
                .findFirst();
        if (payload.isEmpty()) {
            log.error("approved announcement edit payload missing: language={}", target.language());
            return null;
        }
        try {
            final OptionalLong markerPostId =
                    posts == null ? OptionalLong.empty() : posts.postedMarkerId(announcementId, target.language());
            return markerPostId.isPresent()
                    ? FrozenMessage.openWithMarker(
                            payload.get().payload(), uploads, AnnouncementPost.markerOf(markerPostId.getAsLong()))
                    : FrozenMessage.open(payload.get().payload(), uploads);
        } catch (final RuntimeException broken) {
            log.error("approved announcement edit payload unreadable: language={}", target.language(), broken);
            return null;
        }
    }

    private Outcome failAllUnclaimed(
            final long requestId, final BotRequest.EditAnnouncement request, final BotRequest.DeliveryError error) {
        final EditStore store = Objects.requireNonNull(edits);
        for (final BotRequest.EditAnnouncement.Target target : request.targets()) {
            store.claimEdit(requestId, target.language(), holder).ifPresent(id -> store.completeFailed(id, error));
        }
        return Outcome.done(refuseAll(request, error));
    }

    private static BotRequest.EditAnnouncement.Answer refuseAll(
            final BotRequest.EditAnnouncement request, final BotRequest.DeliveryError error) {
        return new BotRequest.EditAnnouncement.Answer(request.targets().stream()
                .map(target -> new BotRequest.EditAnnouncement.Edited(target.language(), false, error))
                .toList());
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

    private static void closeQuietly(final MessageCreateData message) {
        try {
            message.close();
        } catch (final RuntimeException ignored) {
            // Closing uploaded streams is best-effort cleanup.
        }
    }
}
