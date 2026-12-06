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
import eu.nordtal.season.messages.document.Document;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** Transactional announcement send, channel update, cancellation and consequence-checked removal. */
final class AnnouncementLifecycle {

    private static final String MINIMAL_PAYLOAD = "{\"content\":\"\"}";

    private AnnouncementLifecycle() {}

    /** Saves a new author revision and updates channels of languages without posted or open posts. */
    static Optional<Instant> change(
            final Handle handle,
            final AnnouncementBook.Announcement current,
            final Document document,
            final @Nullable Map<String, String> channels,
            final @Nullable Instant expected) {
        if (current.removed() != null || !matches(current, expected)) {
            return Optional.empty();
        }
        if (channels != null) {
            if (current.scheduledAt() != null || !channelsAllowed(current, channels)) {
                return Optional.empty();
            }
            LayoutImages.requireStored(handle, document);
            applyChannelEdits(handle, current, channels);
        } else {
            LayoutImages.requireStored(handle, document);
        }
        final Instant changed = handle.createQuery("""
                        UPDATE announcement SET document = CAST(:document AS jsonb),
                            changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                        WHERE id = :id AND removed IS NULL
                        RETURNING changed""")
                .bind("document", document.json())
                .bind("id", current.id())
                .mapTo(Timestamp.class)
                .one()
                .toInstant();
        notifyChange(handle);
        return Optional.of(changed);
    }

    /** Returns whether every locked language (posted or open post) keeps its existing channel. */
    static boolean channelsAllowed(
            final AnnouncementBook.Announcement announcement, final Map<String, String> nextChannels) {
        for (final AnnouncementBook.Target target : announcement.targets()) {
            final boolean locked = target.delivery() == AnnouncementBook.Delivery.POSTED
                    || target.delivery() == AnnouncementBook.Delivery.SENDING;
            if (locked && !target.channel().equals(nextChannels.get(target.language()))) {
                return false;
            }
        }
        return true;
    }

    static void applyChannelEdits(
            final Handle handle, final AnnouncementBook.Announcement current, final Map<String, String> nextChannels) {
        final Map<String, AnnouncementBook.Target> existing = new LinkedHashMap<>();
        current.targets().forEach(target -> existing.put(target.language(), target));
        for (final AnnouncementBook.Target target : current.targets()) {
            if (!nextChannels.containsKey(target.language())) {
                handle.createUpdate(
                                "DELETE FROM announcement_channel WHERE announcement = :id AND language = :language")
                        .bind("id", current.id())
                        .bind("language", target.language())
                        .execute();
            }
        }
        for (final Map.Entry<String, String> entry : nextChannels.entrySet()) {
            final AnnouncementBook.@Nullable Target prior = existing.get(entry.getKey());
            if (prior == null) {
                handle.createUpdate("""
                                INSERT INTO announcement_channel (announcement, language, channel)
                                VALUES (:id, :language, :channel)""")
                        .bind("id", current.id())
                        .bind("language", entry.getKey())
                        .bind("channel", entry.getValue())
                        .execute();
            } else if (!prior.channel().equals(entry.getValue())) {
                handle.createUpdate("""
                                UPDATE announcement_channel SET channel = :channel, last_error = NULL
                                WHERE announcement = :id AND language = :language AND posted IS NULL""")
                        .bind("channel", entry.getValue())
                        .bind("id", current.id())
                        .bind("language", entry.getKey())
                        .execute();
            }
        }
    }

    /** Creates or reuses one post per open language and submits one inbox request per language. */
    static Optional<AnnouncementBook.Sent> send(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final boolean scheduled,
            final @Nullable Set<String> requestedLanguages,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        if (current.removed() != null
                || current.targets().isEmpty()
                || !matches(current, expected)
                || (scheduled && current.scheduledAt() == null)) {
            return Optional.empty();
        }
        final List<AnnouncementBook.Target> open = selectOpenTargets(current, requestedLanguages);
        if (open == null || isScheduledSubset(current, requestedLanguages, open)) {
            return Optional.empty();
        }
        if (open.isEmpty()) {
            return Optional.of(new AnnouncementBook.Sent(Map.of()));
        }
        final long revision = resolveRevision(handle, current, open, scheduled, freeze);
        final Map<String, Long> requests = queueOpenTargets(handle, bot, current.id(), open, revision, actor, schedule);
        final @Nullable Long nextRevision =
                open.size() == current.targets().size() || current.deliveryRevision() == null
                        ? Long.valueOf(revision)
                        : current.deliveryRevision();
        handle.createUpdate("""
                        UPDATE announcement
                        SET delivery_revision = :revision,
                            changed = greatest(clock_timestamp(), changed + interval '1 microsecond'),
                            scheduled_at = NULL, scheduled_by_kind = NULL, scheduled_by_id = NULL
                        WHERE id = :id""")
                .bind("revision", nextRevision)
                .bind("id", current.id())
                .execute();
        Journal.write(
                handle,
                AuditLine.of(
                        JournalAction.ANNOUNCE,
                        actor,
                        new AnnouncementDetail.Announced(current.id(), List.copyOf(requests.keySet()))));
        notifyChange(handle);
        return Optional.of(new AnnouncementBook.Sent(requests));
    }

    private static boolean isScheduledSubset(
            final AnnouncementBook.Announcement announcement,
            final @Nullable Set<String> requestedLanguages,
            final List<AnnouncementBook.Target> open) {
        return announcement.scheduledAt() != null
                && requestedLanguages != null
                && !requestedLanguages.isEmpty()
                && open.size() < announcement.targets().size();
    }

    private static Map<String, Long> queueOpenTargets(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final long announcementId,
            final List<AnnouncementBook.Target> open,
            final long revision,
            final Actor actor,
            final Schedule schedule) {
        final Map<String, Long> requests = new LinkedHashMap<>();
        for (final AnnouncementBook.Target target : open) {
            final long postId = openPost(handle, announcementId, target, revision);
            final long requestId = bot.submitWithin(
                            handle, new BotRequest.PostAnnouncementLanguage(postId), actor, schedule)
                    .id();
            handle.createUpdate("""
                            UPDATE announcement_post
                            SET state = 'PENDING', request = :request, reason = NULL, settled = NULL, next_check = NULL
                            WHERE id = :post""")
                    .bind("request", requestId)
                    .bind("post", postId)
                    .execute();
            handle.createUpdate("""
                            UPDATE announcement_channel SET last_error = NULL
                            WHERE announcement = :id AND language = :language AND posted IS NULL""")
                    .bind("id", announcementId)
                    .bind("language", target.language())
                    .execute();
            requests.put(target.language(), requestId);
        }
        return requests;
    }

    private static @Nullable List<AnnouncementBook.Target> selectOpenTargets(
            final AnnouncementBook.Announcement announcement, final @Nullable Set<String> requestedLanguages) {
        final List<AnnouncementBook.Target> open = new ArrayList<>();
        final Set<String> requested = requestedLanguages == null ? Set.of() : requestedLanguages;
        final boolean explicit = !requested.isEmpty();
        final Set<String> matched = new LinkedHashSet<>();
        for (final AnnouncementBook.Target target : announcement.targets()) {
            if (explicit && !requested.contains(target.language())) {
                continue;
            }
            if (target.delivery() == AnnouncementBook.Delivery.UNSENT
                    || target.delivery() == AnnouncementBook.Delivery.NOT_POSTED) {
                open.add(target);
                matched.add(target.language());
            } else if (explicit) {
                return null;
            }
        }
        if (explicit && matched.size() < requested.size()) {
            return null;
        }
        return open;
    }

    private static long resolveRevision(
            final Handle handle,
            final AnnouncementBook.Announcement announcement,
            final List<AnnouncementBook.Target> open,
            final boolean scheduled,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        final @Nullable Long pinned = announcement.deliveryRevision();
        if (scheduled && pinned != null && coversAll(handle, pinned, open)) {
            return pinned;
        }
        final AnnouncementBook.@Nullable DeliveryDraft draft = freeze.apply(announcement);
        if (draft != null) {
            if (pinned != null) {
                final Optional<AnnouncementBook.FrozenDelivery> existing =
                        AnnouncementDelivery.read(handle, "r.id = :id", pinned);
                if (existing.isPresent() && AnnouncementDelivery.matches(existing.get(), open, draft)) {
                    return pinned;
                }
            }
            return Objects.requireNonNull(
                    AnnouncementDelivery.pinTargets(handle, announcement.id(), open, draft), "revision");
        }
        if (pinned != null && coversAll(handle, pinned, open)) {
            return pinned;
        }
        final Map<String, String> fallbackPayloads = new LinkedHashMap<>();
        open.forEach(target -> fallbackPayloads.put(target.language(), MINIMAL_PAYLOAD));
        return Objects.requireNonNull(
                AnnouncementDelivery.pinTargets(
                        handle, announcement.id(), open, new AnnouncementBook.DeliveryDraft("", fallbackPayloads)),
                "revision");
    }

    private static boolean coversAll(
            final Handle handle, final long revision, final List<AnnouncementBook.Target> targets) {
        final Optional<AnnouncementBook.FrozenDelivery> existing =
                AnnouncementDelivery.read(handle, "r.id = :id", revision);
        if (existing.isEmpty()) {
            return false;
        }
        for (final AnnouncementBook.Target target : targets) {
            final boolean present = existing.get().targets().stream()
                    .anyMatch(each -> each.language().equals(target.language())
                            && each.channel().equals(target.channel()));
            if (!present) {
                return false;
            }
        }
        return true;
    }

    /** Reuses an existing {@code ABSENT} post for {@code (revision, language)}, or creates a new one. */
    private static long openPost(
            final Handle handle, final long announcementId, final AnnouncementBook.Target target, final long revision) {
        final Optional<Long> reusable = handle.createQuery("""
                        SELECT id FROM announcement_post
                        WHERE revision = :revision AND language = :language AND state = 'ABSENT'
                        FOR UPDATE""")
                .bind("revision", revision)
                .bind("language", target.language())
                .mapTo(Long.class)
                .findOne();
        if (reusable.isPresent()) {
            return reusable.get();
        }
        return handle.createQuery("""
                        INSERT INTO announcement_post (announcement, language, channel, revision, state)
                        VALUES (:announcement, :language, :channel, :revision, 'PENDING')
                        RETURNING id""")
                .bind("announcement", announcementId)
                .bind("language", target.language())
                .bind("channel", target.channel())
                .bind("revision", revision)
                .mapTo(Long.class)
                .one();
    }

    /** Cancels unclaimed {@code PENDING} posts per language using the Inbox guard; throws {@link Race} if claimed. */
    static AnnouncementPost.CancelResult cancel(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final @Nullable Instant expected,
            final @Nullable Set<String> languages) {
        if (current.removed() != null) {
            return new AnnouncementPost.CancelResult(false, false, List.of(), null);
        }
        if (!matches(current, expected)) {
            return new AnnouncementPost.CancelResult(true, true, List.of(), null);
        }
        final Set<String> requested = languages == null ? Set.of() : languages;
        final boolean explicit = !requested.isEmpty();
        final List<OpenPost> posts = handle.createQuery("""
                        SELECT id, language, state, request FROM announcement_post
                        WHERE announcement = :id AND state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED')
                        ORDER BY id FOR UPDATE""")
                .bind("id", current.id())
                .map((rs, _) -> new OpenPost(
                        rs.getLong("id"),
                        rs.getString("language"),
                        AnnouncementPost.State.valueOf(rs.getString("state")),
                        rs.getObject("request", Long.class)))
                .list();
        final List<String> cancelled = new ArrayList<>();
        boolean sawClaimed = false;
        for (final OpenPost post : posts) {
            if (explicit && !requested.contains(post.language())) {
                continue;
            }
            if (post.state() != AnnouncementPost.State.PENDING || post.request() == null) {
                if (explicit) {
                    throw new Race();
                }
                sawClaimed = true;
                continue;
            }
            if (bot.cancelWithin(handle, post.request()).isEmpty()) {
                throw new Race();
            }
            markPostCancelled(handle, current.id(), post.id(), post.language());
            cancelled.add(post.language());
        }
        if (cancelled.isEmpty()) {
            return new AnnouncementPost.CancelResult(true, explicit || sawClaimed, List.of(), current.changed());
        }
        final Instant changed = handle.createQuery("""
                        UPDATE announcement
                        SET changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                        WHERE id = :id RETURNING changed""")
                .bind("id", current.id())
                .mapTo(Timestamp.class)
                .one()
                .toInstant();
        notifyChange(handle);
        return new AnnouncementPost.CancelResult(true, false, cancelled, changed);
    }

    /** Computes the current per-language removal consequences for an announcement. */
    static AnnouncementPost.RemovalPlan removalPlan(
            final Handle handle, final AnnouncementBook.Announcement announcement) {
        final Map<String, LegacyPending> legacy = legacyRequests(handle, announcement.id());
        final List<AnnouncementPost.RemovalConsequence> consequences = new ArrayList<>();
        for (final AnnouncementBook.Target target : announcement.targets()) {
            consequences.add(new AnnouncementPost.RemovalConsequence(
                    target.language(), target.channel(), consequenceOf(announcement, target, legacy)));
        }
        return new AnnouncementPost.RemovalPlan(announcement.scheduledAt(), consequences);
    }

    private static AnnouncementPost.Consequence consequenceOf(
            final AnnouncementBook.Announcement announcement,
            final AnnouncementBook.Target target,
            final Map<String, LegacyPending> legacy) {
        if (target.delivery() == AnnouncementBook.Delivery.POSTED) {
            return AnnouncementPost.Consequence.KEEP_POSTED;
        }
        if (target.postId() != null) {
            if (target.lock() == AnnouncementPost.Lock.QUEUED) {
                return AnnouncementPost.Consequence.CANCEL_QUEUED;
            }
            if (target.lock() == AnnouncementPost.Lock.POSTING) {
                return AnnouncementPost.Consequence.KEEP_IN_FLIGHT;
            }
            if (target.lock() == AnnouncementPost.Lock.CHECKING || target.lock() == AnnouncementPost.Lock.BLOCKED) {
                return AnnouncementPost.Consequence.KEEP_UNSETTLED;
            }
            return AnnouncementPost.Consequence.KEEP_FAILED;
        }
        final @Nullable LegacyPending legacyReq = legacy.get(target.language());
        if (legacyReq != null) {
            return legacyReq.running()
                    ? AnnouncementPost.Consequence.KEEP_IN_FLIGHT
                    : AnnouncementPost.Consequence.LEGACY_BATCH_QUEUED;
        }
        if (announcement.scheduledAt() != null) {
            return AnnouncementPost.Consequence.CANCEL_SCHEDULE;
        }
        return AnnouncementPost.Consequence.NONE;
    }

    /** Removes an announcement after verifying confirmed consequences and cancelling queued sends. */
    static AnnouncementPost.RemovalResult remove(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final Actor actor,
            final @Nullable Instant expected,
            final AnnouncementPost.@Nullable RemovalPlan confirmed) {
        if (current.removed() != null) {
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.NOT_FOUND, null, null, List.of());
        }
        if (current.sent() != null) {
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.ALREADY_SENT, null, removalPlan(handle, current), List.of());
        }
        final AnnouncementPost.RemovalPlan livePlan = removalPlan(handle, current);
        if (confirmed == null) {
            if (!livePlan.trivial() || hasHistoryRows(handle, current.id())) {
                return new AnnouncementPost.RemovalResult(
                        AnnouncementPost.RemovalResult.Status.CONSEQUENCES_CHANGED, null, livePlan, List.of());
            }
            if (!matches(current, expected)) {
                return new AnnouncementPost.RemovalResult(
                        AnnouncementPost.RemovalResult.Status.STALE_REVISION, null, livePlan, List.of());
            }
        } else if (!confirmed.equals(livePlan)) {
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.CONSEQUENCES_CHANGED, null, livePlan, List.of());
        } else if (!matches(current, expected)) {
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.STALE_REVISION, null, livePlan, List.of());
        }
        final List<String> cancelled = cancelForRemoval(handle, bot, current, livePlan);
        if (!hasHistoryRows(handle, current.id())) {
            handle.createUpdate("DELETE FROM announcement WHERE id = :id")
                    .bind("id", current.id())
                    .execute();
            notifyChange(handle);
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.REMOVED, null, livePlan, cancelled);
        }
        final Instant changed = handle.createQuery("""
                        UPDATE announcement
                        SET removed = now(), scheduled_at = NULL, scheduled_by_kind = NULL, scheduled_by_id = NULL,
                            changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                        WHERE id = :id RETURNING changed""")
                .bind("id", current.id())
                .mapTo(Timestamp.class)
                .one()
                .toInstant();
        Journal.write(
                handle,
                AuditLine.of(
                        JournalAction.REMOVE_ANNOUNCEMENT,
                        actor,
                        new AnnouncementDetail.Removed(current.id(), cancelled)));
        notifyChange(handle);
        return new AnnouncementPost.RemovalResult(
                AnnouncementPost.RemovalResult.Status.REMOVED, changed, livePlan, cancelled);
    }

    /** Records legacy per-language post outcomes on {@code announcement_channel} and sets {@code sent} on success. */
    static void posted(final Handle handle, final long id, final List<BotRequest.PostAnnouncement.Posted> results) {
        boolean anyPosted = false;
        for (final BotRequest.PostAnnouncement.Posted result : results) {
            if (result.posted()) {
                anyPosted = true;
                handle.createUpdate("""
                                UPDATE announcement_channel
                                SET posted = coalesce(posted, now()),
                                    discord_message_id = coalesce(:messageId, discord_message_id),
                                    last_error = NULL
                                WHERE announcement = :id AND language = :language""")
                        .bind("id", id)
                        .bind("language", result.language())
                        .bind("messageId", result.messageId())
                        .execute();
            } else {
                handle.createUpdate("""
                                UPDATE announcement_channel SET last_error = :error
                                WHERE announcement = :id AND language = :language AND posted IS NULL""")
                        .bind("id", id)
                        .bind("language", result.language())
                        .bind(
                                "error",
                                result.error() == null ? null : result.error().name())
                        .execute();
            }
        }
        if (anyPosted) {
            handle.createUpdate("UPDATE announcement SET sent = coalesce(sent, now()) WHERE id = :id")
                    .bind("id", id)
                    .execute();
        }
        notifyChange(handle);
    }

    /** Records per-language edit outcomes on {@code announcement_channel}. */
    static void edited(final Handle handle, final long id, final List<BotRequest.EditAnnouncement.Edited> results) {
        for (final BotRequest.EditAnnouncement.Edited result : results) {
            if (result.edited()) {
                handle.createUpdate("""
                                UPDATE announcement_channel SET edited_at = now(), last_error = NULL
                                WHERE announcement = :id AND language = :language""")
                        .bind("id", id)
                        .bind("language", result.language())
                        .execute();
            } else {
                handle.createUpdate("""
                                UPDATE announcement_channel SET last_error = :error
                                WHERE announcement = :id AND language = :language""")
                        .bind("id", id)
                        .bind("language", result.language())
                        .bind(
                                "error",
                                result.error() == null ? null : result.error().name())
                        .execute();
            }
        }
        notifyChange(handle);
    }

    private static List<String> cancelForRemoval(
            final Handle handle,
            final Inbox<BotRequest> bot,
            final AnnouncementBook.Announcement current,
            final AnnouncementPost.RemovalPlan plan) {
        final List<String> cancelled = new ArrayList<>();
        final Set<Long> cancelledLegacyRequests = new LinkedHashSet<>();
        final Map<String, LegacyPending> legacy = legacyRequests(handle, current.id());
        final List<OpenPost> pendingPosts = handle.createQuery("""
                        SELECT id, language, state, request FROM announcement_post
                        WHERE announcement = :id AND state = 'PENDING'
                        ORDER BY id FOR UPDATE""")
                .bind("id", current.id())
                .map((rs, _) -> new OpenPost(
                        rs.getLong("id"),
                        rs.getString("language"),
                        AnnouncementPost.State.valueOf(rs.getString("state")),
                        rs.getObject("request", Long.class)))
                .list();
        final Map<String, OpenPost> pendingByLang = new LinkedHashMap<>();
        pendingPosts.forEach(post -> pendingByLang.put(post.language(), post));
        for (final AnnouncementPost.RemovalConsequence each : plan.consequences()) {
            if (each.consequence() == AnnouncementPost.Consequence.CANCEL_QUEUED) {
                final @Nullable OpenPost post = pendingByLang.get(each.language());
                if (post == null
                        || post.request() == null
                        || bot.cancelWithin(handle, post.request()).isEmpty()) {
                    throw new Race();
                }
                markPostCancelled(handle, current.id(), post.id(), post.language());
                cancelled.add(each.language());
            } else if (each.consequence() == AnnouncementPost.Consequence.LEGACY_BATCH_QUEUED) {
                final @Nullable LegacyPending req = legacy.get(each.language());
                if (req == null || req.running()) {
                    throw new Race();
                }
                if (cancelledLegacyRequests.add(req.requestId())
                        && bot.cancelWithin(handle, req.requestId()).isEmpty()) {
                    throw new Race();
                }
                cancelled.add(each.language());
            } else if (each.consequence() == AnnouncementPost.Consequence.CANCEL_SCHEDULE) {
                cancelled.add(each.language());
            }
        }
        return cancelled;
    }

    private static void markPostCancelled(
            final Handle handle, final long announcementId, final long postId, final String language) {
        handle.createUpdate("""
                        UPDATE announcement_post
                        SET state = 'ABSENT', reason = 'REQUEST_CANCELLED', settled = now(),
                            next_check = CASE WHEN watch_until IS NOT NULL THEN now() + interval '5 minutes' ELSE NULL END
                        WHERE id = :postId AND state = 'PENDING'""").bind("postId", postId).execute();
        handle.createUpdate("""
                        UPDATE announcement_channel SET last_error = 'REQUEST_CANCELLED'
                        WHERE announcement = :id AND language = :language AND posted IS NULL""")
                .bind("id", announcementId)
                .bind("language", language)
                .execute();
    }

    private static boolean hasHistoryRows(final Handle handle, final long announcementId) {
        return handle.createQuery("""
                        SELECT EXISTS (SELECT 1 FROM announcement_post WHERE announcement = :id)
                            OR EXISTS (SELECT 1 FROM announcement_edit WHERE announcement = :id)
                            OR EXISTS (SELECT 1 FROM bot_post_announcement WHERE announcement = :id)
                            OR EXISTS (SELECT 1 FROM bot_edit_announcement WHERE announcement = :id)""")
                .bind("id", announcementId)
                .mapTo(Boolean.class)
                .one();
    }

    private static Map<String, LegacyPending> legacyRequests(final Handle handle, final long announcementId) {
        final Map<String, LegacyPending> map = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT bt.language, i.id AS request, i.status
                        FROM bot_post_announcement bp
                        JOIN bot_post_announcement_target bt ON bt.request = bp.request
                        JOIN bot_inbox i ON i.id = bp.request
                        WHERE bp.announcement = :id
                          AND (i.status = 'RUNNING'
                               OR (i.status = 'PENDING' AND (i.expires IS NULL OR i.expires > now())))
                        ORDER BY i.id DESC""")
                .bind("id", announcementId)
                .map((rs, _) -> new LegacyPending(
                        rs.getString("language"), rs.getLong("request"), "RUNNING".equals(rs.getString("status"))))
                .forEach(entry -> map.putIfAbsent(entry.language(), entry));
        return map;
    }

    static @Nullable Long pinForSchedule(
            final Handle handle,
            final AnnouncementBook.Announcement current,
            final Function<AnnouncementBook.Announcement, AnnouncementBook.@Nullable DeliveryDraft> freeze) {
        final AnnouncementBook.@Nullable DeliveryDraft draft = freeze.apply(current);
        if (draft == null) {
            return null;
        }
        final @Nullable Long pinned = current.deliveryRevision();
        if (pinned != null) {
            final Optional<AnnouncementBook.FrozenDelivery> existing =
                    AnnouncementDelivery.read(handle, "r.id = :id", pinned);
            if (existing.isPresent() && AnnouncementDelivery.matches(existing.get(), current.targets(), draft)) {
                return pinned;
            }
        }
        return AnnouncementDelivery.pin(handle, current, draft);
    }

    static boolean unscheduleIf(
            final Handle handle,
            final long id,
            final Instant expectedScheduledAt,
            final Actor expectedScheduledBy,
            final @Nullable Instant expected) {
        Objects.requireNonNull(expectedScheduledAt, "expectedScheduledAt");
        Objects.requireNonNull(expectedScheduledBy, "expectedScheduledBy");
        final int updated = handle.createUpdate("""
                        UPDATE announcement SET scheduled_at = NULL, scheduled_by_kind = NULL,
                            scheduled_by_id = NULL, delivery_revision = NULL,
                            changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                        WHERE id = :id AND sent IS NULL AND removed IS NULL
                          AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)
                          AND scheduled_at = :expectedAt
                          AND scheduled_by_kind = :expectedKind
                          AND scheduled_by_id IS NOT DISTINCT FROM :expectedBy""")
                .bind("id", id)
                .bind("expected", expected == null ? null : Timestamp.from(expected))
                .bind("expectedAt", Timestamp.from(expectedScheduledAt))
                .bind("expectedKind", expectedScheduledBy.kind().name())
                .bind("expectedBy", expectedScheduledBy.id())
                .execute();
        if (updated == 0) {
            return false;
        }
        notifyChange(handle);
        return true;
    }

    static List<AnnouncementBook.Due> dueScheduled(final Handle handle, final Instant now) {
        Objects.requireNonNull(now, "now");
        return handle.createQuery("""
                        SELECT id, scheduled_at, scheduled_by_kind, scheduled_by_id, changed
                        FROM announcement
                        WHERE sent IS NULL AND removed IS NULL AND scheduled_at IS NOT NULL AND scheduled_at <= :now
                        ORDER BY scheduled_at, id""")
                .bind("now", Timestamp.from(now))
                .map((rows, _) -> new AnnouncementBook.Due(
                        rows.getLong("id"),
                        rows.getTimestamp("scheduled_at").toInstant(),
                        Actor.of(rows.getString("scheduled_by_kind"), rows.getString("scheduled_by_id")),
                        rows.getTimestamp("changed").toInstant()))
                .list();
    }

    private static boolean matches(final AnnouncementBook.Announcement announcement, final @Nullable Instant expected) {
        return expected == null || announcement.changed().equals(expected);
    }

    private static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }

    private record OpenPost(
            long id,
            String language,
            AnnouncementPost.State state,
            @Nullable Long request) {}

    private record LegacyPending(String language, long requestId, boolean running) {}

    /** Signals an authoritative Inbox claim race so the transaction rolls back cleanly. */
    static final class Race extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
