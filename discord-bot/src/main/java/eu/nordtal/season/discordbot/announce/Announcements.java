package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordbot.StoredDocuments;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.messages.document.DocumentSpec;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.exceptions.InsufficientPermissionException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Posts and edits announcements in Discord channels and returns message ids or structured error reasons. */
public final class Announcements {

    /** The document a new admin announcement starts from, whose declaration every draft is drawn with. */
    public static final DocumentSpec<DocumentSpec.None> DRAFT = DocumentSpec.message(
                    StoredDocuments.NAMESPACE, "announcement", "Announcements")
            .titled("New announcement");

    private static final Duration POST_TIMEOUT = Duration.ofSeconds(15);

    /** Outcome of posting or editing one announcement message in Discord. */
    public record Delivery(boolean ok, @Nullable String messageId, BotRequest.@Nullable DeliveryError error) {

        public static Delivery succeeded(final String messageId) {
            return new Delivery(true, Objects.requireNonNull(messageId, "messageId"), null);
        }

        public static Delivery failed(final BotRequest.DeliveryError error) {
            return new Delivery(false, null, Objects.requireNonNull(error, "error"));
        }
    }

    private final Channels channels;
    private final java.util.function.Supplier<GuildLanguages> languages;
    private final Logger log;

    public Announcements(final JDA jda, final GuildLanguages languages, final Logger log) {
        this(Channels.of(jda), () -> languages, log);
    }

    public Announcements(final JDA jda, final java.util.function.Supplier<GuildLanguages> languages, final Logger log) {
        this(Channels.of(jda), languages, log);
    }

    Announcements(final Channels channels, final GuildLanguages languages, final Logger log) {
        this(channels, () -> languages, log);
    }

    Announcements(
            final Channels channels, final java.util.function.Supplier<GuildLanguages> languages, final Logger log) {
        this.channels = Objects.requireNonNull(channels, "channels");
        this.languages = Objects.requireNonNull(languages, "languages");
        this.log = Objects.requireNonNull(log, "log");
    }

    /**
     * Renders a text in one language, posts it into that language's announcement channel and waits for Discord.
     *
     * @param languageTag the language, as in {@code access#languages[].tag}
     * @return whether it was posted, {@code false} when that language has no channel or Discord refused
     */
    public boolean post(final String languageTag, final Function<Locale, String> message) {
        final Optional<GuildLanguages.Language> language = languages.get().byTag(languageTag);
        if (language.isEmpty() || !language.get().hasAnnouncementChannel()) {
            return false;
        }
        final String text = message.apply(language.get().locale());
        final String channelId = language.get().announcementChannelId();
        return post(
                        channelId,
                        languageTag,
                        new MessageCreateBuilder()
                                .setContent(text)
                                .setAllowedMentions(List.of())
                                .build())
                .ok();
    }

    /** Posts a drawn message into a channel an admin chose and returns the Discord message id or error reason. */
    public Delivery post(final String channelId, final String languageTag, final MessageCreateData message) {
        final Optional<String> channel = channels.name(channelId);
        if (channel.isEmpty()) {
            log.error("announcement channel not found: channel={} language={}", channelId, languageTag);
            return Delivery.failed(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
        }
        try {
            final String messageId = channels.send(channelId, message);
            log.info(
                    "announcement posted: language={} channel={} channel_name=\"{}\" message={}",
                    languageTag,
                    channelId,
                    channel.get(),
                    messageId);
            return Delivery.succeeded(messageId);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("announcement interrupted: language={}", languageTag);
            return Delivery.failed(BotRequest.DeliveryError.DELIVERY_FAILED);
        } catch (final ExecutionException | TimeoutException failure) {
            final BotRequest.DeliveryError reason = reasonOf(failure);
            log.warn("announcement not posted: language={} channel={} cause={}", languageTag, channelId, reason);
            return Delivery.failed(reason);
        }
    }

    /** Edits an existing Discord message in place and returns success or the error reason. */
    public Delivery edit(
            final String channelId, final String messageId, final String languageTag, final MessageCreateData message) {
        final Optional<String> channel = channels.name(channelId);
        if (channel.isEmpty()) {
            log.error("announcement channel not found for edit: channel={} language={}", channelId, languageTag);
            return Delivery.failed(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
        }
        try {
            channels.edit(channelId, messageId, MessageEditData.fromCreateData(message));
            log.info(
                    "announcement edited: language={} channel={} channel_name=\"{}\" message={}",
                    languageTag,
                    channelId,
                    channel.get(),
                    messageId);
            return Delivery.succeeded(messageId);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("announcement edit interrupted: language={}", languageTag);
            return Delivery.failed(BotRequest.DeliveryError.DELIVERY_FAILED);
        } catch (final ExecutionException | TimeoutException failure) {
            final BotRequest.DeliveryError reason = reasonOf(failure);
            log.warn(
                    "announcement not edited: language={} channel={} message={} cause={}",
                    languageTag,
                    channelId,
                    messageId,
                    reason);
            return Delivery.failed(reason);
        }
    }

    private static BotRequest.DeliveryError reasonOf(final Exception failure) {
        if (failure instanceof TimeoutException) {
            return BotRequest.DeliveryError.TIMED_OUT;
        }
        final Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
        if (cause instanceof InsufficientPermissionException) {
            return BotRequest.DeliveryError.MISSING_PERMISSIONS;
        }
        if (cause instanceof ErrorResponseException response) {
            final ErrorResponse code = response.getErrorResponse();
            if (code == ErrorResponse.UNKNOWN_CHANNEL) {
                return BotRequest.DeliveryError.CHANNEL_NOT_FOUND;
            }
            if (code == ErrorResponse.UNKNOWN_MESSAGE) {
                return BotRequest.DeliveryError.MESSAGE_NOT_FOUND;
            }
            if (code == ErrorResponse.MISSING_ACCESS || code == ErrorResponse.MISSING_PERMISSIONS) {
                return BotRequest.DeliveryError.MISSING_PERMISSIONS;
            }
            return BotRequest.DeliveryError.DISCORD_REJECTED;
        }
        return BotRequest.DeliveryError.DELIVERY_FAILED;
    }

    interface Channels {

        Optional<String> name(String channelId);

        String send(String channelId, MessageCreateData message)
                throws InterruptedException, ExecutionException, TimeoutException;

        void edit(String channelId, String messageId, MessageEditData message)
                throws InterruptedException, ExecutionException, TimeoutException;

        static Channels of(final JDA jda) {
            return new Channels() {
                @Override
                public Optional<String> name(final String channelId) {
                    return Optional.ofNullable(jda.getChannelById(MessageChannel.class, channelId))
                            .map(MessageChannel::getName);
                }

                @Override
                public String send(final String channelId, final MessageCreateData message)
                        throws InterruptedException, ExecutionException, TimeoutException {
                    final MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
                    if (channel == null) {
                        throw new ExecutionException(new IllegalStateException("channel " + channelId + " is gone"));
                    }
                    final Message posted =
                            channel.sendMessage(message).submit().get(POST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                    return posted.getId();
                }

                @Override
                public void edit(final String channelId, final String messageId, final MessageEditData message)
                        throws InterruptedException, ExecutionException, TimeoutException {
                    final MessageChannel channel = jda.getChannelById(MessageChannel.class, channelId);
                    if (channel == null) {
                        throw new ExecutionException(new IllegalStateException("channel " + channelId + " is gone"));
                    }
                    channel.editMessageById(messageId, message)
                            .submit()
                            .get(POST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                }
            };
        }
    }

    public void postAll(final Function<Locale, String> message) {
        for (final GuildLanguages.Language language : languages.get().all()) {
            if (language.hasAnnouncementChannel()) {
                post(language.tag(), message);
            }
        }
    }
}
