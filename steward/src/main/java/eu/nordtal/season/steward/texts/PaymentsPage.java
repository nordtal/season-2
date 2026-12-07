package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.Instant;

/** The words of the payments page. */
@Name("Payments page")
public interface PaymentsPage {

    @Name("Amount received")
    MessageRef receivedAmount();

    @Name("Reason for settling by hand")
    MessageRef settlementNote();

    @Name("Keep open")
    MessageRef keepOpen();

    @Name("Prices and bunq tab")
    MessageRef pricesAndBunq();

    @Name("Cancel request")
    MessageRef cancelRequest();

    @Name("Confirm cancellation")
    MessageRef cancelAsk();

    @Name("Cancellation details")
    MessageRef cancelNote(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Request cancelled")
    MessageRef cancelledRequest(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Settle")
    MessageRef settle();

    @Name("Settle, asked")
    MessageRef settleAsk();

    @Name("Settle, said")
    MessageRef settleNote(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Settle days")
    MessageRef settleDays(@Arg("days") @Example("30") int days);

    @Name("Settle amount with donation")
    MessageRef settleAmountWithDonation(
            @Arg("total") @Example("€20.00") String total, @Arg("donation") @Example("€5.00") String donation);

    @Name("Settled")
    MessageRef settled(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Settled, said")
    MessageRef settledNote(
            @Arg("days") @Example("30") int days, @Arg("until") @Example("2026-11-22T18:00:00Z") Instant until);

    @Name("Not open")
    MessageRef notOpen(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Not open, said")
    MessageRef notOpenNote(@Arg("was") @Example("paid") String was);

    @Name("No such payment")
    MessageRef noPayment(@Arg("reference") @Example("NT-A1B2C3") String reference);

    @Name("Nothing booked")
    MessageRef nothingBooked();

    @Name("A request's state")
    MessageRef state(@Arg("status") PaymentRequestStatus status);

    @Name("Title")
    MessageRef title();

    @Name("No request")
    MessageRef noRequest();

    @Name("Open")
    MessageRef open();

    @Name("Past the deadline")
    MessageRef pastDeadline(@Arg("count") @Example("2") int count);

    @Name("Paid")
    MessageRef paid();

    @Name("Requested")
    MessageRef requested();

    @Name("Requests")
    MessageRef requests();

    @Name("Received")
    MessageRef received();

    @Name("History")
    MessageRef history();

    @Name("All payment requests")
    MessageRef allRequests();

    @Name("Bank cancellation pending")
    MessageRef cancellationPending();

    @Name("Status")
    MessageRef status();

    @Name("No match")
    MessageRef noMatch();

    @Name("Filter")
    MessageRef filter();

    @Name("Search hint")
    MessageRef searchHint();

    @Name("Reference")
    MessageRef reference();

    @Name("Person")
    MessageRef person();

    @Name("Days")
    MessageRef days();

    @Name("Amount")
    MessageRef amount();

    @Name("Deadline")
    MessageRef deadline();

    @Name("Created")
    MessageRef created(@Arg("at") @Example("2026-10-20T09:30:00Z") Instant at);

    @Name("Donation")
    MessageRef donation();

    @Name("Overdue")
    MessageRef overdue();

    @Name("Overdue only")
    MessageRef onlyOverdue();

    @Name("Tab")
    MessageRef tab();

    @Name("No tab")
    MessageRef noTab();

    @Name("Donation total")
    MessageRef donationTotal(@Arg("amount") @Example("€2.00") String amount);

    @Name("No matched payment amount")
    MessageRef noMatchedAmount();

    @Name("Request count")
    MessageRef count(@Arg("count") @Example("12") int count);

    @Name("Request range")
    MessageRef range(
            @Arg("from") @Example("1") int from,
            @Arg("to") @Example("50") int to,
            @Arg("total") @Example("72") int total);
}
