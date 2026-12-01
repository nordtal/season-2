package eu.nordtal.season.steward.access;

import static eu.nordtal.season.database.AdminTexts.TEXTS;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.journal.JournalKind;
import eu.nordtal.season.database.journal.JournalSearch;
import eu.nordtal.season.database.journal.JournalSearch.Term;
import eu.nordtal.season.database.journal.JournalStream;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.QueryLimit;
import eu.nordtal.season.steward.data.Data;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The routes for the roster, the payments, the access and the journal. */
public final class RosterRoutes {

    private final Data data;
    private final Messages texts;

    public RosterRoutes(final Data data, final Messages texts) {
        this.data = data;
        this.texts = texts;
    }

    public void people(final Context ctx) {
        ctx.json(data.access().people(QueryLimit.of(ctx, 500, 2000)));
    }

    public void grants(final Context ctx) {
        ctx.json(data.access().grantsOf(AccessApi.discordId(ctx.pathParam("id"))));
    }

    /** Answers the payment requests of one person, newest first, up to a limit. */
    public void paymentsOf(final Context ctx) {
        ctx.json(data.payments().recentOf(AccessApi.discordId(ctx.pathParam("id")), QueryLimit.of(ctx, 200, 1000)));
    }

    public void payments(final Context ctx) {
        ctx.json(data.payments().recent(QueryLimit.of(ctx, 200, 1000)));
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
        ctx.json(JournalPage.of(page, terms));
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
}
