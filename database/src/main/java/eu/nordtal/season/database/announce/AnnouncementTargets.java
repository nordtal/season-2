package eu.nordtal.season.database.announce;

import eu.nordtal.season.database.inbox.BotRequest;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Reads the targets of announcements with how far each got on Discord. */
final class AnnouncementTargets {

    private AnnouncementTargets() {}

    /**
     * Reads the targets of one announcement, or of all when {@code id} is null, with how far each got.
     * A language is on its way while a request that posts it is open, and is being edited while a request that edits it
     * is open.
     */
    static Map<Long, List<AnnouncementBook.Target>> read(final Handle handle, final @Nullable Long id) {
        final Map<Long, List<AnnouncementBook.Target>> targets = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT c.announcement, c.language, c.channel, c.discord_message_id, c.edited_at, c.last_error,
                            CASE WHEN a.sent IS NULL THEN 'UNSENT'
                                 WHEN c.posted IS NOT NULL THEN 'POSTED'
                                 WHEN EXISTS (SELECT 1 FROM bot_post_announcement p
                                     JOIN bot_post_announcement_target t ON t.request = p.request
                                     JOIN bot_inbox i ON i.id = p.request
                                     WHERE p.announcement = c.announcement AND t.language = c.language
                                       AND (i.status = 'RUNNING' OR (i.status = 'PENDING'
                                           AND (i.expires IS NULL OR i.expires > now())))) THEN 'SENDING'
                                 ELSE 'NOT_POSTED' END AS delivery,
                            EXISTS (SELECT 1 FROM bot_edit_announcement e
                                JOIN bot_edit_announcement_target t ON t.request = e.request
                                JOIN bot_inbox i ON i.id = e.request
                                WHERE e.announcement = c.announcement AND t.language = c.language
                                  AND (i.status = 'RUNNING' OR (i.status = 'PENDING'
                                      AND (i.expires IS NULL OR i.expires > now())))) AS editing
                        FROM announcement_channel c JOIN announcement a ON a.id = c.announcement
                        WHERE CAST(:id AS bigint) IS NULL OR c.announcement = :id
                        ORDER BY c.announcement, c.language""")
                .bind("id", id)
                .map((rows, context) -> {
                    final @Nullable Timestamp editedAt = rows.getTimestamp("edited_at");
                    final @Nullable String errorName = rows.getString("last_error");
                    return new Row(
                            rows.getLong("announcement"),
                            new AnnouncementBook.Target(
                                    rows.getString("language"),
                                    rows.getString("channel"),
                                    AnnouncementBook.Delivery.valueOf(rows.getString("delivery")),
                                    rows.getString("discord_message_id"),
                                    editedAt == null ? null : editedAt.toInstant(),
                                    errorName == null ? null : BotRequest.DeliveryError.valueOf(errorName),
                                    rows.getBoolean("editing")));
                })
                .forEach(row -> targets.computeIfAbsent(row.announcement(), _ -> new ArrayList<>())
                        .add(row.target()));
        return targets;
    }

    /** One target with the announcement it belongs to. */
    private record Row(long announcement, AnnouncementBook.Target target) {}
}
