package eu.nordtal.season.database.announce;

import eu.nordtal.season.database.inbox.BotRequest.DeliveryError;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Typed Create-effect state, attempts, markers, cancellation and removal consequences for announcements. */
public final class AnnouncementPost {

    /** Offset added to {@code announcement_post.id} for the Discord Components V2 component marker id. */
    public static final int MARKER_BASE = 1_000_000;

    /** Upper bound on {@code announcement_post.id} so {@code MARKER_BASE + id} stays a positive 32-bit integer. */
    public static final long MAX_POST_ID = 2_000_000_000L;

    /** Discord snowflake epoch: 2015-01-01T00:00:00Z in epoch milliseconds. */
    public static final long DISCORD_EPOCH_MILLIS = 1_420_070_400_000L;

    private AnnouncementPost() {}

    /** Returns the Components V2 unique id marker for {@code postId}. */
    public static int markerOf(final long postId) {
        if (postId <= 0 || postId > MAX_POST_ID) {
            throw new IllegalArgumentException("post id out of marker range: " + postId);
        }
        return (int) (MARKER_BASE + postId);
    }

    /** Returns the Discord message nonce for {@code postId}. */
    public static String nonceOf(final long postId) {
        if (postId <= 0 || postId > MAX_POST_ID) {
            throw new IllegalArgumentException("post id out of nonce range: " + postId);
        }
        return "np" + postId;
    }

    /** Extracts the post id from a component unique id if it falls in the delivery marker range. */
    public static OptionalLong postIdFromMarker(final int uniqueId) {
        if (uniqueId <= MARKER_BASE) {
            return OptionalLong.empty();
        }
        return OptionalLong.of((long) uniqueId - MARKER_BASE);
    }

    /** Encodes {@code instant} as a Discord snowflake string for bounded history paging. */
    public static String snowflakeOf(final Instant instant) {
        Objects.requireNonNull(instant, "instant");
        final long millis = Math.max(0L, instant.toEpochMilli() - DISCORD_EPOCH_MILLIS);
        return Long.toUnsignedString(millis << 22);
    }

    /** Returns whether {@code reason} is a blocker that requires admin action to unblock reconciliation. */
    public static boolean isBlocker(final @Nullable DeliveryError reason) {
        return reason == DeliveryError.MISSING_PERMISSIONS
                || reason == DeliveryError.HISTORY_TOO_LONG
                || reason == DeliveryError.LEGACY_UNVERIFIABLE;
    }

    /** Lifecycle state of one {@code announcement_post} row. */
    public enum State {
        PENDING,
        IN_FLIGHT,
        UNSETTLED,
        POSTED,
        ABSENT;

        /** Returns whether this state blocks starting another Create for the same language. */
        public boolean open() {
            return this == PENDING || this == IN_FLIGHT || this == UNSETTLED;
        }
    }

    /** Outcome recorded on one {@code announcement_post_attempt} row. */
    public enum AttemptResult {
        POSTED,
        REFUSED,
        AMBIGUOUS,
        ORPHANED
    }

    /** Active lock condition exposed to Steward for one target language. */
    public enum Lock {
        QUEUED,
        POSTING,
        CHECKING,
        BLOCKED,
        UPDATING
    }

    /** Per-language consequence confirmed by an admin before removing an announcement draft. */
    public enum Consequence {
        NONE,
        CANCEL_SCHEDULE,
        CANCEL_QUEUED,
        LEGACY_BATCH_QUEUED,
        KEEP_IN_FLIGHT,
        KEEP_UNSETTLED,
        KEEP_POSTED,
        KEEP_FAILED
    }

    /** One target language's removal consequence and original channel. */
    public record RemovalConsequence(String language, String channel, Consequence consequence) {

        public RemovalConsequence {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(consequence, "consequence");
        }
    }

    /** The complete set of effects an admin confirms before removing a draft. */
    public record RemovalPlan(@Nullable Instant scheduledAt, List<RemovalConsequence> consequences) {

        public RemovalPlan {
            consequences = List.copyOf(consequences);
        }

        /** Returns whether removing this draft cancels no schedule, cancels no request and keeps no post. */
        public boolean trivial() {
            return scheduledAt == null
                    && consequences.stream().allMatch(each -> each.consequence() == Consequence.NONE);
        }
    }

    /** One recorded Discord send attempt for a post. */
    public record Attempt(
            long id,
            long post,
            @Nullable Long request,
            UUID holder,
            String historyFloor,
            Instant started,
            @Nullable Instant finished,
            @Nullable AttemptResult result,
            @Nullable DeliveryError error,
            @Nullable String messageId) {

        public Attempt {
            Objects.requireNonNull(holder, "holder");
            Objects.requireNonNull(historyFloor, "historyFloor");
            Objects.requireNonNull(started, "started");
        }
    }

    /** One intended Discord message for one language of an announcement revision, with its attempts. */
    public record Post(
            long id,
            long announcement,
            String language,
            String channel,
            @Nullable Long revision,
            @Nullable Long request,
            State state,
            @Nullable DeliveryError reason,
            @Nullable String messageId,
            @Nullable Instant nextCheck,
            @Nullable Instant watchUntil,
            Instant created,
            @Nullable Instant settled,
            boolean legacy,
            List<Attempt> attempts) {

        public Post {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(created, "created");
            attempts = List.copyOf(attempts);
        }
    }

    /** A post paired with its frozen Discord JSON payload for delivery. */
    public record DeliveryPayload(Post post, @Nullable String payload) {

        public DeliveryPayload {
            Objects.requireNonNull(post, "post");
        }
    }

    /** Summary of startup holder takeover before inbox takeover. */
    public record TakeOver(int orphanedAttempts, int unsettledPosts, int legacyUnsettled, int legacyCancelled) {}

    /** Outcome of cancelling queued per-language sends. */
    public record CancelResult(
            boolean found,
            boolean conflict,
            List<String> cancelled,
            @Nullable Instant changed) {

        public CancelResult {
            cancelled = List.copyOf(cancelled);
        }
    }

    /** Outcome of removing an announcement with confirmed per-language consequences. */
    public record RemovalResult(
            Status status,
            @Nullable Instant changed,
            @Nullable RemovalPlan currentPlan,
            List<String> cancelled) {

        public RemovalResult {
            Objects.requireNonNull(status, "status");
            cancelled = List.copyOf(cancelled);
        }

        /** Result classification of a removal attempt. */
        public enum Status {
            REMOVED,
            NOT_FOUND,
            STALE_REVISION,
            ALREADY_SENT,
            CONSEQUENCES_CHANGED
        }
    }
}
