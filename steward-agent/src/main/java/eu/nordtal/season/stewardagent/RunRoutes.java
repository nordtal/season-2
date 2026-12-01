package eu.nordtal.season.stewardagent;

import eu.nordtal.season.common.Platform;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.plan.PluginFiles;
import eu.nordtal.season.stewardagent.plan.PluginsApi;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.run.PlanView;
import eu.nordtal.season.stewardagent.run.PluginRemoval;
import eu.nordtal.season.stewardagent.run.Runs;
import eu.nordtal.season.stewardagent.source.Modrinth;
import eu.nordtal.season.stewardagent.source.SourceHttp;
import io.javalin.config.JavalinConfig;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The routes of a run's sources: the newest against the installed release, and the plugins of each server.
 */
final class RunRoutes {

    private final Supplier<RunSpec> config;
    private final AgentEnvironmentSpec environment;
    private final PluginDirectory plugins;
    private final PluginsApi pluginsApi;
    private final Supplier<AgentWire.Topology> topology;

    RunRoutes(
            final Supplier<RunSpec> config,
            final AgentEnvironmentSpec environment,
            final PluginDirectory plugins,
            final Clock clock,
            final Supplier<AgentWire.Topology> topology) {
        this.config = config;
        this.environment = environment;
        this.topology = topology;
        this.plugins = plugins;
        final RunSpec now = config.get();
        this.pluginsApi = new PluginsApi(
                () -> topology.get().servers(),
                plugins,
                new Modrinth(SourceHttp.over(SourceHttp.client(
                        Duration.ofSeconds(now.httpTimeoutSeconds()), environment.githubToken(), Waiting.on(clock)))),
                Path.of(environment.volumesRoot()),
                Platform.MINECRAFT,
                Map.of(
                        Topology.PACKETEVENTS, environment.packetEventsProject(),
                        Topology.VOICE_CHAT, environment.voiceChatProject(),
                        Topology.VOICE_CHAT_PROXY, environment.voiceChatProject(),
                        Topology.PRISM, environment.prismProject(),
                        Topology.NBT_API, environment.nbtApiProject()),
                clock);
    }

    void register(final JavalinConfig config) {
        config.routes.get(
                AgentWire.PLAN,
                ctx -> ctx.json(PlanView.of(Runs.resolve(this.config.get(), environment, topology.get(), plugins))));
        config.routes.get(AgentWire.PLUGINS, pluginsApi::list);
        config.routes.get(AgentWire.PLUGIN_SEARCH, pluginsApi::search);
        config.routes.post(AgentWire.PLUGINS, pluginsApi::add);
        final PluginFiles files = new PluginFiles(
                () -> topology.get().servers(), pluginsApi::plugins, Path.of(environment.volumesRoot()));
        config.routes.get(AgentWire.PLUGIN_FILES, files::list);
        config.routes.get(AgentWire.PLUGIN_FILE, files::read);
        config.routes.post(AgentWire.PLUGIN_FILE, files::save);
    }

    PluginRemoval removal() {
        return new PluginRemoval() {
            @Override
            public boolean has(final String service, final String artifact) {
                return plugins.on(service).stream()
                        .anyMatch(plugin -> plugin.artifact().equals(artifact));
            }

            @Override
            public List<String> remove(final String service, final String artifact) {
                return pluginsApi.remove(service, artifact);
            }
        };
    }
}
