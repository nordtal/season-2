package eu.nordtal.season.database.announce;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.inbox.BotRequest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** Bot-side persistence for fenced announcement PATCH execution, holder takeover and Discord readback. */
public final class AnnouncementEdits {

    /** Clock skew tolerance when matching Discord's {@code edited_timestamp} against claim or creation time. */
    public static final Duration DISCORD_CLOCK_SKEW = Duration.ofSeconds(5);

    private final Jdbi jdbi;

    private AnnouncementEdits(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    public static AnnouncementEdits using(final DataSource dataSource) {
        return new AnnouncementEdits(dataSource);
    }

    /** Returns every recorded edit receipt for {@code announcementId}, oldest first. */
    public List<AnnouncementEdit.Edit> list(final long announcementId) {
        return jdbi.withHandle(handle -> AnnouncementEditApproval.byAnnouncement(handle, announcementId)
                .getOrDefault(announcementId, List.of()));
    }

    /**
     * Runs startup holder takeover before {@code Inbox.takeOver}.
     * Open in-flight edits of dead holders become unsettled for readback and legacy revision-less edits are cancelled.
     */
    public AnnouncementEdit.TakeOver takeOverHolder(final UUID holder) {
        Objects.requireNonNull(holder, "holder");
        return jdbi.inTransaction(handle -> {
            final int unsettled =
                    handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'UNSETTLED', error = 'REQUEST_INTERRUPTED', next_check = now()
                            WHERE state = 'IN_FLIGHT' AND (holder IS NULL OR holder <> :holder)""").bind("holder", holder).execute();
            final int legacyCancelled = handle.createUpdate("""
                            UPDATE bot_inbox i
                            SET status = 'CANCELLED', finished = now()
                            FROM bot_edit_announcement be
                            WHERE be.request = i.id
                              AND i.kind = 'EDIT_ANNOUNCEMENT'
                              AND i.status = 'PENDING'
                              AND be.revision IS NULL""").execute();
            if (unsettled > 0 || legacyCancelled > 0) {
                AnnouncementEditApproval.notifyChange(handle);
            }
            return new AnnouncementEdit.TakeOver(unsettled, legacyCancelled);
        });
    }

    /** Settles every {@code PENDING} edit whose inbox request already ended or expired before claim. */
    public int settleRequests() {
        return jdbi.inTransaction(handle -> AnnouncementEditApproval.settleRequestsWithin(handle, null));
    }

    /** Moves stale {@code IN_FLIGHT} edits past the call deadline to {@code UNSETTLED} for live readback recovery. */
    public int recoverStaleInFlight(final Instant claimedBefore) {
        Objects.requireNonNull(claimedBefore, "claimedBefore");
        return jdbi.inTransaction(handle -> {
            final List<RecoveredEdit> rows = handle.createQuery("""
                            UPDATE announcement_edit
                            SET state = 'UNSETTLED', error = 'TIMED_OUT', next_check = now()
                            WHERE state = 'IN_FLIGHT' AND coalesce(claimed, created) <= :before
                            RETURNING id, request""")
                    .bind("before", Timestamp.from(claimedBefore))
                    .map((rs, _) -> new RecoveredEdit(rs.getLong("id"), rs.getObject("request", Long.class)))
                    .list();
            final List<Long> requestIds = rows.stream()
                    .map(RecoveredEdit::request)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (!requestIds.isEmpty()) {
                handle.createUpdate("""
                                UPDATE bot_inbox i
                                SET status = 'DONE', finished = now()
                                WHERE i.id = ANY(:requests)
                                  AND i.status = 'RUNNING'
                                  AND NOT EXISTS (SELECT 1 FROM announcement_edit e
                                                  WHERE e.request = i.id AND e.state = 'IN_FLIGHT')""")
                        .bindArray("requests", Long.class, requestIds)
                        .execute();
            }
            if (!rows.isEmpty()) {
                AnnouncementEditApproval.notifyChange(handle);
            }
            return rows.size();
        });
    }

    /** Claims a {@code PENDING} edit fenced on {@code requestId} and {@code language} before calling Discord PATCH. */
    public Optional<Long> claimEdit(final long requestId, final String language, final UUID holder) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(holder, "holder");
        return jdbi.inTransaction(handle -> {
            final Optional<Long> editId = handle.createQuery("""
                            SELECT id FROM announcement_edit
                            WHERE request = :request AND language = :language""")
                    .bind("request", requestId)
                    .bind("language", language)
                    .mapTo(Long.class)
                    .findOne();
            if (editId.isEmpty() || lockEditInOrder(handle, editId.get()).isEmpty()) {
                return Optional.empty();
            }
            final int claimed = handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'IN_FLIGHT', holder = :holder, claimed = now(), error = NULL, next_check = NULL
                            WHERE id = :id AND state = 'PENDING' AND request = :request""")
                    .bind("holder", holder)
                    .bind("id", editId.get())
                    .bind("request", requestId)
                    .execute();
            if (claimed == 0) {
                return Optional.empty();
            }
            AnnouncementEditApproval.notifyChange(handle);
            return editId;
        });
    }

    /** Records a confirmed Discord PATCH, keeping newer approvals and queuing readback on overlap. */
    public boolean completeApplied(
            final long editId,
            final @Nullable Instant discordEditedAt,
            final Instant observedStarted,
            final Instant observedAt,
            final @Nullable Long observedRevision) {
        Objects.requireNonNull(observedStarted, "observedStarted");
        Objects.requireNonNull(observedAt, "observedAt");
        return jdbi.inTransaction(handle -> {
            final Optional<EditTarget> locked = lockEditInOrder(handle, editId);
            if (locked.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'APPLIED', error = NULL, discord_edited_at = :discordEditedAt,
                                settled = now(), next_check = NULL
                            WHERE id = :id AND state IN ('IN_FLIGHT', 'UNSETTLED')""")
                    .bind("discordEditedAt", AnnouncementEditApproval.timestamp(discordEditedAt))
                    .bind("id", editId)
                    .execute();
            if (updated == 0) {
                return false;
            }
            final EditTarget target = locked.get();
            recordAppliedChannelState(
                    handle, target, editId, discordEditedAt, observedStarted, observedAt, observedRevision);
            AnnouncementEditApproval.notifyChange(handle);
            return true;
        });
    }

    /** Records {@code UNKNOWN_MESSAGE} (10008): marks the edit and target deleted while keeping delivered history. */
    public boolean completeDeletedTarget(final long editId, final Instant observedStarted, final Instant observedAt) {
        Objects.requireNonNull(observedStarted, "observedStarted");
        Objects.requireNonNull(observedAt, "observedAt");
        return jdbi.inTransaction(handle -> {
            final Optional<EditTarget> locked = lockEditInOrder(handle, editId);
            if (locked.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'DELETED_TARGET', error = 'MESSAGE_NOT_FOUND', settled = now(), next_check = NULL
                            WHERE id = :id AND state IN ('IN_FLIGHT', 'UNSETTLED')""").bind("id", editId).execute();
            if (updated == 0) {
                return false;
            }
            markTargetDeleted(
                    handle, locked.get().announcement(), locked.get().language(), observedStarted, observedAt);
            AnnouncementEditApproval.notifyChange(handle);
            return true;
        });
    }

    /** Records a definitive non-delete failure on {@code editId}. */
    public boolean completeFailed(final long editId, final BotRequest.DeliveryError error) {
        Objects.requireNonNull(error, "error");
        return jdbi.inTransaction(handle -> {
            final Optional<EditTarget> locked = lockEditInOrder(handle, editId);
            if (locked.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'FAILED', error = :error, settled = now(), next_check = NULL
                            WHERE id = :id AND state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED')""")
                    .bind("error", error.name())
                    .bind("id", editId)
                    .execute();
            if (updated == 0) {
                return false;
            }
            AnnouncementEditApproval.setLastErrorIfLatest(
                    handle, locked.get().announcement(), locked.get().language(), editId, error.name());
            AnnouncementEditApproval.notifyChange(handle);
            return true;
        });
    }

    /** Records an ambiguous PATCH outcome (timeout, 5xx or network error) and marks observed content uncertain. */
    public boolean completeAmbiguous(
            final long editId, final BotRequest.DeliveryError error, final Instant observedAt) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(observedAt, "observedAt");
        return jdbi.inTransaction(handle -> {
            final Optional<EditTarget> locked = lockEditInOrder(handle, editId);
            if (locked.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'UNSETTLED', error = :error, next_check = now()
                            WHERE id = :id AND state = 'IN_FLIGHT'""")
                    .bind("error", error.name())
                    .bind("id", editId)
                    .execute();
            if (updated == 0) {
                return false;
            }
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET observed_state = 'UNCERTAIN', observed_revision = NULL,
                                observed_at = greatest(coalesce(observed_at, :observedAt), :observedAt)
                            WHERE announcement = :announcement AND language = :language
                              AND observed_state IS DISTINCT FROM 'DELETED'""")
                    .bind("observedAt", Timestamp.from(observedAt))
                    .bind("announcement", locked.get().announcement())
                    .bind("language", locked.get().language())
                    .execute();
            AnnouncementEditApproval.notifyChange(handle);
            return true;
        });
    }

    /** Returns every posted target that has a pending inspect request or an unsettled edit due for readback. */
    public List<AnnouncementEdit.ReadbackDue> dueForReadback() {
        return jdbi.withHandle(handle -> {
            final List<DueTarget> rows = handle.createQuery("""
                            SELECT c.announcement, c.language, c.channel, c.discord_message_id, c.readback_requested_at
                            FROM announcement_channel c
                            WHERE c.posted IS NOT NULL
                              AND c.discord_message_id IS NOT NULL
                              AND (c.readback_requested_at IS NOT NULL
                                   OR EXISTS (SELECT 1 FROM announcement_edit e
                                              WHERE e.announcement = c.announcement AND e.language = c.language
                                                AND e.state = 'UNSETTLED'
                                                AND e.next_check IS NOT NULL AND e.next_check <= now()))
                            ORDER BY coalesce(c.readback_requested_at, now()), c.announcement, c.language""")
                    .map((rs, _) -> new DueTarget(
                            rs.getLong("announcement"),
                            rs.getString("language"),
                            rs.getString("channel"),
                            rs.getString("discord_message_id"),
                            AnnouncementEditApproval.instantOf(rs.getTimestamp("readback_requested_at"))))
                    .list();
            if (rows.isEmpty()) {
                return List.of();
            }
            final List<AnnouncementEdit.ReadbackDue> due = new ArrayList<>();
            for (final DueTarget row : rows) {
                final List<AnnouncementEdit.Edit> unsettled = AnnouncementEditApproval.readEdits(
                        handle,
                        "e.announcement = :announcement AND e.language = :language AND e.state = 'UNSETTLED'",
                        query -> query.bind("announcement", row.announcement()).bind("language", row.language()));
                due.add(new AnnouncementEdit.ReadbackDue(
                        row.announcement(),
                        row.language(),
                        row.channel(),
                        row.messageId(),
                        row.readbackRequestedAt(),
                        unsettled));
            }
            return List.copyOf(due);
        });
    }

    /** Returns candidate frozen payloads for matching an observed Discord message back to an immutable revision. */
    public List<AnnouncementEdit.RevisionPayload> candidatePayloads(final long announcementId, final String language) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT r.id AS revision,
                               t.payload::text AS payload,
                               (SELECT min(coalesce(e.claimed, e.created))
                                FROM announcement_edit e
                                WHERE e.announcement = r.announcement
                                  AND e.language = t.language
                                  AND e.revision = r.id) AS edit_earliest
                        FROM announcement_delivery_revision r
                        JOIN announcement_delivery_target t ON t.revision = r.id
                        WHERE r.announcement = :announcement AND t.language = :language
                        ORDER BY r.id DESC""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .map((rs, _) -> new AnnouncementEdit.RevisionPayload(
                        rs.getLong("revision"),
                        rs.getString("payload"),
                        AnnouncementEditApproval.instantOf(rs.getTimestamp("edit_earliest"))))
                .list());
    }

    /** Records an independent Discord readback showing the message present, preserving order uncertainty. */
    public void recordReadbackPresent(
            final long announcementId,
            final String language,
            final Instant started,
            final Instant observedAt,
            final @Nullable Long matchedRevision,
            final @Nullable Instant discordEditedAt,
            final Instant quietCutoff,
            final Instant nextCheck) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(started, "started");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(quietCutoff, "quietCutoff");
        Objects.requireNonNull(nextCheck, "nextCheck");
        jdbi.useTransaction(handle -> {
            if (AnnouncementEditApproval.lockAnnouncement(handle, announcementId)
                    .isEmpty()) {
                return;
            }
            applyObservation(handle, announcementId, language, started, observedAt, matchedRevision, discordEditedAt);
            clearReadbackRequest(handle, announcementId, language, started);
            settleUnsettledAfterReadback(
                    handle, announcementId, language, matchedRevision, discordEditedAt, quietCutoff, nextCheck);
            AnnouncementEditApproval.notifyChange(handle);
        });
    }

    /** Records an independent Discord readback proving the original message was deleted (10008 or 10003). */
    public void recordReadbackDeleted(
            final long announcementId, final String language, final Instant started, final Instant observedAt) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(started, "started");
        Objects.requireNonNull(observedAt, "observedAt");
        jdbi.useTransaction(handle -> {
            if (AnnouncementEditApproval.lockAnnouncement(handle, announcementId)
                    .isEmpty()) {
                return;
            }
            markTargetDeleted(handle, announcementId, language, started, observedAt);
            AnnouncementEditApproval.notifyChange(handle);
        });
    }

    /** Records a failed or lost readback, leaving current Discord content uncertain and deferring unsettled scans. */
    public void recordReadbackUncertain(
            final long announcementId,
            final String language,
            final Instant started,
            final Instant observedAt,
            final Instant nextCheck) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(started, "started");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(nextCheck, "nextCheck");
        jdbi.useTransaction(handle -> {
            if (AnnouncementEditApproval.lockAnnouncement(handle, announcementId)
                    .isEmpty()) {
                return;
            }
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET observed_state = 'UNCERTAIN', observed_revision = NULL,
                                observed_at = greatest(coalesce(observed_at, :observedAt), :observedAt)
                            WHERE announcement = :announcement AND language = :language
                              AND observed_state IS DISTINCT FROM 'DELETED'""")
                    .bind("observedAt", Timestamp.from(observedAt))
                    .bind("announcement", announcementId)
                    .bind("language", language)
                    .execute();
            clearReadbackRequest(handle, announcementId, language, started);
            handle.createUpdate("""
                            UPDATE announcement_edit
                            SET next_check = :nextCheck
                            WHERE announcement = :announcement AND language = :language AND state = 'UNSETTLED'""")
                    .bind("nextCheck", Timestamp.from(nextCheck))
                    .bind("announcement", announcementId)
                    .bind("language", language)
                    .execute();
            AnnouncementEditApproval.notifyChange(handle);
        });
    }

    private static void recordAppliedChannelState(
            final Handle handle,
            final EditTarget target,
            final long editId,
            final @Nullable Instant discordEditedAt,
            final Instant observedStarted,
            final Instant observedAt,
            final @Nullable Long observedRevision) {
        handle.createUpdate("""
                        UPDATE announcement_channel
                        SET edited_at = greatest(coalesce(edited_at, now()), coalesce(:discordEditedAt, now()))
                        WHERE announcement = :announcement AND language = :language""")
                .bind("discordEditedAt", AnnouncementEditApproval.timestamp(discordEditedAt))
                .bind("announcement", target.announcement())
                .bind("language", target.language())
                .execute();
        if (AnnouncementEditApproval.isLatestNonSuperseded(handle, target.announcement(), target.language(), editId)) {
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = NULL
                            WHERE announcement = :announcement AND language = :language
                              AND observed_state IS DISTINCT FROM 'DELETED'""")
                    .bind("announcement", target.announcement())
                    .bind("language", target.language())
                    .execute();
        }
        applyObservation(
                handle,
                target.announcement(),
                target.language(),
                observedStarted,
                observedAt,
                observedRevision,
                discordEditedAt);
        if (hasOverlappingEdit(handle, target.announcement(), target.language(), editId)) {
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET readback_requested_at = now()
                            WHERE announcement = :announcement AND language = :language
                              AND observed_state IS DISTINCT FROM 'DELETED'""")
                    .bind("announcement", target.announcement())
                    .bind("language", target.language())
                    .execute();
        }
    }

    /** Applies out-of-order-safe observation rules on {@code announcement_channel}. */
    private static void applyObservation(
            final Handle handle,
            final long announcementId,
            final String language,
            final Instant started,
            final Instant observedAt,
            final @Nullable Long matchedRevision,
            final @Nullable Instant discordEditedAt) {
        final Optional<StoredObservation> storedOpt = lockObservation(handle, announcementId, language);
        if (storedOpt.isEmpty() || storedOpt.get().state() == AnnouncementEdit.ObservedState.DELETED) {
            return;
        }
        final StoredObservation stored = storedOpt.get();
        if (stored.discordEditedAt() != null
                && discordEditedAt != null
                && discordEditedAt.isBefore(stored.discordEditedAt())) {
            return;
        }
        final boolean incomingStartedEarlier = stored.startedAt() != null && started.isBefore(stored.startedAt());
        final boolean provablyNewerDiscordEdit = discordEditedAt != null
                && (stored.discordEditedAt() == null || discordEditedAt.isAfter(stored.discordEditedAt()));
        if (incomingStartedEarlier && !provablyNewerDiscordEdit) {
            if (stored.state() == AnnouncementEdit.ObservedState.PRESENT
                    && Objects.equals(stored.revision(), matchedRevision)) {
                return;
            }
            final Instant latestObserved =
                    stored.observedAt() != null && stored.observedAt().isAfter(observedAt)
                            ? stored.observedAt()
                            : observedAt;
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET observed_state = 'UNCERTAIN', observed_revision = NULL, observed_at = :observedAt
                            WHERE announcement = :announcement AND language = :language""")
                    .bind("observedAt", Timestamp.from(latestObserved))
                    .bind("announcement", announcementId)
                    .bind("language", language)
                    .execute();
            return;
        }
        handle.createUpdate("""
                        UPDATE announcement_channel
                        SET observed_state = 'PRESENT', observed_revision = :revision,
                            observed_at = greatest(coalesce(observed_at, :observedAt), :observedAt),
                            observed_discord_edited_at = :discordEditedAt,
                            observed_started_at = greatest(coalesce(observed_started_at, :started), :started)
                        WHERE announcement = :announcement AND language = :language""")
                .bind("revision", matchedRevision)
                .bind("observedAt", Timestamp.from(observedAt))
                .bind("discordEditedAt", AnnouncementEditApproval.timestamp(discordEditedAt))
                .bind("started", Timestamp.from(started))
                .bind("announcement", announcementId)
                .bind("language", language)
                .execute();
    }

    private static Optional<StoredObservation> lockObservation(
            final Handle handle, final long announcementId, final String language) {
        return handle.createQuery("""
                        SELECT observed_state, observed_revision, observed_at, observed_discord_edited_at,
                               observed_started_at
                        FROM announcement_channel
                        WHERE announcement = :announcement AND language = :language FOR UPDATE""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .map((rs, _) -> new StoredObservation(
                        observedStateOf(rs.getString("observed_state")),
                        rs.getObject("observed_revision", Long.class),
                        AnnouncementEditApproval.instantOf(rs.getTimestamp("observed_at")),
                        AnnouncementEditApproval.instantOf(rs.getTimestamp("observed_discord_edited_at")),
                        AnnouncementEditApproval.instantOf(rs.getTimestamp("observed_started_at"))))
                .findOne();
    }

    private static void markTargetDeleted(
            final Handle handle,
            final long announcementId,
            final String language,
            final Instant started,
            final Instant observedAt) {
        handle.createUpdate("""
                        UPDATE announcement_channel
                        SET observed_state = 'DELETED', observed_revision = NULL,
                            observed_at = greatest(coalesce(observed_at, :observedAt), :observedAt),
                            observed_started_at = greatest(coalesce(observed_started_at, :started), :started),
                            last_error = 'MESSAGE_NOT_FOUND', readback_requested_at = NULL
                        WHERE announcement = :announcement AND language = :language""")
                .bind("observedAt", Timestamp.from(observedAt))
                .bind("started", Timestamp.from(started))
                .bind("announcement", announcementId)
                .bind("language", language)
                .execute();
        handle.createUpdate("""
                        UPDATE announcement_edit
                        SET state = 'DELETED_TARGET', error = 'MESSAGE_NOT_FOUND', settled = now(), next_check = NULL
                        WHERE announcement = :announcement AND language = :language AND state = 'UNSETTLED'""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .execute();
    }

    private static void settleUnsettledAfterReadback(
            final Handle handle,
            final long announcementId,
            final String language,
            final @Nullable Long matchedRevision,
            final @Nullable Instant discordEditedAt,
            final Instant quietCutoff,
            final Instant nextCheck) {
        if (matchedRevision != null && discordEditedAt != null) {
            final Instant maxCreatedOrClaimed = discordEditedAt.plus(DISCORD_CLOCK_SKEW);
            handle.createUpdate("""
                            UPDATE announcement_edit e
                            SET state = 'APPLIED', error = NULL, discord_edited_at = :discordEditedAt,
                                settled = now(), next_check = NULL
                            WHERE e.announcement = :announcement AND e.language = :language
                              AND e.state = 'UNSETTLED' AND e.revision = :revision
                              AND coalesce(e.claimed, e.created) <= :maxCreatedOrClaimed
                              AND NOT EXISTS (
                                  SELECT 1 FROM announcement_edit prev
                                  WHERE prev.announcement = e.announcement
                                    AND prev.language = e.language
                                    AND prev.id < e.id
                                    AND prev.discord_edited_at = :discordEditedAt)""")
                    .bind("discordEditedAt", Timestamp.from(discordEditedAt))
                    .bind("announcement", announcementId)
                    .bind("language", language)
                    .bind("revision", matchedRevision)
                    .bind("maxCreatedOrClaimed", Timestamp.from(maxCreatedOrClaimed))
                    .execute();
        }
        handle.createUpdate("""
                        UPDATE announcement_edit
                        SET next_check = CASE WHEN coalesce(claimed, created) <= :cutoff
                                              THEN CAST(NULL AS timestamptz)
                                              ELSE CAST(:nextCheck AS timestamptz) END
                        WHERE announcement = :announcement AND language = :language
                          AND state = 'UNSETTLED'""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .bind("cutoff", Timestamp.from(quietCutoff))
                .bind("nextCheck", Timestamp.from(nextCheck))
                .execute();
    }

    private static void clearReadbackRequest(
            final Handle handle, final long announcementId, final String language, final Instant started) {
        handle.createUpdate("""
                        UPDATE announcement_channel
                        SET readback_requested_at = NULL
                        WHERE announcement = :announcement AND language = :language
                          AND readback_requested_at IS NOT NULL AND readback_requested_at <= :started""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .bind("started", Timestamp.from(started))
                .execute();
    }

    private static boolean hasOverlappingEdit(
            final Handle handle, final long announcementId, final String language, final long editId) {
        return handle.createQuery("""
                        SELECT EXISTS (
                            SELECT 1 FROM announcement_edit
                            WHERE announcement = :announcement AND language = :language AND id <> :editId
                              AND (state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED') OR id > :editId)
                        )""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .bind("editId", editId)
                .mapTo(Boolean.class)
                .one();
    }

    private static Optional<EditTarget> lockEditInOrder(final Handle handle, final long editId) {
        final Optional<Long> announcementId = handle.createQuery(
                        "SELECT announcement FROM announcement_edit WHERE id = :id")
                .bind("id", editId)
                .mapTo(Long.class)
                .findOne();
        if (announcementId.isEmpty()
                || AnnouncementEditApproval.lockAnnouncement(handle, announcementId.get())
                        .isEmpty()) {
            return Optional.empty();
        }
        return handle.createQuery("""
                        SELECT id, announcement, language, channel, message_id, revision
                        FROM announcement_edit WHERE id = :id FOR UPDATE""")
                .bind("id", editId)
                .map((rs, _) -> new EditTarget(
                        rs.getLong("id"),
                        rs.getLong("announcement"),
                        rs.getString("language"),
                        rs.getString("channel"),
                        rs.getString("message_id"),
                        rs.getLong("revision")))
                .findOne();
    }

    private static AnnouncementEdit.@Nullable ObservedState observedStateOf(final @Nullable String value) {
        return value == null ? null : AnnouncementEdit.ObservedState.valueOf(value);
    }

    private record EditTarget(
            long editId, long announcement, String language, String channel, String messageId, long revision) {}

    private record DueTarget(
            long announcement,
            String language,
            String channel,
            String messageId,
            @Nullable Instant readbackRequestedAt) {}

    private record StoredObservation(
            AnnouncementEdit.@Nullable ObservedState state,
            @Nullable Long revision,
            @Nullable Instant observedAt,
            @Nullable Instant discordEditedAt,
            @Nullable Instant startedAt) {}

    private record RecoveredEdit(long id, @Nullable Long request) {}
}
