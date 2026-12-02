package eu.nordtal.season.database.announce;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.JournalDetail;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** The admins' announcements: drafts, schedules, templates and sent items with live Discord message ids. */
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
     * @param sent when it was first sent, null for a draft
     * @param scheduledAt when a draft is scheduled to send, null when unscheduled or already sent
     * @param scheduledBy Discord id or actor label of who scheduled the draft, null when unscheduled
     * @param targets the channel of each language it goes out in, in the order of their language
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
            @Nullable Long sourceTemplate) {

        public Announcement {
            Objects.requireNonNull(document, "document");
            Objects.requireNonNull(changed, "changed");
            targets = List.copyOf(targets);
        }
    }

    /**
     * One language of an announcement, the channel it goes out in, its Discord message id and delivery state.
     *
     * @param editing whether a live edit of the posted message waits for the bot
     */
    public record Target(
            String language,
            String channel,
            Delivery delivery,
            @Nullable String discordMessageId,
            @Nullable Instant editedAt,
            BotRequest.@Nullable DeliveryError lastError,
            boolean editing) {

        public Target {
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(channel, "channel");
            Objects.requireNonNull(delivery, "delivery");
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
        /** The announcement is a draft. */
        UNSENT,
        /** The bot has a request to post it that it has not answered yet. */
        SENDING,
        /** The bot posted it. */
        POSTED,
        /** The bot could not post it, and no request is open for it. */
        NOT_POSTED
    }

    /**
     * What a send or edit asked the bot for.
     *
     * @param request the bot's request, empty when nothing needed to be sent to Discord
     * @param languages the languages the request covers
     */
    public record Sent(Optional<Long> request, List<String> languages) {

        public Sent {
            languages = List.copyOf(languages);
        }
    }

    /** Returns every announcement, the newest change first. */
    public List<Announcement> all() {
        return jdbi.withHandle(handle -> {
            final Map<Long, List<Target>> targets = targets(handle, null);
            return handle.createQuery("SELECT id, document::text AS document, changed, sent, scheduled_at,"
                            + " scheduled_by_kind, scheduled_by_id, delivery_revision, source_template"
                            + " FROM announcement ORDER BY coalesce(sent, changed) DESC, id DESC")
                    .map((rows, context) -> announcement(
                            rows.getLong("id"),
                            rows.getString("document"),
                            rows.getTimestamp("changed"),
                            rows.getTimestamp("sent"),
                            rows.getTimestamp("scheduled_at"),
                            rows.getString("scheduled_by_kind"),
                            rows.getString("scheduled_by_id"),
                            rows.getObject("delivery_revision", Long.class),
                            rows.getObject("source_template", Long.class),
                            targets))
                    .list();
        });
    }

    /** Returns one announcement, or empty if there is none of that id. */
    public Optional<Announcement> find(final long id) {
        return jdbi.withHandle(handle -> find(handle, id, false));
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
            final long id = handle.createQuery("INSERT INTO announcement (document, changed, source_template)"
                            + " VALUES (CAST(:document AS jsonb), now(), :sourceTemplate)"
                            + " RETURNING id")
                    .bind("document", document.json())
                    .bind("sourceTemplate", sourceTemplate)
                    .mapTo(Long.class)
                    .one();
            channels(handle, id, channels);
            notifyChange(handle);
            return id;
        });
    }

    /** Replaces an unscheduled draft's document and channels. Returns false when absent, sent or scheduled. */
    public boolean change(final long id, final Document document, final Map<String, String> channels) {
        return change(id, document, channels, null).isPresent();
    }

    /** Updates the expected draft and returns the revision written by this operation. */
    public Optional<Instant> change(
            final long id,
            final Document document,
            final Map<String, String> channels,
            final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final Optional<Timestamp> changed = handle.createQuery("""
                            UPDATE announcement SET document = CAST(:document AS jsonb),
                                changed = greatest(clock_timestamp(), changed + interval '1 microsecond')
                            WHERE id = :id AND sent IS NULL AND scheduled_at IS NULL
                                AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)
                            RETURNING changed""")
                    .bind("document", document.json())
                    .bind("id", id)
                    .bind("expected", timestamp(expected))
                    .mapTo(Timestamp.class)
                    .findOne();
            if (changed.isEmpty()) {
                return Optional.empty();
            }
            handle.createUpdate("DELETE FROM announcement_channel WHERE announcement = :id")
                    .bind("id", id)
                    .execute();
            channels(handle, id, channels);
            notifyChange(handle);
            return changed.map(Timestamp::toInstant);
        });
    }

    /** Sets a draft's scheduled send time. Returns false when there is no such draft, or it was already sent. */
    public boolean schedule(final long id, final Instant scheduledAt, final Actor actor) {
        return schedule(id, scheduledAt, actor, null, _ -> null);
    }

    /** Freezes the delivery with the schedule, under the draft's row lock. */
    public boolean schedule(
            final long id,
            final Instant scheduledAt,
            final Actor actor,
            final @Nullable Instant expected,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        Objects.requireNonNull(actor, "actor");
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, true);
            if (found.isEmpty() || found.get().sent() != null || !matches(found.get(), expected)) {
                return false;
            }
            final @Nullable Long revision = found.get().deliveryRevision() != null
                    ? found.get().deliveryRevision()
                    : AnnouncementDelivery.pin(handle, found.get(), freeze.apply(found.get()));
            final int updated = handle.createUpdate("UPDATE announcement SET scheduled_at = :at,"
                            + " scheduled_by_kind = :kind, scheduled_by_id = :actorId, delivery_revision = :revision,"
                            + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond')"
                            + " WHERE id = :id AND sent IS NULL")
                    .bind("revision", revision)
                    .bind("at", Timestamp.from(scheduledAt))
                    .bind("kind", actor.kind().name())
                    .bind("actorId", actor.id())
                    .bind("id", id)
                    .execute();
            if (updated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    /** Clears a draft's scheduled send time. Returns false when there is no such draft, or it was already sent. */
    public boolean unschedule(final long id) {
        return unschedule(id, null);
    }

    public boolean unschedule(final long id, final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final int updated = handle.createUpdate(
                            "UPDATE announcement SET scheduled_at = NULL, scheduled_by_kind = NULL,"
                                    + " scheduled_by_id = NULL, delivery_revision = NULL,"
                                    + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond')"
                                    + " WHERE id = :id AND sent IS NULL"
                                    + " AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)")
                    .bind("expected", timestamp(expected))
                    .bind("id", id)
                    .execute();
            if (updated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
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
            final int updated = handle.createUpdate(
                            "UPDATE announcement SET scheduled_at = NULL, scheduled_by_kind = NULL,"
                                    + " scheduled_by_id = NULL, delivery_revision = NULL,"
                                    + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond')"
                                    + " WHERE id = :id AND sent IS NULL"
                                    + " AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)"
                                    + " AND scheduled_at = :expectedAt"
                                    + " AND scheduled_by_kind = :expectedKind"
                                    + " AND scheduled_by_id IS NOT DISTINCT FROM :expectedBy")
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

    /** Returns unsent drafts whose scheduled send time is at or before {@code now}. */
    public List<Due> dueScheduled(final Instant now) {
        Objects.requireNonNull(now, "now");
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT id, scheduled_at, scheduled_by_kind, scheduled_by_id, changed"
                                + " FROM announcement"
                                + " WHERE sent IS NULL AND scheduled_at IS NOT NULL AND scheduled_at <= :now"
                                + " ORDER BY scheduled_at, id")
                .bind("now", Timestamp.from(now))
                .map((rows, context) -> new Due(
                        rows.getLong("id"),
                        rows.getTimestamp("scheduled_at").toInstant(),
                        Actor.of(rows.getString("scheduled_by_kind"), rows.getString("scheduled_by_id")),
                        rows.getTimestamp("changed").toInstant()))
                .list());
    }

    /** Copies any draft or sent announcement's document and channels into a new draft. */
    public Optional<Long> duplicate(final long id) {
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, false);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            final Announcement source = found.get();
            final long copyId = handle.createQuery("INSERT INTO announcement (document, changed, source_template)"
                            + " VALUES (CAST(:document AS jsonb), now(), :sourceTemplate)"
                            + " RETURNING id")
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

    /** Deletes a draft. Returns false when there is no such draft, or it was sent. */
    public boolean delete(final long id) {
        return delete(id, null);
    }

    public boolean delete(final long id, final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final int deleted = handle.createUpdate("DELETE FROM announcement WHERE id = :id AND sent IS NULL"
                            + " AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)")
                    .bind("expected", timestamp(expected))
                    .bind("id", id)
                    .execute();
            if (deleted == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    /**
     * Sends an announcement, or sends again the languages a send could not post, with its journal line.
     * Returns empty when there is no such announcement or it has no channel.
     */
    public Optional<Sent> send(final long id, final Actor actor, final Schedule schedule) {
        return send(id, actor, schedule, null, false, _ -> null);
    }

    /** Dispatches only the schedule which the caller observed. */
    public Optional<Sent> dispatch(
            final Due due, final Schedule schedule, final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        return send(due.id(), due.scheduledBy(), schedule, due.revision(), true, freeze);
    }

    /** Sends against the caller's observed draft revision and pins its first approval. */
    public Optional<Sent> send(
            final long id,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected,
            final boolean scheduled,
            final Function<Announcement, @Nullable DeliveryDraft> freeze) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(schedule, "schedule");
        return jdbi.inTransaction(handle -> {
            final Optional<Announcement> found = find(handle, id, true);
            if (found.isEmpty()
                    || found.get().targets().isEmpty()
                    || !matches(found.get(), expected)
                    || (scheduled && found.get().scheduledAt() == null)) {
                return Optional.empty();
            }
            final List<BotRequest.PostAnnouncement.Target> open = new ArrayList<>();
            for (final Target target : found.get().targets()) {
                if (target.delivery() == Delivery.UNSENT || target.delivery() == Delivery.NOT_POSTED) {
                    open.add(new BotRequest.PostAnnouncement.Target(target.language(), target.channel()));
                }
            }
            if (open.isEmpty()) {
                return Optional.of(new Sent(Optional.empty(), List.of()));
            }
            final Announcement announcement = found.get();
            final @Nullable Long revision = announcement.deliveryRevision() != null
                    ? announcement.deliveryRevision()
                    : AnnouncementDelivery.pin(handle, announcement, freeze.apply(announcement));
            handle.createUpdate("UPDATE announcement SET sent = coalesce(sent, now()), delivery_revision = :revision,"
                            + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond'),"
                            + " scheduled_at = NULL, scheduled_by_kind = NULL, scheduled_by_id = NULL WHERE id = :id")
                    .bind("revision", revision)
                    .bind("id", id)
                    .execute();
            final List<String> languages = open.stream()
                    .map(BotRequest.PostAnnouncement.Target::language)
                    .toList();
            Journal.write(handle, AuditLine.of(JournalAction.ANNOUNCE, actor, new JournalDetail.Announced(languages)));
            final long request = bot.submitWithin(handle, new BotRequest.PostAnnouncement(id, open), actor, schedule)
                    .id();
            notifyChange(handle);
            return Optional.of(new Sent(Optional.of(request), languages));
        });
    }

    /**
     * Updates a sent announcement's document and asks the bot to edit every posted Discord message in place.
     * Returns empty when there is no such sent announcement.
     */
    public Optional<Sent> editSent(final long id, final Document document, final Actor actor, final Schedule schedule) {
        return editSent(id, document, actor, schedule, null);
    }

    public Optional<Sent> editSent(
            final long id,
            final Document document,
            final Actor actor,
            final Schedule schedule,
            final @Nullable Instant expected) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(schedule, "schedule");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final Optional<Announcement> found = find(handle, id, true);
            if (found.isEmpty() || found.get().sent() == null || !matches(found.get(), expected)) {
                return Optional.empty();
            }
            final List<BotRequest.EditAnnouncement.Target> editable = new ArrayList<>();
            for (final Target target : found.get().targets()) {
                if (target.discordMessageId() != null) {
                    editable.add(new BotRequest.EditAnnouncement.Target(
                            target.language(), target.channel(), target.discordMessageId()));
                }
            }
            if (editable.isEmpty()) {
                return Optional.of(new Sent(Optional.empty(), List.of()));
            }
            handle.createUpdate("UPDATE announcement SET document = CAST(:document AS jsonb), delivery_revision = NULL,"
                            + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond')"
                            + " WHERE id = :id")
                    .bind("document", document.json())
                    .bind("id", id)
                    .execute();
            final List<String> languages = editable.stream()
                    .map(BotRequest.EditAnnouncement.Target::language)
                    .toList();
            Journal.write(handle, AuditLine.of(JournalAction.ANNOUNCE, actor, new JournalDetail.Announced(languages)));
            final long request = bot.submitWithin(
                            handle, new BotRequest.EditAnnouncement(id, editable), actor, schedule)
                    .id();
            notifyChange(handle);
            return Optional.of(new Sent(Optional.of(request), languages));
        });
    }

    /** Records per-language post outcomes: Discord message id on success, or error reason on failure. */
    public void posted(final long id, final List<BotRequest.PostAnnouncement.Posted> results) {
        if (results.isEmpty()) {
            return;
        }
        jdbi.useTransaction(handle -> {
            for (final BotRequest.PostAnnouncement.Posted result : results) {
                if (result.posted()) {
                    handle.createUpdate("UPDATE announcement_channel"
                                    + " SET posted = coalesce(posted, now()),"
                                    + " discord_message_id = coalesce(:messageId, discord_message_id),"
                                    + " last_error = NULL"
                                    + " WHERE announcement = :id AND language = :language")
                            .bind("id", id)
                            .bind("language", result.language())
                            .bind("messageId", result.messageId())
                            .execute();
                } else {
                    handle.createUpdate("UPDATE announcement_channel SET last_error = :error"
                                    + " WHERE announcement = :id AND language = :language")
                            .bind("id", id)
                            .bind("language", result.language())
                            .bind(
                                    "error",
                                    result.error() == null
                                            ? null
                                            : result.error().name())
                            .execute();
                }
            }
            notifyChange(handle);
        });
    }

    /** Records per-language edit outcomes: {@code edited_at} on success, or error reason on failure. */
    public void edited(final long id, final List<BotRequest.EditAnnouncement.Edited> results) {
        if (results.isEmpty()) {
            return;
        }
        jdbi.useTransaction(handle -> {
            for (final BotRequest.EditAnnouncement.Edited result : results) {
                if (result.edited()) {
                    handle.createUpdate("UPDATE announcement_channel SET edited_at = now(), last_error = NULL"
                                    + " WHERE announcement = :id AND language = :language")
                            .bind("id", id)
                            .bind("language", result.language())
                            .execute();
                } else {
                    handle.createUpdate("UPDATE announcement_channel SET last_error = :error"
                                    + " WHERE announcement = :id AND language = :language")
                            .bind("id", id)
                            .bind("language", result.language())
                            .bind(
                                    "error",
                                    result.error() == null
                                            ? null
                                            : result.error().name())
                            .execute();
                }
            }
            notifyChange(handle);
        });
    }

    /** Returns every saved announcement template, newest change first. */
    public List<Template> templates() {
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT id, name, document::text AS document, changed FROM announcement_template"
                                + " ORDER BY lower(name), id")
                .map((rows, context) -> new Template(
                        rows.getLong("id"),
                        rows.getString("name"),
                        Document.decode(rows.getString("document")),
                        rows.getTimestamp("changed").toInstant()))
                .list());
    }

    /** Returns one saved template, or empty when absent. */
    public Optional<Template> findTemplate(final long id) {
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT id, name, document::text AS document, changed FROM announcement_template"
                                + " WHERE id = :id")
                .bind("id", id)
                .map((rows, context) -> new Template(
                        rows.getLong("id"),
                        rows.getString("name"),
                        Document.decode(rows.getString("document")),
                        rows.getTimestamp("changed").toInstant()))
                .findOne());
    }

    /** Saves a new copy-on-create announcement template and returns its id. */
    public long createTemplate(final String name, final Document document) {
        final String clean = cleanTemplateName(name);
        Objects.requireNonNull(document, "document");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final long id = handle.createQuery("INSERT INTO announcement_template (name, document, changed)"
                            + " VALUES (:name, CAST(:document AS jsonb), now()) RETURNING id")
                    .bind("name", clean)
                    .bind("document", document.json())
                    .mapTo(Long.class)
                    .one();
            notifyChange(handle);
            return id;
        });
    }

    /** Updates an existing template's name and document. Returns false when no template has {@code id}. */
    public boolean changeTemplate(final long id, final String name, final Document document) {
        return changeTemplate(id, name, document, null);
    }

    public boolean changeTemplate(
            final long id, final String name, final Document document, final @Nullable Instant expected) {
        final String clean = cleanTemplateName(name);
        Objects.requireNonNull(document, "document");
        return jdbi.inTransaction(handle -> {
            LayoutImages.requireStored(handle, document);
            final int updated = handle.createUpdate("UPDATE announcement_template SET name = :name,"
                            + " document = CAST(:document AS jsonb),"
                            + " changed = greatest(clock_timestamp(), changed + interval '1 microsecond')"
                            + " WHERE id = :id AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)")
                    .bind("expected", timestamp(expected))
                    .bind("name", clean)
                    .bind("document", document.json())
                    .bind("id", id)
                    .execute();
            if (updated == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    /** Deletes a saved template. Returns false when no template has {@code id}. */
    public boolean deleteTemplate(final long id) {
        return deleteTemplate(id, null);
    }

    public boolean deleteTemplate(final long id, final @Nullable Instant expected) {
        return jdbi.inTransaction(handle -> {
            final int deleted = handle.createUpdate("DELETE FROM announcement_template WHERE id = :id"
                            + " AND (CAST(:expected AS timestamptz) IS NULL OR changed = :expected)")
                    .bind("expected", timestamp(expected))
                    .bind("id", id)
                    .execute();
            if (deleted == 0) {
                return false;
            }
            notifyChange(handle);
            return true;
        });
    }

    private static String cleanTemplateName(final String name) {
        final String trimmed = Objects.requireNonNull(name, "name").trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) {
            throw new IllegalArgumentException("template name must be 1 to 120 characters");
        }
        return trimmed;
    }

    private static void notifyChange(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '')")
                .bind("channel", Channel.ANNOUNCE.sqlName())
                .mapTo(String.class)
                .one();
    }

    /** Reads the approval and targets attached to the announcement. */
    public Optional<FrozenDelivery> delivery(final long announcement) {
        return jdbi.withHandle(handle -> AnnouncementDelivery.read(
                handle, "r.id = (SELECT delivery_revision FROM announcement WHERE id = :id)", announcement));
    }

    /** Reads an observed immutable approval even if the announcement has since changed. */
    public Optional<FrozenDelivery> deliveryRevision(final long revision) {
        return jdbi.withHandle(handle -> AnnouncementDelivery.read(handle, "r.id = :id", revision));
    }

    private static boolean matches(final Announcement announcement, final @Nullable Instant expected) {
        return expected == null || announcement.changed().equals(expected);
    }

    private static @Nullable Timestamp timestamp(final @Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private Optional<Announcement> find(final Handle handle, final long id, final boolean lock) {
        // The row lock comes before the targets are read, so a second send waits and then sees the first one's request.
        if (lock
                && handle.createQuery("SELECT id FROM announcement WHERE id = :id FOR UPDATE")
                        .bind("id", id)
                        .mapTo(Long.class)
                        .findOne()
                        .isEmpty()) {
            return Optional.empty();
        }
        final Map<Long, List<Target>> targets = targets(handle, id);
        return handle.createQuery("SELECT id, document::text AS document, changed, sent, scheduled_at,"
                        + " scheduled_by_kind, scheduled_by_id, delivery_revision, source_template"
                        + " FROM announcement WHERE id = :id")
                .bind("id", id)
                .map((rows, context) -> announcement(
                        rows.getLong("id"),
                        rows.getString("document"),
                        rows.getTimestamp("changed"),
                        rows.getTimestamp("sent"),
                        rows.getTimestamp("scheduled_at"),
                        rows.getString("scheduled_by_kind"),
                        rows.getString("scheduled_by_id"),
                        rows.getObject("delivery_revision", Long.class),
                        rows.getObject("source_template", Long.class),
                        targets))
                .findOne();
    }

    private static Announcement announcement(
            final long id,
            final String document,
            final Timestamp changed,
            final @Nullable Timestamp sent,
            final @Nullable Timestamp scheduledAt,
            final @Nullable String scheduledByKind,
            final @Nullable String scheduledById,
            final @Nullable Long deliveryRevision,
            final @Nullable Long sourceTemplate,
            final Map<Long, List<Target>> targets) {
        return new Announcement(
                id,
                Document.decode(document),
                changed.toInstant(),
                sent == null ? null : sent.toInstant(),
                scheduledAt == null ? null : scheduledAt.toInstant(),
                scheduledByKind == null ? null : Actor.of(scheduledByKind, scheduledById),
                targets.getOrDefault(id, List.of()),
                deliveryRevision,
                sourceTemplate);
    }

    /**
     * Reads the targets of one announcement, or of all when {@code id} is null, with how far each got.
     * A language is on its way while a request that posts it is open, and is being edited while a request that edits it
     * is open.
     */
    private static Map<Long, List<Target>> targets(final Handle handle, final @Nullable Long id) {
        final Map<Long, List<Target>> targets = new LinkedHashMap<>();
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
                            new Target(
                                    rows.getString("language"),
                                    rows.getString("channel"),
                                    Delivery.valueOf(rows.getString("delivery")),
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
    private record Row(long announcement, Target target) {}

    private static void channels(final Handle handle, final long id, final Map<String, String> channels) {
        channels.forEach((language, channel) -> handle.createUpdate(
                        "INSERT INTO announcement_channel (announcement, language, channel)"
                                + " VALUES (:id, :language, :channel)")
                .bind("id", id)
                .bind("language", language)
                .bind("channel", channel)
                .execute());
    }
}
