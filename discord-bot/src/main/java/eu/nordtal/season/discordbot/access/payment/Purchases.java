package eu.nordtal.season.discordbot.access.payment;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.Tier;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.discordbot.config.AccessSpec;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class Purchases {

    private final PaymentRequests requests;
    private final Supplier<Tiers> tiers;
    private final Supplier<AccessSpec> config;
    private final SeasonDirectory season;

    public Purchases(
            final PaymentRequests requests, final Tiers tiers, final AccessSpec config, final SeasonDirectory season) {
        this(requests, () -> tiers, () -> config, season);
    }

    public Purchases(
            final PaymentRequests requests,
            final Supplier<Tiers> tiers,
            final Supplier<AccessSpec> config,
            final SeasonDirectory season) {
        this.requests = requests;
        this.tiers = tiers;
        this.config = config;
        this.season = season;
    }

    /** Returns whether access is for sale, read from the season on every call. */
    public boolean onSale() {
        return onSale(season.state());
    }

    /**
     * Returns whether access is for sale in {@code state}, which it is once the season has a launch date.
     * A period bought before the launch starts at the launch.
     */
    public static boolean onSale(final SeasonState state) {
        return state.launch() != null;
    }

    public PaymentRequest select(final DiscordId discordId, final Tier tier, final boolean donation) {
        final int donationCents = donation ? tiers.get().donationCents() : 0;
        final int amountCents = tier.priceCents() + donationCents;

        final Optional<PaymentRequest> existing = requests.openOf(discordId);
        if (existing.isPresent()) {
            final PaymentRequest open = existing.get();
            if (open.tab().isEmpty() && requests.reselect(open.id(), tier.days(), amountCents, donationCents)) {
                return new PaymentRequest(
                        open.id(),
                        open.reference(),
                        open.discordId(),
                        tier.days(),
                        amountCents,
                        donationCents,
                        open.status(),
                        null,
                        null,
                        null,
                        open.created(),
                        open.expires(),
                        null,
                        open.tabRefusal(),
                        open.tabFailed(),
                        open.tabCancelled(),
                        open.matchedCents(),
                        open.matchedBy());
            }
            close(open, PaymentRequestStatus.SUPERSEDED);
        }

        return requests.open(
                discordId,
                tier.days(),
                amountCents,
                donationCents,
                config.get().payment().requestTtlHours());
    }

    /**
     * Asks the bank's inbox for the bunq.me tab and returns when the request is written.
     * Asking again is the retry.
     *
     * @return {@code true} when a tab is now wanted, {@code false} when the request is closed or already has one
     */
    public boolean confirm(final PaymentRequest request) {
        if (request.tab().isPresent()) {
            return false;
        }
        return requests.requestTab(request.id(), Actor.person(request.discordId()));
    }

    /**
     * Closes a request and asks for its bunq tab to be cancelled, in one transaction.
     *
     * @param status {@code SUPERSEDED}, {@code EXPIRED} or {@code CANCELLED}
     */
    public void close(final PaymentRequest request, final PaymentRequestStatus status) {
        if (requests.closeAndRequestCancel(request.id(), status, Actor.person(request.discordId()))) {
            log.info("payment request closed: reference={} status={}", request.reference(), status);
        }
    }
}
