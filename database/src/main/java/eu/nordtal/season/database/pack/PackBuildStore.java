package eu.nordtal.season.database.pack;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/**
 * Records main resource pack builds, numbered attempts, and the fenced build lane.
 * steward-agent writes attempts and publications; steward reads them and queues retries.
 */
public interface PackBuildStore {

    /** Returns a store that uses {@code dataSource} and never closes it. */
    static PackBuildStore using(final DataSource dataSource) {
        return new JdbiPackBuildStore(dataSource);
    }

    /** Records a build that starts now and returns its id. */
    long start(Instant started, String prizes, Map<String, String> label, String npcs, String artworks);

    /** Makes the build the active pack and supersedes the one before it. */
    void succeed(long id, Instant finished, String sha1, long sizeBytes);

    /** Ends the build as failed, with the reason an admin reads. */
    void fail(long id, Instant finished, String error);

    /** Ends every build that still runs as failed, for a start after the agent stopped in the middle of one. */
    void abandon(Instant finished, String error);

    /** Asks steward-agent to build the pack now, unless the active pack is drawn from the same inputs. */
    void askAgain();

    /** Returns when an admin last asked for a build, which steward-agent watches; empty before the first ask. */
    Optional<Instant> asked();

    /** Returns the active build, if a build ever succeeded. */
    Optional<PackBuild> active();

    /** Returns the newest {@code limit} builds, newest first. */
    List<PackBuild> recent(int limit);

    /** Claims or refreshes the fenced build lane lease; returns empty when a higher-priority lease holds it. */
    Optional<LaneLease> claimLane(UUID ownerToken, OwnerKind kind, @Nullable Long runId, Duration ttl, Instant now);

    /** Acquires a fresh fenced lane lease and reconciles any stranded building attempts from older owners. */
    Optional<LaneLease> reconcileAndClaimLane(
            UUID ownerToken, OwnerKind kind, @Nullable Long runId, Duration ttl, Instant now, String strandedReason);

    /** Refreshes the lane expiry when {@code ownerToken} and {@code fencingEpoch} still own the lane. */
    boolean refreshLane(UUID ownerToken, long fencingEpoch, Duration ttl, Instant now);

    /** Releases the lane lease early when {@code ownerToken} and {@code fencingEpoch} still own it. */
    void releaseLane(UUID ownerToken, long fencingEpoch, Instant now);

    /** Returns the current build lane lease and input-read diagnostic row, if present. */
    Optional<LaneLease> lane();

    /** Records an input-read error on the build lane without creating a failed build row. */
    boolean recordInputError(UUID ownerToken, long fencingEpoch, Instant at, String error, @Nullable String snapshot);

    /** Clears the build lane's input-read error if the fenced owner still holds the lane. */
    boolean clearInputError(UUID ownerToken, long fencingEpoch);

    /** Starts a numbered build attempt (or promotes {@code queuedAttemptId}) under the fenced lane owner. */
    Optional<Attempt> startAttempt(
            UUID ownerToken,
            long fencingEpoch,
            String inputSnapshot,
            Instant startedAt,
            @Nullable Long queuedAttemptId);

    /** Returns the oldest open {@code QUEUED} retry attempt, if any. */
    Optional<Attempt> openQueuedRetry();

    /** Marks a building attempt as {@code UNCHANGED}, or {@code SUPERSEDED} if the lane fence was lost. */
    boolean completeAttemptUnchanged(
            long attemptId,
            UUID ownerToken,
            long fencingEpoch,
            @Nullable Long activePublicationId,
            @Nullable String activeSha1,
            Instant finishedAt);

    /** Atomically commits publication, build history, and attempt completion when the lane fence still holds. */
    PublishOutcome commitPublishedAttempt(
            long attemptId,
            UUID ownerToken,
            long fencingEpoch,
            Instant startedAt,
            Instant finishedAt,
            String prizes,
            String npcs,
            String artworks,
            String url,
            String sha1,
            long sizeBytes,
            @Nullable String builderImage,
            @Nullable Long runId);

    /** Records a build failure for the attempt and build history when the lane fence still holds. */
    boolean failAttempt(
            long attemptId,
            UUID ownerToken,
            long fencingEpoch,
            Instant startedAt,
            Instant finishedAt,
            String prizes,
            String npcs,
            String artworks,
            @Nullable String builderImage,
            String error);

    /** Marks a building attempt {@code SUPERSEDED} without altering the active publication. */
    boolean markAttemptSuperseded(long attemptId, Instant finishedAt);

    /**
     * Queues a retry targeting {@code failedAttemptId} and returns the durable new attempt id.
     * Repeated calls while an open retry exists for {@code failedAttemptId} return that same attempt id.
     */
    Optional<Long> requestRetry(long failedAttemptId);

    /** Returns the newest numbered build attempt, if any. */
    Optional<Attempt> currentAttempt();

    /** Returns the newest non-queued build attempt, if any. */
    Optional<Attempt> latestNonQueuedAttempt();

    /** Returns the first non-superseded attempt whose snapshot sees {@code saveXid}. */
    Optional<Attempt> coveringAttempt(String saveXid);

    /** How a build history row stands. */
    enum State {
        BUILDING,
        ACTIVE,
        SUPERSEDED,
        FAILED
    }

    /** Which kind of worker owns the build lane. */
    enum OwnerKind {
        RESIDENT,
        ONE_SHOT
    }

    /** Lifecycle state of a numbered main pack build attempt. */
    enum AttemptState {
        QUEUED,
        BUILDING,
        PUBLISHED,
        UNCHANGED,
        FAILED,
        SUPERSEDED
    }

    /** Single-row fenced lease and input-read diagnostic state for main pack builds. */
    record LaneLease(
            UUID ownerToken,
            OwnerKind ownerKind,
            @Nullable Long runId,
            long fencingEpoch,
            Instant claimedAt,
            Instant expiresAt,
            @Nullable String inputError,
            @Nullable Instant inputErrorAt,
            @Nullable String inputErrorSnapshot) {}

    /** One numbered main pack build attempt with its MVCC input snapshot and outcome. */
    record Attempt(
            long id,
            AttemptState state,
            @Nullable UUID ownerToken,
            @Nullable OwnerKind ownerKind,
            @Nullable Long fencingEpoch,
            @Nullable String inputSnapshot,
            @Nullable Long buildId,
            @Nullable Long publicationId,
            @Nullable String publishedSha1,
            @Nullable Long retryOf,
            Instant startedAt,
            @Nullable Instant finishedAt,
            @Nullable String error) {}

    /** Result of an atomic attempt publication commit. */
    record PublishOutcome(
            boolean committed,
            @Nullable Long publicationId,
            @Nullable Long previousPublicationId,
            @Nullable Long buildId) {}

    /** One build of the resource pack in history. */
    record PackBuild(
            long id,
            State state,
            Instant started,
            @Nullable Instant finished,
            String prizes,
            Map<String, String> label,
            String npcs,
            String artworks,
            @Nullable String sha1,
            @Nullable Long sizeBytes,
            @Nullable Duration duration,
            @Nullable String error,
            @Nullable Long attemptId,
            @Nullable String builderImage,
            @Nullable String inputSnapshot) {

        public PackBuild(
                final long id,
                final State state,
                final Instant started,
                final @Nullable Instant finished,
                final String prizes,
                final Map<String, String> label,
                final String npcs,
                final String artworks,
                final @Nullable String sha1,
                final @Nullable Long sizeBytes,
                final @Nullable Duration duration,
                final @Nullable String error) {
            this(
                    id, state, started, finished, prizes, label, npcs, artworks, sha1, sizeBytes, duration, error, null,
                    null, null);
        }
    }
}
