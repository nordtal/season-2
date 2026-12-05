package eu.nordtal.season.database.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.TestDatabase;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.SqlLogger;
import org.jdbi.v3.core.statement.StatementContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Checks that {@link PaymentSearch} reports the filtered total count across filters and cursor pages. */
class PaymentSearchIntegrationTest {

    private Jdbi jdbi;
    private PaymentRequests requests;

    @BeforeEach
    void freshDatabase() {
        final TestDatabase database = TestDatabase.fresh();
        jdbi = Jdbis.over(database.dataSource());
        requests = new PaymentRequests(database.dataSource());
        seedUser("200000000000000001");
        seedUser("200000000000000002");
        seedRow("NT-OPEN01", "200000000000000001", "OPEN", Instant.now().plusSeconds(3600));
        seedRow("NT-LATE01", "200000000000000002", "OPEN", Instant.now().minusSeconds(3600));
        seedRow("NT-PAID01", "200000000000000001", "PAID", Instant.now().plusSeconds(3600));
    }

    @Test
    void pageReportsFilteredTotalAcrossStatusOverdueSearchAndCursor() {
        final PaymentsSlice first = requests.page(new PaymentsQuery(null, null, false, null, 2));
        assertEquals(2, first.items().size());
        assertEquals(3, first.total());
        assertNotNull(first.next());

        final PaymentsSlice second = requests.page(new PaymentsQuery(null, null, false, first.next(), 2));
        assertEquals(1, second.items().size());
        assertEquals(3, second.total());

        final PaymentsSlice paid = requests.page(new PaymentsQuery(null, PaymentRequestStatus.PAID, false, null, 10));
        assertEquals(1, paid.total());
        assertEquals("NT-PAID01", paid.items().getFirst().reference());

        final PaymentsSlice overdue = requests.page(new PaymentsQuery(null, null, true, null, 10));
        assertEquals(1, overdue.total());
        assertEquals("NT-LATE01", overdue.items().getFirst().reference());

        final PaymentsSlice searched = requests.page(new PaymentsQuery("NT-LATE", null, false, null, 10));
        assertEquals(1, searched.total());
        assertEquals("NT-LATE01", searched.items().getFirst().reference());
    }

    @Test
    void paidSortPaginatesUnpaidRequestsLastInBothDirections() {
        for (final boolean descending : new boolean[] {false, true}) {
            final PaymentsQuery.Sort sort = PaymentsQuery.Sort.PAID;
            final PaymentsSlice first = requests.page(new PaymentsQuery(null, null, false, sort, descending, null, 1));
            assertEquals("NT-PAID01", first.items().getFirst().reference());

            final PaymentsSlice second =
                    requests.page(new PaymentsQuery(null, null, false, sort, descending, first.next(), 1));
            final PaymentsSlice third =
                    requests.page(new PaymentsQuery(null, null, false, sort, descending, second.next(), 1));
            final Set<String> unpaid = new HashSet<>();
            unpaid.add(second.items().getFirst().reference());
            unpaid.add(third.items().getFirst().reference());
            assertEquals(Set.of("NT-OPEN01", "NT-LATE01"), unpaid);
        }
    }

    @Test
    void activeAndHistoryUseTheSameTotalsAndLeaveExactReferenceLookupAvailable() {
        seedRow("NT-A1B2C3", "200000000000000001", "CANCELLED", Instant.now().minusSeconds(10));
        final PaymentsQuery.Sort sort = PaymentsQuery.Sort.CREATED;
        final PaymentsSlice active =
                requests.page(new PaymentsQuery(null, null, false, sort, true, null, 10, PaymentsQuery.View.ACTIVE));
        final PaymentsSlice history =
                requests.page(new PaymentsQuery(null, null, false, sort, true, null, 10, PaymentsQuery.View.HISTORY));
        final PaymentsSlice exact = requests.page(
                new PaymentsQuery("nt-a1b2c3", null, false, sort, true, null, 10, PaymentsQuery.View.ACTIVE));

        final PaymentsSlice paid =
                requests.page(new PaymentsQuery(null, null, false, sort, true, null, 10, PaymentsQuery.View.PAID));
        assertEquals(Set.of("NT-OPEN01"), references(active));
        assertEquals(Set.of("NT-PAID01"), references(paid));
        assertEquals(Set.of("NT-A1B2C3", "NT-LATE01"), references(history));
        assertEquals(Set.of("NT-A1B2C3"), references(exact));
        assertEquals(active.totals(), history.totals());
    }

    private static Set<String> references(final PaymentsSlice slice) {
        final Set<String> references = new HashSet<>();
        slice.items().forEach(row -> references.add(row.reference()));
        return references;
    }

    @Test
    void amountSortUsesTheRequestIdToBreakTiesAcrossPages() {
        final PaymentsQuery.Sort sort = PaymentsQuery.Sort.AMOUNT;
        final PaymentsSlice all = requests.page(new PaymentsQuery(null, null, false, sort, true, null, 3));
        final PaymentsSlice first = requests.page(new PaymentsQuery(null, null, false, sort, true, null, 1));
        final PaymentsSlice second = requests.page(new PaymentsQuery(null, null, false, sort, true, first.next(), 2));

        assertEquals(all.items().getFirst(), first.items().getFirst());
        assertEquals(all.items().subList(1, 3), second.items());
    }

    @Test
    void pageKeepsTotalsAndRowsOnOneSnapshotDuringBookingAndExpiry() {
        final PaymentsQuery query = new PaymentsQuery(null, PaymentRequestStatus.OPEN, false, null, 1);
        final PaymentsSlice first = jdbi.withHandle(handle -> {
            handle.setSqlLogger(new SqlLogger() {
                @Override
                public void logAfterExecution(final StatementContext context) {
                    if (!context.getRawSql().contains("AS overdue_count")) {
                        return;
                    }
                    try (final Handle writer = jdbi.open()) {
                        writer.useTransaction(transaction -> {
                            transaction.execute("""
                                    UPDATE payment_request SET status = 'PAID', settled = now(), matched_cents = 500
                                    WHERE reference = 'NT-OPEN01'
                                    """);
                            transaction.execute(
                                    "UPDATE payment_request SET status = 'EXPIRED' WHERE reference = 'NT-LATE01'");
                        });
                    }
                }
            });
            return PaymentSearch.page(handle, query);
        });

        assertEquals(1, first.totals().openCount());
        assertEquals(1, first.totals().overdueCount());
        assertEquals(2, first.total());
        assertEquals(1, first.items().size());
        assertNotNull(first.next());

        final PaymentsSlice second =
                requests.page(new PaymentsQuery(null, PaymentRequestStatus.OPEN, false, first.next(), 1));
        assertEquals(0, second.total());
        assertEquals(0, second.totals().openCount());
        assertEquals(0, second.totals().overdueCount());
        assertEquals(2, second.totals().paidCount());
        assertEquals(500, second.totals().paidCents());
        assertEquals(0, second.items().size());
    }

    private void seedUser(final String discordId) {
        jdbi.useHandle(
                handle -> handle.createUpdate("""
                        INSERT INTO discord_user (discord_id, locale, updated)
                        VALUES (:discordId, 'en', now())
                        """).bind("discordId", discordId).execute());
    }

    private void seedRow(final String reference, final String discordId, final String status, final Instant expires) {
        final Instant created = Instant.now();
        final Instant settled = "PAID".equals(status) ? created : null;
        jdbi.useHandle(handle -> handle.createUpdate("""
                        INSERT INTO payment_request (id, reference, discord_id, days, amount_cents, donation_cents,
                                                     status, created, expires, settled)
                        VALUES (:id, :reference, :discordId, 30, 500, 0, :status, :created, :expires, :settled)
                        """)
                .bind("id", UUID.randomUUID())
                .bind("reference", reference)
                .bind("discordId", discordId)
                .bind("status", status)
                .bind("created", created.atOffset(ZoneOffset.UTC))
                .bind("expires", expires.atOffset(ZoneOffset.UTC))
                .bind("settled", settled == null ? null : settled.atOffset(ZoneOffset.UTC))
                .execute());
    }
}
