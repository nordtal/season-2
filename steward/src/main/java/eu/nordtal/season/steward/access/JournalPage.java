package eu.nordtal.season.steward.access;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.audit.AuditEntry;
import eu.nordtal.season.database.journal.JournalItem;
import eu.nordtal.season.database.journal.JournalRun;
import eu.nordtal.season.database.journal.JournalSearch.Term;
import eu.nordtal.season.database.journal.JournalStream;
import eu.nordtal.season.steward.alert.AlertRoutes.CurrentAlert;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.pack.PackOfferView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Holds the body of {@code GET /api/journal}: a page of the stream and how each word of the query was read.
 *
 * @param next the cursor of the page after it, null on the last
 */
public record JournalPage(List<Item> items, @Nullable String next, List<Term> terms) {

    static JournalPage of(
            final JournalStream.Page page,
            final List<Term> terms,
            final ActorRef.Resolver actors,
            final Map<Long, PackOfferView> packOffers) {
        final Function<Actor, ActorRef> resolve = actors.forPage();
        return new JournalPage(
                page.items().stream()
                        .map(item -> Item.of(item, resolve, packOffers))
                        .toList(),
                page.next(),
                terms);
    }

    /**
     * One row: an entry, an alert or a run, exactly one of the three set.
     *
     * @param opened when the problem an alert raises or clears began, null for an alert that is no measurement
     * @param packOffer exact pack offer details when {@code run} is a {@code LIVE_SWAP}
     */
    public record Item(
            String key,
            Instant occurred,
            ActorRef actor,
            @Nullable AuditEntry entry,
            @Nullable CurrentAlert alert,
            @Nullable Instant opened,
            @Nullable JournalRun run,
            @Nullable PackOfferView packOffer) {

        static Item of(
                final JournalItem item,
                final Function<Actor, ActorRef> resolve,
                final Map<Long, PackOfferView> packOffers) {
            final ActorRef actor = resolve.apply(item.actor());
            final @Nullable JournalRun run = item.run();
            return new Item(
                    item.key(),
                    item.occurred(),
                    actor,
                    item.entry(),
                    item.alert() == null ? null : CurrentAlert.of(item.alert().alert(), actor, resolve),
                    item.opened(),
                    run,
                    run == null ? null : packOffers.get(run.id()));
        }
    }
}
