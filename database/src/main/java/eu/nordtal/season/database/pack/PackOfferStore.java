package eu.nordtal.season.database.pack;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/**
 * Coordinates exact pack offers, SMP process generations, bounded shelf artifact reservations, and recovery guards.
 * steward-agent enqueues offers atomically; smp claims, sends and records receipts; steward reads status and runs.
 */
public interface PackOfferStore {

    /** Pack-offer effect contract version implemented by this build. */
    int CURRENT_EFFECT_VERSION = 1;

    /** Lifecycle state of a single pack offer. */
    enum OfferState {
        QUEUED,
        CLAIMED,
        SENDING,
        SENT,
        REFUSED,
        UNCERTAIN
    }

    /** Per-player outcome recorded for one pack offer. */
    enum RecipientState {
        POSSIBLE,
        SENT,
        SKIPPED,
        LOADED,
        DECLINED,
        FAILED,
        DISCONNECTED,
        TIMED_OUT
    }

    /** Outcome of the atomic post-countdown handoff transaction in steward-agent. */
    enum HandoffStatus {
        ENQUEUED,
        ALREADY_ENQUEUED,
        PACK_CHANGED,
        RECOVERY_GUARD,
        NO_GENERATION,
        UNSUPPORTED_EFFECT_VERSION
    }

    /** Active or historical Paper SMP process generation and supported pack-offer effect contract version. */
    record ProcessGeneration(
            UUID generation,
            int effectVersion,
            Instant startedAt,
            @Nullable Instant endedAt,
            boolean active) {}

    /** Authoritative pack offer binding a run, exact publications, protocol UUIDs, generation, and guard state. */
    record Offer(
            UUID id,
            @Nullable Long runId,
            @Nullable Long inboxRequestId,
            StewardRequest.LiveSwap.Source source,
            int effectVersion,
            @Nullable Long mainPublicationId,
            String mainSha1,
            String mainUrl,
            UUID mainProtocolId,
            @Nullable Long mapPublicationId,
            @Nullable String mapSha1,
            @Nullable String mapUrl,
            @Nullable UUID mapProtocolId,
            @Nullable UUID targetGeneration,
            Instant deadline,
            OfferState state,
            @Nullable String refusalReason,
            boolean zeroOfferProved,
            boolean audienceUnknown,
            @Nullable Instant resolvedAt,
            Instant createdAt,
            @Nullable Instant claimedAt,
            @Nullable Instant completedAt) {}

    /** Per-player session, possible-effect claim, and client receipt for one offer. */
    record Recipient(
            UUID offerId,
            UUID playerUuid,
            UUID sessionId,
            RecipientState state,
            @Nullable String mainStatus,
            @Nullable String mapStatus,
            Instant recordedAt,
            Instant updatedAt) {}

    /** Result of {@link #enqueueOffer}. */
    record HandoffResult(
            HandoffStatus status,
            @Nullable Offer offer,
            @Nullable Long inboxRequestId) {}

    /** Returns a store that borrows {@code dataSource}. */
    static PackOfferStore using(final DataSource dataSource) {
        return new JdbiPackOfferStore(dataSource);
    }

    /** Registers a fresh SMP process generation and reconciles offers left open by earlier generations. */
    ProcessGeneration registerGeneration(UUID generation, int effectVersion, Instant startedAt);

    /** Marks the given SMP process generation inactive when the plugin disables cleanly. */
    void closeGeneration(UUID generation, Instant endedAt);

    /** Returns the currently active SMP process generation, if any. */
    Optional<ProcessGeneration> activeGeneration();

    /** Atomically verifies main pack, selects map, reserves artifacts, records the offer, and enqueues SendPack. */
    HandoffResult enqueueOffer(
            long runId,
            StewardRequest.LiveSwap.Source source,
            @Nullable Long expectedMainPublicationId,
            @Nullable String expectedMainSha1,
            Duration offerValidity,
            Duration reservationTtl,
            Instant now,
            Actor actor,
            Inbox<SmpRequest> smpInbox);

    /** Claims a queued offer for {@code expectedGeneration} before its deadline. */
    boolean claimOffer(UUID offerId, UUID expectedGeneration, Instant now);

    /** Refuses an undispatched offer with zero-offer proof and releases its artifact reservations. */
    void refuseOfferZeroProved(UUID offerId, String refusalReason, Instant now);

    /** Persists candidate recipients as {@code POSSIBLE} and marks the offer {@code SENDING} before dispatch. */
    void recordPossibleRecipientsAndMarkSending(UUID offerId, Map<UUID, UUID> playerSessions, Instant now);

    /** Marks one candidate recipient as actually sent on the main thread. */
    void markRecipientSent(UUID offerId, UUID playerUuid, Instant now);

    /** Marks one candidate recipient as skipped before send, for example after a session reconnect. */
    void markRecipientSkipped(UUID offerId, UUID playerUuid, Instant now);

    /** Records an observed client receipt or disconnect/timeout for one recipient of an offer. */
    void recordRecipientReceipt(
            UUID offerId,
            UUID playerUuid,
            RecipientState state,
            @Nullable String mainStatus,
            @Nullable String mapStatus,
            Instant now);

    /** Marks an offer completed ({@code SENT}) and releases its artifact reservations. */
    void markOfferCompleted(UUID offerId, boolean zeroOfferProved, Instant now);

    /** Marks an interrupted offer {@code UNCERTAIN} so affected players or the SMP path remain guarded. */
    void markOfferUncertain(UUID offerId, boolean audienceUnknown, Instant now);

    /** Records an unresolved guard for an orphaned legacy {@code SEND_PACK} row without an offer id. */
    void recordLegacyOrphanGuard(
            UUID offerId,
            String mainSha1,
            String mainUrl,
            @Nullable String mapSha1,
            @Nullable String mapUrl,
            Instant now);

    /** Marks an unresolved offer explicitly resolved by an operator. */
    boolean resolveOffer(UUID offerId, Instant now);

    /** Returns one offer by id. */
    Optional<Offer> offer(UUID offerId);

    /** Returns the offer associated with {@code runId}, if any. */
    Optional<Offer> offerForRun(long runId);

    /** Returns all offers associated with {@code runIds}, keyed by run id. */
    Map<Long, Offer> offersForRuns(Collection<Long> runIds);

    /** Returns all unresolved offers that still require recovery guarding. */
    List<Offer> unresolvedOffers();

    /** Returns whether an unresolved offer with unknown audience currently guards the whole SMP path. */
    boolean hasUnknownAudienceGuard();

    /** Returns player UUIDs currently paused by unresolved offers whose affected scope includes them. */
    Set<UUID> pausedPlayers();

    /** Returns all SHA-1 values protected by active reservations or in-flight offers at {@code now}. */
    Set<String> activeReservedSha1s(Instant now);

    /** Returns whether all artifacts required by {@code offerId} currently hold an active reservation. */
    boolean hasActiveReservation(UUID offerId, Instant now);

    /** Returns all recorded recipients for {@code offerId}. */
    List<Recipient> recipients(UUID offerId);

    /** Returns all recorded recipients grouped by offer id. */
    Map<UUID, List<Recipient>> recipientsForOffers(Collection<UUID> offerIds);
}
