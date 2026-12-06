package eu.nordtal.season.database.update;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Shared projection of every service recorded on a run across Journal, Runs and run detail.
 * Unions {@code run_service.service} with non-null {@code run_step.service} for service-bearing steps only.
 */
public final class RecordedServices {

    /** Steps whose {@code service} column names a compose service regardless of run kind. */
    private static final Set<RunStep.Kind> ALWAYS_SERVICE_STEPS = EnumSet.of(
            RunStep.Kind.RESOLVE,
            RunStep.Kind.INSTALL,
            RunStep.Kind.STOP,
            RunStep.Kind.START,
            RunStep.Kind.VERIFY,
            RunStep.Kind.HOLD,
            RunStep.Kind.UNHOLD,
            RunStep.Kind.STANDBY_UP,
            RunStep.Kind.STANDBY_DOWN);

    private static final String ALWAYS_SQL = ALWAYS_SERVICE_STEPS.stream()
            .map(Enum::name)
            .sorted()
            .map(name -> "'" + name + "'")
            .collect(Collectors.joining(", "));

    private RecordedServices() {}

    /** Returns whether {@code step}'s {@code service} column names a service on a run of {@code kind}. */
    public static boolean isServiceStep(final UpdateKind kind, final RunStep.Kind step) {
        return ALWAYS_SERVICE_STEPS.contains(step) || (step == RunStep.Kind.SCOPE && kind != UpdateKind.RESTORE);
    }

    /** Returns deduplicated, key-ordered recorded services from {@code runServices} and {@code steps}. */
    public static List<String> of(
            final UpdateKind kind, final Collection<String> runServices, final Collection<RunStep.Row> steps) {
        final Set<String> recorded = new TreeSet<>();
        for (final String service : runServices) {
            if (service != null && !service.isBlank()) {
                recorded.add(service);
            }
        }
        for (final RunStep.Row step : steps) {
            if (step.service() != null && !step.service().isBlank() && isServiceStep(kind, step.step())) {
                recorded.add(step.service());
            }
        }
        return List.copyOf(recorded);
    }

    /** Returns the SQL predicate selecting service-bearing rows of {@code run_step} aliased as {@code stepAlias}. */
    public static String stepPredicate(final String stepAlias, final String runAlias) {
        return stepAlias + ".service IS NOT NULL AND (" + stepAlias + ".step IN (" + ALWAYS_SQL + ") OR (" + stepAlias
                + ".step = 'SCOPE' AND " + runAlias + ".kind <> 'RESTORE'))";
    }

    /** Returns a SQL array subquery projecting deduplicated, ordered recorded services for {@code runAlias}. */
    public static String arraySubquery(final String runAlias) {
        return "ARRAY(SELECT recorded.service FROM ("
                + "SELECT rs.service FROM run_service rs WHERE rs.run = " + runAlias + ".id "
                + "UNION "
                + "SELECT st.service FROM run_step st WHERE st.run = " + runAlias + ".id AND "
                + stepPredicate("st", runAlias)
                + ") AS recorded ORDER BY recorded.service)";
    }

    /** Returns a SQL predicate checking whether {@code param} is recorded on {@code runAlias}. */
    public static String existsService(final String runAlias, final String param) {
        return "(EXISTS (SELECT 1 FROM run_service rs WHERE rs.run = " + runAlias + ".id AND rs.service = :" + param
                + ") OR EXISTS (SELECT 1 FROM run_step st WHERE st.run = " + runAlias + ".id AND st.service = :" + param
                + " AND " + stepPredicate("st", runAlias) + "))";
    }

    /** Returns a SQL predicate checking whether any service in {@code arrayParam} is recorded on {@code runAlias}. */
    public static String existsAnyService(final String runAlias, final String arrayParam) {
        return "(EXISTS (SELECT 1 FROM run_service rs WHERE rs.run = " + runAlias
                + ".id AND rs.service = ANY(cast(:" + arrayParam + " AS text[])))"
                + " OR EXISTS (SELECT 1 FROM run_step st WHERE st.run = " + runAlias
                + ".id AND st.service = ANY(cast(:" + arrayParam + " AS text[])) AND "
                + stepPredicate("st", runAlias) + "))";
    }

    /**
     * Returns a SQL predicate checking whether any recorded service on {@code runAlias} matches {@code patternParam}.
     */
    public static String existsServiceLike(final String runAlias, final String patternParam) {
        return "(EXISTS (SELECT 1 FROM run_service rs WHERE rs.run = " + runAlias
                + ".id AND rs.service ILIKE :" + patternParam + " ESCAPE '!')"
                + " OR EXISTS (SELECT 1 FROM run_step st WHERE st.run = " + runAlias
                + ".id AND st.service ILIKE :" + patternParam + " ESCAPE '!' AND "
                + stepPredicate("st", runAlias) + "))";
    }

    /** Returns a SQL query selecting every distinct service recorded across all runs. */
    public static String allRunServicesSql() {
        return "SELECT rs.service FROM run_service rs "
                + "UNION "
                + "SELECT st.service FROM run_step st JOIN steward_inbox r ON r.id = st.run WHERE "
                + stepPredicate("st", "r");
    }
}
