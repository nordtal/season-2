package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.internalapi.agent.JarName;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.stewardagent.config.AgentSettings;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.Installation;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import eu.nordtal.season.stewardagent.source.GitHubReleases;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import eu.nordtal.season.stewardagent.source.SourceHttp;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Restores the previous published jars without changing the database schema or container images. */
final class Rollbacks {

    private Rollbacks() {}

    static Kinds.Planned plan(final Runner runner, final UpdateRequest request, final Steps record) {
        final StewardRequest asked = runner.directory.requestOf(request.id()).orElse(null);
        final List<String> scope = runner.directory.scopeOf(request.id());
        if (!(asked instanceof StewardRequest.Rollback rollback) || scope.size() != 1) {
            record.ended(RunStep.Kind.SCOPE, null, RunStep.Outcome.FAILED, RunStep.Reason.UNNAMED);
            return Kinds.failed();
        }
        final String service = scope.getFirst();
        final Steps.Step resolving = record.begin(RunStep.Kind.RESOLVE, service);
        final var topology = runner.topology();
        final UpdatePlan plan;
        try {
            if (!topology.hasPlugins(service)
                    || runner.held().contains(service)
                    || runner.resting().contains(service)) {
                throw new IOException("The service must be active in the network and have a mounted plugins folder");
            }
            plan = resolve(runner, rollback, service);
            resolving.done();
        } catch (final IOException failure) {
            resolving.refusal(String.valueOf(failure.getMessage()));
            resolving.failed(RunStep.Reason.REFUSED);
            return Kinds.failed();
        }

        final Run.Payload install = (steps, stopped) -> {
            final var result = Runs.apply(runner.config, runner.environment, topology, plan, runner.plugins);
            Installed.record(record, Work.of(plan), result, scope);
            return new Run.Done(result.hasFailures());
        };
        final List<String> running = Kinds.running(runner, scope);
        final Run.Plan planned = Run.Plan.of(running, install, true, Runner.Doubt.FAILS_THE_RUN);
        return Kinds.Planned.plan(running.isEmpty() ? planned.stoppingNothing().alsoStarting(scope) : planned);
    }

    private static UpdatePlan resolve(final Runner runner, final StewardRequest.Rollback rollback, final String service)
            throws IOException {
        final List<RunStep.Change> changes = runner.directory
                .find(rollback.sourceRun())
                .map(source -> runner.directory.recordOf(source.id()).installedByFailure(source, service))
                .orElse(List.of());
        if (changes.isEmpty()) {
            throw new IOException("The failed update records no complete installation for " + service);
        }
        final Installation installed = Installation.scan(
                service, Path.of(runner.environment.volumesRoot()).resolve(service));
        final GitHubReleases releases = new GitHubReleases(SourceHttp.over(SourceHttp.client(
                Duration.ofSeconds(runner.config.httpTimeoutSeconds()),
                runner.environment.githubToken(),
                runner.waiting)));
        final String repo = AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT);
        final List<Change> reverting = new ArrayList<>();
        for (final RunStep.Change change : changes) {
            final String artifact = change.artefact();
            final Installation.Jar jar = installed.withPrefix(artifact);
            if (!Topology.SEASON_JARS.contains(artifact)
                    || jar == null
                    || !Objects.equals(change.to(), jar.version())) {
                throw new IOException("The installed " + artifact + " does not match the failed update");
            }
            final String previous = Objects.requireNonNull(change.from());
            final GitHubReleases.Release release = releases.version(repo, previous);
            final GitHubReleases.Asset asset = release.asset(artifact + "-" + previous + ".jar");
            final var digest = asset == null ? null : asset.digest();
            if (asset == null || digest == null || !previous.equals(JarName.versionOf(asset.name()))) {
                throw new IOException("No verified release asset for " + artifact + " " + previous);
            }
            reverting.add(new Change(
                    service,
                    artifact,
                    Change.Status.OUTDATED,
                    jar.fileName(),
                    new RemoteFile(artifact, previous, asset.name(), asset.url(), digest),
                    null));
        }
        return new UpdatePlan(runner.waiting.now(), null, false, List.copyOf(reverting), List.of(), List.of());
    }
}
