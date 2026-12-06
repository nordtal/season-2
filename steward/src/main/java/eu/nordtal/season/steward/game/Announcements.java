package eu.nordtal.season.steward.game;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPost.Lock;
import eu.nordtal.season.database.announce.AnnouncementPost.RemovalConsequence;
import eu.nordtal.season.database.inbox.BotRequest.DeliveryError;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.steward.EditorialRevision;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.messages.DocumentsApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An admin's announcements: drafts, schedules, templates and sent items with per-language Create effects.
 * A send of a draft or partial announcement posts only open languages and keeps removed receipts readable.
 */
public final class Announcements {

    private static final Logger log = LoggerFactory.getLogger(Announcements.class);

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /** The namespace of the bot's document that a new announcement starts from and is checked against. */
    public static final String TEMPLATE_NAMESPACE = "discord";

    /** The name of that document. */
    public static final String TEMPLATE_NAME = "announcement";

    private static final Pattern CHANNEL = Pattern.compile("[0-9]{1,32}");

    private final AnnouncementBook book;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Predicate<DiscordId> isAdmin;
    private final Consumer<Document> check;
    private final Supplier<Optional<DocumentsApi.DocumentView>> template;
    private final Supplier<Map<String, Value>> globals;
    private final Supplier<List<String>> languages;
    private final Supplier<Map<String, String>> defaultChannels;
    private final Supplier<String> guildId;
    private final Clock clock;
    private final Runnable onChange;
    private final BiFunction<Document, List<String>, AnnouncementBook.@Nullable DeliveryDraft> render;
    private final Function<Document, String> deliverySource;

    public Announcements(
            final AnnouncementBook book,
            final Function<Context, DiscordAuth.Account> accounts,
            final Predicate<DiscordId> isAdmin,
            final Consumer<Document> check,
            final Supplier<Optional<DocumentsApi.DocumentView>> template,
            final Supplier<Map<String, Value>> globals,
            final Supplier<List<String>> languages,
            final Supplier<Map<String, String>> defaultChannels,
            final Supplier<String> guildId,
            final Clock clock,
            final Runnable onChange) {
        this(
                book,
                accounts,
                isAdmin,
                check,
                template,
                globals,
                languages,
                defaultChannels,
                guildId,
                clock,
                onChange,
                (_, _) -> null,
                _ -> "");
    }

    public Announcements(
            final AnnouncementBook book,
            final Function<Context, DiscordAuth.Account> accounts,
            final Predicate<DiscordId> isAdmin,
            final Consumer<Document> check,
            final Supplier<Optional<DocumentsApi.DocumentView>> template,
            final Supplier<Map<String, Value>> globals,
            final Supplier<List<String>> languages,
            final Supplier<Map<String, String>> defaultChannels,
            final Supplier<String> guildId,
            final Clock clock,
            final Runnable onChange,
            final BiFunction<Document, List<String>, AnnouncementBook.@Nullable DeliveryDraft> render,
            final Function<Document, String> deliverySource) {
        this.book = book;
        this.accounts = accounts;
        this.isAdmin = isAdmin;
        this.check = check;
        this.template = template;
        this.globals = globals;
        this.languages = languages;
        this.defaultChannels = defaultChannels;
        this.guildId = guildId;
        this.clock = clock;
        this.onChange = onChange;
        this.render = render;
        this.deliverySource = deliverySource;
    }

    /** The answer to {@code GET /api/announcements}, with inline templates and default channels. */
    public record AnnouncementList(
            List<AnnouncementView> drafts,
            List<AnnouncementView> sent,
            List<AnnouncementTemplateView> templates,
            List<String> languages,
            Map<String, String> defaultChannels,
            @Nullable String guildId,
            DocumentsApi.@Nullable DocumentView template,
            Map<String, Value> globals) {}

    /** @param sent when Discord first confirmed a post, absent for a draft */
    public record AnnouncementView(
            long id,
            Document document,
            Instant changed,
            @Nullable Instant sent,
            @Nullable Instant scheduledAt,
            @Nullable Actor scheduledBy,
            List<AnnouncementTarget> targets,
            @Nullable Map<String, JsonObject> frozenPreviews,
            @Nullable Boolean sourceChanged,
            @Nullable Instant removed,
            List<AnnouncementDeliveryApi.PostReceipt> posts,
            List<RemovalConsequence> removalConsequences) {}

    /** One language of an announcement, its channel, Discord message id, delivery state and active lock. */
    public record AnnouncementTarget(
            String language,
            String channel,
            AnnouncementBook.Delivery delivery,
            @Nullable String discordMessageId,
            @Nullable Instant editedAt,
            @Nullable DeliveryError lastError,
            boolean editing,
            @Nullable Long postId,
            @Nullable Lock lock,
            @Nullable Instant expires,
            @Nullable Instant nextCheck,
            @Nullable String reasonChannel) {}

    /** A saved copy-on-create announcement template. */
    public record AnnouncementTemplateView(long id, String name, Document document, Instant changed) {}

    /** The body of a new or updated template. */
    public record AnnouncementTemplateDraft(String name, Document document) {}

    /** The answer to a newly created template. */
    public record AnnouncementTemplateCreated(long id) {}

    /** The body of a schedule update: {@code null} clears the schedule. */
    public record AnnouncementSchedule(@Nullable Instant scheduledAt) {}

    /** The body of a new or changed announcement: its document and the channel of each language, by tag. */
    public record AnnouncementDraft(
            Document document,
            Map<String, String> channels,
            @Nullable Long sourceTemplate) {}

    /** The answer to a new or duplicated draft. */
    public record AnnouncementCreated(long id) {}

    /** The body of a private test of one language, against the visible draft or the approved message. */
    public record AnnouncementTestRequest(
            String language,
            @Nullable Document document,
            @Nullable Instant revision) {}

    /** A private test as Steward rendered it, which the bot sends to the admin unchanged. */
    public record AnnouncementTest(
            String language,
            String payload,
            @Nullable Instant revision,
            @Nullable Long approval) {}

    /** The answer to a send or live edit: the line id of each language it updates, by tag. */
    public record AnnouncementsAsked(Map<String, String> ids) {}

    /** {@code GET /api/announcements} answers every active announcement, template, default channel and template doc. */
    public void list(final Context ctx) {
        final Map<Long, List<AnnouncementPost.Post>> allPosts = book.allPosts();
        final List<AnnouncementView> all = book.all().stream()
                .map(one -> view(one, allPosts.getOrDefault(one.id(), List.of())))
                .toList();
        final List<AnnouncementTemplateView> savedTemplates =
                book.templates().stream().map(Announcements::templateView).toList();
        DocumentsApi.@Nullable DocumentView doc = null;
        try {
            doc = template.get().orElse(null);
        } catch (final RuntimeException unavailable) {
            log.warn("announcement template document unavailable: cause={}", unavailable.getMessage());
        }
        final String rawGuildId = guildId.get();
        ctx.json(new AnnouncementList(
                all.stream().filter(one -> one.sent() == null).toList(),
                all.stream().filter(one -> one.sent() != null).toList(),
                savedTemplates,
                languages.get(),
                defaultChannels.get(),
                rawGuildId == null || rawGuildId.isBlank() ? null : rawGuildId.strip(),
                doc,
                globals.get()));
    }

    /** {@code GET /api/announcements/{id}} answers one announcement including its delivery receipts after removal. */
    public void read(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement found =
                book.findIncludingRemoved(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        ctx.json(view(found, book.posts(id)));
    }

    /** {@code POST /api/announcements} writes a new draft. */
    public void create(final Context ctx) {
        final AnnouncementDraft draft = draftOf(ctx, null);
        final long id;
        try {
            id = book.create(draft.document(), draft.channels(), draft.sourceTemplate());
        } catch (final IllegalArgumentException missing) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused("discord/announcement", String.valueOf(missing.getMessage())));
        }
        onChange.run();
        ctx.status(201).json(new AnnouncementCreated(id));
    }

    /**
     * {@code PUT /api/announcements/{id}} saves the document in every active state and asks the bot for nothing.
     * Channels of open languages remain editable while unscheduled; posted, sending and scheduled channels stay locked.
     */
    public void change(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement found =
                book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        final AnnouncementDraft draft = draftOf(ctx, found);
        final @Nullable Map<String, String> nextChannels = found.scheduledAt() != null ? null : draft.channels();
        final Optional<Instant> changed;
        try {
            changed = book.change(id, draft.document(), nextChannels, EditorialRevision.time(ctx));
        } catch (final IllegalArgumentException missing) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused("discord/announcement", String.valueOf(missing.getMessage())));
        }
        if (changed.isEmpty()) {
            throw refusal(id);
        }
        onChange.run();
        ctx.header("ETag", "\"%s\"".formatted(changed.get())).status(204);
    }

    /** Renders the payload of {@code POST /api/announcements/{id}/test} that the admin receives. */
    public AnnouncementTest test(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement found =
                book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        final AnnouncementTestRequest body;
        try {
            body = Json.decode(ctx.body(), AnnouncementTestRequest.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (body == null || body.language() == null || !Locales.isValidTag(body.language())) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        final String language = body.language();
        if (body.document() == null) {
            return book.deliveryOf(found)
                    .flatMap(approved -> approved.targets().stream()
                            .filter(target -> target.language().equals(language))
                            .findFirst())
                    .map(target -> new AnnouncementTest(language, target.payload(), null, found.deliveryRevision()))
                    .orElseThrow(() -> new RequestRefused(409, ANSWER.announcementNotApproved(language)));
        }
        final Set<String> allowed = found.sent() != null || found.scheduledAt() != null
                ? allowedFor(channelsOf(found).keySet())
                : configuredLanguages();
        if (!allowed.contains(language)) {
            throw new RequestRefused(400, ANSWER.announcementLanguage(language));
        }
        checkDocumentLanguages(body.document(), allowed);
        check.accept(body.document());
        requireImages(body.document());
        final AnnouncementBook.@Nullable DeliveryDraft drawn = render.apply(body.document(), List.of(language));
        if (drawn == null || !drawn.payloads().containsKey(language)) {
            throw new RequestRefused(
                    422,
                    ANSWER.draftUndrawable(
                            TEMPLATE_NAMESPACE + "/" + TEMPLATE_NAME, "no payload was rendered for " + language));
        }
        final @Nullable Instant revision =
                found.changed().equals(body.revision()) && body.document().equals(found.document())
                        ? found.changed()
                        : null;
        return new AnnouncementTest(language, drawn.payloads().get(language), revision, null);
    }

    private void requireImages(final Document document) {
        try {
            book.requireImages(document);
        } catch (final IllegalArgumentException missing) {
            throw new RequestRefused(
                    400,
                    ANSWER.draftRefused(
                            TEMPLATE_NAMESPACE + "/" + TEMPLATE_NAME, String.valueOf(missing.getMessage())));
        }
    }

    /** {@code POST /api/announcements/{id}/edit} edits a sent announcement in place on Discord. */
    public void edit(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement found =
                book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        if (found.sent() == null) {
            throw new RequestRefused(409, ANSWER.announcementNotEditable());
        }
        final AnnouncementDraft draft = draftOf(ctx, found);
        final AnnouncementBook.Sent edited;
        try {
            edited = book.editSent(
                            id,
                            draft.document(),
                            draft.channels(),
                            accounts.apply(ctx).actor(),
                            Schedule.within(CommandApi.PATIENCE),
                            EditorialRevision.time(ctx),
                            this::freezeDelivery)
                    .orElseThrow(EditorialRevision::changed);
        } catch (final IllegalArgumentException missing) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused("discord/announcement", String.valueOf(missing.getMessage())));
        }
        if (edited.request().isEmpty()) {
            throw new RequestRefused(409, ANSWER.announcementNotEditable());
        }
        onChange.run();
        final Map<String, String> ids = new LinkedHashMap<>();
        edited.requests().forEach((tag, request) -> ids.put(tag, "announce:" + request + ":" + tag));
        ctx.status(202).json(new AnnouncementsAsked(ids));
    }

    /** {@code POST /api/announcements/{id}/cancel} withdraws unclaimed queued sends per language. */
    public void cancel(final Context ctx) {
        final long id = idOf(ctx);
        final @Nullable Set<String> targetLanguages = AnnouncementDeliveryApi.parseLanguages(ctx.body());
        final @Nullable Instant expected = EditorialRevision.time(ctx);
        final AnnouncementPost.CancelResult result = book.cancel(id, expected, targetLanguages);
        if (!result.found()) {
            throw new RequestRefused(404, ANSWER.noAnnouncement(id));
        }
        if (result.conflict()) {
            final Optional<AnnouncementBook.Announcement> live = book.find(id);
            if (expected != null && live.isPresent() && !live.get().changed().equals(expected)) {
                throw EditorialRevision.changed();
            }
            throw new RequestRefused(409, ANSWER.announcementDeliveryStarted());
        }
        onChange.run();
        if (result.changed() != null) {
            ctx.header("ETag", "\"%s\"".formatted(result.changed()));
        }
        ctx.status(200).json(new AnnouncementDeliveryApi.AnnouncementCancelled(result.cancelled()));
    }

    /** {@code DELETE /api/announcements/{id}} removes a draft after verifying confirmed per-language consequences. */
    public void delete(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementPost.@Nullable RemovalPlan confirmed = AnnouncementDeliveryApi.parseRemovalPlan(ctx.body());
        final AnnouncementPost.RemovalResult result =
                book.remove(id, accounts.apply(ctx).actor(), EditorialRevision.time(ctx), confirmed);
        switch (result.status()) {
            case REMOVED -> {
                onChange.run();
                ctx.status(204);
            }
            case NOT_FOUND -> throw new RequestRefused(404, ANSWER.noAnnouncement(id));
            case ALREADY_SENT -> throw new RequestRefused(409, ANSWER.announcementSent());
            case STALE_REVISION -> throw EditorialRevision.changed();
            case CONSEQUENCES_CHANGED -> {
                final AnnouncementBook.Announcement live =
                        book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
                final AnnouncementPost.RemovalPlan plan = result.currentPlan() != null
                        ? result.currentPlan()
                        : book.removalPlan(id).orElse(new AnnouncementPost.RemovalPlan(null, List.of()));
                ctx.status(409)
                        .json(new AnnouncementDeliveryApi.AnnouncementRemovalDrift(
                                "consequencesChanged",
                                ANSWER.announcementConsequencesChanged(),
                                live.changed(),
                                plan.scheduledAt(),
                                plan.consequences()));
            }
        }
    }

    /** {@code POST /api/announcements/{id}/duplicate} copies any draft or sent announcement into a new draft. */
    public void duplicate(final Context ctx) {
        final long id = idOf(ctx);
        final long copyId = book.duplicate(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        onChange.run();
        ctx.status(201).json(new AnnouncementCreated(copyId));
    }

    /** {@code PUT /api/announcements/{id}/schedule} sets or clears a draft's scheduled send time. */
    public void schedule(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement found =
                book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        if (found.sent() != null) {
            throw new RequestRefused(409, ANSWER.announcementSent());
        }
        final AnnouncementSchedule body;
        try {
            body = Json.decode(ctx.body(), AnnouncementSchedule.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (body == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        final Instant expected = EditorialRevision.time(ctx);
        if (body.scheduledAt() == null) {
            final Instant changed = book.unschedule(id, expected).orElseThrow(() -> refusal(id));
            onChange.run();
            ctx.header("ETag", "\"%s\"".formatted(changed)).status(204);
            return;
        }
        if (found.targets().isEmpty()) {
            throw new RequestRefused(400, ANSWER.noAnnouncementChannel());
        }
        if (!body.scheduledAt().isAfter(clock.instant())) {
            throw new RequestRefused(400, ANSWER.announcementSchedulePast());
        }
        final Instant changed = book.schedule(
                        id, body.scheduledAt(), accounts.apply(ctx).actor(), expected, this::freezeDelivery)
                .orElseThrow(() -> refusal(id));
        onChange.run();
        ctx.header("ETag", "\"%s\"".formatted(changed)).status(204);
    }

    /** {@code POST /api/announcement-templates} saves a new copy-on-create template. */
    public void createTemplate(final Context ctx) {
        final AnnouncementTemplateDraft draft = templateDraftOf(ctx);
        final long id;
        try {
            id = book.createTemplate(draft.name(), draft.document());
        } catch (final IllegalArgumentException invalid) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused("discord/announcement", String.valueOf(invalid.getMessage())));
        }
        onChange.run();
        ctx.status(201).json(new AnnouncementTemplateCreated(id));
    }

    /** {@code PUT /api/announcement-templates/{id}} updates an existing template's name and document. */
    public void changeTemplate(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementTemplateDraft draft = templateDraftOf(ctx);
        final boolean updated;
        try {
            updated = book.changeTemplate(id, draft.name(), draft.document(), EditorialRevision.time(ctx));
        } catch (final IllegalArgumentException invalid) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused("discord/announcement", String.valueOf(invalid.getMessage())));
        }
        if (!updated) {
            throw templateRefusal(id);
        }
        onChange.run();
        ctx.status(204);
    }

    /** {@code DELETE /api/announcement-templates/{id}} removes a saved template. */
    public void deleteTemplate(final Context ctx) {
        final long id = idOf(ctx);
        if (!book.deleteTemplate(id, EditorialRevision.time(ctx))) {
            throw templateRefusal(id);
        }
        onChange.run();
        ctx.status(204);
    }

    /** {@code POST /api/announcements/{id}/send} queues per-language Create requests for open languages. */
    public void send(final Context ctx) {
        final long id = idOf(ctx);
        final AnnouncementBook.Announcement announcement =
                book.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        if (announcement.targets().isEmpty()) {
            throw new RequestRefused(400, ANSWER.noAnnouncementChannel());
        }
        final @Nullable Set<String> targetLanguages = AnnouncementDeliveryApi.parseLanguages(ctx.body());
        final @Nullable Instant expected = EditorialRevision.time(ctx);
        final Optional<AnnouncementBook.Sent> sent = book.send(
                id,
                accounts.apply(ctx).actor(),
                Schedule.within(CommandApi.PATIENCE),
                expected,
                false,
                targetLanguages,
                this::freezeDelivery);
        if (sent.isEmpty()) {
            final Optional<AnnouncementBook.Announcement> live = book.find(id);
            if (live.isEmpty()) {
                throw new RequestRefused(404, ANSWER.noAnnouncement(id));
            }
            if (expected != null && !live.get().changed().equals(expected)) {
                throw EditorialRevision.changed();
            }
            if (live.get().scheduledAt() != null
                    && AnnouncementDeliveryApi.isLanguageSubset(live.get(), targetLanguages)) {
                throw new RequestRefused(409, ANSWER.announcementScheduled());
            }
            throw new RequestRefused(409, ANSWER.announcementSending());
        }
        onChange.run();
        final Map<String, String> ids = new LinkedHashMap<>();
        sent.get().requests().forEach((tag, request) -> ids.put(tag, "announce:" + request + ":" + tag));
        ctx.status(202).json(new AnnouncementsAsked(ids));
    }

    /** Dispatches any draft whose scheduled send time has arrived. Safe to call repeatedly. */
    public int dispatchScheduled() {
        int dispatched = 0;
        boolean changed = false;
        for (final AnnouncementBook.Due due : book.dueScheduled(clock.instant())) {
            final @Nullable DiscordId scheduler = due.scheduledBy().person();
            if (scheduler == null || !isAdmin.test(scheduler)) {
                if (book.unscheduleIf(due)) {
                    changed = true;
                    log.warn(
                            "scheduled announcement unscheduled because scheduler is not an active admin:"
                                    + " announcement={} actor={}",
                            due.id(),
                            due.scheduledBy());
                }
                continue;
            }
            final Optional<AnnouncementBook.Sent> sent = dispatch(due);
            if (sent.isPresent() && sent.get().request().isPresent()) {
                dispatched++;
                changed = true;
                log.info("scheduled announcement dispatched: announcement={} actor={}", due.id(), due.scheduledBy());
            } else if (sent.isEmpty() && book.unscheduleIf(due)) {
                changed = true;
                log.warn("scheduled announcement had no channels, schedule cleared: announcement={}", due.id());
            }
        }
        if (changed) {
            onChange.run();
        }
        return dispatched;
    }

    private Optional<AnnouncementBook.Sent> dispatch(final AnnouncementBook.Due due) {
        try {
            return book.dispatch(due, Schedule.within(CommandApi.PATIENCE), this::freezeDelivery);
        } catch (final RequestRefused refused) {
            log.warn("scheduled announcement could not be rendered: announcement={}", due.id());
            return Optional.empty();
        }
    }

    private RuntimeException refusal(final long id) {
        return book.find(id).isPresent()
                ? EditorialRevision.changed()
                : new RequestRefused(404, ANSWER.noAnnouncement(id));
    }

    private RuntimeException templateRefusal(final long id) {
        return book.templates().stream().anyMatch(template -> template.id() == id)
                ? EditorialRevision.changed()
                : new RequestRefused(404, ANSWER.noAnnouncementTemplate(id));
    }

    private AnnouncementView view(
            final AnnouncementBook.Announcement announcement, final List<AnnouncementPost.Post> posts) {
        final AnnouncementBook.@Nullable FrozenDelivery approved = announcement.deliveryRevision() == null
                ? null
                : book.deliveryOf(announcement).orElse(null);
        final Map<String, JsonObject> previews = new LinkedHashMap<>();
        if (approved != null) {
            approved.targets()
                    .forEach(target -> previews.put(
                            target.language(), Json.tree(target.payload()).getAsJsonObject()));
        }
        final List<RemovalConsequence> consequences = announcement.sent() == null && announcement.removed() == null
                ? book.removalPlan(announcement.id())
                        .map(AnnouncementPost.RemovalPlan::consequences)
                        .orElse(List.of())
                : List.of();
        return new AnnouncementView(
                announcement.id(),
                announcement.document(),
                announcement.changed(),
                announcement.sent(),
                announcement.scheduledAt(),
                announcement.scheduledBy(),
                announcement.targets().stream()
                        .map(target -> new AnnouncementTarget(
                                target.language(),
                                target.channel(),
                                target.delivery(),
                                target.discordMessageId(),
                                target.editedAt(),
                                target.lastError(),
                                target.editing(),
                                target.postId(),
                                target.lock(),
                                target.expires(),
                                target.nextCheck(),
                                target.reasonChannel()))
                        .toList(),
                approved == null ? null : previews,
                approved == null ? null : !approvedSourceMatches(approved, announcement),
                announcement.removed(),
                AnnouncementDeliveryApi.toReceipts(posts),
                consequences);
    }

    private AnnouncementBook.@Nullable DeliveryDraft freezeDelivery(final AnnouncementBook.Announcement announcement) {
        final AnnouncementBook.@Nullable DeliveryDraft draft = render.apply(
                announcement.document(),
                announcement.targets().stream()
                        .map(AnnouncementBook.Target::language)
                        .toList());
        return draft == null
                ? null
                : new AnnouncementBook.DeliveryDraft(draft.source() + authorSource(announcement), draft.payloads());
    }

    private boolean approvedSourceMatches(
            final AnnouncementBook.FrozenDelivery approved, final AnnouncementBook.Announcement announcement) {
        final String deps = deliverySource.apply(announcement.document());
        if (approved.source().contains("#")) {
            return approved.source().equals(deps + authorSource(announcement));
        }
        if (!approved.source().equals(deps + templateSource(announcement))) {
            return false;
        }
        return payloadsMatch(approved, announcement);
    }

    private boolean payloadsMatch(
            final AnnouncementBook.FrozenDelivery approved, final AnnouncementBook.Announcement announcement) {
        final List<String> targetLanguages = approved.targets().stream()
                .map(AnnouncementBook.FrozenTarget::language)
                .toList();
        final AnnouncementBook.@Nullable DeliveryDraft current;
        try {
            current = render.apply(announcement.document(), targetLanguages);
        } catch (final RuntimeException unreadable) {
            return false;
        }
        if (current == null) {
            return false;
        }
        for (final AnnouncementBook.FrozenTarget target : approved.targets()) {
            final @Nullable String rendered = current.payloads().get(target.language());
            if (rendered == null || !Json.tree(target.payload()).equals(Json.tree(rendered))) {
                return false;
            }
        }
        return true;
    }

    private String authorSource(final AnnouncementBook.Announcement announcement) {
        return templateSource(announcement) + "#"
                + PackagedTexts.hash(List.of(announcement.document().json()));
    }

    private static Map<String, String> channelsOf(final AnnouncementBook.Announcement announcement) {
        final Map<String, String> channels = new LinkedHashMap<>();
        announcement.targets().forEach(target -> channels.put(target.language(), target.channel()));
        return channels;
    }

    private String templateSource(final AnnouncementBook.Announcement announcement) {
        final @Nullable Long id = announcement.sourceTemplate();
        return id == null
                ? ""
                : book.templates().stream()
                        .filter(template -> template.id() == id)
                        .findFirst()
                        .map(template -> "/" + id + "/" + template.changed())
                        .orElse("/" + id + "/deleted");
    }

    private static AnnouncementTemplateView templateView(final AnnouncementBook.Template template) {
        return new AnnouncementTemplateView(template.id(), template.name(), template.document(), template.changed());
    }

    private static long idOf(final Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse(ctx.pathParam("id") + " is not an announcement id");
        }
    }

    private AnnouncementDraft draftOf(final Context ctx, final AnnouncementBook.@Nullable Announcement existing) {
        final AnnouncementDraft draft;
        try {
            draft = Json.decode(ctx.body(), AnnouncementDraft.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (draft == null || draft.document() == null || draft.channels() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        for (final Map.Entry<String, String> channel : draft.channels().entrySet()) {
            if (!Locales.isValidTag(channel.getKey())
                    || channel.getValue() == null
                    || !CHANNEL.matcher(channel.getValue()).matches()) {
                throw new RequestRefused(400, ANSWER.notJson());
            }
        }
        final Set<String> allowed = existing == null
                ? configuredLanguages()
                : allowedFor(channelsOf(existing).keySet());
        if (existing != null) {
            AnnouncementDeliveryApi.checkEditableChannels(existing, draft.channels(), allowed);
        } else {
            for (final String language : draft.channels().keySet()) {
                if (!allowed.contains(language)) {
                    throw new RequestRefused(400, ANSWER.announcementLanguage(language));
                }
            }
        }
        checkDocumentLanguages(draft.document(), allowed);
        check.accept(draft.document());
        return draft;
    }

    private Set<String> allowedFor(final Set<String> existingTargets) {
        final Set<String> allowed = new LinkedHashSet<>(configuredLanguages());
        allowed.addAll(existingTargets);
        return Set.copyOf(allowed);
    }

    private AnnouncementTemplateDraft templateDraftOf(final Context ctx) {
        final AnnouncementTemplateDraft draft;
        try {
            draft = Json.decode(ctx.body(), AnnouncementTemplateDraft.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (draft == null || draft.name() == null || draft.name().isBlank() || draft.document() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        checkDocumentLanguages(draft.document(), configuredLanguages());
        check.accept(draft.document());
        return draft;
    }

    private Set<String> configuredLanguages() {
        final List<String> configured = languages.get();
        return configured.isEmpty() ? Set.of(Locales.DEFAULT_TAG) : Set.copyOf(configured);
    }

    private static void checkDocumentLanguages(final Document document, final Set<String> allowed) {
        if (document.texts().contains(null)) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        for (final String language : document.languages()) {
            if (!allowed.contains(language)) {
                throw new RequestRefused(400, ANSWER.announcementLanguage(language));
            }
        }
    }
}
