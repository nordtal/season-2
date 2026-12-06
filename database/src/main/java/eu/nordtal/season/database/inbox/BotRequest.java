package eu.nordtal.season.database.inbox;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.spec.Display;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A request to the bot, which alone holds a Discord session. Each record is one kind. */
public sealed interface BotRequest {

    /** The bot's inbox table. Its outcome column holds what an alert answers. */
    InboxTable<BotRequest> TABLE = InboxTable.of("bot_inbox", Channel.BOT, BotRequest.class)
            .withRows(
                    Grant.class,
                    Revoke.class,
                    PaymentBooked.class,
                    Unlink.class,
                    SetPlaytime.class,
                    PostAnnouncement.class,
                    PostAnnouncementLanguage.class,
                    EditAnnouncement.class,
                    PreviewMessage.class,
                    PreviewDocument.class,
                    PreviewPayload.class)
            .withOutcome();

    /** Adds days of access to a person, applies the role and tells them. */
    record Grant(DiscordId person, int days) implements BotRequest {

        public Grant {
            Objects.requireNonNull(person, "person");
            if (days <= 0) {
                throw new IllegalArgumentException("a grant is at least one day, got " + days);
            }
        }

        /** @param until the end of the person's access after the grant */
        public record Answer(Instant until) {}
    }

    /** Removes every running grant and the role, and tells the person. */
    record Revoke(DiscordId person) implements BotRequest {

        public Revoke {
            Objects.requireNonNull(person, "person");
        }

        /** @param revoked the running grants it ended */
        public record Answer(int revoked) {}
    }

    /**
     * Tells a payer what steward booked: the roles, the direct messages, the thank-you and the admin card.
     * The booking is committed with this row, so the bot only reacts and reads what it tells from the booking.
     *
     * @param entry the journal entry of the booking, which holds the days and the donation it booked
     */
    record PaymentBooked(UUID payment, UUID entry) implements BotRequest {

        public PaymentBooked {
            Objects.requireNonNull(payment, "payment");
            Objects.requireNonNull(entry, "entry");
        }
    }

    /** Breaks the link between a Discord account and a Minecraft account. */
    record Unlink(DiscordId person) implements BotRequest {

        public Unlink {
            Objects.requireNonNull(person, "person");
        }

        /** @param unlinked whether there was a link to break */
        public record Answer(boolean unlinked) {}
    }

    /** Writes the total play time of a person. */
    record SetPlaytime(DiscordId person, long seconds) implements BotRequest {

        public SetPlaytime {
            Objects.requireNonNull(person, "person");
            if (seconds < 0) {
                throw new IllegalArgumentException("a play time is never negative, got " + seconds);
            }
        }
    }

    /**
     * Posts an alert into the admin channel. The bot draws the card from the alert's journal entry.
     *
     * @param entry the alert's journal entry
     * @param mention whether the card mentions the admin role, which an all-clear does not
     */
    record PostAlert(UUID entry, boolean mention) implements BotRequest {

        public PostAlert {
            Objects.requireNonNull(entry, "entry");
        }
    }

    /**
     * Posts an admin's announcement into the channel of each of its targets. The bot draws the document when it posts.
     *
     * @param announcement the announcement whose document is posted
     */
    record PostAnnouncement(long announcement, List<PostAnnouncement.Target> targets) implements BotRequest {

        public PostAnnouncement {
            targets = List.copyOf(targets);
            if (targets.isEmpty()) {
                throw new IllegalArgumentException("an announcement is posted in at least one language");
            }
            if (targets.stream()
                            .map(PostAnnouncement.Target::language)
                            .distinct()
                            .count()
                    < targets.size()) {
                throw new IllegalArgumentException("an announcement has one channel per language: " + targets);
            }
        }

        /** @param channel the Discord channel the language is posted in */
        public record Target(String language, String channel) {

            public Target {
                Objects.requireNonNull(language, "language");
                Objects.requireNonNull(channel, "channel");
            }
        }

        /** @param targets whether each language was posted, its Discord message id and any error reason */
        public record Answer(List<Posted> targets) {

            public Answer {
                targets = List.copyOf(targets);
            }
        }

        /**
         * Outcome of posting one language of an announcement.
         *
         * @param messageId Discord message id when posted, otherwise null
         * @param error structured failure reason when posting failed, otherwise null
         */
        public record Posted(
                String language,
                boolean posted,
                @Nullable String messageId,
                @Nullable DeliveryError error) {

            public Posted {
                Objects.requireNonNull(language, "language");
            }
        }
    }

    /**
     * Posts one language of an approved announcement, identified by its {@code announcement_post} row.
     *
     * @param post the {@code announcement_post.id} whose frozen target and marker identity are delivered
     */
    record PostAnnouncementLanguage(long post) implements BotRequest {

        public PostAnnouncementLanguage {
            if (post <= 0) {
                throw new IllegalArgumentException("post id must be positive, got " + post);
            }
        }
    }

    /** Structured reason why posting or editing one announcement target failed. */
    enum DeliveryError {
        ANNOUNCEMENT_MISSING,
        RENDER_FAILED,
        CHANNEL_NOT_FOUND,
        CHANNEL_GONE,
        CHANNEL_NOT_POSTABLE,
        MISSING_PERMISSIONS,
        MESSAGE_NOT_FOUND,
        TIMED_OUT,
        DISCORD_REJECTED,
        DISCORD_UNAVAILABLE,
        DELIVERY_FAILED,
        REQUEST_CANCELLED,
        REQUEST_EXPIRED,
        REQUEST_INTERRUPTED,
        HISTORY_TOO_LONG,
        LEGACY_UNVERIFIABLE
    }

    /**
     * Edits a sent admin announcement in place in each Discord channel that has a stored message id.
     *
     * @param announcement the announcement being updated
     * @param revision the pinned {@code announcement_delivery_revision.id} for this PATCH, or null on legacy rows
     */
    record EditAnnouncement(long announcement, @Nullable Long revision, List<EditAnnouncement.Target> targets)
            implements BotRequest {

        public EditAnnouncement(final long announcement, final List<EditAnnouncement.Target> targets) {
            this(announcement, null, targets);
        }

        public EditAnnouncement {
            targets = List.copyOf(targets);
            if (targets.isEmpty()) {
                throw new IllegalArgumentException("an announcement edit names at least one language");
            }
            if (targets.stream()
                            .map(EditAnnouncement.Target::language)
                            .distinct()
                            .count()
                    < targets.size()) {
                throw new IllegalArgumentException("an announcement edit has one target per language: " + targets);
            }
        }

        /** @param messageId the Discord message id previously posted in {@code channel} */
        public record Target(String language, String channel, String messageId) {

            public Target {
                Objects.requireNonNull(language, "language");
                Objects.requireNonNull(channel, "channel");
                Objects.requireNonNull(messageId, "messageId");
            }
        }

        /** @param targets whether each language was edited in Discord and any error reason */
        public record Answer(List<Edited> targets) {

            public Answer {
                targets = List.copyOf(targets);
            }
        }

        /** Outcome of editing one language of a sent announcement in place. */
        public record Edited(
                String language, boolean edited, @Nullable DeliveryError error) {

            public Edited {
                Objects.requireNonNull(language, "language");
            }
        }
    }

    /** Sends an admin a text that the admin tries, as a direct message. Refused if undelivered. */
    record PreviewMessage(
            DiscordId person,
            String key,
            String language,
            String text,
            Display shown,
            String service,
            List<MessagePreview.Example> examples)
            implements BotRequest {

        public PreviewMessage {
            Objects.requireNonNull(person, "person");
            examples = new MessagePreview(key, language, text, shown, service, examples).examples();
        }

        public PreviewMessage(final DiscordId person, final MessagePreview preview) {
            this(
                    person,
                    preview.key(),
                    preview.language(),
                    preview.text(),
                    preview.shown(),
                    preview.service(),
                    preview.examples());
        }

        /** Returns the tried text. */
        public MessagePreview preview() {
            return new MessagePreview(key, language, text, shown, service, examples);
        }
    }

    /**
     * Sends an admin a Discord message payload Steward already rendered, as a direct message. Refused if undelivered.
     *
     * @param payload the message as {@code FrozenMessage} opens it, so the bot draws nothing of its own
     * @param revision the saved author revision it was rendered from, null for an unsaved local stand
     * @param approval the approved delivery revision it sends, null for a draft rendered at the click
     */
    record PreviewPayload(
            DiscordId person,
            String language,
            String payload,
            @Nullable Instant revision,
            @Nullable Long approval) implements BotRequest {

        public PreviewPayload {
            Objects.requireNonNull(person, "person");
            Objects.requireNonNull(language, "language");
            Objects.requireNonNull(payload, "payload");
        }
    }

    /** Sends an admin a drafted document, as a direct message. Refused if undelivered. */
    record PreviewDocument(
            DiscordId person, String namespace, String name, String language, Display shown, Document document)
            implements BotRequest {

        public PreviewDocument {
            Objects.requireNonNull(person, "person");
            document = new DocumentPreview(namespace, name, language, shown, document).document();
        }

        public PreviewDocument(final DiscordId person, final DocumentPreview preview) {
            this(person, preview.namespace(), preview.name(), preview.language(), preview.shown(), preview.document());
        }

        /** Returns the drafted document. */
        public DocumentPreview preview() {
            return new DocumentPreview(namespace, name, language, shown, document);
        }
    }
}
