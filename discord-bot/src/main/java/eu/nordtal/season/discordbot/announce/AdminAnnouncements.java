package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.messages.document.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.LongFunction;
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
        this.documents = Objects.requireNonNull(documents, "documents");
        this.draw = Objects.requireNonNull(draw, "draw");
        this.channels = Objects.requireNonNull(channels, "channels");
        this.posted = Objects.requireNonNull(posted, "posted");
        this.edited = Objects.requireNonNull(edited, "edited");
        this.log = Objects.requireNonNull(log, "log");
    }

    /** Posts every target of a request and records message ids or error reasons per language. */
    public BotRequest.PostAnnouncement.Answer post(final BotRequest.PostAnnouncement request) {
        final Optional<Document> document = documents.apply(request.announcement());
        if (document.isEmpty()) {
            log.error("announcement missing, post skipped: announcement={}", request.announcement());
        }
        final List<BotRequest.PostAnnouncement.Posted> answers = new ArrayList<>();
        for (final BotRequest.PostAnnouncement.Target target : request.targets()) {
            if (document.isEmpty()) {
                answers.add(
                        new BotRequest.PostAnnouncement.Posted(target.language(), false, null, "Announcement deleted"));
                continue;
            }
            final Announcements.Delivery delivery = post(document.get(), target);
            answers.add(new BotRequest.PostAnnouncement.Posted(
                    target.language(), delivery.ok(), delivery.messageId(), delivery.error()));
        }
        if (document.isPresent()) {
            posted.accept(request.announcement(), answers);
        }
        return new BotRequest.PostAnnouncement.Answer(answers);
    }

    /** Edits every target of a sent announcement in place and records outcomes per language. */
    public BotRequest.EditAnnouncement.Answer edit(final BotRequest.EditAnnouncement request) {
        final Optional<Document> document = documents.apply(request.announcement());
        if (document.isEmpty()) {
            log.error("announcement missing, edit skipped: announcement={}", request.announcement());
        }
        final List<BotRequest.EditAnnouncement.Edited> answers = new ArrayList<>();
        for (final BotRequest.EditAnnouncement.Target target : request.targets()) {
            if (document.isEmpty()) {
                answers.add(new BotRequest.EditAnnouncement.Edited(target.language(), false, "Announcement deleted"));
                continue;
            }
            final Announcements.Delivery delivery = edit(document.get(), target);
            answers.add(new BotRequest.EditAnnouncement.Edited(target.language(), delivery.ok(), delivery.error()));
        }
        if (document.isPresent()) {
            edited.accept(request.announcement(), answers);
        }
        return new BotRequest.EditAnnouncement.Answer(answers);
    }

    private Announcements.Delivery post(final Document document, final BotRequest.PostAnnouncement.Target target) {
        final MessageCreateData message;
        try {
            message = draw.apply(document, target.language());
        } catch (final RuntimeException broken) {
            log.error("announcement not rendered: language={}", target.language(), broken);
            final String reason = broken.getMessage();
            return Announcements.Delivery.failed(
                    reason != null && !reason.isBlank() ? reason : "Could not render document");
        }
        return channels.post(target.channel(), target.language(), message);
    }

    private Announcements.Delivery edit(final Document document, final BotRequest.EditAnnouncement.Target target) {
        final MessageCreateData message;
        try {
            message = draw.apply(document, target.language());
        } catch (final RuntimeException broken) {
            log.error("announcement edit not rendered: language={}", target.language(), broken);
            final String reason = broken.getMessage();
            return Announcements.Delivery.failed(
                    reason != null && !reason.isBlank() ? reason : "Could not render document");
        }
        return channels.edit(target.channel(), target.messageId(), target.language(), message);
    }
}
