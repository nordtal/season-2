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
                found.map(this::createTab).orElseGet(() -> Outcome.done(new BankRequest.OpenTab.Answer(null)));
            case BankRequest.CancelTab cancel ->
                found.map(this::cancelTab).orElseGet(() -> Outcome.done(new BankRequest.CancelTab.Answer(null)));
        };
    }

    private Outcome createTab(final PaymentRequest request) {
        if (request.status() != PaymentRequestStatus.OPEN || request.tab().isPresent()) {
            return Outcome.done(new BankRequest.OpenTab.Answer(null));
        }
        if (!payerStarts.acquire(request.discordId())) {
            if (requests.failTab(request.id(), TabRefusal.TOO_MANY_REQUESTS)) {
                log.warn("payment tab rate limited: reference={}", request.reference());
            }
            return Outcome.failed(null);
        }
        // A burst across payers waits for room, so no payer is refused for another's purchase.
        while (!bankStarts.acquire(Boolean.TRUE)) {
            if (!waiting.sleep(BANK_PACE)) {
                return Outcome.failed(null);
            }
        }
        final BankWire.Tab tab;
        try {
            tab = bunq.createTab(request.amountCents(), request.reference());
        } catch (final Bank.TabRefused refused) {
            // The payer sees a text for the refusal code. The words of bunq stay in this log.
            log.warn(
                    "bunq tab refused: reference={} refusal={} cause={}",
                    request.reference(),
                    refused.refusal(),
                    refused.getMessage());
            // The refusal code is the request's own, so the row keeps nothing.
            requests.failTab(request.id(), refused.refusal());
            return Outcome.failed(null);
        }

        if (requests.attachTab(request.id(), tab.id(), tab.shareUrl())) {
            log.info("bunq tab created: tab={} reference={}", tab.id(), request.reference());
            return Outcome.done(new BankRequest.OpenTab.Answer(tab.id()));
        }

        // The request closed after it was read, so the new tab is cancelled.
        if (!bunq.cancelTab(tab.id())) {
            return Outcome.failed(null);
        }
        log.warn(
                "payment request closed during tab creation, tab cancelled: reference={} tab={}",
                request.reference(),
                tab.id());
        return Outcome.done(new BankRequest.OpenTab.Answer(tab.id()));
    }

    private Outcome cancelTab(final PaymentRequest request) {
        if (request.tab().isEmpty() || request.tabCancelled() != null) {
            return Outcome.done(new BankRequest.CancelTab.Answer(null));
        }
        final long tabId = request.tab().orElseThrow();
        if (!bunq.cancelTab(tabId)) {
            return Outcome.failed(null);
        }
        if (requests.recordCancelled(request.id())) {
            log.info("bunq tab cancelled: tab={} reference={}", tabId, request.reference());
        }
        return Outcome.done(new BankRequest.CancelTab.Answer(tabId));
    }

    private void matchByTab() {
        for (final PaymentRequest request : requests.openWithTab()) {
            final long tabId = request.tab().orElseThrow();
            for (final BankWire.Payment payment : bunq.paymentsFor(tabId)) {
                if (eligible(payment)) {
                    attribute(request, payment.id(), payment.cents(), PaymentMatch.TAB);
                    break;
                }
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
            if (request.get().status() != PaymentRequestStatus.OPEN) {
                needsALook(flagged(PaymentFlagged.Problem.NOT_OPEN, request.get(), paymentId, cents));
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
            log.error(
                    "payment already claimed, not booked: payment={} reference={}",
                    paymentId,
                    request.reference(),
                    clash);
            needsALook(flagged(PaymentFlagged.Problem.CLAIMED, request, paymentId, cents));
            return;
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
            // The request closed after it was read.
            case Bookings.Booking.NotOpen closed -> {}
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
