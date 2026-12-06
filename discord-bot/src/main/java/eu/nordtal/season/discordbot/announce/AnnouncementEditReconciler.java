package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.announce.AnnouncementEdit;
import eu.nordtal.season.database.announce.AnnouncementEdits;
import eu.nordtal.season.discordrendering.FrozenMessage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Reconciles unsettled announcement PATCH operations and explicit readbacks against live Discord state. */
public final class AnnouncementEditReconciler {

    private static final List<Duration> BACKOFF_STEPS = List.of(
            Duration.ofMinutes(1),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5),
            Duration.ofMinutes(10),
            Duration.ofMinutes(30));

    private final AnnouncementEdits edits;
    private final AnnouncementReconciler.History history;
    private final Clock clock;
    private final Logger log;
    private final Map<String, Integer> failureSteps = new HashMap<>();

    public AnnouncementEditReconciler(
            final AnnouncementEdits edits,
            final AnnouncementReconciler.History history,
            final Clock clock,
            final Logger log) {
        this.edits = Objects.requireNonNull(edits, "edits");
        this.history = Objects.requireNonNull(history, "history");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Settles unclaimed edit requests, recovers stale in-flight edits and reads back due targets. */
    public void reconcile() {
        edits.settleRequests();
        edits.recoverStaleInFlight(clock.instant().minus(AnnouncementReconciler.STALE_IN_FLIGHT));
        if (history.selfUserId().isEmpty()) {
            return;
        }
        for (final AnnouncementEdit.ReadbackDue due : edits.dueForReadback()) {
            inspectOne(due);
        }
    }

    private void inspectOne(final AnnouncementEdit.ReadbackDue due) {
        final String key = due.announcement() + ":" + due.language();
        final Instant started = clock.instant();
        final AnnouncementReconciler.History.ReadMessageResult result =
                history.readMessage(due.channel(), due.messageId());
        switch (result) {
            case AnnouncementReconciler.History.ReadMessageResult.Present present -> {
                failureSteps.remove(key);
                final @Nullable Long matched = matchRevision(
                        edits.candidatePayloads(due.announcement(), due.language()),
                        present.contentFingerprint(),
                        present.editedAt());
                final Instant observedAt = clock.instant();
                edits.recordReadbackPresent(
                        due.announcement(),
                        due.language(),
                        started,
                        observedAt,
                        matched,
                        present.editedAt(),
                        observedAt.minus(AnnouncementReconciler.QUIET_PERIOD),
                        observedAt.plus(BACKOFF_STEPS.getFirst()));
                log.info(
                        "announcement message observed: announcement={} language={} channel={} message={} revision={}",
                        due.announcement(),
                        due.language(),
                        due.channel(),
                        due.messageId(),
                        matched);
            }
            case AnnouncementReconciler.History.ReadMessageResult.Deleted _ -> {
                failureSteps.remove(key);
                edits.recordReadbackDeleted(due.announcement(), due.language(), started, clock.instant());
                log.warn(
                        "announcement message deleted on discord: announcement={} language={} channel={} message={}",
                        due.announcement(),
                        due.language(),
                        due.channel(),
                        due.messageId());
            }
            case AnnouncementReconciler.History.ReadMessageResult.Failed failed -> {
                final int step = failureSteps.getOrDefault(key, 0);
                final Duration delay = BACKOFF_STEPS.get(Math.min(step, BACKOFF_STEPS.size() - 1));
                failureSteps.put(key, step + 1);
                final Instant now = clock.instant();
                edits.recordReadbackUncertain(due.announcement(), due.language(), started, now, now.plus(delay));
                log.warn(
                        "announcement readback uncertain: announcement={} language={} channel={} message={} error={}",
                        due.announcement(),
                        due.language(),
                        due.channel(),
                        due.messageId(),
                        failed.error());
            }
        }
    }

    /**
     * Matches an observed Discord content fingerprint against candidate immutable revisions, newest first.
     * Unedited messages ({@code discordEditedAt == null}) match only non-edit revisions, and edit revisions whose
     * earliest claim/creation postdates {@code discordEditedAt} plus skew are skipped.
     */
    static @Nullable Long matchRevision(
            final List<AnnouncementEdit.RevisionPayload> candidates,
            final String observedFingerprint,
            final @Nullable Instant discordEditedAt) {
        final @Nullable Instant maxEditEarliest =
                discordEditedAt == null ? null : discordEditedAt.plus(AnnouncementEdits.DISCORD_CLOCK_SKEW);
        for (final AnnouncementEdit.RevisionPayload candidate : candidates) {
            if (candidate.editEarliest() != null
                    && (maxEditEarliest == null || candidate.editEarliest().isAfter(maxEditEarliest))) {
                continue;
            }
            try {
                if (FrozenMessage.contentFingerprint(candidate.payload()).equals(observedFingerprint)) {
                    return candidate.revision();
                }
            } catch (final RuntimeException ignored) {
                // Skip unreadable historical payloads while checking remaining candidates.
            }
        }
        return null;
    }
}
