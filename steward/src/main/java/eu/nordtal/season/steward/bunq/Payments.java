package eu.nordtal.season.steward.bunq;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.JournalDetail.PaymentFlagged;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BankRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.payment.Bookings;
import eu.nordtal.season.database.payment.PaymentMatch;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.TabRefusal;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.internalapi.BankWire;
import eu.nordtal.season.messages.value.Money;
import eu.nordtal.season.steward.RequestLimit;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import lombok.extern.slf4j.Slf4j;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;

/**
 * Runs the payment handling.
 * A pass expires requests, answers the bank inbox, matches payments by tab and by reference
 * and books them through {@link Bookings}.
 */
@Slf4j
public final class Payments {

    private static final Duration BANK_PACE = Duration.ofMillis(250);

    private final Bank bunq;
    private final PaymentRequests requests;
    private final Bookings bookings;
    private final Supplier<Tiers> tiers;
    private final AlertBook alerts;
    private final Inbox<BankRequest> inbox;
    private final Instant watermark;
    private final IntSupplier recentPaymentCount;
    private final Waiting waiting;
    private final RequestLimit<DiscordId> payerStarts;
    private final RequestLimit<Boolean> bankStarts;

    /** @param watermark payments created before it are ignored */
    public Payments(
            final Bank bunq,
            final PaymentRequests requests,
            final Bookings bookings,
            final Tiers tiers,
            final AlertBook alerts,
            final Inbox<BankRequest> inbox,
            final Instant watermark,
            final int recentPaymentCount,
            final Waiting waiting) {
        this(bunq, requests, bookings, () -> tiers, alerts, inbox, watermark, () -> recentPaymentCount, waiting);
    }

    /** @param watermark payments created before it are ignored */
    public Payments(
            final Bank bunq,
            final PaymentRequests requests,
            final Bookings bookings,
            final Supplier<Tiers> tiers,
            final AlertBook alerts,
            final Inbox<BankRequest> inbox,
            final Instant watermark,
            final IntSupplier recentPaymentCount,
            final Waiting waiting) {
        this.bunq = bunq;
        this.requests = requests;
        this.bookings = bookings;
        this.tiers = tiers;
        this.alerts = alerts;
        this.inbox = inbox;
        this.watermark = watermark;
        this.recentPaymentCount = recentPaymentCount;
        this.waiting = waiting;
        this.payerStarts = new RequestLimit<>(waiting::now, Duration.ofMinutes(1), 3, Integer.MAX_VALUE);
        // Each creation makes a POST and a GET. Leave room for bunq reads in the three-second window.
        this.bankStarts = new RequestLimit<>(waiting::now, Duration.ofSeconds(3), 2, 2);
    }

    public void pass() {
        step("the expiry sweep", this::expireOverdue);
        step("answering the bank's inbox", () -> inbox.drain(this::answer));
        step("reconciling bank tabs", this::reconcileTabs);
        step("matching payments against their tabs", this::matchByTab);
        step("matching payments against their reference", this::matchByReference);
    }

    /** Logs a failure of the step, so the other steps still run. */
    private void step(final String what, final Runnable work) {
        try {
            work.run();
        } catch (final RuntimeException failure) {
            log.error("payment poll step failed: step=\"{}\"", what, failure);
        }
    }

    private void expireOverdue() {
        for (final PaymentRequest request : requests.dueForExpiry()) {
            if (requests.closeAndRequestCancel(request.id(), PaymentRequestStatus.EXPIRED, Actor.STEWARD)) {
                log.info("payment request expired unpaid: reference={}", request.reference());
            }
        }
    }

    private Outcome answer(final Request<BankRequest> asked) {
        final Optional<PaymentRequest> found = requests.byId(asked.payload().payment());
        return switch (asked.payload()) {
            case BankRequest.OpenTab open ->
                found.map(this::reconcileTab).orElseGet(() -> Outcome.done(new BankRequest.OpenTab.Answer(null)));
            case BankRequest.CancelTab cancel ->
                found.map(this::cancelTab).orElseGet(() -> Outcome.done(new BankRequest.CancelTab.Answer(null)));
        };
    }

    private void reconcileTabs() {
        for (final PaymentRequest request : requests.tabWork()) {
            step("reconciling " + request.reference(), () -> reconcileTab(request));
        }
    }

    private Outcome reconcileTab(final PaymentRequest request) {
        final boolean current = request.status() == PaymentRequestStatus.OPEN
                && request.expires().isAfter(waiting.now());
        closeExtraTabs(request);
        if (request.tab().isPresent()) {
            return current ? publishTab(request, request.tab().orElseThrow()) : cancelTab(request);
        }
        if (requests.createStarted(request.id())) {
            if (requests.claimTabLookup(request.id())) {
                final List<Long> found = bunq.findTab(request.reference()).ids();
                if (!found.isEmpty()) {
                    requests.identifyTabs(request.id(), found);
                    return requests.byId(request.id()).map(this::reconcileTab).orElseGet(() -> Outcome.failed(null));
                }
            }
            return Outcome.open();
        }
        if (!current) {
            return Outcome.done(new BankRequest.OpenTab.Answer(null));
        }
        if (requests.hasBlockingTabs(request)) {
            return Outcome.open();
        }
        return createTab(request);
    }

    private Outcome createTab(final PaymentRequest request) {
        if (!payerStarts.acquire(request.discordId())) {
            requests.failTab(request.id(), TabRefusal.TOO_MANY_REQUESTS);
            requests.stopCreate(request.id(), false);
            return Outcome.failed(null);
        }
        while (!bankStarts.acquire(Boolean.TRUE)) {
            if (!waiting.sleep(BANK_PACE)) {
                return Outcome.open();
            }
        }
        if (!requests.startCreate(request)) {
            return Outcome.open();
        }
        final long id;
        try {
            id = bunq.startTab(request.amountCents(), request.reference()).id();
        } catch (final Bank.TabRefused refused) {
            log.warn(
                    "bunq tab refused: reference={} refusal={} cause={}",
                    request.reference(),
                    refused.refusal(),
                    refused.getMessage());
            final boolean uncertain = switch (refused.refusal()) {
                case UNREACHABLE, BUNQ_ERROR, UNKNOWN -> true;
                default -> false;
            };
            requests.stopCreate(request.id(), uncertain);
            if (!uncertain) {
                requests.failTab(request.id(), refused.refusal());
            }
            return Outcome.failed(null);
        }

        requests.identifyTabs(request.id(), List.of(id));
        return requests.byId(request.id()).map(this::reconcileTab).orElseGet(() -> Outcome.failed(null));
    }

    private Outcome publishTab(final PaymentRequest request, final long id) {
        if (request.shareUrl() != null) {
            return Outcome.done(new BankRequest.OpenTab.Answer(id));
        }
        final BankWire.TabDetails tab = bunq.tab(id);
        final String expiry = tab.expiry();
        if (expiry != null) {
            requests.shorten(request.id(), Instant.parse(expiry));
        }
        if (tab.closed()) {
            requests.closeAndRequestCancel(request.id(), PaymentRequestStatus.EXPIRED, Actor.STEWARD);
            matchTab(request, id);
            requests.recordCancelled(request.id());
            return Outcome.done(new BankRequest.OpenTab.Answer(id));
        }
        final String shareUrl = tab.shareUrl();
        if (!tab.payable() || shareUrl == null || shareUrl.isBlank()) {
            return Outcome.open();
        }
        if (!requests.attachTab(request.id(), id, shareUrl)) {
            return requests.byId(request.id()).map(this::cancelTab).orElseGet(() -> Outcome.failed(null));
        }
        log.info("bunq tab created: tab={} reference={}", id, request.reference());
        return Outcome.done(new BankRequest.OpenTab.Answer(id));
    }

    private void closeExtraTabs(final PaymentRequest request) {
        for (final long tab : requests.pendingExtraTabs(request.id())) {
            if (bunq.cancelTab(tab)) {
                matchTab(request, tab);
                requests.recordExtraTabClosed(request.id(), tab);
            }
        }
    }

    private Outcome cancelTab(final PaymentRequest request) {
        if (request.tab().isEmpty() || request.tabCancelled() != null) {
            return Outcome.done(new BankRequest.CancelTab.Answer(null));
        }
        final long tabId = request.tab().orElseThrow();
        if (!bunq.cancelTab(tabId)) {
            return Outcome.failed(null);
        }
        matchTab(request, tabId);
        if (requests.recordCancelled(request.id())) {
            log.info("bunq tab cancelled: tab={} reference={}", tabId, request.reference());
        }
        return Outcome.done(new BankRequest.CancelTab.Answer(tabId));
    }

    private void matchByTab() {
        for (final PaymentRequest request : requests.openWithTab()) {
            final long tabId = request.tab().orElseThrow();
            step("matching " + request.reference(), () -> matchTab(request, tabId));
        }
    }

    private void matchTab(final PaymentRequest request, final long tabId) {
        for (final BankWire.Payment payment : bunq.paymentsFor(tabId)) {
            if (eligible(payment)) {
                attribute(request, payment.id(), payment.cents(), PaymentMatch.TAB);
            }
        }
    }

    private void matchByReference() {
        for (final BankWire.Payment payment : bunq.recentPayments(recentPaymentCount.getAsInt())) {
            if (!eligible(payment)) {
                continue;
            }
            final long paymentId = payment.id();
            final int cents = payment.cents();

            final Matcher matcher = PaymentRequests.REFERENCE_PATTERN.matcher(
                    payment.description().toUpperCase(Locale.ROOT));
            if (!matcher.find()) {
                log.debug("payment without reference ignored: payment={}", paymentId);
                continue;
            }

            final String reference = matcher.group();
            final Optional<PaymentRequest> request = requests.byReference(reference);
            if (request.isEmpty()) {
                needsALook(new PaymentFlagged(
                        PaymentFlagged.Problem.UNKNOWN_REFERENCE,
                        paymentId,
                        Money.euroCents(cents),
                        reference,
                        null,
                        null));
                continue;
            }
            attribute(request.get(), paymentId, cents, PaymentMatch.REFERENCE);
        }
    }

    private void attribute(
            final PaymentRequest request, final long paymentId, final int cents, final PaymentMatch how) {
        final Bookings.Booking booking;
        try {
            booking = bookings.book(
                    request.id(),
                    Bookings.Arrival.paid(paymentId, cents, how),
                    order -> tiers.get().resolve(cents, order),
                    Actor.STEWARD);
        } catch (final UnableToExecuteStatementException clash) {
            if (requests.alreadyBooked(paymentId)) {
                return;
            }
            log.error("payment could not be booked: payment={} reference={}", paymentId, request.reference(), clash);
            throw clash;
        }
        switch (booking) {
            case Bookings.Booking.Booked booked ->
                log.info(
                        "payment booked: payment={} cents={} reference={} match={} days={}",
                        paymentId,
                        cents,
                        request.reference(),
                        how,
                        booked.told().days());
            case Bookings.Booking.NotOpen closed -> {
                if (!requests.alreadyBooked(paymentId)) {
                    final PaymentRequest fresh = requests.byId(request.id()).orElse(request);
                    needsALook(flagged(PaymentFlagged.Problem.NOT_OPEN, fresh, paymentId, cents));
                }
            }
            case Bookings.Booking.BelowMinimum below ->
                needsALook(flagged(PaymentFlagged.Problem.BELOW_TIER, request, paymentId, cents));
        }
    }

    private static PaymentFlagged flagged(
            final PaymentFlagged.Problem problem, final PaymentRequest request, final long paymentId, final int cents) {
        return new PaymentFlagged(
                problem, paymentId, Money.euroCents(cents), request.reference(), request.id(), request.status());
    }

    /** Raises an alert once per bank payment. */
    private void needsALook(final PaymentFlagged flagged) {
        if (alerts.raiseOnce(new Alert(JournalAction.PAYMENT_NEEDS_LOOK, Alert.Level.DOWN, flagged), Actor.STEWARD)) {
            log.warn("payment flagged for review: payment={} problem=\"{}\"", flagged.bankPayment(), flagged.problem());
        }
    }

    private boolean eligible(final BankWire.Payment payment) {
        return !Instant.parse(payment.created()).isBefore(watermark) && !requests.alreadyBooked(payment.id());
    }
}
