package eu.nordtal.season.discordbot.discord;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.ServerRefusal;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Runs the requests of the bot's inbox, because only this process has a JDA session.
 *
 * An access change answers with its kind's typed answer, which Steward shows. The inbox fails a request that throws.
 */
public final class BotInbox implements Inbox.Handler<BotRequest> {

    private final AccessChanges effects;
    private final Function<BotRequest.PostAnnouncement, BotRequest.PostAnnouncement.Answer> adminAnnouncement;
    private final BiFunction<Long, BotRequest.PostAnnouncementLanguage, Outcome> postAnnouncementLanguage;
    private final Function<BotRequest.EditAnnouncement, BotRequest.EditAnnouncement.Answer> editAnnouncement;
    private final Predicate<BotRequest.PostAlert> alert;
    private final Consumer<BotRequest.PaymentBooked> paid;
    private final Predicate<BotRequest.PreviewMessage> preview;
    private final Predicate<BotRequest.PreviewDocument> document;
    private final Predicate<BotRequest.PreviewPayload> payload;

    /**
     * @param adminAnnouncement handles legacy batch announcement posts
     * @param postAnnouncementLanguage posts one language of an announcement through the typed Create protocol
     * @param editAnnouncement edits a sent admin announcement in place and answers per language
     * @param alert posts an alert to the admin channel and returns whether it was posted
     * @param paid sends the payer a message about the booked payment
     * @param preview sends an admin the previewed text as a direct message and returns whether Discord delivered it
     * @param document sends an admin the previewed document the same way
     * @param payload sends an admin a payload Steward rendered the same way
     */
    public BotInbox(
            final AccessChanges effects,
            final Function<BotRequest.PostAnnouncement, BotRequest.PostAnnouncement.Answer> adminAnnouncement,
            final BiFunction<Long, BotRequest.PostAnnouncementLanguage, Outcome> postAnnouncementLanguage,
            final Function<BotRequest.EditAnnouncement, BotRequest.EditAnnouncement.Answer> editAnnouncement,
            final Predicate<BotRequest.PostAlert> alert,
            final Consumer<BotRequest.PaymentBooked> paid,
            final Predicate<BotRequest.PreviewMessage> preview,
            final Predicate<BotRequest.PreviewDocument> document,
            final Predicate<BotRequest.PreviewPayload> payload) {
        this.effects = Objects.requireNonNull(effects, "effects");
        this.adminAnnouncement = Objects.requireNonNull(adminAnnouncement, "adminAnnouncement");
        this.postAnnouncementLanguage = Objects.requireNonNull(postAnnouncementLanguage, "postAnnouncementLanguage");
        this.editAnnouncement = Objects.requireNonNull(editAnnouncement, "editAnnouncement");
        this.alert = Objects.requireNonNull(alert, "alert");
        this.paid = Objects.requireNonNull(paid, "paid");
        this.preview = Objects.requireNonNull(preview, "preview");
        this.document = Objects.requireNonNull(document, "document");
        this.payload = Objects.requireNonNull(payload, "payload");
    }

    @Override
    public Outcome handle(final Request<BotRequest> request) {
        final Actor by = request.actor();
        return switch (request.payload()) {
            case BotRequest.Grant grant ->
                Outcome.done(new BotRequest.Grant.Answer(effects.grant(grant.person(), grant.days(), by)));
            case BotRequest.Revoke revoke ->
                Outcome.done(new BotRequest.Revoke.Answer(effects.revoke(revoke.person(), by)));
            case BotRequest.Unlink unlink ->
                Outcome.done(new BotRequest.Unlink.Answer(effects.unlink(unlink.person(), by)));
            case BotRequest.PaymentBooked booked -> {
                paid.accept(booked);
                yield Outcome.done(null);
            }
            case BotRequest.SetPlaytime playtime -> {
                effects.setPlaytime(playtime.person(), playtime.seconds(), by);
                yield Outcome.done(null);
            }
            case BotRequest.PostAnnouncement announcement -> Outcome.done(adminAnnouncement.apply(announcement));
            case BotRequest.PostAnnouncementLanguage post -> postAnnouncementLanguage.apply(request.id(), post);
            case BotRequest.EditAnnouncement announcement -> Outcome.done(editAnnouncement.apply(announcement));
            case BotRequest.PostAlert posted -> Outcome.done(Map.of("posted", String.valueOf(alert.test(posted))));
            // Steward words the refusal.
            case BotRequest.PreviewMessage previewed ->
                preview.test(previewed) ? Outcome.done(null) : Outcome.refused(ServerRefusal.NOT_DELIVERED.with());
            case BotRequest.PreviewDocument previewed ->
                document.test(previewed) ? Outcome.done(null) : Outcome.refused(ServerRefusal.NOT_DELIVERED.with());
            case BotRequest.PreviewPayload previewed ->
                payload.test(previewed) ? Outcome.done(null) : Outcome.refused(ServerRefusal.NOT_DELIVERED.with());
        };
    }
}
