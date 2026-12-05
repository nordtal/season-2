package eu.nordtal.season.database.update;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a run did, counted out of the steps that ended {@code DONE}, as the Journal and the Runs list both show it.
 *
 * @param saved the archives its save steps wrote, one for a finished save step from before the catalogue
 * @param services the services whose installed artefact or image changed
 * @param artefacts the artefacts installed or removed, the resource pack included and images left out
 * @param notes the failures, and the warnings that change what the run means, grouped in the order they first happened
 */
public record RunSummary(int saved, int services, int artefacts, List<StepNote> notes) {

    /** The artefact an install step records for a container image, which counts as a service and not an artefact. */
    private static final String IMAGE = "image";

    public RunSummary {
        notes = List.copyOf(notes);
    }

    /**
     * Steps that ended alike: the same kind, outcome and reason.
     *
     * @param services the services of those steps in the order they first happened, empty for a step on no service
     */
    public record StepNote(
            RunStep.Kind step, RunStep.Outcome outcome, RunStep.@Nullable Reason reason, List<String> services) {

        public StepNote {
            services = List.copyOf(services);
        }
    }

    /** Returns the summary of a run that ended or stands at {@code status} with {@code steps} in their order. */
    public static RunSummary of(final UpdateStatus status, final List<RunStep.Row> steps) {
        int saved = 0;
        int artefacts = 0;
        final Set<String> services = new HashSet<>();
        for (final RunStep.Row step : steps) {
            final boolean done = step.outcome() == RunStep.Outcome.DONE;
            if (step.step() == RunStep.Kind.SAVE_VOLUME || step.step() == RunStep.Kind.DUMP_DATABASE) {
                saved += step.saved().isEmpty() ? (done ? 1 : 0) : step.saved().size();
            }
            if (step.step() != RunStep.Kind.INSTALL || !done) {
                continue;
            }
            for (final RunStep.Change change : step.changes()) {
                if (step.service() != null && change.image() != RunStep.Image.KEPT) {
                    services.add(step.service());
                }
                if (!IMAGE.equals(change.artefact())) {
                    artefacts++;
                }
            }
        }
        // A failed install step can hold changes that did and did not apply, so none of its changes count.
        return new RunSummary(saved, services.size(), artefacts, notes(status, steps));
    }

    private record Group(RunStep.Kind step, RunStep.Outcome outcome, RunStep.@Nullable Reason reason) {}

    private static List<StepNote> notes(final UpdateStatus status, final List<RunStep.Row> steps) {
        final Map<Group, Set<String>> groups = new LinkedHashMap<>();
        for (final RunStep.Row step : steps) {
            if (step.outcome() != null && noted(status, step.outcome(), step.reason())) {
                final Set<String> services = groups.computeIfAbsent(
                        new Group(step.step(), step.outcome(), step.reason()), group -> new LinkedHashSet<>());
                if (step.service() != null) {
                    services.add(step.service());
                }
            }
        }
        final List<StepNote> notes = new ArrayList<>();
        groups.forEach((group, services) ->
                notes.add(new StepNote(group.step(), group.outcome(), group.reason(), List.copyOf(services))));
        return notes;
    }

    /**
     * Returns whether a step's ending belongs in the summary rather than only on the run's own page.
     * A failed run names its failed steps and an unverified stop. A finished run names only players who did not return.
     */
    private static boolean noted(
            final UpdateStatus status, final RunStep.Outcome outcome, final RunStep.@Nullable Reason reason) {
        return switch (status) {
            case FAILED ->
                outcome == RunStep.Outcome.FAILED
                        || (outcome == RunStep.Outcome.WARNING && reason == RunStep.Reason.UNVERIFIED_STOP);
            case DONE -> reason == RunStep.Reason.PLAYERS_LOST;
            default -> false;
        };
    }
}
