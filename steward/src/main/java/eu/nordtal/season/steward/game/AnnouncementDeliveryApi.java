package eu.nordtal.season.steward.game;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPost.AttemptResult;
import eu.nordtal.season.database.announce.AnnouncementPost.RemovalConsequence;
import eu.nordtal.season.database.announce.AnnouncementPost.State;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.BotRequest.DeliveryError;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Wire DTOs, request parsing, channel lock checks and command status mapping for announcement Create effects. */
public final class AnnouncementDeliveryApi {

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
        return succeeded(row, language).filter(ok -> !ok).map(_ -> SAID.notAnnounced(Locales.ownName(locale)));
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
            return row
                    .answer(BotRequest.EditAnnouncement.Answer.class)
                    .map(BotRequest.EditAnnouncement.Answer::targets)
                    .orElse(List.of())
                    .stream()
                    .filter(line -> line.language().equals(language))
                    .findFirst()
                    .map(BotRequest.EditAnnouncement.Edited::edited);
        }
        return Optional.empty();
    }
}
