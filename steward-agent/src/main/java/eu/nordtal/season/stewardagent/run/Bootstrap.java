package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.stewardagent.apply.ApplyResult;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.Installation;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.schema.Schema;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Installs what has nothing installed before steward-agent reports ready, and writes the install as a run.
 *
 * A newer version of an installed jar stops a server, so it is an update run; nothing here stops anything.
 */
@Slf4j
public final class Bootstrap {

    private Bootstrap() {}

    public static void installMissing(
            final RunSpec config,
            final AgentEnvironmentSpec environment,
            final Database database,
            final Supplier<AgentWire.Topology> topology,
            final Clock clock,
            final Consumer<List<String>> handOver) {
        final Instant began = clock.instant();
        final PluginDirectory plugins = PluginDirectory.using(database.dataSource());
        Optional<RunStage> report;
        List<String> services = List.of();
        final CollectedSteps steps = new CollectedSteps();
        try {
            final AgentWire.Topology read = topology.get();
            final UpdatePlan missing = withoutExistingServerJars(
                    Runs.resolve(config, environment, read, plugins).onlyMissing(), Path.of(environment.volumesRoot()));
            services = services(missing);
            report = report(
                    new Steps(steps, 1),
                    missing,
                    handingOver(plan -> Runs.apply(config, environment, read, plan, plugins), handOver));
        } catch (final RuntimeException failure) {
            log.error("startup install failed", failure);
            new Steps(steps, 1).begin(RunStep.Kind.RESOLVE).failed(RunStep.Reason.UNEXPECTED);
            report = Optional.of(RunStage.FAILED);
        }
        if (report.isEmpty()) {
            log.info("startup install skipped, artifacts current");
            return;
        }
        final RunStage written = report.get();
        try {
            final UpdateRequest run = Schema.updates(database)
                    .record(
                            new StewardRequest.Install(),
                            services,
                            Actor.STEWARD,
                            written == RunStage.FAILED ? UpdateStatus.FAILED : UpdateStatus.DONE,
                            Duration.between(began, clock.instant()));
            steps.into(new Steps(Schema.updates(database).recorder(), run.id()));
            log.info("startup install recorded: run={} stage={}", run.id(), written);
        } catch (final RuntimeException failure) {
            log.error("startup install run not recorded: stage={}", written, failure);
        }
    }

    /** Drops missing server-jar rows for any service whose {@code .server/} already holds a jar of that kind. */
    static UpdatePlan withoutExistingServerJars(final UpdatePlan missing, final Path volumesRoot) {
        final List<Change> kept = new ArrayList<>(missing.changes().size());
        for (final Change change : missing.changes()) {
            if (isGuardedServerJar(change, volumesRoot)) {
                log.info(
                        "startup server jar install skipped, cache already populated: service={} artifact={}",
                        change.service(),
                        change.artifact());
                continue;
            }
            kept.add(change);
        }
        return new UpdatePlan(
                missing.resolvedAt(),
                missing.seasonTag(),
                missing.seasonPrerelease(),
                kept,
                missing.unclaimed(),
                missing.notes(),
                missing.retiring());
    }

    private static boolean isGuardedServerJar(final Change change, final Path volumesRoot) {
        if (change.status() != Change.Status.MISSING || change.service() == null) {
            return false;
        }
        final String artifact = change.artifact();
        if (!Topology.PAPER.equals(artifact) && !Topology.VELOCITY.equals(artifact)) {
            return false;
        }
        try {
            return Installation.scan(change.service(), volumesRoot.resolve(change.service()))
                    .hasServerJar(artifact);
        } catch (final IOException unreadable) {
            log.warn(
                    "startup server jar cache unreadable, skipping install: service={} artifact={} cause={}",
                    change.service(),
                    artifact,
                    unreadable.getMessage());
            return true;
        }
    }

    /**
     * Installs a plan, then gives the services' users ownership of their volumes, also after a failure.
     */
    static Function<UpdatePlan, ApplyResult> handingOver(
            final Function<UpdatePlan, ApplyResult> apply, final Consumer<List<String>> handOver) {
        return plan -> {
            try {
                return apply.apply(plan);
            } finally {
                handOver.accept(services(plan));
            }
        };
    }

    private static List<String> services(final UpdatePlan plan) {
        return plan.changes().stream()
                .map(Change::service)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * What the start-up install amounts to, or empty when nothing was missing and everything could be checked.
     *
     * @param record takes the steps of the install
     * @param missing the plan reduced to what has nothing installed, and what could not be checked
     * @param apply installs a plan; called only when something is missing
     */
    static Optional<RunStage> report(
            final Steps record, final UpdatePlan missing, final Function<UpdatePlan, ApplyResult> apply) {
        if (!missing.hasMissing() && !missing.hasFailures()) {
            return Optional.empty();
        }
        final Work planned = Work.of(missing);
        Resolved.run(planned).on(record.begin(RunStep.Kind.RESOLVE));
        Resolved.services(record, planned);
        if (!missing.hasMissing()) {
            return Optional.of(RunStage.FAILED);
        }
        final ApplyResult result;
        try {
            result = apply.apply(missing);
        } catch (final RuntimeException failure) {
            log.error("startup install failed", failure);
            record.begin(RunStep.Kind.INSTALL).failed(RunStep.Reason.UNEXPECTED);
            return Optional.of(RunStage.FAILED);
        }
        Installed.record(record, planned, result, services(missing));
        final boolean failed = missing.hasFailures() || result.hasFailures() || record.failed();
        return Optional.of(failed ? RunStage.FAILED : RunStage.DONE);
    }
}
