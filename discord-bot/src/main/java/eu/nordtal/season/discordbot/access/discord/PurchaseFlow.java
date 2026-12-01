package eu.nordtal.season.discordbot.access.discord;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.TabRefusal;
import eu.nordtal.season.database.payment.Tier;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.discordbot.AdminLog;
import eu.nordtal.season.discordbot.Ids;
import eu.nordtal.season.discordbot.PrivateReplies;
import eu.nordtal.season.discordbot.Replies;
import eu.nordtal.season.discordbot.StoredDocuments;
import eu.nordtal.season.discordbot.access.payment.Purchases;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.document.Slot;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.messages.value.Money;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.components.buttons.ButtonStyle;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.callbacks.IDeferrableCallback;
import net.dv8tion.jda.api.interactions.callbacks.IReplyCallback;

@Slf4j
public final class PurchaseFlow extends ListenerAdapter {

    record Option(@Example("30") long days, @Example("500") Money price) {}

    /**
     * @param price    the price of the days alone
     * @param donation the donation the total includes
     * @param donating whether the member added the donation
     * @param amount   the donation the button offers
     */
    record Summary(
            @Example("30") long days,
            @Example("500") Money price,
            @Example("100") Money donation,
            @Example("600") Money total,
            boolean donating,
            @Example("600") Money amount) {}

    record Link(
            @Example("600") Money total,
            @Example("NT-A1B2C3") String reference,
            @Example("2026-10-24T18:00:00Z") Instant until) {}

    static final DocumentSpec<DocumentSpec.None> CHOOSE = DocumentSpec.message(
                    StoredDocuments.NAMESPACE, "purchase-choose", "Purchase", Slot.select("days", Option.class))
            .titled("Period choice");

    static final DocumentSpec<Summary> SUMMARY = DocumentSpec.message(
                    StoredDocuments.NAMESPACE,
                    "purchase-summary",
                    "Purchase",
                    Summary.class,
                    Slot.button("confirm"),
                    Slot.button("change"),
                    Slot.button("donate").optional(),
                    Slot.button("withdraw").optional())
            .titled("Purchase summary");

    static final DocumentSpec<Link> LINK = DocumentSpec.message(
                    StoredDocuments.NAMESPACE, "purchase-link", "Purchase", Link.class, Slot.link("pay"))
            .titled("Payment link");

    private final java.util.function.Supplier<Tiers> tiers;
    private final Purchases purchases;
    private final PaymentRequests requests;
    private final DocumentRenderer documents;
    private final AccessRoles roles;
    private final AdminLog admin;
    private final Executor executor;

    private final Map<UUID, Waiting> waiting = new ConcurrentHashMap<>();

    /** Held while the row is read and the message is edited, so a stale "being created" text cannot hide the link. */
    private final Object drawing = new Object();

    private record Waiting(InteractionHook hook, String message, Locale locale, Instant since) {}

    private final Clock clock;

    private final PrivateReplies replies;

    public PurchaseFlow(
            final Tiers tiers,
            final Purchases purchases,
            final PaymentRequests requests,
            final DocumentRenderer documents,
            final AccessRoles roles,
            final AdminLog admin,
            final Executor executor,
            final PrivateReplies replies,
            final Clock clock) {
        this(() -> tiers, purchases, requests, documents, roles, admin, executor, replies, clock);
    }

    public PurchaseFlow(
            final java.util.function.Supplier<Tiers> tiers,
            final Purchases purchases,
            final PaymentRequests requests,
            final DocumentRenderer documents,
            final AccessRoles roles,
            final AdminLog admin,
            final Executor executor,
            final PrivateReplies replies,
            final Clock clock) {
        this.replies = replies;
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        this.tiers = tiers;
        this.purchases = purchases;
        this.requests = requests;
        this.documents = documents;
        this.roles = roles;
        this.admin = admin;
        this.executor = executor;
    }

    @Override
    public void onButtonInteraction(final ButtonInteractionEvent event) {
        final String id = event.getComponentId();
        if (!id.startsWith("access:")) {
            return;
        }
        final Locale locale = roles.localeOf(DiscordId.of(event.getUser().getId()));

        switch (id) {
            case Ids.BUY, Ids.CHANGE, Ids.DONATION, Ids.CONFIRM -> {
                if (!refusedWhileClosed(event, locale)) {
                    purchase(event, id, locale);
                }
            }
            default -> log.debug("unknown component ignored: component={}", id);
        }
    }

    private void purchase(final ButtonInteractionEvent event, final String id, final Locale locale) {
        switch (id) {
            case Ids.DONATION -> toggleDonation(event, locale);
            case Ids.CONFIRM -> confirm(event, locale);
            default -> chooseDays(event, locale);
        }
    }

    /**
     * Refuses every step of a purchase while the season has no launch date, before any request or link is made.
     *
     * @return whether the step was refused, with a reply that says so
     */
    private boolean refusedWhileClosed(final IReplyCallback event, final Locale locale) {
        return refusedWhileClosed(event, locale, documents, replies, purchases::onSale);
    }

    static boolean refusedWhileClosed(
            final IReplyCallback event,
            final Locale locale,
            final DocumentRenderer documents,
            final PrivateReplies replies,
            final BooleanSupplier onSale) {
        final boolean open;
        try {
            open = onSale.getAsBoolean();
        } catch (final RuntimeException unreadable) {
            log.warn("season launch date unreadable, purchase refused", unreadable);
            replies.reply(
                    event, documents.reply(locale, Replies.PURCHASE_FAILED).create());
            return true;
        }
        if (!open) {
            replies.reply(
                    event, documents.reply(locale, Replies.PURCHASE_CLOSED).create());
        }
        return !open;
    }

    @Override
    public void onStringSelectInteraction(final StringSelectInteractionEvent event) {
        if (!Ids.DAYS_SELECT.equals(event.getComponentId())) {
            return;
        }
        final Locale locale = roles.localeOf(DiscordId.of(event.getUser().getId()));
        if (refusedWhileClosed(event, locale)) {
            return;
        }
        final int days = Integer.parseInt(event.getValues().getFirst());

        final Optional<Tier> tier = tiers.get().byDays(days);
        if (tier.isEmpty()) {
            reply(event, locale, Replies.PURCHASE_TIER_GONE);
            return;
        }

        final boolean donation = requests.openOf(DiscordId.of(event.getUser().getId()))
                .map(PaymentRequest::donationRequested)
                .orElse(false);

        replies.deferEdit(event);
        executor.execute(() -> {
            try {
                final PaymentRequest request =
                        purchases.select(DiscordId.of(event.getUser().getId()), tier.get(), donation);
                showSummary(event, locale, request);
            } catch (final RuntimeException exception) {
                fail(event, locale, "selecting " + days + " days", exception);
            }
        });
    }

    private void chooseDays(final ButtonInteractionEvent event, final Locale locale) {
        final DocumentRenderer.Drawn drawn = choose(documents, tiers.get(), locale);
        if (Ids.CHANGE.equals(event.getComponentId())) {
            replies.deferEdit(event);
            event.getHook().editOriginal(drawn.edit()).queue();
        } else {
            replies.reply(event, drawn.create());
        }
    }

    static DocumentRenderer.Drawn choose(final DocumentRenderer documents, final Tiers tiers, final Locale locale) {
        final List<DocumentRenderer.Option> options = tiers.all().stream()
                .map(tier -> new DocumentRenderer.Option(
                        String.valueOf(tier.days()), new Option(tier.days(), Money.euroCents(tier.priceCents())), null))
                .toList();
        return documents.render(
                CHOOSE,
                new DocumentSpec.None(),
                Map.of("days", new DocumentRenderer.FilledSelect(Ids.DAYS_SELECT, options)),
                locale);
    }

    private void toggleDonation(final ButtonInteractionEvent event, final Locale locale) {
        final Optional<PaymentRequest> open =
                requests.openOf(DiscordId.of(event.getUser().getId()));
        if (open.isEmpty() || open.get().tab().isPresent()) {
            reply(event, locale, Replies.PURCHASE_GONE);
            return;
        }

        final PaymentRequest request = open.get();
        final Optional<Tier> tier = tiers.get().byDays(request.days());
        if (tier.isEmpty()) {
            reply(event, locale, Replies.PURCHASE_TIER_GONE);
            return;
        }

        replies.deferEdit(event);
        executor.execute(() -> {
            try {
                showSummary(
                        event,
                        locale,
                        purchases.select(
                                DiscordId.of(event.getUser().getId()), tier.get(), !request.donationRequested()));
            } catch (final RuntimeException exception) {
                fail(event, locale, "toggling the donation", exception);
            }
        });
    }

    private void confirm(final ButtonInteractionEvent event, final Locale locale) {
        final Optional<PaymentRequest> open =
                requests.openOf(DiscordId.of(event.getUser().getId()));
        if (open.isEmpty()) {
            reply(event, locale, Replies.PURCHASE_GONE);
            return;
        }

        final PaymentRequest request = open.get();
        replies.keep(event.getMessageId());
        replies.deferEdit(event);
        executor.execute(() -> {
            try {
                purchases.confirm(request);

                synchronized (drawing) {
                    final PaymentRequest fresh = requests.byId(request.id()).orElse(request);
                    if (settled(event.getHook(), locale, fresh, Duration.ZERO)) {
                        replies.release(event.getMessageId());
                        return;
                    }
                    final Waiting before = waiting.put(
                            request.id(), new Waiting(event.getHook(), event.getMessageId(), locale, clock.instant()));
                    if (before != null && !before.message().equals(event.getMessageId())) {
                        replies.release(before.message());
                    }
                    event.getHook()
                            .editOriginal(documents
                                    .reply(locale, Replies.PURCHASE_PENDING)
                                    .edit())
                            .queue();
                }
            } catch (final RuntimeException exception) {
                forget(request.id());
                replies.release(event.getMessageId());
                fail(event, locale, "asking for the payment link", exception);
            }
        });
    }

    private void forget(final UUID request) {
        final Waiting waiter = waiting.remove(request);
        if (waiter != null) {
            replies.release(waiter.message());
        }
    }

    public void fillIn() {
        if (waiting.isEmpty()) {
            return;
        }
        synchronized (drawing) {
            final Iterator<Map.Entry<UUID, Waiting>> entries =
                    waiting.entrySet().iterator();
            while (entries.hasNext()) {
                final Map.Entry<UUID, Waiting> entry = entries.next();
                final Optional<PaymentRequest> row = requests.byId(entry.getKey());
                if (row.isEmpty()) {
                    replies.release(entry.getValue().message());
                    entries.remove();
                    continue;
                }
                final Waiting waiter = entry.getValue();
                final Duration waited = Duration.between(waiter.since(), clock.instant());
                if (settled(waiter.hook(), waiter.locale(), row.get(), waited)) {
                    replies.release(waiter.message());
                    entries.remove();
                }
            }
        }
    }

    private boolean settled(
            final InteractionHook hook, final Locale locale, final PaymentRequest request, final Duration waited) {
        final PaymentWait wait = PaymentWait.of(request, waited);
        switch (wait) {
            case GONE -> edit(hook, documents.reply(locale, Replies.PURCHASE_GONE));
            case LINK -> edit(hook, link(documents, request, locale));
            case REFUSED -> {
                final TabRefusal refusal = Objects.requireNonNull(request.tabRefusal());
                admin.alert(new Alert(
                        JournalAction.LINK_REFUSED,
                        Alert.Level.DOWN,
                        new JournalDetail.LinkRefused(request.id(), request.reference(), refusal)));
                edit(
                        hook,
                        documents.reply(
                                locale, new Sent<>(Replies.PURCHASE_REFUSED, new Replies.Refused(refusal.passes()))));
            }
            case GIVE_UP -> {
                edit(
                        hook,
                        documents.reply(
                                locale, new Sent<>(Replies.PURCHASE_SLOW, new Replies.Reference(request.reference()))));
                log.warn(
                        "payment tab not created in time: reference={} after={}",
                        request.reference(),
                        PaymentWait.LIMIT);
            }
            case WAITING -> {}
        }
        return wait.ends();
    }

    static DocumentRenderer.Drawn link(
            final DocumentRenderer documents, final PaymentRequest request, final Locale locale) {
        return documents.render(
                LINK,
                new Link(Money.euroCents(request.amountCents()), request.reference(), request.expires()),
                Map.of("pay", DocumentRenderer.FilledButton.link(Objects.requireNonNull(request.shareUrl()))),
                locale);
    }

    private void edit(final InteractionHook hook, final DocumentRenderer.Drawn drawn) {
        hook.editOriginal(drawn.edit()).queue(ok -> {}, failure -> log.warn("purchase message not edited", failure));
    }

    private void showSummary(final IDeferrableCallback event, final Locale locale, final PaymentRequest request) {
        event.getHook()
                .editOriginal(summary(documents, tiers.get(), request, locale).edit())
                .queue();
    }

    static DocumentRenderer.Drawn summary(
            final DocumentRenderer documents, final Tiers tiers, final PaymentRequest request, final Locale locale) {
        return documents.render(
                SUMMARY,
                new Summary(
                        request.days(),
                        Money.euroCents(request.amountCents() - request.donationCents()),
                        Money.euroCents(request.donationCents()),
                        Money.euroCents(request.amountCents()),
                        request.donationRequested(),
                        Money.euroCents(tiers.donationCents())),
                Map.of(
                        "confirm",
                        new DocumentRenderer.FilledButton(Ids.CONFIRM, ButtonStyle.SUCCESS),
                        "change",
                        new DocumentRenderer.FilledButton(Ids.CHANGE, ButtonStyle.SECONDARY),
                        request.donationRequested() ? "withdraw" : "donate",
                        new DocumentRenderer.FilledButton(Ids.DONATION, ButtonStyle.SECONDARY),
                        request.donationRequested() ? "donate" : "withdraw",
                        new DocumentRenderer.FilledNothing()),
                locale);
    }

    private void reply(final IReplyCallback event, final Locale locale, final DocumentSpec<DocumentSpec.None> text) {
        replies.reply(event, documents.reply(locale, text).create());
    }

    private void fail(
            final IDeferrableCallback event, final Locale locale, final String what, final RuntimeException exception) {
        log.error("purchase failed: member={} step=\"{}\"", event.getUser().getId(), what, exception);
        admin.alert(new Alert(
                JournalAction.PURCHASE_FAILED,
                Alert.Level.DOWN,
                new JournalDetail.MemberFailed(DiscordId.of(event.getUser().getId()), String.valueOf(exception))));
        event.getHook()
                .editOriginal(documents.reply(locale, Replies.PURCHASE_FAILED).edit())
                .queue();
    }
}
