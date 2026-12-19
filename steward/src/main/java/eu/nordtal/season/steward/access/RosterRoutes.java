package eu.nordtal.season.steward.access;

import static eu.nordtal.season.database.AdminTexts.TEXTS;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.access.PeopleQuery;
import eu.nordtal.season.database.access.PeopleSlice;
import eu.nordtal.season.database.access.Person;
import eu.nordtal.season.database.access.PersonIdentity;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.journal.JournalKind;
import eu.nordtal.season.database.journal.JournalSearch;
import eu.nordtal.season.database.journal.JournalSearch.Term;
import eu.nordtal.season.database.journal.JournalStream;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentsQuery;
import eu.nordtal.season.database.payment.PaymentsSlice;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.QueryLimit;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.data.Data;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** The routes for the roster, the payments, the access and the journal. */
public final class RosterRoutes {

    private final Data data;
    private final ActorRef.Resolver actors;
    private final AdminTree admins;
    private final Messages texts;
    private final Function<Context, DiscordAuth.Account> accounts;

    public RosterRoutes(
            final Data data,
            final AdminTree admins,
            final Messages texts,
            final Function<Context, DiscordAuth.Account> accounts,
            final ActorRef.Resolver actors) {
        this.data = data;
        this.actors = actors;
        this.admins = admins;
        this.texts = texts;
        this.accounts = accounts;
    }

    /**
     * One page of the roster together with admin granter names and revocable branch sizes for the signed-in admin.
     */
    public record PeopleView(
            List<Person> items,
            int total,
            @Nullable String next,
            Map<String, String> adminNames,
            Map<String, Integer> revocableBranchSizes,
            Map<String, Instant> openPaymentDeadlines) {}

    /**
     * One person together with the admin metadata that the detail view needs without loading the whole roster.
     *
     * @param adminGrantedByName display name of the admin who granted admin status, null when root or non-admin
     * @param packExemptByName display name of the admin who granted the pack exemption, null when not exempt
     * @param canRevokeAdmin whether the signed-in admin can revoke this person's admin status
     * @param adminBranchSize how many admins strictly below this person would also lose admin status
     */
    public record PersonDetail(
            Person person,
            @Nullable String adminGrantedByName,
            @Nullable String packExemptByName,
            boolean canRevokeAdmin,
            int adminBranchSize) {}

    /** Answers one filtered, sorted and cursor-paginated page of people. */
    public void people(final Context ctx) {
        final PeopleQuery query = parsePeopleQuery(ctx);
        try {
            final PeopleSlice page = data.access().peoplePage(query);
            final Map<String, String> adminNames = new HashMap<>();
            for (final Person person : page.items()) {
                addResolvedName(adminNames, person.adminGrantedBy());
                addResolvedName(adminNames, person.packExemptBy());
            }
            final List<AdminTree.Admin> tree = admins.admins();
            final Set<String> callerBelow =
                    adminsBelow(tree, accounts.apply(ctx).id());
            final Map<String, Integer> revocable = new HashMap<>();
            for (final Person person : page.items()) {
                final String id = person.discordId().value();
                if (person.admin() && callerBelow.contains(id)) {
                    revocable.put(id, adminsBelow(tree, id).size());
                }
            }
            ctx.json(new PeopleView(
                    page.items(),
                    page.total(),
                    page.next(),
                    Map.copyOf(adminNames),
                    Map.copyOf(revocable),
                    openPaymentDeadlines(page.items())));
        } catch (final IllegalArgumentException | DateTimeParseException refused) {
            throw new BadRequestResponse("invalid people query parameters");
        }
    }

    private Map<String, Instant> openPaymentDeadlines(final List<Person> people) {
        final Set<DiscordId> ids = people.stream().map(Person::discordId).collect(java.util.stream.Collectors.toSet());
        final Map<String, Instant> deadlines = new HashMap<>();
        if (!ids.isEmpty()) {
            data.payments().allOpen().stream()
                    .filter(payment -> ids.contains(payment.discordId()))
                    .forEach(payment -> deadlines.merge(
                            payment.discordId().value(), payment.expires(), (a, b) -> a.isBefore(b) ? a : b));
        }
        return deadlines;
    }

    private void addResolvedName(final Map<String, String> names, final @Nullable String discordId) {
        if (discordId == null || discordId.isBlank() || names.containsKey(discordId)) {
            return;
        }
        final @Nullable String resolved = resolveDisplayName(discordId);
        if (resolved != null) {
            names.put(discordId, resolved);
        }
    }

    /** Compact identities returned by {@code GET /api/people/lookup}. */
    public record IdentityLookup(List<PersonIdentity> items) {}

    private static final int MAX_LOOKUP_IDS = 50;

    /** Resolves compact identities by Discord ids, Minecraft UUIDs or a picker search query. */
    public void lookupPeople(final Context ctx) {
        final Set<DiscordId> discordIds = parseDiscordIds(ctx.queryParams("discord"));
        final Set<UUID> mcUuids = parseMinecraftUuids(ctx.queryParams("mc"));
        if (discordIds.size() + mcUuids.size() > MAX_LOOKUP_IDS) {
            throw new BadRequestResponse("at most " + MAX_LOOKUP_IDS + " identities may be requested at once");
        }
        if (!discordIds.isEmpty() || !mcUuids.isEmpty()) {
            ctx.json(new IdentityLookup(data.access().lookupIdentities(discordIds, mcUuids)));
            return;
        }
        final @Nullable String query = ctx.queryParam("q");
        if (query != null) {
            final int limit = QueryLimit.of(ctx, 20, MAX_LOOKUP_IDS);
            ctx.json(new IdentityLookup(data.access().searchIdentities(query, limit)));
            return;
        }
        ctx.json(new IdentityLookup(List.of()));
    }

    private static Set<DiscordId> parseDiscordIds(final List<String> params) {
        final Set<DiscordId> ids = new LinkedHashSet<>();
        for (final String raw : params) {
            for (final String part : raw.split(",", -1)) {
                final String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    ids.add(AccessApi.discordId(trimmed));
                }
            }
        }
        return ids;
    }

    private static Set<UUID> parseMinecraftUuids(final List<String> params) {
        final Set<UUID> uuids = new LinkedHashSet<>();
        for (final String raw : params) {
            for (final String part : raw.split(",", -1)) {
                final String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    uuids.add(parseUuid(trimmed));
                }
            }
        }
        return uuids;
    }

    private static UUID parseUuid(final String raw) {
        final String normalized = raw.length() == 32 && !raw.contains("-")
                ? raw.substring(0, 8)
                        + "-"
                        + raw.substring(8, 12)
                        + "-"
                        + raw.substring(12, 16)
                        + "-"
                        + raw.substring(16, 20)
                        + "-"
                        + raw.substring(20)
                : raw;
        try {
            return UUID.fromString(normalized);
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse("invalid minecraft uuid: " + raw);
        }
    }

    /** Answers one person with admin granter and branch details, or 404 when absent. */
    public void person(final Context ctx) {
        final DiscordId id = AccessApi.discordId(ctx.pathParam("id"));
        final Person found = data.access().personOf(id).orElseThrow(() -> new NotFoundResponse("no user with this id"));
        final @Nullable String grantedByName = resolveDisplayName(found.adminGrantedBy());
        final @Nullable String packExemptByName = resolveDisplayName(found.packExemptBy());
        final List<AdminTree.Admin> tree = admins.admins();
        final String callerId = accounts.apply(ctx).id();
        final boolean canRevoke = found.admin()
                && adminsBelow(tree, callerId).contains(found.discordId().value());
        final int branchSize =
                found.admin() ? adminsBelow(tree, found.discordId().value()).size() : 0;
        ctx.json(new PersonDetail(found, grantedByName, packExemptByName, canRevoke, branchSize));
    }

    public void grants(final Context ctx) {
        ctx.json(data.access().grantsOf(AccessApi.discordId(ctx.pathParam("id"))));
    }

    /** Answers the payment requests of one person, newest first, up to a limit. */
    public void paymentsOf(final Context ctx) {
        ctx.json(data.payments().recentOf(AccessApi.discordId(ctx.pathParam("id")), QueryLimit.of(ctx, 200, 1000)));
    }

    /** Answers one filtered, cursor-paginated page of payment requests with full-table totals. */
    public void payments(final Context ctx) {
        try {
            final PaymentsQuery query = parsePaymentsQuery(ctx);
            final PaymentsSlice page = data.payments().page(query);
            ctx.json(page);
        } catch (final IllegalArgumentException | DateTimeParseException refused) {
            throw new BadRequestResponse("invalid payments query parameters");
        }
    }

    /** Answers every open payment request, oldest first, without a limit. */
    public void openPayments(final Context ctx) {
        ctx.json(data.payments().allOpen());
    }

    /**
     * Answers a page of the journal's stream, narrowed by {@code q}, {@code kind}, {@code since} and {@code until}.
     * Action words are read against the labels in the default language.
     */
    public void journal(final Context ctx) {
        final Map<JournalAction, String> labels = new EnumMap<>(JournalAction.class);
        for (final JournalAction action : JournalAction.values()) {
            labels.put(action, texts.format(Locales.DEFAULT, TEXTS.journal().action(action)));
        }
        final List<Term> terms =
                JournalSearch.parse(ctx.queryParam("q"), data.journal().services(), labels);
        final JournalStream.Filter filter = journalFilter(ctx);
        final JournalStream.Page page;
        try {
            page = data.journal().page(terms, filter, ctx.queryParam("after"), QueryLimit.of(ctx, 50, 200));
        } catch (final IllegalArgumentException | DateTimeParseException refused) {
            throw new BadRequestResponse("after is the next cursor of a page of the journal");
        }
        final List<Long> swapIds = page.items().stream()
                .map(eu.nordtal.season.database.journal.JournalItem::run)
                .filter(run -> run != null && run.kind() == eu.nordtal.season.database.update.UpdateKind.LIVE_SWAP)
                .map(eu.nordtal.season.database.journal.JournalRun::id)
                .toList();
        final Map<Long, eu.nordtal.season.steward.pack.PackOfferView> packOffers =
                eu.nordtal.season.steward.pack.PackOfferView.forRuns(swapIds, data.updates(), data.packOffers());
        ctx.json(JournalPage.of(page, terms, actors, data.access(), packOffers));
    }

    private static JournalStream.Filter journalFilter(final Context ctx) {
        final Set<JournalKind> kinds = EnumSet.noneOf(JournalKind.class);
        for (final String raw : ctx.queryParams("kind")) {
            for (final String part : raw.split(",", -1)) {
                final String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    kinds.add(JournalKind.valueOf(trimmed.toUpperCase(Locale.ROOT)));
                } catch (final IllegalArgumentException unknown) {
                    throw new BadRequestResponse("kind must be one of ALERTS, RUNS, ACCESS, SETTINGS");
                }
            }
        }
        final Instant since = parseInstant(ctx.queryParam("since"), "since");
        final Instant until = parseInstant(ctx.queryParam("until"), "until");
        if (since != null && until != null && since.isAfter(until)) {
            throw new BadRequestResponse("since must not be after until");
        }
        return new JournalStream.Filter(kinds, since, until);
    }

    private static @Nullable Instant parseInstant(final @Nullable String value, final String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (final DateTimeParseException malformed) {
            throw new BadRequestResponse(name + " must be an ISO-8601 instant");
        }
    }

    private PeopleQuery parsePeopleQuery(final Context ctx) {
        PeopleQuery.AccessFilter access = PeopleQuery.AccessFilter.ALL;
        boolean onlyAdmins = false;
        boolean onlySupporters = false;
        @Nullable Boolean linked = null;
        for (final String raw : ctx.queryParams("filter")) {
            for (final String token : raw.split(",", -1)) {
                final String trimmed = token.trim().toLowerCase(Locale.ROOT);
                if (trimmed.isEmpty()) {
                    continue;
                }
                switch (trimmed) {
                    case "access", "active" -> access = PeopleQuery.AccessFilter.ACTIVE;
                    case "active-or-scheduled" -> access = PeopleQuery.AccessFilter.ACTIVE_OR_SCHEDULED;
                    case "scheduled" -> access = PeopleQuery.AccessFilter.SCHEDULED;
                    case "revoked-or-expired" -> access = PeopleQuery.AccessFilter.REVOKED_OR_EXPIRED;
                    case "no-access" -> access = PeopleQuery.AccessFilter.NONE;
                    case "admin" -> onlyAdmins = true;
                    case "supporter" -> onlySupporters = true;
                    case "linked" -> linked = Boolean.TRUE;
                    case "unlinked" -> linked = Boolean.FALSE;
                    default -> throw new BadRequestResponse("unknown people filter: " + trimmed);
                }
            }
        }
        final PeopleQuery.Sort sort;
        try {
            sort = PeopleQuery.Sort.parse(ctx.queryParam("sort"));
        } catch (final IllegalArgumentException refused) {
            throw new BadRequestResponse(refused.getMessage());
        }
        final @Nullable String dirParam = ctx.queryParam("dir");
        final boolean descending = dirParam == null || !"asc".equalsIgnoreCase(dirParam.trim());
        final int limit = QueryLimit.of(ctx, 20, 100);
        return new PeopleQuery(
                ctx.queryParam("q"),
                access,
                onlyAdmins,
                onlySupporters,
                linked,
                sort,
                descending,
                ctx.queryParam("after"),
                limit);
    }

    private PaymentsQuery parsePaymentsQuery(final Context ctx) {
        final @Nullable String rawStatus = ctx.queryParam("status");
        final @Nullable PaymentRequestStatus status;
        if (rawStatus == null || rawStatus.isBlank()) {
            status = null;
        } else {
            try {
                status = PaymentRequestStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
            } catch (final IllegalArgumentException refused) {
                throw new BadRequestResponse("unknown payment status: " + rawStatus);
            }
        }
        final boolean onlyOverdue = "true".equalsIgnoreCase(ctx.queryParam("overdue"));
        final int limit = QueryLimit.of(ctx, 50, 200);
        final PaymentsQuery.Sort sort = PaymentsQuery.Sort.parse(ctx.queryParam("sort"));
        final @Nullable String direction = ctx.queryParam("dir");
        return new PaymentsQuery(
                ctx.queryParam("q"),
                status,
                onlyOverdue,
                sort,
                direction == null || !"asc".equalsIgnoreCase(direction.trim()),
                ctx.queryParam("after"),
                limit,
                PaymentsQuery.View.parse(ctx.queryParam("view")));
    }

    private @Nullable String resolveDisplayName(final @Nullable String discordId) {
        if (discordId == null || discordId.isBlank()) {
            return null;
        }
        try {
            return actors.name(DiscordId.of(discordId)).orElse(discordId);
        } catch (final IllegalArgumentException invalid) {
            return discordId;
        }
    }

    private static Set<String> adminsBelow(final List<AdminTree.Admin> tree, final String rootId) {
        final Map<String, List<String>> children = new HashMap<>();
        for (final AdminTree.Admin entry : tree) {
            if (entry.grantedBy() != null) {
                children.computeIfAbsent(entry.grantedBy(), key -> new ArrayList<>())
                        .add(entry.discordId().value());
            }
        }
        final Set<String> below = new HashSet<>();
        final Deque<String> queue = new ArrayDeque<>(children.getOrDefault(rootId, List.of()));
        while (!queue.isEmpty()) {
            final String next = queue.poll();
            if (below.add(next)) {
                queue.addAll(children.getOrDefault(next, List.of()));
            }
        }
        return below;
    }
}
