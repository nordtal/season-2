package eu.nordtal.season.discordbot.registration;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.discordbot.PrivateReplies;
import eu.nordtal.season.discordbot.Replies;
import eu.nordtal.season.discordbot.StoredDocuments;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.messages.context.DiscordMemberContext;
import eu.nordtal.season.messages.context.TeamContext;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.document.Slot;
import eu.nordtal.season.messages.value.Example;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.EntitySelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.DiscordLocale;
import net.dv8tion.jda.api.utils.messages.MessageEditData;

/**
 * Handles the team registration of one game.
 * It covers the Register button, the name modal, the partner picker and the direct message.
 * The game is the game of {@link Teams}. Every database call runs on {@code executor}.
 */
@Slf4j
public final class RegisterFlow extends ListenerAdapter {

    record Registered(@Example("Red_Fox") String name) {}

    record Invitation(DiscordMemberContext owner, TeamContext team) {}

    /** The modal that the Register button opens. It asks for the team name. */
    static final DocumentSpec<DocumentSpec.None> NAME = DocumentSpec.modal(
                    StoredDocuments.NAMESPACE, "register-name", "Register", DocumentSpec.None.class, Slot.input("name"))
            .titled("Team name form");

    /** The answer to a successful registration, with the button that invites a partner. */
    static final DocumentSpec<Registered> REGISTERED = DocumentSpec.message(
                    StoredDocuments.NAMESPACE, "register-success", "Register", Registered.class, Slot.button("invite"))
            .titled("Team registered");

    /** The question whom to invite, with a select of the guild's members. */
    static final DocumentSpec<DocumentSpec.None> PICKER = DocumentSpec.message(
                    StoredDocuments.NAMESPACE, "invite-picker", "Register", Slot.select("partner"))
            .titled("Partner choice");

    /** The invitation that the partner receives, with an accept and a decline button. */
    static final DocumentSpec<Invitation> INVITATION = DocumentSpec.message(
                    StoredDocuments.NAMESPACE,
                    "invite-dm",
                    "Register",
                    Invitation.class,
                    Slot.button("accept"),
                    Slot.button("decline"))
            .titled("Invitation");

    private final JDA jda;
    private final Teams teams;
    private final Ids ids;
    private final AccessReader access;
    private final DocumentRenderer documents;
    private final Executor executor;

    private final PrivateReplies replies;

    public RegisterFlow(
            final JDA jda,
            final Teams teams,
            final AccessReader access,
            final DocumentRenderer documents,
            final PrivateReplies replies,
            final Executor executor) {
        this.replies = replies;
        this.jda = jda;
        this.teams = teams;
        this.ids = Ids.of(teams.game());
        this.access = access;
        this.documents = documents;
        this.executor = executor;
    }

    @Override
    public void onButtonInteraction(final ButtonInteractionEvent event) {
        final String id = event.getComponentId();
        if (ids.register().equals(id)) {
            openRegisterModal(event);
        } else if (ids.invite().equals(id)) {
            openInvitePicker(event);
        } else if (id.startsWith(ids.inviteAccept())) {
            answerInvite(event, ids.inviteAccept(), true);
        } else if (id.startsWith(ids.inviteDecline())) {
            answerInvite(event, ids.inviteDecline(), false);
        }
    }

    /** Parses the invitation member UUID after {@code prefix}, or empty if malformed. */
    static Optional<UUID> parseMemberId(final String componentId, final String prefix) {
        if (!componentId.startsWith(prefix)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(componentId.substring(prefix.length())));
        } catch (final IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private void openRegisterModal(final ButtonInteractionEvent event) {
        final Locale locale = access.language(DiscordId.of(event.getUser().getId()));

        final DocumentRenderer.FilledInput name = new DocumentRenderer.FilledInput(
                placeholder -> TextInput.create(ids.registerNameInput(), TextInputStyle.SHORT)
                        .setPlaceholder(placeholder)
                        .setRequiredRange(Teams.NAME_MIN_LENGTH, Teams.NAME_MAX_LENGTH)
                        .build());
        event.replyModal(documents.modal(
                        NAME, ids.registerModal(), new DocumentSpec.None(), Map.of("name", name), locale))
                .queue();
    }

    @Override
    public void onModalInteraction(final ModalInteractionEvent event) {
        if (!ids.registerModal().equals(event.getModalId())) {
            return;
        }
        final DiscordId member = DiscordId.of(event.getUser().getId());
        final String typed = event.getValue(ids.registerNameInput()) == null
                ? ""
                : event.getValue(ids.registerNameInput()).getAsString();

        replies.defer(event);
        executor.execute(() -> {
            final Locale locale = safeLocale(() -> access.language(member), event.getUserLocale());
            try {
                register(event, locale, typed.strip());
            } catch (final RuntimeException exception) {
                log.error("team not registered: game={}", teams.game().key(), exception);
                event.getHook()
                        .editOriginal(reply(locale, Sent.of(Replies.REGISTER_FAILED)))
                        .queue();
            }
        });
    }

    private void register(final ModalInteractionEvent event, final Locale locale, final String name) {
        final RegistrationResult result =
                teams.register(DiscordId.of(event.getUser().getId()), name);

        event.getHook()
                .editOriginal(
                        result.status() == RegistrationResult.Status.REGISTERED
                                ? documents
                                        .render(
                                                REGISTERED,
                                                new Registered(name),
                                                Map.of(
                                                        "invite",
                                                        new DocumentRenderer.FilledButton(
                                                                ids.invite(), ButtonStyle.SECONDARY)),
                                                locale)
                                        .edit()
                                : reply(locale, RegisterReplies.registration(result)))
                .queue();
    }

    private void openInvitePicker(final ButtonInteractionEvent event) {
        final DiscordId member = DiscordId.of(event.getUser().getId());
        replies.defer(event);
        executor.execute(() -> {
            final Locale locale = safeLocale(() -> access.language(member), event.getUserLocale());
            event.getHook()
                    .editOriginal(documents
                            .render(
                                    PICKER,
                                    new DocumentSpec.None(),
                                    Map.of("partner", new DocumentRenderer.FilledMembers(ids.inviteSelect())),
                                    locale)
                            .edit())
                    .queue();
        });
    }

    @Override
    public void onEntitySelectInteraction(final EntitySelectInteractionEvent event) {
        if (!ids.inviteSelect().equals(event.getComponentId())) {
            return;
        }
        final List<User> selected = event.getMentions().getUsers();
        if (selected.isEmpty()) {
            return;
        }
        final User partner = selected.getFirst();
        final DiscordId member = DiscordId.of(event.getUser().getId());

        replies.defer(event);
        executor.execute(() -> {
            final Locale locale = safeLocale(() -> access.language(member), event.getUserLocale());
            try {
                invite(event, locale, partner);
            } catch (final RuntimeException exception) {
                log.error("team invite not sent: game={}", teams.game().key(), exception);
                event.getHook()
                        .editOriginal(reply(locale, Sent.of(Replies.INVITE_FAILED)))
                        .queue();
            }
        });
    }

    private void invite(final EntitySelectInteractionEvent event, final Locale locale, final User partner) {
        final DiscordMemberContext invited =
                new DiscordMemberContext(DiscordId.of(partner.getId()), partner.getEffectiveName());
        if (partner.isBot()) {
            event.getHook()
                    .editOriginal(reply(
                            locale, new Sent<>(Replies.INVITE_UNAVAILABLE, new Replies.Unavailable(true, invited))))
                    .queue();
            return;
        }

        final InviteResult result = teams.invite(event.getUser().getId(), partner.getId());
        event.getHook()
                .editOriginal(reply(locale, RegisterReplies.invitation(result, invited)))
                .queue();
        if (result.status() == InviteResult.Status.INVITED) {
            dmInvite(
                    partner,
                    Objects.requireNonNull(result.memberId()),
                    new Invitation(
                            new DiscordMemberContext(
                                    DiscordId.of(event.getUser().getId()),
                                    event.getUser().getEffectiveName()),
                            new TeamContext(Objects.requireNonNull(result.teamName()))));
        }
    }

    private void dmInvite(final User partner, final UUID memberId, final Invitation invitation) {
        final DocumentRenderer.Drawn drawn =
                invitation(documents, ids, memberId, invitation, access.language(DiscordId.of(partner.getId())));

        jda.openPrivateChannelById(partner.getId())
                .queue(
                        channel -> channel.sendMessage(drawn.create())
                                .queue(
                                        ok -> log.debug(
                                                "team invite sent: game={} member={}",
                                                teams.game().key(),
                                                partner.getId()),
                                        failure -> log.info(
                                                "team invite not delivered: member={} cause={}",
                                                partner.getId(),
                                                failure.toString())),
                        failure -> log.info(
                                "team invite not delivered: member={} cause={}", partner.getId(), failure.toString()));
    }

    /** Returns the invitation as the partner receives it, with the buttons that answer for {@code memberId}. */
    static DocumentRenderer.Drawn invitation(
            final DocumentRenderer documents,
            final Ids ids,
            final UUID memberId,
            final Invitation invitation,
            final Locale locale) {
        return documents.render(
                INVITATION,
                invitation,
                Map.of(
                        "accept",
                        new DocumentRenderer.FilledButton(ids.inviteAccept() + memberId, ButtonStyle.SUCCESS),
                        "decline",
                        new DocumentRenderer.FilledButton(ids.inviteDecline() + memberId, ButtonStyle.DANGER)),
                locale);
    }

    private MessageEditData reply(final Locale locale, final Sent<?> text) {
        return documents.reply(locale, text).edit();
    }

    private void answerInvite(final ButtonInteractionEvent event, final String prefix, final boolean accept) {
        final DiscordId member = DiscordId.of(event.getUser().getId());
        final Optional<UUID> memberId = parseMemberId(event.getComponentId(), prefix);
        if (memberId.isEmpty()) {
            replies.defer(event);
            executor.execute(() -> {
                final Locale locale = safeLocale(() -> access.language(member), event.getUserLocale());
                event.getHook()
                        .editOriginal(reply(locale, Sent.of(Replies.INVITE_NO_LONGER_PENDING)))
                        .queue();
            });
            return;
        }
        event.deferEdit().queue();
        executor.execute(() -> {
            final Locale locale = safeLocale(() -> access.language(member), event.getUserLocale());
            try {
                final AnswerResult result = accept
                        ? teams.accept(memberId.get(), event.getUser().getId())
                        : teams.decline(memberId.get(), event.getUser().getId());
                report(event, locale, accept, result);
            } catch (final RuntimeException exception) {
                log.error(
                        "team invitation response failed: game={}", teams.game().key(), exception);
                event.getHook()
                        .editOriginal(reply(locale, Sent.of(Replies.INVITE_ANSWER_FAILED)))
                        .queue();
            }
        });
    }

    private static Locale safeLocale(final Supplier<Locale> lookup, final DiscordLocale fallback) {
        try {
            return lookup.get();
        } catch (final RuntimeException ignored) {
            return fallback == DiscordLocale.GERMAN ? Locale.GERMAN : Locale.ENGLISH;
        }
    }

    private void report(
            final ButtonInteractionEvent event, final Locale locale, final boolean accept, final AnswerResult result) {
        final DocumentRenderer.Drawn reply = documents.reply(locale, RegisterReplies.answer(result, accept));
        if (result.status() == AnswerResult.Status.CLOSED) {
            // The buttons stay, because the invite can be answered when the round opens.
            event.getHook().sendMessage(reply.create()).setEphemeral(true).queue();
            return;
        }
        event.getHook().editOriginal(reply.edit()).queue();
        if (result.status() != AnswerResult.Status.ANSWERED) {
            return;
        }

        final String teamName = Objects.requireNonNull(result.teamName());
        final UUID teamId = Objects.requireNonNull(result.teamId());
        teams.ownerOf(teamId).ifPresent(ownerId -> {
            final Locale ownerLocale = access.language(DiscordId.of(ownerId));
            final DiscordMemberContext player = new DiscordMemberContext(
                    DiscordId.of(event.getUser().getId()), event.getUser().getEffectiveName());
            final DocumentRenderer.Drawn note =
                    documents.reply(ownerLocale, RegisterReplies.ownerNote(accept, player, new TeamContext(teamName)));
            jda.openPrivateChannelById(ownerId)
                    .queue(
                            channel -> channel.sendMessage(note.create())
                                    .queue(
                                            ok -> {},
                                            failure -> log.info(
                                                    "team invitation response not delivered: member={} cause={}",
                                                    ownerId,
                                                    failure.toString())),
                            failure -> log.info(
                                    "team invitation response not delivered: member={} cause={}",
                                    ownerId,
                                    failure.toString()));
        });
    }
}
