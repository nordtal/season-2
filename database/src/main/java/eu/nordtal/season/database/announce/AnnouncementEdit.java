package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.BotRequest.DeliveryError;
import eu.nordtal.season.messages.document.Document;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Typed PATCH-effect records, independent edit receipts and observed Discord state for announcements. */
public final class AnnouncementEdit {

    private AnnouncementEdit() {}

    /** Lifecycle state of one operator-approved live PATCH on a posted announcement target. */
    public enum State {
        PENDING,
        IN_FLIGHT,
        UNSETTLED,
        APPLIED,
        FAILED,
        DELETED_TARGET,
        SUPERSEDED;

        /** Returns whether this edit may still land on Discord or has not yet settled. */
        public boolean unresolved() {
            return this == PENDING || this == IN_FLIGHT || this == UNSETTLED;
        }
    }

    /** Independently observed Discord presence and content certainty for a posted announcement target. */
    public enum ObservedState {
        UNKNOWN,
        PRESENT,
        UNCERTAIN,
        DELETED
    }

    /** One operator-approved live PATCH receipt for a single posted language target. */
    public record Edit(
            long id,
            long announcement,
            String language,
            String channel,
            String messageId,
            long revision,
            @Nullable Long request,
            @Nullable String approvalKey,
            Actor actor,
            @Nullable Long acknowledgedEdit,
            State state,
            @Nullable UUID holder,
            @Nullable DeliveryError error,
            @Nullable Instant discordEditedAt,
            Instant created,
            @Nullable Instant claimed,
            @Nullable Instant settled,
            @Nullable Instant nextCheck) {

        public Edit {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(created, "created");
        }
    }

    /** Original posted target identity bound at operator approval time. */
    public record ExpectedTarget(String language, String channel, String messageId) {

        public ExpectedTarget {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
        }
    }

    /** Explicit operator acknowledgement of an unresolved earlier PATCH on a target. */
    public record Acknowledgement(long editId, @Nullable State state) {}

    /** Parameters for approving a live PATCH against a sent announcement. */
    public record SubmitRequest(
            Document document,
            @Nullable Map<String, String> channels,
            @Nullable String approvalKey,
            @Nullable List<ExpectedTarget> expectedTargets,
            Map<String, Acknowledgement> acknowledgements) {

        public SubmitRequest {
            Objects.requireNonNull(document, "document");
            expectedTargets = expectedTargets == null ? null : List.copyOf(expectedTargets);
            acknowledgements = Collections.unmodifiableMap(new LinkedHashMap<>(acknowledgements));
        }
    }

    /** Summary of an unresolved earlier edit returned when explicit acknowledgement or recheck is required. */
    public record UnresolvedEdit(
            long id, String language, String channel, String messageId, long revision, State state, Instant created) {

        public UnresolvedEdit {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(created, "created");
        }
    }

    /** Result of submitting a live PATCH approval under the announcement row lock. */
    public record SubmitResult(
            Status status,
            Map<String, Long> requests,
            @Nullable Long revision,
            @Nullable Instant changed,
            List<ExpectedTarget> currentTargets,
            List<UnresolvedEdit> unresolvedEdits) {

        public SubmitResult {
            Objects.requireNonNull(status, "status");
            requests = Collections.unmodifiableMap(new LinkedHashMap<>(requests));
            currentTargets = List.copyOf(currentTargets);
            unresolvedEdits = List.copyOf(unresolvedEdits);
        }

        /** Whether the submission queued new PATCH work or idempotently resumed the existing approval. */
        public boolean accepted() {
            return status == Status.QUEUED || status == Status.RESUMED;
        }

        /** Outcome classification of a live PATCH submission. */
        public enum Status {
            QUEUED,
            RESUMED,
            NOT_FOUND,
            NOT_SENT,
            STALE_REVISION,
            NO_EDITABLE_TARGETS,
            ALL_TARGETS_DELETED,
            CHANNELS_LOCKED,
            TARGETS_CHANGED,
            ACKNOWLEDGEMENT_REQUIRED,
            APPROVAL_KEY_CONFLICT
        }
    }

    /** One posted target that needs a Discord readback inspection by reconciliation. */
    public record ReadbackDue(
            long announcement,
            String language,
            String channel,
            String messageId,
            @Nullable Instant readbackRequestedAt,
            List<Edit> unsettledEdits) {

        public ReadbackDue {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
            unsettledEdits = List.copyOf(unsettledEdits);
        }
    }

    /** One candidate frozen delivery payload for matching observed Discord message content to a revision. */
    public record RevisionPayload(
            long revision, String payload, @Nullable Instant editEarliest) {

        public RevisionPayload {
            Objects.requireNonNull(payload, "payload");
        }
    }

    /** Summary of startup holder takeover for open edit operations. */
    public record TakeOver(int unsettledEdits, int legacyCancelled) {}
}
