package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.AnnouncementDetail;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.Journal;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** Bot-side and shared persistence for {@code announcement_post} and {@code announcement_post_attempt}. */
public final class AnnouncementPosts {

    private final Jdbi jdbi;

    private AnnouncementPosts(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    public static AnnouncementPosts using(final DataSource dataSource) {
        return new AnnouncementPosts(dataSource);
    }

    /** Returns one post with all its attempts, or empty if absent. */
    public Optional<AnnouncementPost.Post> find(final long postId) {
        return jdbi.withHandle(handle -> find(handle, postId));
    }

    /** Returns the post and its frozen target JSON payload for delivery. */
    public Optional<AnnouncementPost.DeliveryPayload> readForDelivery(final long postId) {
        return jdbi.withHandle(handle -> find(handle, postId).map(post -> {
            final @Nullable String payload = post.revision() == null
                    ? null
                    : handle.createQuery("""
                                    SELECT payload::text FROM announcement_delivery_target
                                    WHERE revision = :revision AND language = :language""")
                            .bind("revision", post.revision())
                            .bind("language", post.language())
                            .mapTo(String.class)
                            .findOne()
                            .orElse(null);
            return new AnnouncementPost.DeliveryPayload(post, payload);
        }));
    }

    /**
     * Runs startup holder takeover before {@code Inbox.takeOver}.
     * Open attempts of dead holders become orphaned, their posts unsettled, and legacy inbox rows are classified.
     */
    public AnnouncementPost.TakeOver takeOverHolder(final UUID holder) {
        Objects.requireNonNull(holder, "holder");
        return jdbi.inTransaction(handle -> {
            final List<Long> affectedPosts = handle.createQuery("""
                            UPDATE announcement_post_attempt
                            SET result = 'ORPHANED', finished = now(), error = 'REQUEST_INTERRUPTED'
                            WHERE finished IS NULL AND holder <> :holder
                            RETURNING post""")
                    .bind("holder", holder)
                    .mapTo(Long.class)
                    .list();
            int unsettled = 0;
            if (!affectedPosts.isEmpty()) {
                unsettled += handle.createUpdate("""
                                UPDATE announcement_post
                                SET state = 'UNSETTLED', reason = 'REQUEST_INTERRUPTED',
                                    next_check = now() + interval '10 minutes'
                                WHERE id = ANY(:posts) AND state = 'IN_FLIGHT'""")
                        .bindArray("posts", Long.class, affectedPosts)
                        .execute();
            }
            unsettled += handle.createUpdate("""
                            UPDATE announcement_post p
                            SET state = 'UNSETTLED', reason = 'REQUEST_INTERRUPTED', next_check = now()
                            WHERE p.state = 'IN_FLIGHT'
                              AND NOT EXISTS (SELECT 1 FROM announcement_post_attempt a
                                              WHERE a.post = p.id AND a.finished IS NULL)""").execute();
            final int legacyUnsettled = classifyLegacyRunning(handle);
            final int legacyCancelled = cancelLegacyPending(handle);
            if (!affectedPosts.isEmpty() || unsettled > 0 || legacyUnsettled > 0 || legacyCancelled > 0) {
                notifyChange(handle);
            }
            return new AnnouncementPost.TakeOver(affectedPosts.size(), unsettled, legacyUnsettled, legacyCancelled);
        });
    }

    /** Settles every {@code PENDING} post whose inbox request ended without any attempt. */
    public int settleRequests() {
        return jdbi.inTransaction(handle -> settleRequestsWithin(handle, null));
    }

    /** Settles {@code PENDING} posts without attempts whose inbox request already ended or expired. */
    static int settleRequestsWithin(final Handle handle, final @Nullable Long announcementId) {
        final List<SettledPost> settled = handle.createQuery("""
                        WITH candidates AS (
                            SELECT p.id, p.announcement, p.language,
                                   CASE WHEN i.status = 'CANCELLED' THEN 'REQUEST_CANCELLED'
                                        WHEN i.status = 'EXPIRED'
                                             OR (i.status = 'PENDING' AND i.expires IS NOT NULL AND i.expires <= now())
                                            THEN 'REQUEST_EXPIRED'
                                        ELSE 'REQUEST_INTERRUPTED' END AS reason
                            FROM announcement_post p
                            LEFT JOIN bot_inbox i ON i.id = p.request
                            WHERE p.state = 'PENDING'
                              AND (CAST(:announcement AS bigint) IS NULL OR p.announcement = :announcement)
                              AND NOT EXISTS (
                                  SELECT 1 FROM announcement_post_attempt a
                                  WHERE a.post = p.id
                                    AND (a.request = p.request OR a.finished IS NULL))
                              AND (i.id IS NULL
                                   OR i.status IN ('EXPIRED', 'CANCELLED', 'REFUSED', 'FAILED')
                                   OR (i.status = 'PENDING' AND i.expires IS NOT NULL AND i.expires <= now()))
                        ),
                        updated AS (
                            UPDATE announcement_post p
                            SET state = 'ABSENT', reason = c.reason, settled = now(),
                                next_check = CASE WHEN p.watch_until IS NOT NULL THEN now() + interval '5 minutes'
                                                  ELSE NULL END
                            FROM candidates c
                            WHERE p.id = c.id AND p.state = 'PENDING'
                            RETURNING p.id, p.announcement, p.language, p.reason
                        )
                        SELECT id, announcement, language, reason FROM updated""")
                .bind("announcement", announcementId)
                .map((rows, _) -> new SettledPost(
                        rows.getLong("id"),
                        rows.getLong("announcement"),
                        rows.getString("language"),
                        rows.getString("reason")))
                .list();
        for (final SettledPost row : settled) {
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = :reason
                            WHERE announcement = :announcement AND language = :language AND posted IS NULL""")
                    .bind("reason", row.reason())
                    .bind("announcement", row.announcement())
                    .bind("language", row.language())
                    .execute();
        }
        if (!settled.isEmpty()) {
            notifyChange(handle);
        }
        return settled.size();
    }

    /** Marks a {@code PENDING} post {@code ABSENT} before any Discord I/O, fenced on {@code requestId}. */
    public boolean refuseWithoutIo(final long postId, final long requestId, final BotRequest.DeliveryError reason) {
        Objects.requireNonNull(reason, "reason");
        return jdbi.inTransaction(handle -> {
            final Optional<PostTarget> target = lockPostInOrder(handle, postId);
            if (target.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'ABSENT', reason = :reason, settled = now(),
                                next_check = CASE WHEN watch_until IS NOT NULL THEN now() + interval '5 minutes'
                                                  ELSE NULL END
                            WHERE id = :postId AND state = 'PENDING' AND request = :requestId""")
                    .bind("reason", reason.name())
                    .bind("postId", postId)
                    .bind("requestId", requestId)
                    .execute();
            if (updated == 0) {
                return false;
            }
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = :reason
                            WHERE announcement = :announcement AND language = :language AND posted IS NULL""")
                    .bind("reason", reason.name())
                    .bind("announcement", target.get().announcement())
                    .bind("language", target.get().language())
                    .execute();
            notifyChange(handle);
            return true;
        });
    }

    /** Claims a {@code PENDING} post for {@code holder}, records the attempt and moves the post {@code IN_FLIGHT}. */
    public Optional<Long> claimAttempt(
            final long postId, final long requestId, final UUID holder, final String historyFloor) {
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(historyFloor, "historyFloor");
        return jdbi.inTransaction(handle -> {
            if (lockPostInOrder(handle, postId).isEmpty()) {
                return Optional.empty();
            }
            final int claimed = handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'IN_FLIGHT', reason = NULL, next_check = NULL
                            WHERE id = :postId AND state = 'PENDING' AND request = :requestId""")
                    .bind("postId", postId)
                    .bind("requestId", requestId)
                    .execute();
            if (claimed == 0) {
                return Optional.empty();
            }
            final long attemptId = handle.createQuery("""
                            INSERT INTO announcement_post_attempt (post, request, holder, history_floor, started)
                            VALUES (:postId, :requestId, :holder, :floor, now())
                            RETURNING id""")
                    .bind("postId", postId)
                    .bind("requestId", requestId)
                    .bind("holder", holder)
                    .bind("floor", historyFloor)
                    .mapTo(Long.class)
                    .one();
            notifyChange(handle);
            return Optional.of(attemptId);
        });
    }

    /** Records a confirmed Discord message id for {@code attemptId}, never discarding a proven post. */
    public boolean completePosted(final long postId, final long attemptId, final String messageId) {
        Objects.requireNonNull(messageId, "messageId");
        return jdbi.inTransaction(handle -> {
            final Optional<PostTarget> target = lockPostInOrder(handle, postId);
            if (target.isEmpty()) {
                return false;
            }
            handle.createUpdate("""
                            UPDATE announcement_post_attempt
                            SET finished = now(), result = 'POSTED', message_id = :messageId, error = NULL
                            WHERE id = :attemptId AND finished IS NULL""")
                    .bind("messageId", messageId)
                    .bind("attemptId", attemptId)
                    .execute();
            final @Nullable String existing = handle.createQuery("""
                            SELECT discord_message_id FROM announcement_channel
                            WHERE announcement = :announcement AND language = :language FOR UPDATE""")
                    .bind("announcement", target.get().announcement())
                    .bind("language", target.get().language())
                    .mapTo(String.class)
                    .findOne()
                    .orElse(null);
            if (existing == null || existing.equals(messageId)) {
                adoptPosted(handle, target.get(), messageId, false, false);
            } else {
                handle.createUpdate("""
                                UPDATE announcement_post
                                SET state = 'ABSENT', settled = coalesce(settled, now()),
                                    watch_until = now() + interval '24 hours', next_check = now()
                                WHERE id = :postId""").bind("postId", postId).execute();
            }
            notifyChange(handle);
            return true;
        });
    }

    /** Records an HTTP 4xx refusal fenced on {@code attemptId}, opening a 24-hour watch for JDA retries. */
    public boolean completeRefused(final long postId, final long attemptId, final BotRequest.DeliveryError error) {
        Objects.requireNonNull(error, "error");
        return jdbi.inTransaction(handle -> {
            final Optional<PostTarget> target = lockPostInOrder(handle, postId);
            if (target.isEmpty()) {
                return false;
            }
            final int attemptUpdated = handle.createUpdate("""
                            UPDATE announcement_post_attempt
                            SET finished = now(), result = 'REFUSED', error = :error
                            WHERE id = :attemptId AND finished IS NULL""")
                    .bind("error", error.name())
                    .bind("attemptId", attemptId)
                    .execute();
            if (attemptUpdated == 0) {
                return false;
            }
            final int postUpdated = handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'ABSENT', reason = :error, settled = now(),
                                watch_until = now() + interval '24 hours',
                                next_check = now() + interval '5 minutes'
                            WHERE id = :postId AND state = 'IN_FLIGHT'""")
                    .bind("error", error.name())
                    .bind("postId", postId)
                    .execute();
            if (postUpdated == 0) {
                return false;
            }
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = :error
                            WHERE announcement = :announcement AND language = :language AND posted IS NULL""")
                    .bind("error", error.name())
                    .bind("announcement", target.get().announcement())
                    .bind("language", target.get().language())
                    .execute();
            notifyChange(handle);
            return true;
        });
    }

    /** Records an ambiguous failure fenced on {@code attemptId}, leaving the post {@code UNSETTLED} for scanning. */
    public boolean completeAmbiguous(final long postId, final long attemptId, final BotRequest.DeliveryError error) {
        Objects.requireNonNull(error, "error");
        return jdbi.inTransaction(handle -> {
            if (lockPostInOrder(handle, postId).isEmpty()) {
                return false;
            }
            final int attemptUpdated = handle.createUpdate("""
                            UPDATE announcement_post_attempt
                            SET finished = now(), result = 'AMBIGUOUS', error = :error
                            WHERE id = :attemptId AND finished IS NULL""")
                    .bind("error", error.name())
                    .bind("attemptId", attemptId)
                    .execute();
            if (attemptUpdated == 0) {
                return false;
            }
            final int postUpdated = handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'UNSETTLED', reason = :error, next_check = now()
                            WHERE id = :postId AND state = 'IN_FLIGHT'""")
                    .bind("error", error.name())
                    .bind("postId", postId)
                    .execute();
            if (postUpdated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    /** Channel and Discord message id currently linked on {@code announcement_channel}. */
    public record LinkedMessage(String channel, String messageId) {
        public LinkedMessage {
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(messageId, "messageId");
        }
    }

    /** Moves stale {@code IN_FLIGHT} posts past the call deadline to {@code UNSETTLED} for live recovery. */
    public int recoverStaleInFlight(final Instant startedBefore) {
        Objects.requireNonNull(startedBefore, "startedBefore");
        return jdbi.inTransaction(handle -> {
            final List<RecoveredAttempt> attempts = handle.createQuery("""
                            UPDATE announcement_post_attempt
                            SET result = 'AMBIGUOUS', finished = now(), error = 'TIMED_OUT'
                            WHERE finished IS NULL AND started <= :before
                            RETURNING post, request""")
                    .bind("before", Timestamp.from(startedBefore))
                    .map((rs, _) -> new RecoveredAttempt(rs.getLong("post"), rs.getObject("request", Long.class)))
                    .list();
            int unsettled = settleRecoveredAttempts(handle, attempts);
            unsettled += handle.createUpdate("""
                            UPDATE announcement_post p
                            SET state = 'UNSETTLED', reason = 'REQUEST_INTERRUPTED', next_check = now()
                            WHERE p.state = 'IN_FLIGHT'
                              AND p.created <= :before
                              AND NOT EXISTS (SELECT 1 FROM announcement_post_attempt a
                                              WHERE a.post = p.id AND a.finished IS NULL)""")
                    .bind("before", Timestamp.from(startedBefore))
                    .execute();
            if (!attempts.isEmpty() || unsettled > 0) {
                notifyChange(handle);
            }
            return unsettled;
        });
    }

    private static int settleRecoveredAttempts(final Handle handle, final List<RecoveredAttempt> attempts) {
        if (attempts.isEmpty()) {
            return 0;
        }
        final List<Long> postIds =
                attempts.stream().map(RecoveredAttempt::post).distinct().toList();
        final int unsettled =
                handle.createUpdate("""
                        UPDATE announcement_post
                        SET state = 'UNSETTLED', reason = 'TIMED_OUT', next_check = now()
                        WHERE id = ANY(:posts) AND state = 'IN_FLIGHT'""").bindArray("posts", Long.class, postIds).execute();
        final List<Long> requestIds = attempts.stream()
                .map(RecoveredAttempt::request)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (!requestIds.isEmpty()) {
            handle.createUpdate("""
                            UPDATE bot_inbox
                            SET status = 'DONE', finished = now()
                            WHERE id = ANY(:requests) AND status = 'RUNNING'""")
                    .bindArray("requests", Long.class, requestIds)
                    .execute();
        }
        return unsettled;
    }

    /** Returns every non-legacy unsettled or watched post whose next check is due. */
    public List<AnnouncementPost.Post> dueForReconcile() {
        return jdbi.withHandle(handle -> {
            final List<Long> ids = handle.createQuery("""
                            SELECT id FROM announcement_post
                            WHERE NOT legacy
                              AND ((state = 'UNSETTLED' AND (next_check IS NULL OR next_check <= now()))
                                OR (state IN ('ABSENT', 'POSTED') AND watch_until IS NOT NULL
                                    AND (next_check IS NULL OR next_check <= now())))
                            ORDER BY coalesce(next_check, created), id""").mapTo(Long.class).list();
            if (ids.isEmpty()) {
                return List.of();
            }
            return readPosts(handle, "p.id = ANY(:ids)", query -> query.bindArray("ids", Long.class, ids));
        });
    }

    /** Returns the channel and Discord message id currently recorded on {@code announcement_channel}, if posted. */
    public Optional<LinkedMessage> currentLinkedMessage(final long announcementId, final String language) {
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT channel, discord_message_id FROM announcement_channel
                        WHERE announcement = :announcement AND language = :language
                          AND discord_message_id IS NOT NULL""")
                .bind("announcement", announcementId)
                .bind("language", language)
                .map((rs, _) -> new LinkedMessage(rs.getString("channel"), rs.getString("discord_message_id")))
                .findOne());
    }

    /** Records a proven marker match from reconciliation, refusing adoption if another message is already linked. */
    public boolean reconcilePosted(final long postId, final String messageId, final boolean keepWatch) {
        return reconcilePosted(postId, messageId, keepWatch, null);
    }

    /**
     * Records a proven marker match under lock, optionally replacing a linked message proven missing on Discord.
     * Returns false when another message is already linked and does not match {@code replaceMissingMessageId}.
     */
    public boolean reconcilePosted(
            final long postId,
            final String messageId,
            final boolean keepWatch,
            final @Nullable String replaceMissingMessageId) {
        Objects.requireNonNull(messageId, "messageId");
        return jdbi.inTransaction(handle -> {
            final Optional<PostTarget> target = lockPostInOrder(handle, postId);
            if (target.isEmpty()) {
                return false;
            }
            final @Nullable String existing = handle.createQuery("""
                            SELECT discord_message_id FROM announcement_channel
                            WHERE announcement = :announcement AND language = :language FOR UPDATE""")
                    .bind("announcement", target.get().announcement())
                    .bind("language", target.get().language())
                    .mapTo(String.class)
                    .findOne()
                    .orElse(null);
            final boolean replacingMissing =
                    replaceMissingMessageId != null && replaceMissingMessageId.equals(existing);
            if (existing != null && !existing.equals(messageId) && !replacingMissing) {
                return false;
            }
            adoptPosted(handle, target.get(), messageId, keepWatch, replacingMissing);
            notifyChange(handle);
            return true;
        });
    }

    /** Settles an {@code UNSETTLED} post as {@code ABSENT} after quiet period or deleted channel proof. */
    public boolean reconcileAbsent(final long postId, final BotRequest.DeliveryError reason, final boolean watch24h) {
        Objects.requireNonNull(reason, "reason");
        return jdbi.inTransaction(handle -> {
            final Optional<PostTarget> target = lockPostInOrder(handle, postId);
            if (target.isEmpty()) {
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'ABSENT', reason = :reason, settled = now(),
                                watch_until = CASE WHEN :watch THEN now() + interval '24 hours' ELSE NULL END,
                                next_check = CASE WHEN :watch THEN now() + interval '5 minutes' ELSE NULL END
                            WHERE id = :postId AND state = 'UNSETTLED'""")
                    .bind("reason", reason.name())
                    .bind("watch", watch24h)
                    .bind("postId", postId)
                    .execute();
            if (updated == 0) {
                return false;
            }
            handle.createUpdate("""
                            UPDATE announcement_channel
                            SET last_error = :reason
                            WHERE announcement = :announcement AND language = :language AND posted IS NULL""")
                    .bind("reason", reason.name())
                    .bind("announcement", target.get().announcement())
                    .bind("language", target.get().language())
                    .execute();
            notifyChange(handle);
            return true;
        });
    }

    /** Defers the next reconciliation scan of an {@code UNSETTLED} post with optional updated blocker reason. */
    public void deferCheck(
            final long postId, final BotRequest.@Nullable DeliveryError reason, final Instant nextCheck) {
        Objects.requireNonNull(nextCheck, "nextCheck");
        jdbi.useTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE announcement_post
                            SET reason = coalesce(:reason, reason), next_check = :nextCheck
                            WHERE id = :postId AND state = 'UNSETTLED'""")
                    .bind("reason", reason == null ? null : reason.name())
                    .bind("nextCheck", Timestamp.from(nextCheck))
                    .bind("postId", postId)
                    .execute();
            if (updated > 0 && reason != null) {
                notifyChange(handle);
            }
        });
    }

    /** Advances or closes the 24-hour stray watch on a settled post. */
    public void advanceWatch(final long postId, final @Nullable Instant nextCheck, final boolean expire) {
        jdbi.useTransaction(handle -> {
            if (expire) {
                handle.createUpdate("""
                                UPDATE announcement_post
                                SET watch_until = NULL, next_check = NULL
                                WHERE id = :postId AND state IN ('ABSENT', 'POSTED')""").bind("postId", postId).execute();
            } else {
                handle.createUpdate("""
                                UPDATE announcement_post
                                SET next_check = :nextCheck
                                WHERE id = :postId AND state IN ('ABSENT', 'POSTED')""")
                        .bind("nextCheck", Timestamp.from(Objects.requireNonNull(nextCheck, "nextCheck")))
                        .bind("postId", postId)
                        .execute();
            }
        });
    }

    /** Writes a journal entry when reconciliation deletes a duplicate announcement message on Discord. */
    public void recordStrayDeleted(
            final long announcementId,
            final String channelId,
            final @Nullable String channelName,
            final String messageId) {
        jdbi.useTransaction(handle -> {
            final String title = handle.createQuery("SELECT document::text FROM announcement WHERE id = :id")
                    .bind("id", announcementId)
                    .mapTo(String.class)
                    .findOne()
                    .map(json -> AnnouncementDetail.titleOf(eu.nordtal.season.messages.document.Document.decode(json)))
                    .orElse(AnnouncementDetail.UNTITLED);
            Journal.write(
                    handle,
                    AuditLine.of(
                            JournalAction.DELETE_STRAY_ANNOUNCEMENT,
                            Actor.BOT,
                            new AnnouncementDetail.StrayDeleted(
                                    announcementId, title, channelId, channelName, messageId)));
            notifyChange(handle);
        });
    }

    /** Reads every post and its attempts grouped by announcement id, or for one announcement when non-null. */
    static Map<Long, List<AnnouncementPost.Post>> byAnnouncement(
            final Handle handle, final @Nullable Long announcementId) {
        final List<AnnouncementPost.Post> posts = readPosts(
                handle,
                "CAST(:announcement AS bigint) IS NULL OR p.announcement = :announcement",
                query -> query.bind("announcement", announcementId));
        final Map<Long, List<AnnouncementPost.Post>> grouped = new LinkedHashMap<>();
        for (final AnnouncementPost.Post post : posts) {
            grouped.computeIfAbsent(post.announcement(), _ -> new ArrayList<>()).add(post);
        }
        return grouped;
    }

    static Optional<AnnouncementPost.Post> find(final Handle handle, final long postId) {
        final List<AnnouncementPost.Post> found = readPosts(handle, "p.id = :id", query -> query.bind("id", postId));
        return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
    }

    private static void adoptPosted(
            final Handle handle,
            final PostTarget target,
            final String messageId,
            final boolean keepWatch,
            final boolean replaceLink) {
        handle.createUpdate("""
                        UPDATE announcement_post
                        SET state = 'POSTED', message_id = :messageId, reason = NULL,
                            settled = coalesce(settled, now()),
                            watch_until = CASE WHEN :keepWatch THEN coalesce(watch_until, now() + interval '24 hours')
                                               ELSE watch_until END,
                            next_check = CASE WHEN :keepWatch THEN now() + interval '5 minutes' ELSE NULL END
                        WHERE id = :postId""")
                .bind("messageId", messageId)
                .bind("keepWatch", keepWatch)
                .bind("postId", target.postId())
                .execute();
        handle.createUpdate("""
                        INSERT INTO announcement_channel (announcement, language, channel, posted, discord_message_id,
                            last_error, observed_state, observed_revision, observed_at, observed_started_at)
                        VALUES (:announcement, :language, :channel, now(), :messageId, NULL, 'PRESENT', :revision, now(), now())
                        ON CONFLICT (announcement, language) DO UPDATE
                        SET channel = CASE WHEN :replace OR announcement_channel.discord_message_id IS NULL
                                           THEN EXCLUDED.channel ELSE announcement_channel.channel END,
                            posted = coalesce(announcement_channel.posted, EXCLUDED.posted),
                            discord_message_id = CASE WHEN :replace THEN EXCLUDED.discord_message_id
                                                      ELSE coalesce(announcement_channel.discord_message_id, EXCLUDED.discord_message_id) END,
                            observed_state = CASE WHEN :replace THEN EXCLUDED.observed_state ELSE coalesce(announcement_channel.observed_state, EXCLUDED.observed_state) END,
                            observed_revision = CASE WHEN :replace THEN EXCLUDED.observed_revision ELSE coalesce(announcement_channel.observed_revision, EXCLUDED.observed_revision) END,
                            observed_at = CASE WHEN :replace THEN EXCLUDED.observed_at ELSE coalesce(announcement_channel.observed_at, EXCLUDED.observed_at) END,
                            observed_started_at = CASE WHEN :replace THEN EXCLUDED.observed_started_at ELSE coalesce(announcement_channel.observed_started_at, EXCLUDED.observed_started_at) END,
                            observed_discord_edited_at = CASE WHEN :replace THEN NULL ELSE announcement_channel.observed_discord_edited_at END,
                            last_error = NULL""")
                .bind("announcement", target.announcement())
                .bind("language", target.language())
                .bind("channel", target.channel())
                .bind("messageId", messageId)
                .bind("revision", target.revision())
                .bind("replace", replaceLink)
                .execute();
        handle.createUpdate("UPDATE announcement SET sent = coalesce(sent, now()) WHERE id = :announcement")
                .bind("announcement", target.announcement())
                .execute();
    }

    private static int classifyLegacyRunning(final Handle handle) {
        return handle.createUpdate("""
                        INSERT INTO announcement_post (announcement, language, channel, request, state, reason, legacy)
                        SELECT DISTINCT ON (p.announcement, t.language)
                               p.announcement, t.language, t.channel, i.id, 'UNSETTLED', 'LEGACY_UNVERIFIABLE', true
                        FROM bot_inbox i
                        JOIN bot_post_announcement p ON p.request = i.id
                        JOIN bot_post_announcement_target t ON t.request = p.request
                        JOIN announcement_channel c ON c.announcement = p.announcement AND c.language = t.language
                        WHERE i.kind = 'POST_ANNOUNCEMENT'
                          AND i.status = 'RUNNING'
                          AND t.posted IS NULL
                          AND c.posted IS NULL
                          AND NOT EXISTS (
                              SELECT 1 FROM announcement_post existing
                              WHERE existing.announcement = p.announcement
                                AND existing.language = t.language
                                AND existing.state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED'))
                        ORDER BY p.announcement, t.language, i.id DESC""").execute();
    }

    private static int cancelLegacyPending(final Handle handle) {
        return handle.createUpdate("""
                        UPDATE bot_inbox
                        SET status = 'CANCELLED', finished = now()
                        WHERE kind = 'POST_ANNOUNCEMENT' AND status = 'PENDING'""").execute();
    }

    /** Takes the announcement lock before the post lock, following the shared lock order. */
    private static Optional<PostTarget> lockPostInOrder(final Handle handle, final long postId) {
        final Optional<Long> announcementId = handle.createQuery(
                        "SELECT announcement FROM announcement_post WHERE id = :postId")
                .bind("postId", postId)
                .mapTo(Long.class)
                .findOne();
        if (announcementId.isEmpty()) {
            return Optional.empty();
        }
        handle.createQuery("SELECT id FROM announcement WHERE id = :id FOR UPDATE")
                .bind("id", announcementId.get())
                .mapTo(Long.class)
                .findOne();
        return handle.createQuery("""
                        SELECT id, announcement, language, channel, revision
                        FROM announcement_post WHERE id = :postId FOR UPDATE""")
                .bind("postId", postId)
                .map((rows, _) -> new PostTarget(
                        rows.getLong("id"),
                        rows.getLong("announcement"),
                        rows.getString("language"),
                        rows.getString("channel"),
                        rows.getObject("revision", Long.class)))
                .findOne();
    }

    private static List<AnnouncementPost.Post> readPosts(
            final Handle handle,
            final String where,
            final java.util.function.Consumer<org.jdbi.v3.core.statement.Query> binder) {
        final var query = handle.createQuery("""
                        SELECT p.id, p.announcement, p.language, p.channel, p.revision, p.request, p.state,
                               p.reason, p.message_id, p.next_check, p.watch_until, p.created, p.settled, p.legacy
                        FROM announcement_post p
                        WHERE\s""" + where + " ORDER BY p.announcement, p.id");
        binder.accept(query);
        final List<AnnouncementPost.Post> rows =
                query.map((rs, _) -> mapPostRow(rs)).list();
        if (rows.isEmpty()) {
            return List.of();
        }
        final List<Long> postIds = rows.stream().map(AnnouncementPost.Post::id).toList();
        final Map<Long, List<AnnouncementPost.Attempt>> attempts = readAttempts(handle, postIds);
        return rows.stream()
                .map(row -> new AnnouncementPost.Post(
                        row.id(),
                        row.announcement(),
                        row.language(),
                        row.channel(),
                        row.revision(),
                        row.request(),
                        row.state(),
                        row.reason(),
                        row.messageId(),
                        row.nextCheck(),
                        row.watchUntil(),
                        row.created(),
                        row.settled(),
                        row.legacy(),
                        attempts.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private static Map<Long, List<AnnouncementPost.Attempt>> readAttempts(
            final Handle handle, final List<Long> postIds) {
        final Map<Long, List<AnnouncementPost.Attempt>> byPost = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT id, post, request, holder, history_floor, started, finished, result, error, message_id
                        FROM announcement_post_attempt
                        WHERE post = ANY(:posts)
                        ORDER BY post, id""")
                .bindArray("posts", Long.class, postIds)
                .map((rs, _) -> {
                    final @Nullable String resultName = rs.getString("result");
                    final @Nullable String errorName = rs.getString("error");
                    final @Nullable Timestamp finished = rs.getTimestamp("finished");
                    return new AnnouncementPost.Attempt(
                            rs.getLong("id"),
                            rs.getLong("post"),
                            rs.getObject("request", Long.class),
                            Objects.requireNonNull(rs.getObject("holder", UUID.class), "holder"),
                            rs.getString("history_floor"),
                            rs.getTimestamp("started").toInstant(),
                            finished == null ? null : finished.toInstant(),
                            resultName == null ? null : AnnouncementPost.AttemptResult.valueOf(resultName),
                            errorName == null ? null : BotRequest.DeliveryError.valueOf(errorName),
                            rs.getString("message_id"));
                })
                .forEach(attempt -> byPost.computeIfAbsent(attempt.post(), _ -> new ArrayList<>())
                        .add(attempt));
        return byPost;
    }

    private static AnnouncementPost.Post mapPostRow(final ResultSet rs) throws SQLException {
        final @Nullable String reasonName = rs.getString("reason");
        final @Nullable Timestamp nextCheck = rs.getTimestamp("next_check");
        final @Nullable Timestamp watchUntil = rs.getTimestamp("watch_until");
        final @Nullable Timestamp settled = rs.getTimestamp("settled");
        return new AnnouncementPost.Post(
                rs.getLong("id"),
                rs.getLong("announcement"),
                rs.getString("language"),
                rs.getString("channel"),
                rs.getObject("revision", Long.class),
                rs.getObject("request", Long.class),
                AnnouncementPost.State.valueOf(rs.getString("state")),
                reasonName == null ? null : BotRequest.DeliveryError.valueOf(reasonName),
                rs.getString("message_id"),
                nextCheck == null ? null : nextCheck.toInstant(),
                watchUntil == null ? null : watchUntil.toInstant(),
                rs.getTimestamp("created").toInstant(),
                settled == null ? null : settled.toInstant(),
                rs.getBoolean("legacy"),
                List.of());
    }

    private static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }

    private record PostTarget(
            long postId,
            long announcement,
            String language,
            String channel,
            @Nullable Long revision) {}

    private record RecoveredAttempt(long post, @Nullable Long request) {}

    private record SettledPost(long id, long announcement, String language, String reason) {}
}
