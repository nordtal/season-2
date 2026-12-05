package eu.nordtal.season.database.journal;

import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunSummary;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateStatus;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A run as the journal shows it.
 *
 * @param stage {@code null} before the run wrote one
 * @param services the services it acts on
 * @param summary what it did, as the Runs list shows it too
 */
public record JournalRun(
        long id,
        UpdateKind kind,
        UpdateStatus status,
        @Nullable RunStage stage,
        List<String> services,
        RunSummary summary) {

    public JournalRun {
        services = List.copyOf(services);
    }
}
