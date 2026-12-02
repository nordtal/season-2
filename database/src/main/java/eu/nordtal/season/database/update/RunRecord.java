package eu.nordtal.season.database.update;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A run as its rows hold it: the stage on its inbox row and its steps with their facts.
 *
 * @param stage {@code null} before a statement wrote one
 */
public record RunRecord(@Nullable RunStage stage, List<RunStep.Row> steps) {

    public static final RunRecord EMPTY = new RunRecord(null, List.of());

    /** Jars definitely installed on this service by a failed update, with both versions recorded. */
    public List<RunStep.Change> installedByFailure(final UpdateRequest source, final String service) {
        if (source.kind() != UpdateKind.UPDATE || source.status() != UpdateStatus.FAILED) {
            return List.of();
        }
        final List<RunStep.Change> changes = steps.stream()
                .filter(step -> step.step() == RunStep.Kind.INSTALL
                        && step.outcome() == RunStep.Outcome.DONE
                        && service.equals(step.service()))
                .flatMap(step -> step.changes().stream())
                .toList();
        return changes.stream()
                        .allMatch(change -> change.from() != null
                                && change.to() != null
                                && !change.from().equals(change.to()))
                ? changes
                : List.of();
    }
}
