package eu.nordtal.season.database.journal;

import eu.nordtal.season.database.journal.JournalSearch.Term;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/**
 * Reads the journal as one stream, newest first: entries, alerts and runs.
 * A run stands for the entries that asked for it and that raised its failure, which the stream leaves out.
 */
public interface JournalStream {

    /** Returns a stream that uses {@code dataSource}. */
    static JournalStream using(final DataSource dataSource) {
        return new JdbiJournalStream(dataSource);
    }

    /** Returns the services named by an entry, a measurement or a run, which a search word can name. */
    Set<String> services();

    /**
     * Returns the rows that match every term, newest first.
     *
     * @param after the {@link Page#next()} of the page before, null for the newest
     * @param limit the maximum count, raised to 1 if lower
     */
    default Page page(final List<Term> terms, final @Nullable String after, final int limit) {
        return page(terms, Filter.NONE, after, limit);
    }

    /**
     * Returns the rows that match every term and structured filter, newest first.
     *
     * @param filter structured category and time-window filters
     * @param after the {@link Page#next()} of the page before, null for the newest
     * @param limit the maximum count, raised to 1 if lower
     */
    Page page(List<Term> terms, Filter filter, @Nullable String after, int limit);

    /**
     * Structured filters applied alongside free-text terms.
     *
     * @param kinds categories to include, empty for all
     * @param since earliest instant to include (inclusive), null for unbounded
     * @param until latest instant to include (inclusive), null for unbounded
     */
    record Filter(
            Set<JournalKind> kinds,
            @Nullable Instant since,
            @Nullable Instant until) {

        public static final Filter NONE = new Filter(Set.of(), null, null);

        public Filter {
            kinds = kinds == null ? Set.of() : Set.copyOf(kinds);
        }
    }

    /**
     * One page of the stream.
     *
     * @param next the cursor of the page after it, null on the last
     */
    record Page(List<JournalItem> items, @Nullable String next) {

        public Page {
            items = List.copyOf(items);
        }
    }
}
