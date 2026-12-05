package eu.nordtal.season.database.payment;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.JournalDetail.PaymentCancelled;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.Journal;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.BankRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Schedule;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;

/** The {@code payment_request} table except the booking, which {@link Bookings} does. */
public final class PaymentRequests {

    /** The reference printed on the bunq.me tab and read back from a payment description. It is a lookup key only. */
    public static final Pattern REFERENCE_PATTERN = Pattern.compile("NT-[0-9A-F]{6}");

    private static final String PREFIX = "NT-";
    private static final int REFERENCE_BYTES = 3;

    private static final String UNIQUE_VIOLATION = "23505";

    private static final String REFERENCE_CONSTRAINT = "payment_request_reference_key";

    private static final int REFERENCE_ATTEMPTS = 10;

    private final Jdbi jdbi;
    private final PaymentRequestDao dao;
    private final Inbox<BankRequest> bank;
    private final SecureRandom random = new SecureRandom();

    /** Borrows {@code dataSource}. The process that built it closes it. */
    public PaymentRequests(final DataSource dataSource) {
        this.jdbi = Jdbis.over(dataSource);
        this.dao = jdbi.onDemand(PaymentRequestDao.class);
        this.bank = Inbox.over(dataSource, BankRequest.TABLE);
    }

    static void lockBuyer(final Handle handle, final DiscordId buyer) {
        handle.createQuery("SELECT discord_id FROM discord_user WHERE discord_id = :buyer FOR UPDATE")
                .bind("buyer", buyer)
                .mapTo(String.class)
                .one();
    }

    private static void ensureBuyer(final Handle handle, final DiscordId buyer) {
        handle.createUpdate("INSERT INTO discord_user (discord_id) VALUES (:id) ON CONFLICT (discord_id) DO NOTHING")
                .bind("id", buyer)
                .execute();
    }

    /** Stores the quoted terms for a Discord action. Replayed actions retain their first result. */
    public Optional<PaymentOffer> offer(final UUID id, final DiscordId buyer, final Tier tier, final int donation) {
        return jdbi.inTransaction(handle -> {
            ensureBuyer(handle, buyer);
            lockBuyer(handle, buyer);
            final PaymentOfferDao offers = handle.attach(PaymentOfferDao.class);
            final boolean donating = handle.attach(PaymentRequestDao.class)
                    .findOpenByUser(buyer)
                    .map(PaymentRequest::donationRequested)
                    .orElse(false);
            if (offers.offer(id, buyer, tier.days(), tier.priceCents(), donation, donating)
                    .isPresent()) {
                offers.withdrawOthers(buyer, id);
            }
            return offers.current(id, buyer);
        });
    }

    /** Edits the donation on the displayed revision, without changing any accepted request. */
    public Optional<PaymentOffer> toggleOffer(final UUID id, final DiscordId buyer, final int revision) {
        return jdbi.inTransaction(handle -> {
            ensureBuyer(handle, buyer);
            lockBuyer(handle, buyer);
            return handle.attach(PaymentOfferDao.class).toggle(id, buyer, revision);
        });
    }

    /** Accepts the displayed revision and retires the buyer's earlier request in one transaction. */
    public Optional<PaymentRequest> accept(final UUID id, final DiscordId buyer, final int revision, final int hours) {
        for (int attempt = 1; ; attempt++) {
            final String reference = randomReference();
            try {
                return jdbi.inTransaction(handle -> acceptWithin(handle, id, buyer, revision, hours, reference));
            } catch (final UnableToExecuteStatementException exception) {
                if (attempt >= REFERENCE_ATTEMPTS || !isReferenceCollision(exception)) {
                    throw exception;
                }
            }
        }
    }

    private Optional<PaymentRequest> acceptWithin(
            final Handle handle,
            final UUID id,
            final DiscordId buyer,
            final int revision,
            final int hours,
            final String reference) {
        ensureBuyer(handle, buyer);
        lockBuyer(handle, buyer);
        final PaymentRequestDao payments = handle.attach(PaymentRequestDao.class);
        final PaymentOfferDao offers = handle.attach(PaymentOfferDao.class);
        final Optional<PaymentRequest> accepted = payments.findById(id);
        if (accepted.isPresent()) {
            return accepted.filter(payment -> offers.isRevision(id, buyer, revision));
        }
        final Optional<PaymentOffer> shown = offers.current(id, buyer).filter(offer -> offer.revision() == revision);
        if (shown.isEmpty() || offers.withdraw(id, buyer, revision) == 0) {
            return Optional.empty();
        }
        final PaymentOffer offer = shown.get();
        final Optional<PaymentRequest> previous = payments.findOpenByUser(buyer);
        final UUID purchase =
                previous.map(payment -> payments.purchaseOf(payment.id())).orElse(id);
        previous.ifPresent(old -> payments.close(old.id(), PaymentRequestStatus.SUPERSEDED.name()));
        payments.cancelEarlierTabs(buyer);
        payments.adoptPurchase(purchase);
        final PaymentRequest request = payments.accept(
                id, reference, buyer, offer.days(), offer.total(), offer.donation(), Math.min(hours, 24), purchase);
        handle.execute("SELECT pg_notify('nordtal_payment', '')");
        return Optional.of(request);
    }

    /** Shows a buyer the current link or receipt for an accepted request and its replacements. */
    public Optional<PaymentRequest> purchaseStatus(final UUID id, final DiscordId buyer) {
        return jdbi.withHandle(handle -> {
            final PaymentRequestDao payments = handle.attach(PaymentRequestDao.class);
            return payments.findById(id)
                    .filter(request -> request.discordId().equals(buyer))
                    .flatMap(request -> payments.purchaseStatus(buyer, payments.purchaseOf(id)));
        });
    }

    public List<PaymentRequest> tabWork() {
        return dao.tabWork();
    }

    public boolean hasBlockingTabs(final PaymentRequest request) {
        return dao.hasBlockers(request.discordId(), request.id());
    }

    public boolean createStarted(final UUID id) {
        return dao.started(id);
    }

    public boolean startCreate(final PaymentRequest request) {
        return jdbi.inTransaction(handle -> {
            lockBuyer(handle, request.discordId());
            final PaymentRequestDao payments = handle.attach(PaymentRequestDao.class);
            return !payments.hasBlockers(request.discordId(), request.id()) && payments.startCreate(request.id()) == 1;
        });
    }

    public boolean claimTabLookup(final UUID id) {
        return dao.claimLookup(id) == 1;
    }

    /** Keeps every provider identity, including tabs left by ambiguous legacy creates. */
    public void identifyTabs(final UUID id, final List<Long> tabs) {
        if (tabs.isEmpty()) {
            return;
        }
        jdbi.useTransaction(handle -> {
            final PaymentRequestDao payments = handle.attach(PaymentRequestDao.class);
            final PaymentRequest request = payments.lock(id).orElseThrow();
            final long primary = request.tab().orElse(tabs.getFirst());
            payments.identify(id, primary);
            boolean ambiguous = false;
            for (final long tab : tabs) {
                if (tab != primary) {
                    payments.addExtraTab(id, tab);
                    ambiguous = true;
                }
            }
            if (ambiguous) {
                payments.close(id, PaymentRequestStatus.CANCELLED.name());
            }
        });
    }

    public List<Long> pendingExtraTabs(final UUID request) {
        return dao.pendingExtraTabs(request);
    }

    public void recordExtraTabClosed(final UUID request, final long tab) {
        dao.recordExtraTabClosed(request, tab);
    }

    public void shorten(final UUID id, final Instant expiry) {
        dao.shorten(id, expiry);
    }

    public void stopCreate(final UUID id, final boolean uncertain) {
        dao.stopCreate(id, uncertain);
    }

    public Optional<PaymentRequest> openOf(final DiscordId discordId) {
        return dao.findOpenByUser(discordId);
    }

    public Optional<PaymentRequest> byReference(final String reference) {
        return dao.findByReference(reference.trim().toUpperCase(Locale.ROOT));
    }

    public Optional<PaymentRequest> byId(final UUID id) {
        return dao.findById(id);
    }

    public List<PaymentSummary> recentOf(final DiscordId discordId, final int limit) {
        return jdbi.withHandle(handle -> PaymentSearch.recentOf(handle, discordId, limit));
    }

    public List<PaymentRequest> openWithTab() {
        return dao.openWithTab();
    }

    public List<PaymentRequest> recent(final int limit) {
        // At least one row, as LIMIT 0 would look like an empty table.
        return dao.recent(Math.max(1, limit));
    }

    /** Returns one filtered and cursor-paginated slice of payment requests with full-table totals. */
    public PaymentsSlice page(final PaymentsQuery query) {
        return jdbi.withHandle(handle -> PaymentSearch.page(handle, query));
    }

    public List<PaymentRequest> allOpen() {
        return dao.allOpen();
    }

    public List<PaymentRequest> dueForExpiry() {
        return dao.dueForExpiry();
    }

    public boolean alreadyBooked(final long bunqPaymentId) {
        return dao.booked(bunqPaymentId).isPresent();
    }

    /**
     * Opens a request with a new reference and creates the {@code discord_user} row if needed.
     * The caller closes the open request of this user first, or this throws.
     *
     * @param ttlHours how long it stays payable
     * @return the row written
     */
    public PaymentRequest open(
            final DiscordId discordId,
            final int days,
            final int amountCents,
            final int donationCents,
            final int ttlHours) {
        for (int attempt = 1; ; attempt++) {
            final String reference = randomReference();
            try {
                return jdbi.inTransaction(handle -> {
                    ensureBuyer(handle, discordId);
                    return handle.attach(PaymentRequestDao.class)
                            .insert(reference, discordId, days, amountCents, donationCents, Math.min(ttlHours, 24));
                });
            } catch (final UnableToExecuteStatementException exception) {
                // Only a reference collision is retried.
                if (attempt >= REFERENCE_ATTEMPTS || !isReferenceCollision(exception)) {
                    throw exception;
                }
            }
        }
    }

    /**
     * Changes the days or donation of an open request without a tab.
     *
     * @return false if a tab exists, as the tab asks a fixed amount
     */
    public boolean reselect(final UUID id, final int days, final int amountCents, final int donationCents) {
        return dao.reselect(id, days, amountCents, donationCents) == 1;
    }

    public boolean attachTab(final UUID id, final long tabId, final String shareUrl) {
        return dao.attachTab(id, tabId, shareUrl) == 1;
    }

    /**
     * Asks the bank's inbox for a bunq.me tab and clears an earlier refusal, so it is also the retry.
     *
     * @return false if the request was closed or has a tab
     */
    public boolean requestTab(final UUID id, final Actor by) {
        return jdbi.inTransaction(handle -> {
            if (handle.attach(PaymentRequestDao.class).clearFailure(id) == 0) {
                return false;
            }
            bank.submitWithin(handle, new BankRequest.OpenTab(id), by, Schedule.NOW);
            return true;
        });
    }

    /**
     * Records that bunq refused the tab.
     *
     * @param refusal the reason the payer sees instead of a link
     */
    public boolean failTab(final UUID id, final TabRefusal refusal) {
        return dao.failTab(id, refusal) == 1;
    }

    /**
     * Closes a request and asks the bank's inbox to cancel its tab.
     * The ask comes first, as a closed request with a live tab can still be paid.
     *
     * @param status anything but {@code PAID}
     * @param by who closed it: the payer, or Steward for an expiry
     * @return false if something else closed it already. The cancel was asked for anyway
     */
    public boolean closeAndRequestCancel(final UUID id, final PaymentRequestStatus status, final Actor by) {
        if (status == PaymentRequestStatus.PAID) {
            throw new IllegalArgumentException("a request is paid only by a booking");
        }
        return jdbi.inTransaction(handle -> {
            bank.submitWithin(handle, new BankRequest.CancelTab(id), by, Schedule.NOW);
            return handle.attach(PaymentRequestDao.class).close(id, status.name()) == 1;
        });
    }

    /** Closes an open request, queues the tab cancellation and journals the operator's action. */
    public boolean cancelByOperator(final PaymentRequest request, final Actor by) {
        return jdbi.inTransaction(handle -> {
            if (handle.attach(PaymentRequestDao.class).close(request.id(), PaymentRequestStatus.CANCELLED.name())
                    == 0) {
                return false;
            }
            bank.submitWithin(handle, new BankRequest.CancelTab(request.id()), by, Schedule.NOW);
            Journal.write(
                    handle,
                    AuditLine.about(
                            JournalAction.CANCEL_PAYMENT,
                            by,
                            request.discordId(),
                            new PaymentCancelled(request.id(), request.reference())));
            return true;
        });
    }

    public boolean recordCancelled(final UUID id) {
        return dao.recordCancelled(id) == 1;
    }

    private String randomReference() {
        final byte[] bytes = new byte[REFERENCE_BYTES];
        random.nextBytes(bytes);
        return PREFIX + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static boolean isReferenceCollision(final UnableToExecuteStatementException exception) {
        final Throwable cause = exception.getCause();
        return isUniqueViolation(exception)
                && cause != null
                && String.valueOf(cause.getMessage()).contains(REFERENCE_CONSTRAINT);
    }

    private static boolean isUniqueViolation(final UnableToExecuteStatementException exception) {
        return exception.getCause() instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState());
    }
}
