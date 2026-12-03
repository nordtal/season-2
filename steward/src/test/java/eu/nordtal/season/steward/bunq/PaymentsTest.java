package eu.nordtal.season.steward.bunq;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.inbox.BankRequest;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.payment.BookedPayment;
import eu.nordtal.season.database.payment.Bookings;
import eu.nordtal.season.database.payment.PaymentMatch;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.TabRefusal;
import eu.nordtal.season.database.payment.Tier;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.internalapi.BankWire;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.InternalServer;
import io.javalin.Javalin;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests a pass against a stand-in for steward-bunq and a database, as the Steward role.
 * A booking happens completely or not at all.
 */
class PaymentsTest {

    private static final String TOKEN = "bank-token";
    private static final DiscordId PAYER = DiscordId.of("100000000000000001");
    private static final DiscordId OTHER = DiscordId.of("100000000000000002");
    private static final Tiers PRICES = Tiers.of(List.of(new Tier(30, 300), new Tier(60, 500), new Tier(90, 700)), 500);

    /** The payments of each tab that the stand-in returns, by tab id. */
    private static final Map<Long, List<BankWire.Payment>> TAB_PAYMENTS = new ConcurrentHashMap<>();

    /** The recent payments that the stand-in returns. */
    private static final List<BankWire.Payment> RECENT = new CopyOnWriteArrayList<>();

    private static final AtomicInteger CREATES = new AtomicInteger();

    private static Javalin bunq;
    private static Bank bank;
    private static DataSource owner;
    private static DataSource steward;

    private PaymentRequests requests;
    private Payments payments;
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);

    @BeforeAll
    static void start() {
        bunq = new InternalServer(BankWire.SERVICE, Map.of("NORDTAL_STEWARD_BUNQ_TOKEN", TOKEN)::get)
                .start("127.0.0.1", 0, config -> {
                    config.routes.get(
                            BankWire.TAB_PAYMENTS,
                            ctx -> ctx.json(TAB_PAYMENTS.getOrDefault(Long.parseLong(ctx.pathParam("id")), List.of())));
                    config.routes.get(BankWire.RECENT, ctx -> ctx.json(RECENT));
                    config.routes.post(BankWire.TABS, ctx -> {
                        CREATES.incrementAndGet();
                        ctx.status(502).json(new BankWire.Refused(429, "Too many requests."));
                    });
                    config.routes.post(
                            BankWire.CANCEL,
                            ctx -> ctx.json(new BankWire.Cancelled("4343".equals(ctx.pathParam("id")))));
                });
        bank = new Bank(
                new InternalClient(BankWire.SERVICE, "http://127.0.0.1:" + bunq.port(), TOKEN, Duration.ofSeconds(5)));
        final TestDatabase database = TestDatabase.fresh();
        owner = database.dataSource();
        // Connects as the role that Steward uses, so a missing grant fails here.
        steward = database.dataSourceAs(DatabaseRole.STEWARD);
    }

    @AfterAll
    static void stop() {
        if (bunq != null) {
            bunq.stop();
        }
    }

    @BeforeEach
    void freshTables() {
        TAB_PAYMENTS.clear();
        RECENT.clear();
        CREATES.set(0);
        owner().useHandle(handle -> handle.execute("TRUNCATE access_grant, payment_request, journal_entry, bot_inbox,"
                + " bank_inbox, journal_entry, discord_user CASCADE"));
        requests = new PaymentRequests(owner);
        payments = new Payments(
                bank,
                new PaymentRequests(steward),
                new Bookings(steward),
                PRICES,
                AlertBook.using(steward),
                Inbox.over(steward, BankRequest.TABLE),
                Instant.EPOCH,
                20,
                new Waiting() {
                    @Override
                    public Instant now() {
                        return now.get();
                    }

                    @Override
                    public boolean sleep(final Duration duration) {
                        now.updateAndGet(time -> time.plus(duration));
                        return true;
                    }
                });
    }

    @Test
    void aRefusedTabRecordsBunqsRefusalAndWhen() {
        final PaymentRequest request = requests.open(PAYER, 30, 300, 0, 24);
        requests.requestTab(request.id(), Actor.person(PAYER));

        payments.pass();

        final PaymentRequest refused = requests.byId(request.id()).orElseThrow();
        assertAll(
                () -> assertEquals(TabRefusal.TOO_MANY_REQUESTS, refused.tabRefusal()),
                () -> assertNotNull(refused.tabFailed()),
                () -> assertEquals(PaymentRequestStatus.OPEN, refused.status(), "pressing again is the retry"),
                () -> assertEquals(
                        1,
                        count("SELECT count(*) FROM bank_inbox i JOIN bank_open_tab t ON t.request = i.id"
                                + " WHERE i.status = 'FAILED' AND t.tab IS NULL"),
                        "the refusal is the request's own, so the row keeps only its status"));
    }

    @Test
    void aCancelledTabIsTheTypedAnswerOfItsRequest() {
        final PaymentRequest request = requests.open(PAYER, 30, 300, 0, 24);
        requests.attachTab(request.id(), 4343L, "https://bunq.me/y");
        assertTrue(requests.closeAndRequestCancel(request.id(), PaymentRequestStatus.EXPIRED, Actor.person(PAYER)));

        payments.pass();

        final Request<BankRequest> cancelled = Inbox.<BankRequest>over(owner, BankRequest.TABLE)
                .recent(BankRequest.CancelTab.class, 1)
                .getFirst();
        assertAll(
                () -> assertEquals(InboxStatus.DONE, cancelled.status()),
                () -> assertEquals(
                        Optional.of(new BankRequest.CancelTab.Answer(4343L)),
                        cancelled.answer(BankRequest.CancelTab.Answer.class)),
                () -> assertEquals(
                        1,
                        count("SELECT count(*) FROM bank_cancel_tab WHERE request = " + cancelled.id()
                                + " AND tab = 4343")));
    }

    @Test
    void aRefusedCancellationLeavesTheTabUncancelledAndFailsTheInboxRequest() {
        final PaymentRequest request = requests.open(PAYER, 30, 300, 0, 24);
        requests.attachTab(request.id(), 4242L, "https://bunq.me/x");
        assertTrue(requests.closeAndRequestCancel(request.id(), PaymentRequestStatus.EXPIRED, Actor.person(PAYER)));

        payments.pass();

        assertNull(requests.byId(request.id()).orElseThrow().tabCancelled());
        assertEquals(
                InboxStatus.FAILED,
                Inbox.<BankRequest>over(owner, BankRequest.TABLE)
                        .recent(BankRequest.CancelTab.class, 1)
                        .getFirst()
                        .status());
    }

    @Test
    void onePayerCannotConsumeAnotherPayersTabAllowance() {
        final PaymentRequest first = requests.open(PAYER, 30, 300, 0, 24);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertTrue(requests.requestTab(first.id(), Actor.person(PAYER)));
            payments.pass();
            now.updateAndGet(time -> time.plusSeconds(3));
        }
        assertEquals(3, CREATES.get());

        final PaymentRequest other = requests.open(OTHER, 30, 300, 0, 24);
        assertTrue(requests.requestTab(other.id(), Actor.person(OTHER)));
        payments.pass();
        assertEquals(4, CREATES.get());

        now.updateAndGet(time -> time.plusSeconds(60));
        assertTrue(requests.requestTab(first.id(), Actor.person(PAYER)));
        payments.pass();
        assertEquals(5, CREATES.get());
    }

    @Test
    void aBurstAcrossPayersWaitsForTheBankInsteadOfRefusing() {
        final Actor steward = Actor.STEWARD;
        for (long payer = 100000000000000010L; payer < 100000000000000013L; payer++) {
            final PaymentRequest request = requests.open(DiscordId.of(Long.toString(payer)), 30, 300, 0, 24);
            assertTrue(requests.requestTab(request.id(), steward));
        }

        payments.pass();

        assertEquals(3, CREATES.get());
        assertTrue(!now.get().isBefore(Instant.EPOCH.plusSeconds(3)), "the third tab did not wait: " + now.get());
    }

    @Test
    void aPaymentOnItsTabIsBookedWithItsAccessDonorFlagJournalLineAndWordToTheBot() {
        // 30 days and the donation, paid in full on the tab.
        final PaymentRequest request = requests.open(PAYER, 30, 800, 500, 24);
        requests.attachTab(request.id(), 4242L, "https://bunq.me/x");
        TAB_PAYMENTS.put(4242L, List.of(new BankWire.Payment(4711L, 800, "2026-10-01T10:00:00Z", "x")));

        payments.pass();

        final PaymentRequest booked = requests.byId(request.id()).orElseThrow();
        final List<BotRequest> told = told();
        assertAll(
                () -> assertEquals(PaymentRequestStatus.PAID, booked.status()),
                () -> assertEquals(4711L, booked.bunqPaymentId()),
                () -> assertEquals(800, booked.matchedCents()),
                () -> assertEquals(PaymentMatch.TAB, booked.matchedBy()),
                () -> assertEquals(
                        1,
                        count("SELECT count(*) FROM access_grant WHERE source = 'PURCHASE'"
                                + " AND payment_request_id = '" + request.id() + "'")),
                () -> assertEquals(1, count("SELECT count(*) FROM discord_user WHERE donor")),
                () -> assertEquals(1, count("SELECT count(*) FROM journal_entry WHERE action = 'SETTLE'")),
                () -> assertEquals(1, told.size()),
                () -> assertEquals(
                        AuditDirectory.using(owner).recent(1).getFirst().id(),
                        ((BotRequest.PaymentBooked) told.getFirst()).entry(),
                        "the bot draws its card from the entry the booking wrote"),
                () -> assertEquals(
                        List.of(30, 500, false, PAYER),
                        told(told.getFirst()),
                        "the bot reads the days, the donation and the payer of the booking"));

        // bunq returns the same payment on the next pass, which books nothing again.
        payments.pass();
        assertEquals(1, told().size());
    }

    @Test
    void aShortPaymentBooksTheLongestTierItCovers() {
        final PaymentRequest request = requests.open(PAYER, 90, 700, 0, 24);
        RECENT.add(new BankWire.Payment(4800L, 500, "2026-10-01T10:00:00Z", "for " + request.reference()));

        payments.pass();

        final BookedPayment paid = new Bookings(owner).told((BotRequest.PaymentBooked) told().getFirst());
        assertAll(
                () -> assertEquals(60, paid.days()),
                () -> assertTrue(paid.downgraded()),
                () -> assertEquals(Integer.valueOf(500), paid.receivedCents()),
                () -> assertEquals(
                        PaymentMatch.REFERENCE,
                        requests.byId(request.id()).orElseThrow().matchedBy()));
    }

    @Test
    void aPaymentThatCoversNoTierIsRaisedOnceAndBooksNothing() {
        final PaymentRequest request = requests.open(PAYER, 30, 300, 0, 24);
        RECENT.add(new BankWire.Payment(4900L, 100, "2026-10-01T10:00:00Z", request.reference()));

        payments.pass();
        payments.pass();

        assertAll(
                () -> assertEquals(
                        PaymentRequestStatus.OPEN,
                        requests.byId(request.id()).orElseThrow().status()),
                () -> assertEquals(0, told().size()),
                () -> assertEquals(
                        1,
                        count("SELECT count(*) FROM journal_entry e JOIN journal_bank_payment b ON b.entry = e.id"
                                + " WHERE e.action = 'PAYMENT_NEEDS_LOOK' AND b.bank_payment = 4900")));
    }

    @Test
    void aPaymentClaimedTwiceWritesNothingForTheSecondClaim() {
        final PaymentRequest first = requests.open(PAYER, 30, 300, 0, 24);
        final PaymentRequest second = requests.open(OTHER, 30, 300, 0, 24);
        final Bookings bookings = new Bookings(steward);
        bookings.book(
                first.id(),
                Bookings.Arrival.paid(4711L, 300, PaymentMatch.TAB),
                order -> PRICES.resolve(300, order),
                Actor.STEWARD);

        assertThrows(
                UnableToExecuteStatementException.class,
                () -> bookings.book(
                        second.id(),
                        Bookings.Arrival.paid(4711L, 300, PaymentMatch.REFERENCE),
                        order -> PRICES.resolve(300, order),
                        Actor.STEWARD));

        // The grant, the journal line and the word to the bot went with the failed update.
        assertAll(
                () -> assertEquals(
                        PaymentRequestStatus.OPEN,
                        requests.byId(second.id()).orElseThrow().status()),
                () -> assertEquals(1, count("SELECT count(*) FROM access_grant")),
                () -> assertEquals(1, count("SELECT count(*) FROM journal_entry")),
                () -> assertEquals(1, told().size()));
    }

    @Test
    void aBookingByHandIsTheSameBookingWithTheAdminAsItsActor() {
        final PaymentRequest request = requests.open(PAYER, 60, 500, 0, 24);
        final Actor admin = Actor.person(OTHER);

        final Bookings.Booking booking = new Bookings(steward)
                .book(
                        request.id(),
                        Bookings.Arrival.byHand(500, "Bank transfer verified"),
                        order -> Optional.of(order.asOrdered()),
                        admin);

        final PaymentRequest booked = requests.byId(request.id()).orElseThrow();
        assertAll(
                () -> assertTrue(booking instanceof Bookings.Booking.Booked, booking.toString()),
                () -> assertEquals(PaymentMatch.MANUAL, booked.matchedBy()),
                () -> assertEquals(null, booked.bunqPaymentId()),
                () -> assertEquals(500, booked.matchedCents()),
                () -> assertEquals(
                        1,
                        count("SELECT count(*) FROM bot_inbox WHERE actor_kind = 'PERSON' AND actor_id = '"
                                + OTHER.value() + "'")),
                () -> assertTrue(
                        new Bookings(steward)
                                        .book(
                                                request.id(),
                                                Bookings.Arrival.byHand(500, "Bank transfer verified"),
                                                order -> Optional.of(order.asOrdered()),
                                                admin)
                                instanceof Bookings.Booking.NotOpen,
                        "a second click books nothing"));
    }

    private static Jdbi owner() {
        return Jdbis.over(owner);
    }

    private static int count(final String sql) {
        return owner().withHandle(
                        handle -> handle.createQuery(sql).mapTo(Integer.class).one());
    }

    /** Returns what the bot reads of a booking: the days, the donation, whether it was downgraded and the payer. */
    private static List<Object> told(final BotRequest booking) {
        final BookedPayment paid = new Bookings(owner).told((BotRequest.PaymentBooked) booking);
        return List.of(paid.days(), paid.donationCents(), paid.downgraded(), paid.person());
    }

    /** The requests of the bot, oldest first. */
    private static List<BotRequest> told() {
        return Inbox.<BotRequest>over(owner, BotRequest.TABLE).recent(BotRequest.PaymentBooked.class, 50).stream()
                .map(Request::payload)
                .toList()
                .reversed();
    }
}
