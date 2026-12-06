package eu.nordtal.season.steward.game;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementEdit;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPost.AttemptResult;
import eu.nordtal.season.database.announce.AnnouncementPost.RemovalConsequence;
import eu.nordtal.season.database.announce.AnnouncementPost.State;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.BotRequest.DeliveryError;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.steward.EditorialRevision;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.Context;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Wire DTOs, request parsing, channel lock checks and command status mapping for announcement delivery effects. */
public final class AnnouncementDeliveryApi {

    private static final Pattern SNOWFLAKE = Pattern.compile("[0-9]{1,32}");
    private static final int MAX_APPROVAL_KEY = 64;

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();
    private static final StewardTexts.Steward.Said SAID =
            StewardTexts.TEXTS.steward().said();

    private AnnouncementDeliveryApi() {}

    /** One recorded Discord send attempt exposed on an announcement receipt. */
    public record PostAttemptReceipt(
            long id,
            @Nullable Long request,
            String historyFloor,
            Instant started,
            @Nullable Instant finished,
            @Nullable AttemptResult result,
            @Nullable DeliveryError error,
            @Nullable String messageId) {}

    /** One typed {@code announcement_post} receipt with its recorded attempts. */
    public record PostReceipt(
            long id,
            String language,
            String channel,
            @Nullable Long revision,
            @Nullable Long request,
            State state,
            @Nullable DeliveryError reason,
            @Nullable String messageId,
            @Nullable Instant nextCheck,
            @Nullable Instant watchUntil,
            Instant created,
            @Nullable Instant settled,
            boolean legacy,
            List<PostAttemptReceipt> attempts) {}

    /** Optional request body for {@code POST /api/announcements/{id}/send} targeting specific languages. */
    public record AnnouncementSendRequest(@Nullable List<String> languages) {}

    /** Optional request body for {@code POST /api/announcements/{id}/cancel} targeting specific languages. */
    public record AnnouncementCancelRequest(@Nullable List<String> languages) {}

    /** Response of {@code POST /api/announcements/{id}/cancel}: languages whose queued send was withdrawn. */
    public record AnnouncementCancelled(List<String> cancelled) {}

    /** Request body for {@code DELETE /api/announcements/{id}} carrying the confirmed per-language consequences. */
    public record AnnouncementRemoval(@Nullable Instant scheduledAt, List<RemovalConsequence> consequences) {}

    /** 409 response when delivery state changed before an admin confirmed announcement removal. */
    public record AnnouncementRemovalDrift(
            String code,
            MessageRef message,
            Instant changed,
            @Nullable Instant scheduledAt,
            List<RemovalConsequence> consequences) {}

    /** One recorded operator-approved live PATCH receipt exposed on an announcement view. */
    public record EditReceipt(
            long id,
            String language,
            String channel,
            String messageId,
            long revision,
            @Nullable Long request,
            Actor actor,
            @Nullable Long acknowledgedEdit,
            AnnouncementEdit.State state,
            @Nullable DeliveryError error,
            @Nullable Instant discordEditedAt,
            Instant created,
            @Nullable Instant claimed,
            @Nullable Instant settled) {}

    /** Original posted Discord message target confirmed by an operator before approving a live PATCH. */
    public record EditTargetExpectation(String language, String channel, String messageId) {}

    /** Explicit operator acknowledgement of an unresolved earlier PATCH on a posted target. */
    public record EditAcknowledgement(long editId, AnnouncementEdit.@Nullable State state) {}

    /** Body of {@code POST /api/announcements/{id}/edit} with optional idempotency key and acknowledgements. */
    public record AnnouncementEditRequest(
            Document document,
            Map<String, String> channels,
            @Nullable String approvalKey,
            @Nullable List<EditTargetExpectation> expectedTargets,
            @Nullable Map<String, EditAcknowledgement> acknowledgements) {}

    /** 409 response when a live PATCH needs explicit unresolved-write acknowledgement or target/state refresh. */
    public record AnnouncementEditConflict(
            String code,
            MessageRef message,
            Instant changed,
            List<EditTargetExpectation> currentTargets,
            List<AnnouncementEdit.UnresolvedEdit> unresolvedEdits) {}

    /** Optional request body for {@code POST /api/announcements/{id}/inspect} naming posted languages to read back. */
    public record AnnouncementInspectRequest(@Nullable List<String> languages) {}

    static List<EditReceipt> toEditReceipts(final List<AnnouncementEdit.Edit> edits) {
        return edits.stream()
                .map(edit -> new EditReceipt(
                        edit.id(),
                        edit.language(),
                        edit.channel(),
                        edit.messageId(),
                        edit.revision(),
                        edit.request(),
                        edit.actor(),
                        edit.acknowledgedEdit(),
                        edit.state(),
                        edit.error(),
                        edit.discordEditedAt(),
                        edit.created(),
                        edit.claimed(),
                        edit.settled()))
                .toList();
    }

    /** Parses and validates the body of {@code POST /api/announcements/{id}/edit}. */
    static AnnouncementEdit.SubmitRequest parseEditRequest(final String body) {
        final AnnouncementEditRequest parsed;
        try {
            parsed = Json.decode(body, AnnouncementEditRequest.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (parsed == null || parsed.document() == null || parsed.channels() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        final @Nullable String approvalKey = normalizeApprovalKey(parsed.approvalKey());
        final @Nullable List<AnnouncementEdit.ExpectedTarget> expectedTargets =
                parseExpectedTargets(parsed.expectedTargets());
        final Map<String, AnnouncementEdit.Acknowledgement> acks = parseAcknowledgements(parsed.acknowledgements());
        return new AnnouncementEdit.SubmitRequest(
                parsed.document(), parsed.channels(), approvalKey, expectedTargets, acks);
    }

    private static @Nullable String normalizeApprovalKey(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String trimmed = raw.strip();
        if (trimmed.length() > MAX_APPROVAL_KEY) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        return trimmed;
    }

    private static @Nullable List<AnnouncementEdit.ExpectedTarget> parseExpectedTargets(
            final @Nullable List<EditTargetExpectation> raw) {
        if (raw == null) {
            return null;
        }
        final List<AnnouncementEdit.ExpectedTarget> parsed = new java.util.ArrayList<>();
        for (final EditTargetExpectation item : raw) {
            if (item == null
                    || item.language() == null
                    || !Locales.isValidTag(item.language())
                    || item.channel() == null
                    || !SNOWFLAKE.matcher(item.channel()).matches()
                    || item.messageId() == null
                    || !SNOWFLAKE.matcher(item.messageId()).matches()) {
                throw new RequestRefused(400, ANSWER.notJson());
            }
            parsed.add(new AnnouncementEdit.ExpectedTarget(item.language(), item.channel(), item.messageId()));
        }
        return List.copyOf(parsed);
    }

    private static Map<String, AnnouncementEdit.Acknowledgement> parseAcknowledgements(
            final @Nullable Map<String, EditAcknowledgement> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        final Map<String, AnnouncementEdit.Acknowledgement> parsed = new LinkedHashMap<>();
        for (final Map.Entry<String, EditAcknowledgement> entry : raw.entrySet()) {
            if (entry.getKey() == null
                    || !Locales.isValidTag(entry.getKey())
                    || entry.getValue() == null
                    || entry.getValue().editId() <= 0) {
                throw new RequestRefused(400, ANSWER.notJson());
            }
            parsed.put(
                    entry.getKey(),
                    new AnnouncementEdit.Acknowledgement(
                            entry.getValue().editId(), entry.getValue().state()));
        }
        return Map.copyOf(parsed);
    }

    /** Builds a private test payload from the approved or observed immutable revision of {@code found}. */
    static Announcements.AnnouncementTest frozenTest(
            final AnnouncementBook book,
            final AnnouncementBook.Announcement found,
            final String language,
            final boolean observed) {
        final @Nullable Long revision = observed
                ? found.targets().stream()
                        .filter(target -> target.language().equals(language)
                                && target.observedState() == AnnouncementEdit.ObservedState.PRESENT
                                && target.observedRevision() != null)
                        .map(AnnouncementBook.Target::observedRevision)
                        .findFirst()
                        .orElse(null)
                : found.deliveryRevision();
        if (revision == null) {
            throw new RequestRefused(409, ANSWER.announcementNotApproved(language));
        }
        return book.deliveryRevision(revision)
                .flatMap(delivery -> delivery.targets().stream()
                        .filter(target -> target.language().equals(language))
                        .findFirst())
                .map(target -> new Announcements.AnnouncementTest(language, target.payload(), null, revision))
                .orElseThrow(() -> new RequestRefused(409, ANSWER.announcementNotApproved(language)));
    }

    /** Writes the HTTP answer for a {@code POST /api/announcements/{id}/edit} submission result. */
    static void writeEditResult(
            final Context ctx,
            final long id,
            final AnnouncementEdit.SubmitRequest request,
            final AnnouncementEdit.SubmitResult result,
            final Runnable onChange) {
        switch (result.status()) {
            case QUEUED, RESUMED -> {
                if (result.status() == AnnouncementEdit.SubmitResult.Status.QUEUED) {
                    onChange.run();
                }
                if (result.changed() != null) {
                    ctx.header("ETag", "\"%s\"".formatted(result.changed()));
                }
                final Map<String, String> ids = new LinkedHashMap<>();
                result.requests().forEach((tag, reqId) -> ids.put(tag, "announce:" + reqId + ":" + tag));
                ctx.status(202).json(new Announcements.AnnouncementsAsked(ids));
            }
            case NOT_FOUND -> throw new RequestRefused(404, ANSWER.noAnnouncement(id));
            case NOT_SENT -> throw new RequestRefused(409, ANSWER.announcementNotEditable());
            case CHANNELS_LOCKED -> throw new RequestRefused(409, ANSWER.announcementSent());
            case ALL_TARGETS_DELETED -> throw new RequestRefused(409, ANSWER.announcementDeletedInDiscord());
            case NO_EDITABLE_TARGETS -> throw new RequestRefused(409, ANSWER.announcementNotEditable());
            case ACKNOWLEDGEMENT_REQUIRED ->
                writeEditConflict(
                        ctx, "editAcknowledgementRequired", ANSWER.announcementEditAcknowledgementRequired(), result);
            case TARGETS_CHANGED ->
                writeEditConflict(ctx, "targetsChanged", ANSWER.announcementEditTargetsChanged(), result);
            case APPROVAL_KEY_CONFLICT ->
                writeEditConflict(ctx, "editStateChanged", ANSWER.announcementEditStateChanged(), result);
            case STALE_REVISION -> {
                if (request.expectedTargets() != null
                        || !request.acknowledgements().isEmpty()) {
                    writeEditConflict(ctx, "editStateChanged", ANSWER.announcementEditStateChanged(), result);
                    return;
                }
                throw EditorialRevision.changed();
            }
        }
    }

    private static void writeEditConflict(
            final Context ctx,
            final String code,
            final MessageRef message,
            final AnnouncementEdit.SubmitResult result) {
        final List<EditTargetExpectation> targets = result.currentTargets().stream()
                .map(each -> new EditTargetExpectation(each.language(), each.channel(), each.messageId()))
                .toList();
        ctx.status(409)
                .json(new AnnouncementEditConflict(
                        code,
                        message,
                        result.changed() != null ? result.changed() : Instant.EPOCH,
                        targets,
                        result.unresolvedEdits()));
    }

    static Announcements.AnnouncementTarget targetView(final AnnouncementBook.Target target) {
        return new Announcements.AnnouncementTarget(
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
                target.reasonChannel(),
                target.approvedEditRevision(),
                target.observedState(),
                target.observedRevision(),
                target.observedAt(),
                target.observedDiscordEditedAt(),
                target.readbackRequested(),
                target.unresolvedEditId(),
                target.unresolvedEditState(),
                target.unresolvedEditRevision());
    }

    static boolean approvedSourceMatches(
            final AnnouncementBook.FrozenDelivery approved,
            final AnnouncementBook.Announcement announcement,
            final java.util.function.Function<Document, String> deliverySource,
            final java.util.function.Supplier<List<AnnouncementBook.Template>> templates,
            final java.util.function.BiFunction<Document, List<String>, AnnouncementBook.@Nullable DeliveryDraft>
                    render) {
        final String deps = deliverySource.apply(announcement.document());
        if (approved.source().contains("#")) {
            return approved.source().equals(deps + authorSource(announcement, templates));
        }
        if (!approved.source().equals(deps + templateSource(announcement, templates))) {
            return false;
        }
        return payloadsMatch(approved, announcement, render);
    }

    static String authorSource(
            final AnnouncementBook.Announcement announcement,
            final java.util.function.Supplier<List<AnnouncementBook.Template>> templates) {
        return templateSource(announcement, templates) + "#"
                + PackagedTexts.hash(List.of(announcement.document().json()));
    }

    private static String templateSource(
            final AnnouncementBook.Announcement announcement,
            final java.util.function.Supplier<List<AnnouncementBook.Template>> templates) {
        final @Nullable Long id = announcement.sourceTemplate();
        return id == null
                ? ""
                : templates.get().stream()
                        .filter(template -> template.id() == id)
                        .findFirst()
                        .map(template -> "/" + id + "/" + template.changed())
                        .orElse("/" + id + "/deleted");
    }

    private static boolean payloadsMatch(
            final AnnouncementBook.FrozenDelivery approved,
            final AnnouncementBook.Announcement announcement,
            final java.util.function.BiFunction<Document, List<String>, AnnouncementBook.@Nullable DeliveryDraft>
                    render) {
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

    /** Builds per-language observed frozen previews for targets with a matched {@code PRESENT} revision. */
    static @Nullable Map<String, JsonObject> observedPreviews(
            final AnnouncementBook.Announcement announcement,
            final Map<Long, AnnouncementBook.FrozenDelivery> revisions) {
        final Map<String, JsonObject> previews = new LinkedHashMap<>();
        for (final AnnouncementBook.Target target : announcement.targets()) {
            if (target.observedState() != AnnouncementEdit.ObservedState.PRESENT || target.observedRevision() == null) {
                continue;
            }
            final AnnouncementBook.@Nullable FrozenDelivery delivery = revisions.get(target.observedRevision());
            if (delivery == null) {
                continue;
            }
            delivery.targets().stream()
                    .filter(each -> each.language().equals(target.language()))
                    .findFirst()
                    .ifPresent(each -> previews.put(
                            target.language(), Json.tree(each.payload()).getAsJsonObject()));
        }
        return previews.isEmpty() ? null : previews;
    }

    /** Collects every revision id needed to render approved and observed previews for {@code announcements}. */
    static Set<Long> neededRevisionIds(final List<AnnouncementBook.Announcement> announcements) {
        final Set<Long> ids = new LinkedHashSet<>();
        for (final AnnouncementBook.Announcement each : announcements) {
            if (each.deliveryRevision() != null) {
                ids.add(each.deliveryRevision());
            }
            for (final AnnouncementBook.Target target : each.targets()) {
                if (target.approvedEditRevision() != null) {
                    ids.add(target.approvedEditRevision());
                }
                if (target.observedRevision() != null) {
                    ids.add(target.observedRevision());
                }
            }
        }
        return ids;
    }

    static List<PostReceipt> toReceipts(final List<AnnouncementPost.Post> posts) {
        return posts.stream().map(AnnouncementDeliveryApi::toReceipt).toList();
    }

    private static PostReceipt toReceipt(final AnnouncementPost.Post post) {
        return new PostReceipt(
                post.id(),
                post.language(),
                post.channel(),
                post.revision(),
                post.request(),
                post.state(),
                post.reason(),
                post.messageId(),
                post.nextCheck(),
                post.watchUntil(),
                post.created(),
                post.settled(),
                post.legacy(),
                post.attempts().stream()
                        .map(AnnouncementDeliveryApi::toAttemptReceipt)
                        .toList());
    }

    private static PostAttemptReceipt toAttemptReceipt(final AnnouncementPost.Attempt attempt) {
        return new PostAttemptReceipt(
                attempt.id(),
                attempt.request(),
                attempt.historyFloor(),
                attempt.started(),
                attempt.finished(),
                attempt.result(),
                attempt.error(),
                attempt.messageId());
    }

    static @Nullable Set<String> parseLanguages(final String body) {
        if (body.isBlank()) {
            return null;
        }
        final AnnouncementSendRequest parsed;
        try {
            parsed = Json.decode(body, AnnouncementSendRequest.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (parsed == null || parsed.languages() == null || parsed.languages().isEmpty()) {
            return null;
        }
        final Set<String> tags = new LinkedHashSet<>();
        for (final String tag : parsed.languages()) {
            if (tag == null || !Locales.isValidTag(tag)) {
                throw new RequestRefused(400, ANSWER.notJson());
            }
            tags.add(tag);
        }
        return Set.copyOf(tags);
    }

    static AnnouncementPost.@Nullable RemovalPlan parseRemovalPlan(final String body) {
        if (body.isBlank()) {
            return null;
        }
        final AnnouncementRemoval parsed;
        try {
            parsed = Json.decode(body, AnnouncementRemoval.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (parsed == null || parsed.consequences() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        for (final RemovalConsequence item : parsed.consequences()) {
            if (item == null || item.language() == null || item.channel() == null || item.consequence() == null) {
                throw new RequestRefused(400, ANSWER.notJson());
            }
        }
        return new AnnouncementPost.RemovalPlan(parsed.scheduledAt(), parsed.consequences());
    }

    /** Verifies that locked channels (scheduled, posted or sending) stay unchanged in {@code nextChannels}. */
    static void checkEditableChannels(
            final AnnouncementBook.Announcement found,
            final Map<String, String> nextChannels,
            final Set<String> allowedLanguages) {
        if (found.scheduledAt() != null) {
            final Map<String, String> existing = new java.util.LinkedHashMap<>();
            found.targets().forEach(target -> existing.put(target.language(), target.channel()));
            if (!nextChannels.equals(existing)) {
                throw new RequestRefused(409, ANSWER.announcementScheduled());
            }
            return;
        }
        for (final AnnouncementBook.Target target : found.targets()) {
            if (target.delivery() == AnnouncementBook.Delivery.POSTED
                    && !target.channel().equals(nextChannels.get(target.language()))) {
                throw new RequestRefused(409, ANSWER.announcementSent());
            }
            if (target.delivery() == AnnouncementBook.Delivery.SENDING
                    && !target.channel().equals(nextChannels.get(target.language()))) {
                throw new RequestRefused(409, ANSWER.announcementSending());
            }
        }
        for (final String language : nextChannels.keySet()) {
            if (!allowedLanguages.contains(language)) {
                throw new RequestRefused(400, ANSWER.announcementLanguage(language));
            }
        }
    }

    /** Returns whether {@code targetLanguages} names a strict subset of {@code announcement}'s configured targets. */
    static boolean isLanguageSubset(
            final AnnouncementBook.Announcement announcement, final @Nullable Set<String> targetLanguages) {
        return targetLanguages != null
                && !targetLanguages.isEmpty()
                && announcement.targets().stream().anyMatch(target -> !targetLanguages.contains(target.language()));
    }

    /** Returns the status of one language's line for {@code GET /api/commands/{id}}. */
    static InboxStatus status(
            final Request<BotRequest> row, final String language, final @Nullable AnnouncementBook book) {
        if (row.payload() instanceof final BotRequest.PostAnnouncementLanguage lang) {
            return switch (row.status()) {
                case PENDING, RUNNING, FAILED, EXPIRED -> row.status();
                case REFUSED -> InboxStatus.FAILED;
                case CANCELLED -> InboxStatus.EXPIRED;
                case DONE -> {
                    final Optional<AnnouncementPost.Post> post =
                            book == null ? Optional.empty() : book.findPost(lang.post());
                    if (post.isEmpty()) {
                        yield InboxStatus.DONE;
                    }
                    yield switch (post.get().state()) {
                        case POSTED, UNSETTLED -> InboxStatus.DONE;
                        case ABSENT -> InboxStatus.FAILED;
                        case PENDING, IN_FLIGHT -> InboxStatus.RUNNING;
                    };
                }
            };
        }
        if (row.payload() instanceof final BotRequest.EditAnnouncement editReq) {
            return switch (row.status()) {
                case PENDING, RUNNING, FAILED, EXPIRED -> row.status();
                case REFUSED -> InboxStatus.FAILED;
                case CANCELLED -> InboxStatus.EXPIRED;
                case DONE -> {
                    final Optional<AnnouncementEdit.Edit> edit =
                            findEdit(book, editReq.announcement(), row.id(), language);
                    if (edit.isEmpty()) {
                        yield succeeded(row, language).orElse(true) ? InboxStatus.DONE : InboxStatus.FAILED;
                    }
                    yield switch (edit.get().state()) {
                        case APPLIED, UNSETTLED -> InboxStatus.DONE;
                        case PENDING, IN_FLIGHT -> InboxStatus.RUNNING;
                        case FAILED, DELETED_TARGET -> InboxStatus.FAILED;
                        case SUPERSEDED -> InboxStatus.EXPIRED;
                    };
                }
            };
        }
        return switch (row.status()) {
            case PENDING, RUNNING, FAILED, EXPIRED -> row.status();
            case DONE -> succeeded(row, language).orElse(true) ? InboxStatus.DONE : InboxStatus.FAILED;
            case REFUSED -> InboxStatus.FAILED;
            case CANCELLED -> InboxStatus.EXPIRED;
        };
    }

    /** Returns why the bot did not post or edit {@code language}, or empty while posted or still checking. */
    static Optional<MessageRef> result(
            final Request<BotRequest> row, final String language, final @Nullable AnnouncementBook book) {
        final Locale locale = Locales.parse(language);
        if (row.payload() instanceof final BotRequest.PostAnnouncementLanguage lang) {
            if (row.status() != InboxStatus.DONE || book == null) {
                return Optional.empty();
            }
            return book.findPost(lang.post())
                    .filter(post -> post.state() == State.ABSENT)
                    .map(_ -> SAID.notAnnounced(Locales.ownName(locale)));
        }
        if (row.payload() instanceof final BotRequest.EditAnnouncement editReq) {
            if (row.status() != InboxStatus.DONE) {
                return Optional.empty();
            }
            final Optional<AnnouncementEdit.Edit> edit = findEdit(book, editReq.announcement(), row.id(), language);
            if (edit.isPresent()) {
                return switch (edit.get().state()) {
                    case DELETED_TARGET -> Optional.of(SAID.announcementDeleted(Locales.ownName(locale)));
                    case FAILED -> Optional.of(SAID.notEdited(Locales.ownName(locale)));
                    case APPLIED, UNSETTLED, PENDING, IN_FLIGHT, SUPERSEDED -> Optional.empty();
                };
            }
            return editAnswerTarget(row, language)
                    .filter(target -> !target.edited())
                    .map(target -> target.error() == DeliveryError.MESSAGE_NOT_FOUND
                            ? SAID.announcementDeleted(Locales.ownName(locale))
                            : SAID.notEdited(Locales.ownName(locale)));
        }
        return succeeded(row, language).filter(ok -> !ok).map(_ -> SAID.notAnnounced(Locales.ownName(locale)));
    }

    private static Optional<AnnouncementEdit.Edit> findEdit(
            final @Nullable AnnouncementBook book,
            final long announcementId,
            final long requestId,
            final String language) {
        if (book == null) {
            return Optional.empty();
        }
        return book.edits(announcementId).stream()
                .filter(edit -> Objects.equals(edit.request(), requestId)
                        && edit.language().equals(language))
                .findFirst();
    }

    private static Optional<BotRequest.EditAnnouncement.Edited> editAnswerTarget(
            final Request<BotRequest> row, final String language) {
        return row
                .answer(BotRequest.EditAnnouncement.Answer.class)
                .map(BotRequest.EditAnnouncement.Answer::targets)
                .orElse(List.of())
                .stream()
                .filter(line -> line.language().equals(language))
                .findFirst();
    }

    private static Optional<Boolean> succeeded(final Request<BotRequest> row, final String language) {
        if (row.payload() instanceof BotRequest.PostAnnouncement) {
            return row
                    .answer(BotRequest.PostAnnouncement.Answer.class)
                    .map(BotRequest.PostAnnouncement.Answer::targets)
                    .orElse(List.of())
                    .stream()
                    .filter(line -> line.language().equals(language))
                    .findFirst()
                    .map(BotRequest.PostAnnouncement.Posted::posted);
        }
        if (row.payload() instanceof BotRequest.EditAnnouncement) {
            return editAnswerTarget(row, language).map(BotRequest.EditAnnouncement.Edited::edited);
        }
        return Optional.empty();
    }
}
