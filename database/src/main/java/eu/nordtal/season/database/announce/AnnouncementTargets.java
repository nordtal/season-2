package eu.nordtal.season.database.announce;

import eu.nordtal.season.database.inbox.BotRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Reads the targets of announcements with how far each got on Discord from posts and inbox rows. */
final class AnnouncementTargets {

    private AnnouncementTargets() {}

    private static final String READ_SQL = """
            SELECT c.announcement, c.language, c.channel, c.posted, c.discord_message_id, c.edited_at,
                   c.last_error, a.sent,
                   c.approved_edit_revision, c.observed_state, c.observed_revision, c.observed_at,
                   c.observed_discord_edited_at, c.readback_requested_at,
                   p.id AS post_id, p.state AS post_state, p.reason AS post_reason,
                   p.channel AS post_channel, p.message_id AS post_message_id,
                   p.next_check AS post_next_check,
                   pi.status AS post_req_status, pi.expires AS post_req_expires,
                   (pi.expires IS NOT NULL AND pi.expires <= now()) AS post_req_overdue,
                   leg.status AS legacy_status, leg.expires AS legacy_expires,
                   ue.id AS edit_id, ue.state AS edit_state, ue.revision AS edit_revision,
                   ue.req_status AS edit_req_status, ue.req_expires AS edit_req_expires,
                   ue.req_overdue AS edit_req_overdue,
                   ed.status AS legacy_edit_status, ed.expires AS legacy_edit_expires
            FROM announcement_channel c
            JOIN announcement a ON a.id = c.announcement
            LEFT JOIN LATERAL (
                SELECT id, state, reason, channel, message_id, next_check, request
                FROM announcement_post
                WHERE announcement = c.announcement AND language = c.language
                ORDER BY id DESC
                LIMIT 1
            ) p ON true
            LEFT JOIN bot_inbox pi ON pi.id = p.request
            LEFT JOIN LATERAL (
                SELECT i.status, i.expires
                FROM bot_post_announcement bp
                JOIN bot_post_announcement_target bt ON bt.request = bp.request
                JOIN bot_inbox i ON i.id = bp.request
                WHERE bp.announcement = c.announcement AND bt.language = c.language
                  AND (i.status = 'RUNNING'
                       OR (i.status = 'PENDING' AND (i.expires IS NULL OR i.expires > now())))
                ORDER BY i.id DESC
                LIMIT 1
            ) leg ON true
            LEFT JOIN LATERAL (
                SELECT e.id, e.state, e.revision, ei.status AS req_status, ei.expires AS req_expires,
                       (ei.expires IS NOT NULL AND ei.expires <= now()) AS req_overdue
                FROM announcement_edit e
                LEFT JOIN bot_inbox ei ON ei.id = e.request
                WHERE e.announcement = c.announcement AND e.language = c.language
                  AND e.state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED')
                ORDER BY e.id DESC
                LIMIT 1
            ) ue ON true
            LEFT JOIN LATERAL (
                SELECT i.status, i.expires
                FROM bot_edit_announcement be
                JOIN bot_edit_announcement_target bt ON bt.request = be.request
                JOIN bot_inbox i ON i.id = be.request
                WHERE be.announcement = c.announcement AND bt.language = c.language
                  AND be.revision IS NULL
                  AND (i.status = 'RUNNING'
                       OR (i.status = 'PENDING' AND (i.expires IS NULL OR i.expires > now())))
                ORDER BY i.id DESC
                LIMIT 1
            ) ed ON true
            WHERE CAST(:id AS bigint) IS NULL OR c.announcement = :id
            ORDER BY c.announcement, c.language""";

    /**
     * Reads the targets of one announcement, or of all when {@code id} is null, with delivery state and active locks.
     * A pending post whose inbox request already expired or ended reports {@code NOT_POSTED} immediately.
     */
    static Map<Long, List<AnnouncementBook.Target>> read(final Handle handle, final @Nullable Long id) {
        final Map<Long, List<AnnouncementBook.Target>> targets = new LinkedHashMap<>();
        handle.createQuery(READ_SQL)
                .bind("id", id)
                .map((rows, _) -> mapRow(readRaw(rows)))
                .forEach(row -> targets.computeIfAbsent(row.announcement(), _ -> new ArrayList<>())
                        .add(row.target()));
        return targets;
    }

    private static Raw readRaw(final ResultSet rows) throws SQLException {
        final @Nullable Long editId = rows.getObject("edit_id", Long.class);
        final @Nullable String editStateName = rows.getString("edit_state");
        final @Nullable String editReqStatus = rows.getString("edit_req_status");
        final boolean editReqOverdue = rows.getBoolean("edit_req_overdue");
        final boolean typedEditActive = editId != null
                && editStateName != null
                && (!"PENDING".equals(editStateName)
                        || ("PENDING".equals(editReqStatus) && !editReqOverdue)
                        || "RUNNING".equals(editReqStatus));
        final AnnouncementEdit.@Nullable State activeEditState =
                typedEditActive ? AnnouncementEdit.State.valueOf(editStateName) : null;
        final boolean legacyEditing = rows.getString("legacy_edit_status") != null;
        final @Nullable Instant editExpires = typedEditActive && activeEditState == AnnouncementEdit.State.PENDING
                ? instantOf(rows.getTimestamp("edit_req_expires"))
                : (legacyEditing ? instantOf(rows.getTimestamp("legacy_edit_expires")) : null);
        return new Raw(
                rows.getLong("announcement"),
                rows.getString("language"),
                rows.getString("channel"),
                instantOf(rows.getTimestamp("posted")),
                rows.getString("discord_message_id"),
                instantOf(rows.getTimestamp("edited_at")),
                errorOf(rows.getString("last_error")),
                instantOf(rows.getTimestamp("sent")),
                rows.getObject("post_id", Long.class),
                rows.getString("post_state"),
                errorOf(rows.getString("post_reason")),
                rows.getString("post_channel"),
                rows.getString("post_message_id"),
                instantOf(rows.getTimestamp("post_next_check")),
                rows.getString("post_req_status"),
                instantOf(rows.getTimestamp("post_req_expires")),
                rows.getBoolean("post_req_overdue"),
                rows.getString("legacy_status"),
                instantOf(rows.getTimestamp("legacy_expires")),
                typedEditActive || legacyEditing,
                editExpires,
                rows.getObject("approved_edit_revision", Long.class),
                observedStateOf(rows.getString("observed_state"), errorOf(rows.getString("last_error"))),
                rows.getObject("observed_revision", Long.class),
                instantOf(rows.getTimestamp("observed_at")),
                instantOf(rows.getTimestamp("observed_discord_edited_at")),
                rows.getTimestamp("readback_requested_at") != null,
                typedEditActive ? editId : null,
                activeEditState,
                typedEditActive ? rows.getObject("edit_revision", Long.class) : null);
    }

    private static Row mapRow(final Raw raw) {
        if (raw.postedAt() != null || "POSTED".equals(raw.postState())) {
            final @Nullable String messageId =
                    raw.channelMessageId() != null ? raw.channelMessageId() : raw.postMessageId();
            return new Row(
                    raw.announcement(),
                    targetOf(
                            raw,
                            AnnouncementBook.Delivery.POSTED,
                            messageId,
                            raw.channelError(),
                            raw.editing() ? AnnouncementPost.Lock.UPDATING : null,
                            raw.editing() ? raw.editExpires() : null,
                            null,
                            raw.channelError() != null ? raw.channel() : null));
        }
        if (raw.postId() != null && raw.postState() != null) {
            return new Row(raw.announcement(), fromPost(raw, AnnouncementPost.State.valueOf(raw.postState())));
        }
        if (raw.legacyStatus() != null) {
            final AnnouncementPost.Lock lock =
                    "RUNNING".equals(raw.legacyStatus()) ? AnnouncementPost.Lock.POSTING : AnnouncementPost.Lock.QUEUED;
            return new Row(
                    raw.announcement(),
                    targetOf(
                            raw,
                            AnnouncementBook.Delivery.SENDING,
                            null,
                            null,
                            lock,
                            lock == AnnouncementPost.Lock.QUEUED ? raw.legacyExpires() : null,
                            null,
                            null));
        }
        final AnnouncementBook.Delivery delivery =
                raw.sentAt() == null ? AnnouncementBook.Delivery.UNSENT : AnnouncementBook.Delivery.NOT_POSTED;
        return new Row(
                raw.announcement(),
                targetOf(
                        raw,
                        delivery,
                        null,
                        raw.channelError(),
                        null,
                        null,
                        null,
                        raw.channelError() != null ? raw.channel() : null));
    }

    private static AnnouncementBook.Target fromPost(final Raw raw, final AnnouncementPost.State state) {
        return switch (state) {
            case IN_FLIGHT ->
                targetOf(
                        raw,
                        AnnouncementBook.Delivery.SENDING,
                        null,
                        null,
                        AnnouncementPost.Lock.POSTING,
                        null,
                        null,
                        null);
            case UNSETTLED ->
                targetOf(
                        raw,
                        AnnouncementBook.Delivery.SENDING,
                        null,
                        raw.postReason(),
                        AnnouncementPost.isBlocker(raw.postReason())
                                ? AnnouncementPost.Lock.BLOCKED
                                : AnnouncementPost.Lock.CHECKING,
                        null,
                        raw.nextCheck(),
                        raw.postChannel());
            case PENDING -> fromPendingPost(raw);
            case ABSENT ->
                targetOf(
                        raw,
                        AnnouncementBook.Delivery.NOT_POSTED,
                        null,
                        raw.postReason(),
                        null,
                        null,
                        null,
                        raw.postChannel());
            case POSTED ->
                targetOf(
                        raw,
                        AnnouncementBook.Delivery.POSTED,
                        null,
                        null,
                        raw.editing() ? AnnouncementPost.Lock.UPDATING : null,
                        null,
                        null,
                        null);
        };
    }

    private static AnnouncementBook.Target fromPendingPost(final Raw raw) {
        final boolean livePending = "PENDING".equals(raw.postReqStatus()) && !raw.postReqOverdue();
        final boolean liveRunning = "RUNNING".equals(raw.postReqStatus());
        if (livePending || liveRunning) {
            return targetOf(
                    raw,
                    AnnouncementBook.Delivery.SENDING,
                    null,
                    null,
                    liveRunning ? AnnouncementPost.Lock.POSTING : AnnouncementPost.Lock.QUEUED,
                    livePending ? raw.postReqExpires() : null,
                    null,
                    null);
        }
        return targetOf(
                raw,
                AnnouncementBook.Delivery.NOT_POSTED,
                null,
                settledReasonOf(raw.postReqStatus(), raw.postReqOverdue()),
                null,
                null,
                null,
                raw.postChannel());
    }

    private static AnnouncementBook.Target targetOf(
            final Raw raw,
            final AnnouncementBook.Delivery delivery,
            final @Nullable String messageId,
            final BotRequest.@Nullable DeliveryError error,
            final AnnouncementPost.@Nullable Lock lock,
            final @Nullable Instant expires,
            final @Nullable Instant nextCheck,
            final @Nullable String reasonChannel) {
        return new AnnouncementBook.Target(
                raw.language(),
                raw.channel(),
                delivery,
                messageId,
                raw.editedAt(),
                error,
                raw.editing(),
                raw.postId(),
                lock,
                expires,
                nextCheck,
                reasonChannel,
                raw.approvedEditRevision(),
                raw.observedState(),
                raw.observedRevision(),
                raw.observedAt(),
                raw.observedDiscordEditedAt(),
                raw.readbackRequested(),
                raw.unresolvedEditId(),
                raw.unresolvedEditState(),
                raw.unresolvedEditRevision());
    }

    private static AnnouncementEdit.@Nullable ObservedState observedStateOf(
            final @Nullable String value, final BotRequest.@Nullable DeliveryError channelError) {
        if (value != null) {
            return AnnouncementEdit.ObservedState.valueOf(value);
        }
        if (channelError == BotRequest.DeliveryError.MESSAGE_NOT_FOUND) {
            return AnnouncementEdit.ObservedState.DELETED;
        }
        return null;
    }

    private static BotRequest.DeliveryError settledReasonOf(
            final @Nullable String reqStatus, final boolean reqOverdue) {
        if ("CANCELLED".equals(reqStatus)) {
            return BotRequest.DeliveryError.REQUEST_CANCELLED;
        }
        if ("EXPIRED".equals(reqStatus) || ("PENDING".equals(reqStatus) && reqOverdue)) {
            return BotRequest.DeliveryError.REQUEST_EXPIRED;
        }
        return BotRequest.DeliveryError.REQUEST_INTERRUPTED;
    }

    private static BotRequest.@Nullable DeliveryError errorOf(final @Nullable String name) {
        return name == null ? null : BotRequest.DeliveryError.valueOf(name);
    }

    private static @Nullable Instant instantOf(final @Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private record Raw(
            long announcement,
            String language,
            String channel,
            @Nullable Instant postedAt,
            @Nullable String channelMessageId,
            @Nullable Instant editedAt,
            BotRequest.@Nullable DeliveryError channelError,
            @Nullable Instant sentAt,
            @Nullable Long postId,
            @Nullable String postState,
            BotRequest.@Nullable DeliveryError postReason,
            @Nullable String postChannel,
            @Nullable String postMessageId,
            @Nullable Instant nextCheck,
            @Nullable String postReqStatus,
            @Nullable Instant postReqExpires,
            boolean postReqOverdue,
            @Nullable String legacyStatus,
            @Nullable Instant legacyExpires,
            boolean editing,
            @Nullable Instant editExpires,
            @Nullable Long approvedEditRevision,
            AnnouncementEdit.@Nullable ObservedState observedState,
            @Nullable Long observedRevision,
            @Nullable Instant observedAt,
            @Nullable Instant observedDiscordEditedAt,
            boolean readbackRequested,
            @Nullable Long unresolvedEditId,
            AnnouncementEdit.@Nullable State unresolvedEditState,
            @Nullable Long unresolvedEditRevision) {}

    /** One target with the announcement it belongs to. */
    private record Row(long announcement, AnnouncementBook.Target target) {}
}
