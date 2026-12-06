package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.document.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongFunction;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.slf4j.Logger;

/** Posts and edits an admin's announcement in each target Discord channel, recording message ids and errors. */
public final class AdminAnnouncements {

    private final LongFunction<Optional<Document>> documents;
    private final BiFunction<Document, String, MessageCreateData> draw;
    private final Announcements channels;
    private final BiConsumer<Long, List<BotRequest.PostAnnouncement.Posted>> posted;
    private final BiConsumer<Long, List<BotRequest.EditAnnouncement.Edited>> edited;
    private final Logger log;
    private final LongFunction<Optional<AnnouncementBook.FrozenDelivery>> frozen;
    private final Function<String, Optional<FileUpload>> uploads;

    /**
     * @param documents reads the document of an announcement by its id
     * @param draw draws a document in one language, by its tag
     * @param posted records per-language post outcomes (message ids and errors)
     * @param edited records per-language edit outcomes (timestamps and errors)
     */
    public AdminAnnouncements(
            final LongFunction<Optional<Document>> documents,
            final BiFunction<Document, String, MessageCreateData> draw,
            final Announcements channels,
            final BiConsumer<Long, List<BotRequest.PostAnnouncement.Posted>> posted,
            final BiConsumer<Long, List<BotRequest.EditAnnouncement.Edited>> edited,
            final Logger log) {
        this(documents, draw, channels, posted, edited, log, _ -> Optional.empty(), _ -> Optional.empty());
    }

    public AdminAnnouncements(
            final LongFunction<Optional<Document>> documents,
            final BiFunction<Document, String, MessageCreateData> draw,
            final Announcements channels,
            final BiConsumer<Long, List<BotRequest.PostAnnouncement.Posted>> posted,
            final BiConsumer<Long, List<BotRequest.EditAnnouncement.Edited>> edited,
            final Logger log,
            final LongFunction<Optional<AnnouncementBook.FrozenDelivery>> frozen,
            final Function<String, Optional<FileUpload>> uploads) {
        this.documents = Objects.requireNonNull(documents, "documents");
        this.draw = Objects.requireNonNull(draw, "draw");
        this.channels = Objects.requireNonNull(channels, "channels");
        this.posted = Objects.requireNonNull(posted, "posted");
        this.edited = Objects.requireNonNull(edited, "edited");
        this.log = Objects.requireNonNull(log, "log");
        this.frozen = frozen;
        this.uploads = uploads;
    }

    /** Posts every target of a request and records message ids or error reasons per language. */
    public BotRequest.PostAnnouncement.Answer post(final BotRequest.PostAnnouncement request) {
        final Optional<AnnouncementBook.FrozenDelivery> approval = frozen.apply(request.announcement());
        final Optional<Document> document =
                approval.isPresent() ? Optional.empty() : documents.apply(request.announcement());
        final List<BotRequest.PostAnnouncement.Posted> answers = new ArrayList<>();
        for (final BotRequest.PostAnnouncement.Target target : request.targets()) {
            final Announcements.Delivery delivery = approval.isPresent()
                    ? postFrozen(approval.get(), target.language())
                    : document.map(doc -> post(doc, target))
                            .orElseGet(
                                    () -> Announcements.Delivery.failed(BotRequest.DeliveryError.ANNOUNCEMENT_MISSING));
            final BotRequest.PostAnnouncement.Posted result = new BotRequest.PostAnnouncement.Posted(
                    target.language(), delivery.ok(), delivery.messageId(), delivery.error());
            if (approval.isPresent() || document.isPresent()) {
                posted.accept(request.announcement(), List.of(result));
            }
            answers.add(result);
        }
        return new BotRequest.PostAnnouncement.Answer(answers);
    }

    private Announcements.Delivery postFrozen(final AnnouncementBook.FrozenDelivery approval, final String language) {
        final AnnouncementBook.FrozenTarget target = approval.targets().stream()
                .filter(each -> each.language().equals(language))
                .findFirst()
                .orElseThrow();
        final MessageCreateData message;
        try {
            message = FrozenMessage.open(target.payload(), uploads);
        } catch (final RuntimeException broken) {
            log.error("approved announcement payload could not be opened: language={}", language, broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        return channels.post(target.channel(), language, message);
    }

    /** Edits every target of a sent announcement in place and records outcomes per language. */
    public BotRequest.EditAnnouncement.Answer edit(final BotRequest.EditAnnouncement request) {
        final Optional<AnnouncementBook.FrozenDelivery> approval = frozen.apply(request.announcement());
        final Optional<Document> document =
                approval.isPresent() ? Optional.empty() : documents.apply(request.announcement());
        if (approval.isEmpty() && document.isEmpty()) {
            log.error("announcement missing, edit skipped: announcement={}", request.announcement());
        }
        final List<BotRequest.EditAnnouncement.Edited> answers = new ArrayList<>();
        for (final BotRequest.EditAnnouncement.Target target : request.targets()) {
            final Announcements.Delivery delivery = approval.isPresent()
                    ? editFrozen(approval.get(), target)
                    : document.map(doc -> edit(doc, target))
                            .orElseGet(
                                    () -> Announcements.Delivery.failed(BotRequest.DeliveryError.ANNOUNCEMENT_MISSING));
            answers.add(new BotRequest.EditAnnouncement.Edited(target.language(), delivery.ok(), delivery.error()));
        }
        if (approval.isPresent() || document.isPresent()) {
            edited.accept(request.announcement(), answers);
        }
        return new BotRequest.EditAnnouncement.Answer(answers);
    }

    private Announcements.Delivery editFrozen(
            final AnnouncementBook.FrozenDelivery approval, final BotRequest.EditAnnouncement.Target target) {
        final Optional<AnnouncementBook.FrozenTarget> payload = approval.targets().stream()
                .filter(each -> each.language().equals(target.language()))
                .findFirst();
        if (payload.isEmpty()) {
            log.error("approved announcement payload missing: language={}", target.language());
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        final MessageCreateData message;
        try {
            message = FrozenMessage.open(payload.get().payload(), uploads);
        } catch (final RuntimeException broken) {
            log.error("approved announcement payload could not be opened: language={}", target.language(), broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        return channels.edit(target.channel(), target.messageId(), target.language(), message);
    }

    private Announcements.Delivery post(final Document document, final BotRequest.PostAnnouncement.Target target) {
        final MessageCreateData message;
        try {
            message = draw.apply(document, target.language());
        } catch (final RuntimeException broken) {
            log.error("announcement not rendered: language={}", target.language(), broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        return channels.post(target.channel(), target.language(), message);
    }

    private Announcements.Delivery edit(final Document document, final BotRequest.EditAnnouncement.Target target) {
        final MessageCreateData message;
        try {
            message = draw.apply(document, target.language());
        } catch (final RuntimeException broken) {
            log.error("announcement edit not rendered: language={}", target.language(), broken);
            return Announcements.Delivery.failed(BotRequest.DeliveryError.RENDER_FAILED);
        }
        return channels.edit(target.channel(), target.messageId(), target.language(), message);
    }
}
