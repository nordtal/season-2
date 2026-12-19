package eu.nordtal.season.steward.access;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.database.access.PersonIdentity;
import eu.nordtal.season.database.audit.AuditEntry;
import eu.nordtal.season.database.journal.JournalItem;
import eu.nordtal.season.database.journal.JournalRun;
import eu.nordtal.season.database.journal.JournalSearch.Term;
import eu.nordtal.season.database.journal.JournalStream;
import eu.nordtal.season.steward.alert.AlertRoutes.CurrentAlert;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.pack.PackOfferView;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Holds the body of {@code GET /api/journal}: a page of the stream, parsed terms and resolved identities.
 *
 * @param next the cursor of the page after it, null on the last
 * @param identities compact person identities keyed by Discord id and Minecraft UUID for every person on this page
 */
public record JournalPage(
        List<Item> items, @Nullable String next, List<Term> terms, Map<String, PersonIdentity> identities) {

    private static final Pattern DISCORD_MENTION = Pattern.compile("@(\\d{17,20})");

    static JournalPage of(
            final JournalStream.Page page,
            final List<Term> terms,
            final ActorRef.Resolver actors,
            final AccessReader access,
            final Map<Long, PackOfferView> packOffers) {
        final Function<Actor, ActorRef> resolve = actors.forPage();
        final Map<String, PersonIdentity> identities = resolveIdentities(page.items(), terms, access);
        return new JournalPage(
                page.items().stream()
                        .map(item -> Item.of(item, resolve, packOffers))
                        .toList(),
                page.next(),
                terms,
                identities);
    }

    private static Map<String, PersonIdentity> resolveIdentities(
            final List<JournalItem> items, final List<Term> terms, final AccessReader access) {
        final Set<DiscordId> discordIds = new LinkedHashSet<>();
        final Set<UUID> mcUuids = new LinkedHashSet<>();
        for (final JournalItem item : items) {
            if (item.actor().person() != null) {
                discordIds.add(item.actor().person());
            }
            final @Nullable AuditEntry entry = item.entry();
            if (entry != null) {
                if (entry.subject() != null) {
                    discordIds.add(entry.subject());
                }
                if (entry.mcUuid() != null) {
                    mcUuids.add(entry.mcUuid());
                }
                collectMentions(entry.line().args(), discordIds);
            }
        }
        collectTermIdentities(terms, discordIds, mcUuids);
        if (discordIds.isEmpty() && mcUuids.isEmpty()) {
            return Map.of();
        }
        final Map<String, PersonIdentity> byKey = new LinkedHashMap<>();
        for (final PersonIdentity identity : access.lookupIdentities(discordIds, mcUuids)) {
            byKey.put(identity.discordId().value(), identity);
            if (identity.minecraftUuid() != null) {
                byKey.put(identity.minecraftUuid().toString(), identity);
            }
        }
        return Map.copyOf(byKey);
    }

    private static void collectMentions(final Map<String, Object> args, final Set<DiscordId> discordIds) {
        for (final Object value : args.values()) {
            if (value instanceof String text) {
                final Matcher matcher = DISCORD_MENTION.matcher(text);
                while (matcher.find()) {
                    discordIds.add(DiscordId.of(matcher.group(1)));
                }
            }
        }
    }

    private static void collectTermIdentities(
            final List<Term> terms, final Set<DiscordId> discordIds, final Set<UUID> mcUuids) {
        for (final Term term : terms) {
            if (term.values().isEmpty()) {
                continue;
            }
            final String value = term.values().getFirst();
            if (term.kind() == Term.Kind.DISCORD) {
                try {
                    discordIds.add(DiscordId.of(value));
                } catch (final IllegalArgumentException ignored) {
                    // Unparseable search terms stay unresolved without failing the journal page.
                }
            } else if (term.kind() == Term.Kind.UUID) {
                try {
                    mcUuids.add(UUID.fromString(value));
                } catch (final IllegalArgumentException ignored) {
                    // Unparseable search terms stay unresolved without failing the journal page.
                }
            }
        }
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
