package eu.nordtal.season.discordbot.announce;

import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordbot.StoredDocuments;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.document.DocumentSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel;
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

    /** Permissions required on a target channel before the bot posts an announcement. */
    public static final List<Permission> REQUIRED_PERMISSIONS = List.of(
            Permission.VIEW_CHANNEL,
            Permission.MESSAGE_SEND,
            Permission.MESSAGE_EMBED_LINKS,
            Permission.MESSAGE_ATTACH_FILES,
            Permission.MESSAGE_HISTORY);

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

    /** Classification of a failed Discord message create: definitive 4xx refusal versus ambiguous error. */
    public record CreateFailure(boolean refused, BotRequest.DeliveryError error) {

        public CreateFailure {
            Objects.requireNonNull(error, "error");
        }
    }

    /** Result returned by Discord on a successful PATCH of an existing message. */
    public record EditOutcome(String messageId, @Nullable Instant discordEditedAt, String contentFingerprint) {

        public EditOutcome {
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(contentFingerprint, "contentFingerprint");
        }
    }

    /** Classification of a failed Discord PATCH: deleted target (10008), definitive refusal or ambiguous error. */
    public record EditFailure(Kind kind, BotRequest.DeliveryError error) {

        public EditFailure {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(error, "error");
        }

        /** Whether the PATCH failure proves the original message is deleted, refused or ambiguous. */
        public enum Kind {
            DELETED_TARGET,
            REFUSED,
            AMBIGUOUS
        }
    }

    private final Channels channels;
    private final Supplier<GuildLanguages> languages;
    private final Logger log;

    public Announcements(final JDA jda, final String guildId, final GuildLanguages languages, final Logger log) {
        this(Channels.of(jda, guildId), () -> languages, log);
    }

    public Announcements(
            final JDA jda, final String guildId, final Supplier<GuildLanguages> languages, final Logger log) {
        this(Channels.of(jda, guildId), languages, log);
    }

    Announcements(final Channels channels, final GuildLanguages languages, final Logger log) {
        this(channels, () -> languages, log);
    }

    Announcements(final Channels channels, final Supplier<GuildLanguages> languages, final Logger log) {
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

    /** Checks live JDA cache for channel availability, postable type and required permissions with zero REST I/O. */
    public Optional<BotRequest.DeliveryError> checkDispatch(final String channelId) {
        return channels.checkDispatch(channelId);
    }

    /** Checks live JDA cache before a PATCH for channel availability and edit permissions with zero REST I/O. */
    public Optional<BotRequest.DeliveryError> checkEditDispatch(final String channelId, final boolean hasFiles) {
        return channels.checkEditDispatch(channelId, hasFiles);
    }

    /** Submits an async Discord message create with an explicit nonce and REST deadline. */
    public CompletableFuture<String> sendAsync(
            final String channelId, final MessageCreateData message, final String nonce, final long deadlineMillis) {
        return channels.sendAsync(channelId, message, nonce, deadlineMillis);
    }

    /** Submits an async Discord message edit with an explicit REST deadline and returns the observed message. */
    public CompletableFuture<EditOutcome> editAsync(
            final String channelId,
            final String messageId,
            final MessageCreateData message,
            final long deadlineMillis) {
        return channels.editAsync(channelId, messageId, MessageEditData.fromCreateData(message), deadlineMillis);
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

    /** Classifies a Discord create failure into a definitive 4xx refusal or an ambiguous failure. */
    public static CreateFailure classifyCreateFailure(final Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof TimeoutException) {
            return new CreateFailure(false, BotRequest.DeliveryError.TIMED_OUT);
        }
        if (cause instanceof InterruptedException) {
            return new CreateFailure(false, BotRequest.DeliveryError.REQUEST_INTERRUPTED);
        }
        if (cause instanceof InsufficientPermissionException) {
            return new CreateFailure(true, BotRequest.DeliveryError.MISSING_PERMISSIONS);
        }
        if (cause instanceof ErrorResponseException response) {
            final ErrorResponse code = response.getErrorResponse();
            if (code == ErrorResponse.UNKNOWN_CHANNEL) {
                return new CreateFailure(true, BotRequest.DeliveryError.CHANNEL_GONE);
            }
            if (code == ErrorResponse.MISSING_ACCESS || code == ErrorResponse.MISSING_PERMISSIONS) {
                return new CreateFailure(true, BotRequest.DeliveryError.MISSING_PERMISSIONS);
            }
            final int status = response.getResponse() == null ? 0 : response.getResponse().code;
            if (status >= 400 && status < 500) {
                return new CreateFailure(true, BotRequest.DeliveryError.DISCORD_REJECTED);
            }
            if (status >= 500) {
                return new CreateFailure(false, BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            return response.getErrorCode() > 0
                    ? new CreateFailure(true, BotRequest.DeliveryError.DISCORD_REJECTED)
                    : new CreateFailure(false, BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
        }
        return new CreateFailure(false, BotRequest.DeliveryError.DELIVERY_FAILED);
    }

    /** Classifies a Discord PATCH failure into deleted target (10008/10003), refusal or ambiguous failure. */
    public static EditFailure classifyEditFailure(final Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof ErrorResponseException response
                && (response.getErrorResponse() == ErrorResponse.UNKNOWN_MESSAGE
                        || response.getErrorResponse() == ErrorResponse.UNKNOWN_CHANNEL)) {
            return new EditFailure(EditFailure.Kind.DELETED_TARGET, BotRequest.DeliveryError.MESSAGE_NOT_FOUND);
        }
        final CreateFailure base = classifyCreateFailure(cause);
        return new EditFailure(base.refused() ? EditFailure.Kind.REFUSED : EditFailure.Kind.AMBIGUOUS, base.error());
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

        default Optional<BotRequest.DeliveryError> checkDispatch(final String channelId) {
            return name(channelId).isPresent()
                    ? Optional.empty()
                    : Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
        }

        default Optional<BotRequest.DeliveryError> checkEditDispatch(final String channelId, final boolean hasFiles) {
            return name(channelId).isPresent()
                    ? Optional.empty()
                    : Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
        }

        default CompletableFuture<String> sendAsync(
                final String channelId,
                final MessageCreateData message,
                final String nonce,
                final long deadlineMillis) {
            try {
                return CompletableFuture.completedFuture(send(channelId, message));
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return CompletableFuture.failedFuture(interrupted);
            } catch (final ExecutionException | TimeoutException | RuntimeException failure) {
                return CompletableFuture.failedFuture(failure);
            }
        }

        default CompletableFuture<EditOutcome> editAsync(
                final String channelId,
                final String messageId,
                final MessageEditData message,
                final long deadlineMillis) {
            try {
                edit(channelId, messageId, message);
                return CompletableFuture.completedFuture(new EditOutcome(messageId, null, ""));
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return CompletableFuture.failedFuture(interrupted);
            } catch (final ExecutionException | TimeoutException | RuntimeException failure) {
                return CompletableFuture.failedFuture(failure);
            }
        }

        static Channels of(final JDA jda, final String guildId) {
            return new JdaChannels(jda, guildId);
        }
    }

    private static final class JdaChannels implements Channels {

        private final JDA jda;
        private final String guildId;

        private JdaChannels(final JDA jda, final String guildId) {
            this.jda = Objects.requireNonNull(jda, "jda");
            this.guildId = Objects.requireNonNull(guildId, "guildId");
        }

        private @Nullable GuildChannel channelInGuild(final String channelId) {
            final Guild guild = jda.getGuildById(guildId);
            return guild == null ? null : guild.getGuildChannelById(channelId);
        }

        @Override
        public Optional<String> name(final String channelId) {
            return channelInGuild(channelId) instanceof final MessageChannel channel
                    ? Optional.of(channel.getName())
                    : Optional.empty();
        }

        @Override
        public Optional<BotRequest.DeliveryError> checkDispatch(final String channelId) {
            if (jda.getStatus() != JDA.Status.CONNECTED) {
                return Optional.of(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                return Optional.of(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final GuildChannel channel = guild.getGuildChannelById(channelId);
            if (channel == null) {
                return Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
            }
            if (!(channel instanceof StandardGuildMessageChannel postable)) {
                return Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_POSTABLE);
            }
            if (!guild.getSelfMember().hasPermission(postable, REQUIRED_PERMISSIONS)) {
                return Optional.of(BotRequest.DeliveryError.MISSING_PERMISSIONS);
            }
            return Optional.empty();
        }

        @Override
        public String send(final String channelId, final MessageCreateData message)
                throws InterruptedException, ExecutionException, TimeoutException {
            if (!(channelInGuild(channelId) instanceof final MessageChannel channel)) {
                throw new ExecutionException(new IllegalStateException("channel " + channelId + " is gone"));
            }
            final Message posted =
                    channel.sendMessage(message).submit().get(POST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return posted.getId();
        }

        @Override
        public CompletableFuture<String> sendAsync(
                final String channelId,
                final MessageCreateData message,
                final String nonce,
                final long deadlineMillis) {
            if (!(channelInGuild(channelId) instanceof final StandardGuildMessageChannel channel)) {
                return CompletableFuture.failedFuture(new IllegalStateException("channel " + channelId + " is gone"));
            }
            try {
                return channel.sendMessage(message)
                        .setNonce(nonce)
                        .deadline(deadlineMillis)
                        .submit()
                        .thenApply(Message::getId);
            } catch (final RuntimeException syncFailure) {
                return CompletableFuture.failedFuture(syncFailure);
            }
        }

        @Override
        public Optional<BotRequest.DeliveryError> checkEditDispatch(final String channelId, final boolean hasFiles) {
            if (jda.getStatus() != JDA.Status.CONNECTED) {
                return Optional.of(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final Guild guild = jda.getGuildById(guildId);
            if (guild == null) {
                return Optional.of(BotRequest.DeliveryError.DISCORD_UNAVAILABLE);
            }
            final GuildChannel channel = guild.getGuildChannelById(channelId);
            if (channel == null) {
                return Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_FOUND);
            }
            if (!(channel instanceof StandardGuildMessageChannel postable)) {
                return Optional.of(BotRequest.DeliveryError.CHANNEL_NOT_POSTABLE);
            }
            final List<Permission> needed = hasFiles
                    ? List.of(Permission.VIEW_CHANNEL, Permission.MESSAGE_EMBED_LINKS, Permission.MESSAGE_ATTACH_FILES)
                    : List.of(Permission.VIEW_CHANNEL, Permission.MESSAGE_EMBED_LINKS);
            if (!guild.getSelfMember().hasPermission(postable, needed)) {
                return Optional.of(BotRequest.DeliveryError.MISSING_PERMISSIONS);
            }
            return Optional.empty();
        }

        @Override
        public void edit(final String channelId, final String messageId, final MessageEditData message)
                throws InterruptedException, ExecutionException, TimeoutException {
            if (!(channelInGuild(channelId) instanceof final MessageChannel channel)) {
                throw new ExecutionException(new IllegalStateException("channel " + channelId + " is gone"));
            }
            channel.editMessageById(messageId, message).submit().get(POST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        }

        @Override
        public CompletableFuture<EditOutcome> editAsync(
                final String channelId,
                final String messageId,
                final MessageEditData message,
                final long deadlineMillis) {
            if (!(channelInGuild(channelId) instanceof final StandardGuildMessageChannel channel)) {
                return CompletableFuture.failedFuture(new IllegalStateException("channel " + channelId + " is gone"));
            }
            try {
                return channel.editMessageById(messageId, message)
                        .deadline(deadlineMillis)
                        .submit()
                        .thenApply(edited -> new EditOutcome(
                                edited.getId(),
                                edited.getTimeEdited() == null
                                        ? null
                                        : edited.getTimeEdited().toInstant(),
                                FrozenMessage.contentFingerprint(edited.getContentRaw(), edited.getComponents())));
            } catch (final RuntimeException syncFailure) {
                return CompletableFuture.failedFuture(syncFailure);
            }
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
