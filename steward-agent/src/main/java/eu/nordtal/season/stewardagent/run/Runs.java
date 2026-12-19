package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.stewardagent.apply.Applier;
import eu.nordtal.season.stewardagent.apply.ApplyResult;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.AgentSettings;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.plan.Resolver;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.source.Downloads;
import eu.nordtal.season.stewardagent.source.GitHubReleases;
import eu.nordtal.season.stewardagent.source.Http;
import eu.nordtal.season.stewardagent.source.Modrinth;
import eu.nordtal.season.stewardagent.source.PaperFill;
import eu.nordtal.season.stewardagent.source.SourceHttp;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Builds resolve and apply in one place, so the command line and the daemon produce the same report.
 */
public final class Runs {

    private Runs() {}

    /**
     * Compares what every source calls newest with what is installed, writing nothing.
     *
     * @param topology what compose.yml's labels say, which names the servers and their plugins
     * @param plugins the plugins an admin added, merged into the topology
     */
    public static UpdatePlan resolve(
            final RunSpec config,
            final AgentEnvironmentSpec environment,
            final AgentWire.Topology topology,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins) {
        final Duration timeout = Duration.ofSeconds(config.httpTimeoutSeconds());
        final Waiting waiting = Waiting.on(NetworkTime.clock());
        final Http github = SourceHttp.github(timeout, environment.githubToken(), waiting);
        final Http thirdParty = SourceHttp.over(SourceHttp.client(timeout, waiting));
        return new Resolver(
                        environment,
                        AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT),
                        new GitHubReleases(github),
                        new Modrinth(thirdParty),
                        new PaperFill(thirdParty),
                        NetworkTime.clock(),
                        topology.servers(),
                        plugins)
                .resolve();
    }

    /**
     * Fetches everything the plan calls for and moves it into place, restarting nothing.
     *
     * Every moved file is recorded in {@code plugins} with the release of this agent.
     */
    public static ApplyResult apply(
            final RunSpec config,
            final AgentEnvironmentSpec environment,
            final AgentWire.Topology topology,
            final UpdatePlan plan,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins) {
        return apply(config, environment, topology, plan, plugins, java.util.Map.of());
    }

    /**
     * Fetches everything the plan calls for and moves it into place after verifying any pinned local jars.
     */
    public static ApplyResult apply(
            final RunSpec config,
            final AgentEnvironmentSpec environment,
            final AgentWire.Topology topology,
            final UpdatePlan plan,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final java.util.Map<String, java.util.Map<String, String>> pinnedLocalJars) {
        final ApplyResult result = new Applier(
                        environment,
                        new Downloads(SourceHttp.client(
                                Duration.ofSeconds(config.downloadTimeoutSeconds()), Waiting.on(NetworkTime.clock()))),
                        topology)
                .apply(plan, pinnedLocalJars);
        record(result, Release.ownVersion(), plugins);
        return result;
    }

    /**
     * Records every moved file. Without a release, which only a test runs as, it records nothing.
     */
    static void record(
            final ApplyResult result,
            final @Nullable String release,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins) {
        if (release == null) {
            return;
        }
        for (final ApplyResult.Outcome outcome : result.outcomes()) {
            if (outcome.status() == ApplyResult.Status.DONE && outcome.service() != null && outcome.file() != null) {
                plugins.installed(outcome.service(), outcome.artifact(), outcome.file(), release);
            }
        }
    }
}
