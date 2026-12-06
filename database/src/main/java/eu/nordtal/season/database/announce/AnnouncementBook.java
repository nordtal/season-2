package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.AnnouncementDetail;
import eu.nordtal.season.database.Jdbis;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** The admins' announcements: drafts, schedules, templates and sent items with typed delivery posts. */
public final class AnnouncementBook {

    private final Jdbi jdbi;
    private final Inbox<BotRequest> bot;

    private AnnouncementBook(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
        this.bot = Inbox.over(dataSource, BotRequest.TABLE);
    }

    public static AnnouncementBook using(final DataSource dataSource) {
        return new AnnouncementBook(dataSource);
    }

    /**
     * One announcement.
     *
     * @param sent when Discord first confirmed a post, null while no language is posted
     * @param scheduledAt when a draft is scheduled to send, null when unscheduled or already sent
     * @param scheduledBy Discord id or actor label of who scheduled the draft, null when unscheduled
     * @param targets the channel of each language it goes out in, in the order of their language
     * @param removed when the draft was removed while keeping its delivery receipts, null when active
     */
    public record Announcement(
            long id,
            Document document,
            Instant changed,
            @Nullable Instant sent,
            @Nullable Instant scheduledAt,
            @Nullable Actor scheduledBy,
            List<Target> targets,
            @Nullable Long deliveryRevision,
            @Nullable Long sourceTemplate,
            @Nullable Instant removed) {

        public Announcement {
            Objects.requireNonNull(document, "document");
            Objects.requireNonNull(changed, "changed");
            targets = List.copyOf(targets);
        }
    }

    /**
     * One language of an announcement, its channel, Discord message id, delivery state and active lock.
     *
     * @param editing whether a live edit of the posted message waits for the bot
     * @param postId the latest {@code announcement_post.id} for this language, if any
     * @param lock the active delivery lock preventing another Create or channel edit, if any
     */
    public record Target(
            String language,
            String channel,
            Delivery delivery,
            @Nullable String discordMessageId,
            @Nullable Instant editedAt,
            BotRequest.@Nullable DeliveryError lastError,
            boolean editing,
            @Nullable Long postId,
            AnnouncementPost.@Nullable Lock lock,
            @Nullable Instant expires,
            @Nullable Instant nextCheck,
            @Nullable String reasonChannel) {

        public Target {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(delivery, "delivery");
        }

        public Target(
                final String language,
                final String channel,
                final Delivery delivery,
                final @Nullable String discordMessageId,
                final @Nullable Instant editedAt,
                final BotRequest.@Nullable DeliveryError lastError,
                final boolean editing) {
            this(
                    language,
                    channel,
                    delivery,
                    discordMessageId,
                    editedAt,
                    lastError,
                    editing,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    /** A saved announcement template copied when creating a new draft. */
    public record Template(long id, String name, Document document, Instant changed) {

        public Template {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(document, "document");
            Objects.requireNonNull(changed, "changed");
        }
    }

    /** One approval's rendered Discord messages, by language, and their source revision. */
    public record DeliveryDraft(String source, Map<String, String> payloads) {}

    /** One frozen target of an approved delivery. */
    public record FrozenTarget(String language, String channel, String payload) {}

    /** An approved delivery and its frozen targets. */
    public record FrozenDelivery(String source, List<FrozenTarget> targets) {}

    /** A draft whose scheduled send time has arrived. */
    public record Due(long id, Instant scheduledAt, Actor scheduledBy, Instant revision) {

        public Due {
            Objects.requireNonNull(scheduledAt, "scheduledAt");
            Objects.requireNonNull(scheduledBy, "scheduledBy");
        }
    }

    /** How far one language of an announcement got. */
    public enum Delivery {
        UNSENT,
        SENDING,
        POSTED,
        NOT_POSTED
    }

    /**
     * What a send or edit asked the bot for: per-language inbox request ids.
     *
     * @param requests each target language mapped to its {@code bot_inbox.id}
     */
    public record Sent(Map<String, Long> requests) {

        public Sent {
            requests = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(requests));
        }

        public Sent(final Optional<Long> request, final List<String> languages) {
            this(singleRequestMap(request, languages));
        }

        /** Returns the first request id when any language was requested, for single-request callers. */
        public Optional<Long> request() {
            return requests.values().stream().findFirst();
        }

        /** Returns the requested languages in insertion order. */
        public List<String> languages() {
            return List.copyOf(requests.keySet());
        }

        private static Map<String, Long> singleRequestMap(final Optional<Long> request, final List<String> languages) {
            if (request.isEmpty() || languages.isEmpty()) {
                return Map.of();
            }
            final Map<String, Long> map = new LinkedHashMap<>();
            languages.forEach(language -> map.put(language, request.get()));
            return map;
        }
    }

    /** Returns every active (not removed) announcement, the newest change first. */
    public List<Announcement> all() {
        return jdbi.withHandle(handle -> {
            final Map<Long, List<Target>> targets = AnnouncementTargets.read(handle, null);
            return handle.createQuery("""
                            SELECT id, document::text AS document, changed, sent, scheduled_at,
                                   scheduled_by_kind, scheduled_by_id, delivery_revision, source_template, removed
                            FROM announcement WHERE removed IS NULL
                            ORDER BY coalesce(sent, changed) DESC, id DESC""")
                    .map((rows, _) -> announcement(rows, targets))
                    .list();
        });
    }

    /** Returns one active announcement, or empty when absent or removed. */
    public Optional<Announcement> find(final long id) {
        return jdbi.withHandle(handle -> find(handle, id, false, false));
    }

    /** Returns one announcement even after safe removal, so its receipts stay readable. */
    public Optional<Announcement> findIncludingRemoved(final long id) {
        return jdbi.withHandle(handle -> find(handle, id, false, true));
    }

    /** Returns all recorded {@code announcement_post} receipts with attempts for one announcement. */
    public List<AnnouncementPost.Post> posts(final long id) {
        return jdbi.withHandle(
                handle -> AnnouncementPosts.byAnnouncement(handle, id).getOrDefault(id, List.of()));
    }

    /** Returns all recorded {@code announcement_post} receipts grouped by announcement id. */
    public Map<Long, List<AnnouncementPost.Post>> allPosts() {
        return jdbi.withHandle(handle -> AnnouncementPosts.byAnnouncement(handle, null));
    }

    /** Returns one {@code announcement_post} by its id, or empty if absent. */
    public Optional<AnnouncementPost.Post> findPost(final long postId) {
        return jdbi.withHandle(handle -> AnnouncementPosts.find(handle, postId));
    }

    /** Computes the current per-language removal consequences for an active announcement. */
    public Optional<AnnouncementPost.RemovalPlan> removalPlan(final long id) {
        return jdbi.withHandle(handle ->
                find(handle, id, false, false).map(found -> AnnouncementLifecycle.removalPlan(handle, found)));
    }

    /** Writes a new draft with the channel of each language, by language tag, and returns its id. */
    public long create(final Document document, final Map<String, String> channels) {
        return create(document, channels, null);
    }

    /** Writes a draft with the identity of the saved template it was copied from. */
    public long create(
            final Document document, final Map<String, String> channels, final @Nullable Long sourceTemplate) {
        Objects.requireNonNull(document, "document");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final long id = handle.createQuery("""
                            INSERT INTO announcement (document, changed, source_template)
                            VALUES (CAST(:document AS jsonb), now(), :sourceTemplate)
                            RETURNING id""")
                    .bind("document", document.json())
                    .bind("sourceTemplate", sourceTemplate)
                    .mapTo(Long.class)
                    .one();
            channels(handle, id, channels);
            notifyChange(handle);
            return id;
        });
    }

    /** Replaces an unscheduled draft's document and open channels. Returns false when absent or channels are locked. */
    public boolean change(final long id, final Document document, final Map<String, String> channels) {
        return change(id, document, channels, null).isPresent();
    }

    /**
     * Writes a new author revision of the document and returns it, never creating a Bot Inbox action.
     * Channels of languages without a posted or open post remain editable while unscheduled.
     */
    public Optional<Instant> change(
            final long id,
            final Document document,
            final @Nullable Map<String, String> channels,
            final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, true, false);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            AnnouncementPosts.settleRequestsWithin(handle, id);
            final Announcement settled = find(handle, id, false, false).orElseThrow();
            return AnnouncementLifecycle.change(handle, settled, document, channels, expected);
        });
    }

    /** Throws {@link IllegalArgumentException} if any {@code upload://} image in {@code document} is not stored. */
    public void requireImages(final Document document) {
        jdbi.useHandle(handle -> LayoutImages.requireStored(handle, Objects.requireNonNull(document, "document")));
    }

    /** Sets a draft's scheduled send time. Returns false when absent, sent or has an open post. */
    public boolean schedule(final long id, final Instant scheduledAt, final Actor actor) {
        return schedule(id, scheduledAt, actor, null, _ -> null).isPresent();
    }

    /** Freezes the delivery with the schedule, under the draft's row lock, and returns its new revision. */
    public Optional<Instant> schedule(
            final long id,
            final Instant scheduledAt,
            final Actor actor,
            final @Nullable Instant expected,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        Objects.requireNonNull(actor, "actor");
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, true, false);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            AnnouncementPosts.settleRequestsWithin(handle, id);
            final Announcement current = find(handle, id, false, false).orElseThrow();
            final boolean hasOpen =
                    current.targets().stream().anyMatch(target -> target.delivery() == Delivery.SENDING);
            if (current.sent() != null || hasOpen || !matches(current, expected)) {
                return Optional.empty();
            }
            final @Nullable Long revision = current.scheduledAt() != null && current.deliveryRevision() != null
                    ? current.deliveryRevision()
                    : pinForSchedule(handle, current, freeze);
            final Optional<Timestamp> changed = handle.createQuery("""
                            UPDATE announcement SET scheduled_at = :at,
                                scheduled_by_kind = :kind, scheduled_by_id = :actorId, delivery_revision = :revision,
                                changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                            WHERE id = :id AND sent IS NULL AND removed IS NULL RETURNING changed""")
                    .bind("revision", revision)
                    .bind("at", Timestamp.from(scheduledAt))
                    .bind("kind", actor.kind().name())
                    .bind("actorId", actor.id())
                    .bind("id", id)
                    .mapTo(Timestamp.class)
                    .findOne();
            changed.ifPresent(_ -> notifyChange(handle));
            return changed.map(Timestamp::toInstant);
        });
    }

    /** Clears a draft's scheduled send time. Returns false when absent or already sent. */
    public boolean unschedule(final long id) {
        return unschedule(id, null).isPresent();
    }

    /** Clears a draft's scheduled send time and returns its new revision. */
    public Optional<Instant> unschedule(final long id, final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final Optional<Timestamp> changed = handle.createQuery("""
                            UPDATE announcement SET scheduled_at = NULL, scheduled_by_kind = NULL,
                                scheduled_by_id = NULL, delivery_revision = NULL,
                                changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                            WHERE id = :id AND sent IS NULL AND removed IS NULL
                              AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)
                            RETURNING changed""")
                    .bind("expected", timestamp(expected))
                    .bind("id", id)
                    .mapTo(Timestamp.class)
                    .findOne();
            changed.ifPresent(_ -> notifyChange(handle));
            return changed.map(Timestamp::toInstant);
        });
    }

    /** Clears a draft only when its scheduled time and actor still match. */
    public boolean unscheduleIf(final long id, final Instant expectedScheduledAt, final Actor expectedScheduledBy) {
        return unscheduleIf(id, expectedScheduledAt, expectedScheduledBy, null);
    }

    public boolean unscheduleIf(final Due due) {
        return unscheduleIf(due.id(), due.scheduledAt(), due.scheduledBy(), due.revision());
    }

    private boolean unscheduleIf(
            final long id,
            final Instant expectedScheduledAt,
            final Actor expectedScheduledBy,
            final @Nullable Instant expected) {
        Objects.requireNonNull(expectedScheduledAt, "expectedScheduledAt");
        Objects.requireNonNull(expectedScheduledBy, "expectedScheduledBy");
        return jdbi.inTransaction(handle -> {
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
                    .bind("expected", timestamp(expected))
                    .bind("expectedAt", Timestamp.from(expectedScheduledAt))
                    .bind("expectedKind", expectedScheduledBy.kind().name())
                    .bind("expectedBy", expectedScheduledBy.id())
                    .execute();
            if (updated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    /** Returns unsent active drafts whose scheduled send time is at or before {@code now}. */
    public List<Due> dueScheduled(final Instant now) {
        Objects.requireNonNull(now, "now");
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT id, scheduled_at, scheduled_by_kind, scheduled_by_id, changed
                        FROM announcement
                        WHERE sent IS NULL AND removed IS NULL AND scheduled_at IS NOT NULL AND scheduled_at <= :now
                        ORDER BY scheduled_at, id""")
                .bind("now", Timestamp.from(now))
                .map((rows, _) -> new Due(
                        rows.getLong("id"),
                        rows.getTimestamp("scheduled_at").toInstant(),
                        Actor.of(rows.getString("scheduled_by_kind"), rows.getString("scheduled_by_id")),
                        rows.getTimestamp("changed").toInstant()))
                .list());
    }

    /** Copies any announcement's document and channels into a new draft. */
    public Optional<Long> duplicate(final long id) {
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, false, true);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            final Announcement source = found.get();
            final long copyId = handle.createQuery("""
                            INSERT INTO announcement (document, changed, source_template)
                            VALUES (CAST(:document AS jsonb), now(), :sourceTemplate)
                            RETURNING id""")
                    .bind("document", source.document().json())
                    .bind("sourceTemplate", source.sourceTemplate())
                    .mapTo(Long.class)
                    .one();
            final Map<String, String> channelMap = new LinkedHashMap<>();
            for (final Target target : source.targets()) {
                channelMap.put(target.language(), target.channel());
            }
            channels(handle, copyId, channelMap);
            notifyChange(handle);
            return Optional.of(copyId);
        });
    }

    /** Deletes a trivial unsent draft without posts. Returns false when absent or non-trivial. */
    public boolean delete(final long id) {
        return remove(id, Actor.STEWARD, null, null).status() == AnnouncementPost.RemovalResult.Status.REMOVED;
    }

    public boolean delete(final long id, final @Nullable Instant expected) {
        return remove(id, Actor.STEWARD, expected, null).status() == AnnouncementPost.RemovalResult.Status.REMOVED;
    }

    /** Removes an announcement after checking confirmed per-language consequences under lock. */
    public AnnouncementPost.RemovalResult remove(
            final long id,
            final Actor actor,
            final @Nullable Instant expected,
            final AnnouncementPost.@Nullable RemovalPlan confirmed) {
        Objects.requireNonNull(actor, "actor");
        try {
            return jdbi.inTransaction(handle -> {
                final Optional<Announcement> found = find(handle, id, true, false);
                if (found.isEmpty()) {
                    return new AnnouncementPost.RemovalResult(
                            AnnouncementPost.RemovalResult.Status.NOT_FOUND, null, null, List.of());
                }
                AnnouncementPosts.settleRequestsWithin(handle, id);
                final Announcement settled = find(handle, id, false, false).orElseThrow();
                return AnnouncementLifecycle.remove(handle, bot, settled, actor, expected, confirmed);
            });
        } catch (final AnnouncementLifecycle.Race raced) {
            final AnnouncementPost.@Nullable RemovalPlan refreshed =
                    removalPlan(id).orElse(null);
            return new AnnouncementPost.RemovalResult(
                    AnnouncementPost.RemovalResult.Status.CONSEQUENCES_CHANGED, null, refreshed, List.of());
        }
    }

    /** Cancels unclaimed {@code PENDING} sends for the named languages, or all queued languages when null/empty. */
    public AnnouncementPost.CancelResult cancel(
            final long id, final @Nullable Instant expected, final @Nullable Set<String> languages) {
        try {
            return jdbi.inTransaction(handle -> {
                final Optional<Announcement> found = find(handle, id, true, false);
                if (found.isEmpty()) {
                    return new AnnouncementPost.CancelResult(false, false, List.of(), null);
                }
                AnnouncementPosts.settleRequestsWithin(handle, id);
                final Announcement settled = find(handle, id, false, false).orElseThrow();
                return AnnouncementLifecycle.cancel(handle, bot, settled, expected, languages);
            });
        } catch (final AnnouncementLifecycle.Race raced) {
            return new AnnouncementPost.CancelResult(true, true, List.of(), null);
        }
    }

    /** Sends an announcement, creating one typed post and one inbox request per open language. */
    public Optional<Sent> send(final long id, final Actor actor, final Schedule schedule) {
        return send(id, actor, schedule, null, false, null, _ -> null);
    }

    /** Dispatches only the schedule which the caller observed. */
    public Optional<Sent> dispatch(
            final Due due, final Schedule schedule, final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        return send(due.id(), due.scheduledBy(), schedule, due.revision(), true, null, freeze);
    }

    /** Sends against the caller's observed draft revision and freezes its approval for open languages. */
    public Optional<Sent> send(
            final long id,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final boolean scheduled,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        return send(id, actor, schedule, expected, scheduled, null, freeze);
    }

    /** Sends open languages (or only {@code languages} when named) as per-language Create effects. */
    public Optional<Sent> send(
            final long id,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final boolean scheduled,
            final @Nullable Set<String> languages,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(schedule, "schedule");
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, true, false);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            AnnouncementPosts.settleRequestsWithin(handle, id);
            final Announcement settled = find(handle, id, false, false).orElseThrow();
            return AnnouncementLifecycle.send(
                    handle, bot, settled, actor, schedule, expected, scheduled, languages, freeze);
        });
    }

    /** Updates a sent announcement's document and asks the bot to edit every posted Discord message in place. */
    public Optional<Sent> editSent(final long id, final Document document, final Actor actor, final Schedule schedule) {
        return editSent(id, document, actor, schedule, null);
    }

    public Optional<Sent> editSent(
            final long id,
            final Document document,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected) {
        return editSent(id, document, actor, schedule, expected, _ -> null);
    }

    /** Updates a sent announcement's document, pins its approval and asks the bot to edit posted Discord messages. */
    public Optional<Sent> editSent(
            final long id,
            final Document document,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        return editSent(id, document, null, actor, schedule, expected, freeze);
    }

    /** Updates a sent announcement's document and open channels, then asks the bot to edit posted messages. */
    public Optional<Sent> editSent(
            final long id,
            final Document document,
            final @Nullable Map<String, String> channels,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(freeze, "freeze");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final Optional<Announcement> found = find(handle, id, true, false);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            AnnouncementPosts.settleRequestsWithin(handle, id);
            final Announcement announcement = find(handle, id, false, false).orElseThrow();
            if (announcement.sent() == null || !matches(announcement, expected)) {
                return Optional.empty();
            }
            if (channels != null) {
                if (!AnnouncementLifecycle.channelsAllowed(announcement, channels)) {
                    return Optional.empty();
                }
                AnnouncementLifecycle.applyChannelEdits(handle, announcement, channels);
            }
            final Announcement withChannels = channels == null
                    ? announcement
                    : find(handle, id, false, false).orElseThrow();
            final List<BotRequest.EditAnnouncement.Target> editable = withChannels.targets().stream()
                    .filter(target -> target.discordMessageId() != null)
                    .map(target -> new BotRequest.EditAnnouncement.Target(
                            target.language(), target.channel(), Objects.requireNonNull(target.discordMessageId())))
                    .toList();
            if (editable.isEmpty()) {
                return Optional.of(new Sent(Optional.empty(), List.of()));
            }
            final @Nullable Long revision = AnnouncementDelivery.pinDocument(handle, withChannels, document, freeze);
            handle.createUpdate("""
                            UPDATE announcement SET document = CAST(:document AS jsonb),
                                delivery_revision = :revision,
                                changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                            WHERE id = :id""")
                    .bind("document", document.json())
                    .bind("revision", revision)
                    .bind("id", id)
                    .execute();
            final List<String> languages = editable.stream()
                    .map(BotRequest.EditAnnouncement.Target::language)
                    .toList();
            Journal.write(
                    handle,
                    AuditLine.of(JournalAction.ANNOUNCE, actor, new AnnouncementDetail.Announced(id, languages)));
            final long request = bot.submitWithin(
                            handle, new BotRequest.EditAnnouncement(id, editable), actor, schedule)
                    .id();
            notifyChange(handle);
            return Optional.of(new Sent(Optional.of(request), languages));
        });
    }

    private static @Nullable Long pinForSchedule(
            final Handle handle,
            final Announcement current,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        final @Nullable DeliveryDraft draft = freeze.apply(current);
        if (draft == null) {
            return null;
        }
        final @Nullable Long pinned = current.deliveryRevision();
        if (pinned != null) {
            final Optional<FrozenDelivery> existing = AnnouncementDelivery.read(handle, "r.id = :id", pinned);
            if (existing.isPresent() && AnnouncementDelivery.matches(existing.get(), current.targets(), draft)) {
                return pinned;
            }
        }
        return AnnouncementDelivery.pin(handle, current, draft);
    }

    /** Records legacy per-language post outcomes on {@code announcement_channel} and sets {@code sent} on success. */
    public void posted(final long id, final List<BotRequest.PostAnnouncement.Posted> results) {
        if (!results.isEmpty()) {
            jdbi.useTransaction(handle -> AnnouncementLifecycle.posted(handle, id, results));
        }
    }

    /** Records per-language edit outcomes: {@code edited_at} on success, or error reason on failure. */
    public void edited(final long id, final List<BotRequest.EditAnnouncement.Edited> results) {
        if (!results.isEmpty()) {
            jdbi.useTransaction(handle -> AnnouncementLifecycle.edited(handle, id, results));
        }
    }

    /** Returns every saved announcement template, alphabetical by name. */
    public List<Template> templates() {
        return AnnouncementTemplates.all(jdbi);
    }

    /** Returns one saved template, or empty when absent. */
    public Optional<Template> findTemplate(final long id) {
        return AnnouncementTemplates.find(jdbi, id);
    }

    /** Saves a new copy-on-create announcement template and returns its id. */
    public long createTemplate(final String name, final Document document) {
        return AnnouncementTemplates.create(jdbi, name, document);
    }

    /** Updates an existing template's name and document. Returns false when no template has {@code id}. */
    public boolean changeTemplate(final long id, final String name, final Document document) {
        return changeTemplate(id, name, document, null);
    }

    public boolean changeTemplate(
            final long id, final String name, final Document document, final @Nullable Instant expected) {
        return AnnouncementTemplates.change(jdbi, id, name, document, expected);
    }

    /** Deletes a saved template. Returns false when no template has {@code id}. */
    public boolean deleteTemplate(final long id) {
        return deleteTemplate(id, null);
    }

    public boolean deleteTemplate(final long id, final @Nullable Instant expected) {
        return AnnouncementTemplates.delete(jdbi, id, expected);
    }

    /** Reads the approval and targets attached to the announcement. */
    public Optional<FrozenDelivery> delivery(final long announcement) {
        return jdbi.withHandle(handle -> AnnouncementDelivery.read(
                handle, "r.id = (SELECT delivery_revision FROM announcement WHERE id = :id)", announcement));
    }

    /** Reads the approval an announcement holds, or empty when it holds none. */
    public Optional<FrozenDelivery> deliveryOf(final Announcement announcement) {
        final @Nullable Long revision = announcement.deliveryRevision();
        return revision == null ? Optional.empty() : deliveryRevision(revision);
    }

    /** Reads an observed immutable approval even if the announcement has since changed. */
    public Optional<FrozenDelivery> deliveryRevision(final long revision) {
        return jdbi.withHandle(handle -> AnnouncementDelivery.read(handle, "r.id = :id", revision));
    }

    private static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }

    private static boolean matches(final Announcement announcement, final @Nullable Instant expected) {
        return expected == null || announcement.changed().equals(expected);
    }

    private static @Nullable Timestamp timestamp(final @Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private Optional<Announcement> find(
            final Handle handle, final long id, final boolean lock, final boolean includeRemoved) {
        final String filter = includeRemoved ? "id = :id" : "id = :id AND removed IS NULL";
        if (lock
                && handle.createQuery("SELECT id FROM announcement WHERE " + filter + " FOR UPDATE")
                        .bind("id", id)
                        .mapTo(Long.class)
                        .findOne()
                        .isEmpty()) {
            return Optional.empty();
        }
        final Map<Long, List<Target>> targets = AnnouncementTargets.read(handle, id);
        return handle.createQuery("""
                        SELECT id, document::text AS document, changed, sent, scheduled_at,
                               scheduled_by_kind, scheduled_by_id, delivery_revision, source_template, removed
                        FROM announcement
                        WHERE\s""" + filter)
                .bind("id", id)
                .map((rows, _) -> announcement(rows, targets))
                .findOne();
    }

    private static Announcement announcement(final java.sql.ResultSet rows, final Map<Long, List<Target>> targets)
            throws java.sql.SQLException {
        final long id = rows.getLong("id");
        final @Nullable Timestamp sent = rows.getTimestamp("sent");
        final @Nullable Timestamp scheduledAt = rows.getTimestamp("scheduled_at");
        final @Nullable String scheduledByKind = rows.getString("scheduled_by_kind");
        final @Nullable String scheduledById = rows.getString("scheduled_by_id");
        final @Nullable Timestamp removed = rows.getTimestamp("removed");
        return new Announcement(
                id,
                Document.decode(rows.getString("document")),
                rows.getTimestamp("changed").toInstant(),
                sent == null ? null : sent.toInstant(),
                scheduledAt == null ? null : scheduledAt.toInstant(),
                scheduledByKind == null ? null : Actor.of(scheduledByKind, scheduledById),
                targets.getOrDefault(id, List.of()),
                rows.getObject("delivery_revision", Long.class),
                rows.getObject("source_template", Long.class),
                removed == null ? null : removed.toInstant());
    }

    private static void channels(final Handle handle, final long id, final Map<String, String> channels) {
        channels.forEach((language, channel) -> handle.createUpdate("""
                        INSERT INTO announcement_channel (announcement, language, channel)
                        VALUES (:id, :language, :channel)""")
                .bind("id", id)
                .bind("language", language)
                .bind("channel", channel)
                .execute());
    }
}
