package eu.nordtal.season.database.access;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** One server-filtered, sorted and cursor-paged slice of the roster with its matching total. */
public record PeoplePage(
        List<Person> items, int total, @Nullable String next) {

    public PeoplePage {
        items = List.copyOf(items);
    }
}
