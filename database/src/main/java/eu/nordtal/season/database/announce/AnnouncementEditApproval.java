package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.AnnouncementDetail;
import eu.nordtal.season.database.LayoutImages;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.Journal;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.Query;
import org.jspecify.annotations.Nullable;

/** Steward-side live PATCH approval, superseding, readback request and edit-receipt queries. */
final class AnnouncementEditApproval {

    private static final String MINIMAL_PAYLOAD = "{\"content\":\"\"}";

    private AnnouncementEditApproval() {}

    /** Settles {@code PENDING} edits whose inbox request ended or expired before claim. */
    static int settleRequestsWithin(final Handle handle, final @Nullable Long announcementId) {
        final List<SettledEdit> settled = handle.createQuery("""
                        WITH candidates AS (
                            SELECT e.id, e.announcement, e.language,
                                   CASE WHEN i.status = 'CANCELLED' THEN 'REQUEST_CANCELLED'
                                        WHEN i.status = 'EXPIRED'
                                             OR (i.status = 'PENDING' AND i.expires IS NOT NULL AND i.expires <= now())
                                            THEN 'REQUEST_EXPIRED'
                                        ELSE 'REQUEST_INTERRUPTED' END AS reason
                            FROM announcement_edit e
                            LEFT JOIN bot_inbox i ON i.id = e.request
                            WHERE e.state = 'PENDING'
                              AND (CAST(:announcement AS bigint) IS NULL OR e.announcement = :announcement)
                              AND (i.id IS NULL
                                   OR i.status IN ('EXPIRED', 'CANCELLED', 'REFUSED', 'FAILED')
                                   OR (i.status = 'PENDING' AND i.expires IS NOT NULL AND i.expires <= now()))
                        ),
                        updated AS (
                            UPDATE announcement_edit e
                            SET state = 'FAILED', error = c.reason, settled = now()
                            FROM candidates c
                            WHERE e.id = c.id AND e.state = 'PENDING'
                            RETURNING e.id, e.announcement, e.language, e.error
                        )
                        SELECT id, announcement, language, error FROM updated""")
                .bind("announcement", announcementId)
                .map((rs, _) -> new SettledEdit(
                        rs.getLong("id"), rs.getLong("announcement"), rs.getString("language"), rs.getString("error")))
                .list();
        for (final SettledEdit row : settled) {
            setLastErrorIfLatest(handle, row.announcement(), row.language(), row.id(), row.reason());
        }
        if (!settled.isEmpty()) {
            notifyChange(handle);
        }
        return settled.size();
    }

    /** Requests a fresh Discord readback for posted targets of {@code announcementId} and wakes reconciliation. */
    static boolean requestReadback(
            final Handle handle, final long announcementId, final @Nullable Set<String> languages) {
        if (lockAnnouncement(handle, announcementId).isEmpty()) {
            return false;
        }
        final int updated = languages == null || languages.isEmpty()
                ? handle.createUpdate("""
                                UPDATE announcement_channel
                                SET readback_requested_at = now()
                                WHERE announcement = :id AND posted IS NOT NULL AND discord_message_id IS NOT NULL""").bind("id", announcementId).execute()
                : handle.createUpdate("""
                                UPDATE announcement_channel
                                SET readback_requested_at = now()
                                WHERE announcement = :id AND posted IS NOT NULL AND discord_message_id IS NOT NULL
                                  AND language = ANY(:languages)""")
                        .bind("id", announcementId)
                        .bindArray("languages", String.class, List.copyOf(languages))
                        .execute();
        if (updated > 0) {
            notifyChange(handle);
        }
        return updated > 0;
    }

    /** Submits an approved live PATCH under lock with idempotency, target check and acknowledgement guard. */
    static AnnouncementEdit.SubmitResult submit(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final AnnouncementEdit.SubmitRequest req,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        final Optional<AnnouncementEdit.SubmitResult> resumed = resumeApprovalKey(handle, current, req, actor);
        if (resumed.isPresent()) {
            return resumed.get();
        }
        if (current.removed() != null) {
            return rejected(AnnouncementEdit.SubmitResult.Status.NOT_FOUND, current.changed(), List.of(), List.of());
        }
        if (current.sent() == null) {
            return rejected(AnnouncementEdit.SubmitResult.Status.NOT_SENT, current.changed(), List.of(), List.of());
        }
        final List<AnnouncementEdit.ExpectedTarget> editable = editableTargets(current);
        final List<AnnouncementEdit.Edit> unresolvedRows = lockUnresolvedEdits(handle, current.id());
        final Optional<AnnouncementEdit.SubmitResult> refusal =
                validateSubmit(current, req, expected, editable, unresolvedRows);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        return commitEdit(handle, bot, current, req, actor, schedule, editable, unresolvedRows, freeze);
    }

    /** Builds a refreshed acknowledgement-required result after an Inbox claim race rolls back a supersede attempt. */
    static AnnouncementEdit.SubmitResult raceResult(
            final Handle handle, final long id, final AnnouncementBook.Announcement live) {
        final List<AnnouncementEdit.UnresolvedEdit> liveUnresolved =
                summarizeUnresolved(byAnnouncement(handle, id).getOrDefault(id, List.of()).stream()
                        .filter(edit -> edit.state().unresolved())
                        .toList());
        return rejected(
                AnnouncementEdit.SubmitResult.Status.ACKNOWLEDGEMENT_REQUIRED,
                live.changed(),
                editableTargets(live),
                liveUnresolved);
    }

    static Map<Long, List<AnnouncementEdit.Edit>> byAnnouncement(
            final Handle handle, final @Nullable Long announcementId) {
        final List<AnnouncementEdit.Edit> edits = readEdits(
                handle,
                "CAST(:announcement AS bigint) IS NULL OR e.announcement = :announcement",
                query -> query.bind("announcement", announcementId));
        final Map<Long, List<AnnouncementEdit.Edit>> grouped = new LinkedHashMap<>();
        for (final AnnouncementEdit.Edit edit : edits) {
            grouped.computeIfAbsent(edit.announcement(), _ -> new ArrayList<>()).add(edit);
        }
        return grouped;
    }

    static List<AnnouncementEdit.Edit> readEdits(
            final Handle handle, final String where, final Consumer<Query> binder) {
        final Query query = handle.createQuery("""
                        SELECT e.id, e.announcement, e.language, e.channel, e.message_id, e.revision, e.request,
                               e.approval_key, e.actor_kind, e.actor_id, e.acknowledged_edit, e.state, e.holder,
                               e.error, e.discord_edited_at, e.created, e.claimed, e.settled, e.next_check
                        FROM announcement_edit e
                        WHERE\s""" + where + " ORDER BY e.announcement, e.id");
        binder.accept(query);
        return query.map((rs, _) -> mapEditRow(rs)).list();
    }

    static boolean isLatestNonSuperseded(
            final Handle handle, final long announcementId, final String language, final long editId) {
        final @Nullable Long latest = handle.createQuery("""
                        SELECT max(id) FROM announcement_edit
                        WHERE announcement = :announcement AND language = :language AND state <> 'SUPERSEDED'""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .mapTo(Long.class)
                .findOne()
                .orElse(null);
        return latest == null || latest == editId;
    }

    static void setLastErrorIfLatest(
            final Handle handle,
            final long announcementId,
            final String language,
            final long editId,
            final String reason) {
        if (isLatestNonSuperseded(handle, announcementId, language, editId)) {
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = :reason
                            WHERE announcement = :announcement AND language = :language
                              AND observed_state IS DISTINCT FROM 'DELETED'""")
                    .bind("reason", reason)
                    .bind("announcement", announcementId)
                    .bind("language", language)
                    .execute();
        }
    }

    static Optional<Long> lockAnnouncement(final Handle handle, final long announcementId) {
        return handle.createQuery("SELECT id FROM announcement WHERE id = :id FOR UPDATE")
                .bind("id", announcementId)
                .mapTo(Long.class)
                .findOne();
    }

    static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }

    static @Nullable Instant instantOf(final @Nullable Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    static @Nullable Timestamp timestamp(final @Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Optional<AnnouncementEdit.SubmitResult> validateSubmit(
            final AnnouncementBook.Announcement current,
            final AnnouncementEdit.SubmitRequest req,
            final @Nullable Instant expected,
            final List<AnnouncementEdit.ExpectedTarget> editable,
            final List<AnnouncementEdit.Edit> unresolvedRows) {
        final List<AnnouncementEdit.UnresolvedEdit> summaries = summarizeUnresolved(unresolvedRows);
        if (expected != null && !current.changed().equals(expected)) {
            return Optional.of(rejected(
                    AnnouncementEdit.SubmitResult.Status.STALE_REVISION, current.changed(), editable, summaries));
        }
        if (req.expectedTargets() != null && !sameTargets(req.expectedTargets(), editable)) {
            return Optional.of(rejected(
                    AnnouncementEdit.SubmitResult.Status.TARGETS_CHANGED, current.changed(), editable, summaries));
        }
        if (editable.isEmpty()) {
            final boolean allDeleted = current.targets().stream().anyMatch(t -> t.discordMessageId() != null)
                    && current.targets().stream()
                            .filter(t -> t.discordMessageId() != null)
                            .allMatch(t -> t.observedState() == AnnouncementEdit.ObservedState.DELETED
                                    || t.lastError() == BotRequest.DeliveryError.MESSAGE_NOT_FOUND);
            return Optional.of(rejected(
                    allDeleted
                            ? AnnouncementEdit.SubmitResult.Status.ALL_TARGETS_DELETED
                            : AnnouncementEdit.SubmitResult.Status.NO_EDITABLE_TARGETS,
                    current.changed(),
                    editable,
                    summaries));
        }
        if (req.channels() != null && !AnnouncementLifecycle.channelsAllowed(current, req.channels())) {
            return Optional.of(rejected(
                    AnnouncementEdit.SubmitResult.Status.CHANNELS_LOCKED, current.changed(), editable, summaries));
        }
        if (!acknowledgementsMatch(editable, latestByLanguage(unresolvedRows), req.acknowledgements())) {
            return Optional.of(rejected(
                    AnnouncementEdit.SubmitResult.Status.ACKNOWLEDGEMENT_REQUIRED,
                    current.changed(),
                    editable,
                    summaries));
        }
        return Optional.empty();
    }

    private static AnnouncementEdit.SubmitResult commitEdit(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final AnnouncementEdit.SubmitRequest req,
            final Actor actor,
            final Schedule schedule,
            final List<AnnouncementEdit.ExpectedTarget> editable,
            final List<AnnouncementEdit.Edit> unresolvedRows,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        LayoutImages.requireStored(handle, req.document());
        supersedePending(handle, bot, editable, unresolvedRows);
        if (req.channels() != null) {
            AnnouncementLifecycle.applyChannelEdits(handle, current, req.channels());
        }
        final AnnouncementBook.Announcement withChannels =
                req.channels() == null ? current : reloadTargets(handle, current);
        final @Nullable Long frozen = AnnouncementDelivery.pinDocument(handle, withChannels, req.document(), freeze);
        final long revision = frozen != null ? frozen : pinFallbackRevision(handle, current.id(), editable);
        final Instant changed = handle.createQuery("""
                        UPDATE announcement
                        SET document = CAST(:document AS jsonb), delivery_revision = :revision,
                            changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                        WHERE id = :id RETURNING changed""")
                .bind("document", req.document().json())
                .bind("revision", revision)
                .bind("id", current.id())
                .mapTo(Timestamp.class)
                .one()
                .toInstant();
        final Map<String, Long> requests = queueEditTargets(
                handle,
                bot,
                current.id(),
                editable,
                revision,
                req.approvalKey(),
                actor,
                schedule,
                latestByLanguage(unresolvedRows));
        Journal.write(
                handle,
                AuditLine.of(
                        JournalAction.ANNOUNCE,
                        actor,
                        new AnnouncementDetail.Announced(current.id(), List.copyOf(requests.keySet()))));
        notifyChange(handle);
        return new AnnouncementEdit.SubmitResult(
                AnnouncementEdit.SubmitResult.Status.QUEUED, requests, revision, changed, editable, List.of());
    }

    private static Optional<AnnouncementEdit.SubmitResult> resumeApprovalKey(
            final Handle handle,
            final AnnouncementBook.Announcement current,
            final AnnouncementEdit.SubmitRequest req,
            final Actor actor) {
        if (req.approvalKey() == null || req.approvalKey().isBlank()) {
            return Optional.empty();
        }
        final List<AnnouncementEdit.Edit> existing = readEdits(
                handle,
                "e.announcement = :announcement AND e.approval_key = :key",
                query -> query.bind("announcement", current.id()).bind("key", req.approvalKey()));
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        if (existing.stream().anyMatch(each -> !each.actor().equals(actor))) {
            return Optional.of(rejected(
                    AnnouncementEdit.SubmitResult.Status.APPROVAL_KEY_CONFLICT,
                    current.changed(),
                    editableTargets(current),
                    List.of()));
        }
        final Map<String, Long> requests = new LinkedHashMap<>();
        for (final AnnouncementEdit.Edit each : existing) {
            if (each.request() != null) {
                requests.put(each.language(), each.request());
            }
        }
        return Optional.of(new AnnouncementEdit.SubmitResult(
                AnnouncementEdit.SubmitResult.Status.RESUMED,
                requests,
                existing.getFirst().revision(),
                current.changed(),
                editableTargets(current),
                List.of()));
    }

    private static List<AnnouncementEdit.ExpectedTarget> editableTargets(
            final AnnouncementBook.Announcement announcement) {
        return announcement.targets().stream()
                .filter(target -> target.discordMessageId() != null
                        && target.observedState() != AnnouncementEdit.ObservedState.DELETED
                        && target.lastError() != BotRequest.DeliveryError.MESSAGE_NOT_FOUND)
                .map(target -> new AnnouncementEdit.ExpectedTarget(
                        target.language(), target.channel(), Objects.requireNonNull(target.discordMessageId())))
                .toList();
    }

    private static boolean sameTargets(
            final List<AnnouncementEdit.ExpectedTarget> expected, final List<AnnouncementEdit.ExpectedTarget> live) {
        final List<AnnouncementEdit.ExpectedTarget> left = expected.stream()
                .sorted(Comparator.comparing(AnnouncementEdit.ExpectedTarget::language))
                .toList();
        final List<AnnouncementEdit.ExpectedTarget> right = live.stream()
                .sorted(Comparator.comparing(AnnouncementEdit.ExpectedTarget::language))
                .toList();
        return left.equals(right);
    }

    private static boolean acknowledgementsMatch(
            final List<AnnouncementEdit.ExpectedTarget> editable,
            final Map<String, AnnouncementEdit.Edit> latestUnresolved,
            final Map<String, AnnouncementEdit.Acknowledgement> acks) {
        for (final AnnouncementEdit.ExpectedTarget target : editable) {
            final AnnouncementEdit.@Nullable Edit unresolved = latestUnresolved.get(target.language());
            if (unresolved == null) {
                continue;
            }
            final AnnouncementEdit.@Nullable Acknowledgement ack = acks.get(target.language());
            if (ack == null || ack.editId() != unresolved.id()) {
                return false;
            }
            if (ack.state() != null && ack.state() != unresolved.state()) {
                return false;
            }
        }
        return true;
    }

    private static void supersedePending(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final List<AnnouncementEdit.ExpectedTarget> editable,
            final List<AnnouncementEdit.Edit> unresolvedRows) {
        final Set<String> targetLanguages =
                editable.stream().map(AnnouncementEdit.ExpectedTarget::language).collect(Collectors.toSet());
        for (final AnnouncementEdit.Edit row : unresolvedRows) {
            if (!targetLanguages.contains(row.language()) || row.state() != AnnouncementEdit.State.PENDING) {
                continue;
            }
            if (row.request() != null && bot.cancelWithin(handle, row.request()).isEmpty()) {
                throw new AnnouncementLifecycle.Race();
            }
            handle.createUpdate("""
                            UPDATE announcement_edit
                            SET state = 'SUPERSEDED', error = 'REQUEST_CANCELLED', settled = now(), next_check = NULL
                            WHERE id = :id AND state = 'PENDING'""").bind("id", row.id()).execute();
        }
    }

    private static AnnouncementBook.Announcement reloadTargets(
            final Handle handle, final AnnouncementBook.Announcement current) {
        final List<AnnouncementBook.Target> targets =
                AnnouncementTargets.read(handle, current.id()).getOrDefault(current.id(), List.of());
        return new AnnouncementBook.Announcement(
                current.id(),
                current.document(),
                current.changed(),
                current.sent(),
                current.scheduledAt(),
                current.scheduledBy(),
                targets,
                current.deliveryRevision(),
                current.sourceTemplate(),
                current.removed());
    }

    private static long pinFallbackRevision(
            final Handle handle, final long announcementId, final List<AnnouncementEdit.ExpectedTarget> editable) {
        final Map<String, String> fallback = new LinkedHashMap<>();
        editable.forEach(target -> fallback.put(target.language(), MINIMAL_PAYLOAD));
        final List<AnnouncementBook.Target> targets = editable.stream()
                .map(target -> new AnnouncementBook.Target(
                        target.language(),
                        target.channel(),
                        AnnouncementBook.Delivery.POSTED,
                        target.messageId(),
                        null,
                        null,
                        false))
                .toList();
        return Objects.requireNonNull(
                AnnouncementDelivery.pinTargets(
                        handle, announcementId, targets, new AnnouncementBook.DeliveryDraft("", fallback)),
                "revision");
    }

    private static Map<String, Long> queueEditTargets(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final long announcementId,
            final List<AnnouncementEdit.ExpectedTarget> editable,
            final long revision,
            final @Nullable String approvalKey,
            final Actor actor,
            final Schedule schedule,
            final Map<String, AnnouncementEdit.Edit> latestUnresolved) {
        final Map<String, Long> requests = new LinkedHashMap<>();
        for (final AnnouncementEdit.ExpectedTarget target : editable) {
            final long requestId = bot.submitWithin(
                            handle,
                            new BotRequest.EditAnnouncement(
                                    announcementId,
                                    revision,
                                    List.of(new BotRequest.EditAnnouncement.Target(
                                            target.language(), target.channel(), target.messageId()))),
                            actor,
                            schedule)
                    .id();
            final AnnouncementEdit.@Nullable Edit prior = latestUnresolved.get(target.language());
            handle.createUpdate("""
                            INSERT INTO announcement_edit (
                                announcement, language, channel, message_id, revision, request,
                                approval_key, actor_kind, actor_id, acknowledged_edit, state)
                            VALUES (:announcement, :language, :channel, :messageId, :revision, :request,
                                    :approvalKey, :actorKind, :actorId, :acknowledgedEdit, 'PENDING')""")
                    .bind("announcement", announcementId)
                    .bind("language", target.language())
                    .bind("channel", target.channel())
                    .bind("messageId", target.messageId())
                    .bind("revision", revision)
                    .bind("request", requestId)
                    .bind("approvalKey", approvalKey)
                    .bind("actorKind", actor.kind().name())
                    .bind("actorId", actor.id())
                    .bind("acknowledgedEdit", prior == null ? null : prior.id())
                    .execute();
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET approved_edit_revision = :revision
                            WHERE announcement = :announcement AND language = :language""")
                    .bind("revision", revision)
                    .bind("announcement", announcementId)
                    .bind("language", target.language())
                    .execute();
            requests.put(target.language(), requestId);
        }
        return requests;
    }

    private static List<AnnouncementEdit.UnresolvedEdit> summarizeUnresolved(final List<AnnouncementEdit.Edit> rows) {
        return rows.stream()
                .map(row -> new AnnouncementEdit.UnresolvedEdit(
                        row.id(),
                        row.language(),
                        row.channel(),
                        row.messageId(),
                        row.revision(),
                        row.state(),
                        row.created()))
                .toList();
    }

    private static List<AnnouncementEdit.Edit> lockUnresolvedEdits(final Handle handle, final long announcementId) {
        return handle.createQuery("""
                        SELECT id, announcement, language, channel, message_id, revision, request, approval_key,
                               actor_kind, actor_id, acknowledged_edit, state, holder, error, discord_edited_at,
                               created, claimed, settled, next_check
                        FROM announcement_edit
                        WHERE announcement = :announcement AND state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED')
                        ORDER BY id FOR UPDATE""")
                .bind("announcement", announcementId)
                .map((rs, _) -> mapEditRow(rs))
                .list();
    }

    private static Map<String, AnnouncementEdit.Edit> latestByLanguage(final List<AnnouncementEdit.Edit> rows) {
        final Map<String, AnnouncementEdit.Edit> latest = new LinkedHashMap<>();
        for (final AnnouncementEdit.Edit row : rows) {
            latest.put(row.language(), row);
        }
        return latest;
    }

    private static AnnouncementEdit.Edit mapEditRow(final ResultSet rs) throws SQLException {
        final @Nullable String errorName = rs.getString("error");
        return new AnnouncementEdit.Edit(
                rs.getLong("id"),
                rs.getLong("announcement"),
                rs.getString("language"),
                rs.getString("channel"),
                rs.getString("message_id"),
                rs.getLong("revision"),
                rs.getObject("request", Long.class),
                rs.getString("approval_key"),
                Actor.of(rs.getString("actor_kind"), rs.getString("actor_id")),
                rs.getObject("acknowledged_edit", Long.class),
                AnnouncementEdit.State.valueOf(rs.getString("state")),
                rs.getObject("holder", UUID.class),
                errorName == null ? null : BotRequest.DeliveryError.valueOf(errorName),
                instantOf(rs.getTimestamp("discord_edited_at")),
                rs.getTimestamp("created").toInstant(),
                instantOf(rs.getTimestamp("claimed")),
                instantOf(rs.getTimestamp("settled")),
                instantOf(rs.getTimestamp("next_check")));
    }

    private static AnnouncementEdit.SubmitResult rejected(
            final AnnouncementEdit.SubmitResult.Status status,
            final @Nullable Instant changed,
            final List<AnnouncementEdit.ExpectedTarget> currentTargets,
            final List<AnnouncementEdit.UnresolvedEdit> unresolved) {
        return new AnnouncementEdit.SubmitResult(status, Map.of(), null, changed, currentTargets, unresolved);
    }

    private record SettledEdit(long id, long announcement, String language, String reason) {}
}
