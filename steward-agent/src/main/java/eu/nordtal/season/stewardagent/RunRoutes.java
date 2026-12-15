package eu.nordtal.season.stewardagent;

import eu.nordtal.season.common.Platform;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.internalapi.InternalServer;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.plan.PluginFiles;
import eu.nordtal.season.stewardagent.plan.PluginsApi;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.run.ContainerOps;
import eu.nordtal.season.stewardagent.run.PlanView;
import eu.nordtal.season.stewardagent.run.PluginRemoval;
import eu.nordtal.season.stewardagent.run.PreconditionStore;
import eu.nordtal.season.stewardagent.run.Runs;
import eu.nordtal.season.stewardagent.run.UpdatePlanner;
import eu.nordtal.season.stewardagent.source.Modrinth;
import eu.nordtal.season.stewardagent.source.SourceHttp;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The routes of a run's sources: the newest against the installed release, planner previews and each server's plugins.
 */
final class RunRoutes {

    private static final String SERVICE_PATTERN = "[a-z0-9][a-z0-9-]{0,62}";

    private final Supplier<RunSpec> config;
    private final AgentEnvironmentSpec environment;
    private final PluginDirectory plugins;
    private final PluginsApi pluginsApi;
    private final Supplier<AgentWire.Topology> topology;
    private final Clock clock;
    private final @Nullable Function<List<String>, UpdatePlanner.Evaluation> previewer;
    private final @Nullable Function<List<String>, UpdatePlanner.Evaluation> freshPreviewer;
    private final PreconditionStore preconditions;

    RunRoutes(
            final Supplier<RunSpec> config,
            final AgentEnvironmentSpec environment,
            final PluginDirectory plugins,
            final Clock clock,
            final Supplier<AgentWire.Topology> topology) {
        this(config, environment, plugins, clock, topology, null, null, PreconditionStore.inMemory(clock::instant));
    }

    RunRoutes(
            final Supplier<RunSpec> config,
            final AgentEnvironmentSpec environment,
            final PluginDirectory plugins,
            final Clock clock,
            final Supplier<AgentWire.Topology> topology,
            final ContainerOps containers,
            final Supplier<List<String>> holds,
            final Supplier<List<String>> resting,
            final PreconditionStore preconditions) {
        this(
                config,
                environment,
                plugins,
                clock,
                topology,
                scope -> UpdatePlanner.evaluateLive(
                        config.get(),
                        environment,
                        containers,
                        plugins,
                        scope,
                        holds.get(),
                        resting.get(),
                        clock.instant(),
                        false),
                scope -> UpdatePlanner.evaluateLive(
                        config.get(),
                        environment,
                        containers,
                        plugins,
                        scope,
                        holds.get(),
                        resting.get(),
                        clock.instant(),
                        true),
                preconditions);
    }

    RunRoutes(
            final Supplier<RunSpec> config,
            final AgentEnvironmentSpec environment,
            final PluginDirectory plugins,
            final Clock clock,
            final Supplier<AgentWire.Topology> topology,
            final @Nullable Function<List<String>, UpdatePlanner.Evaluation> previewer,
            final @Nullable Function<List<String>, UpdatePlanner.Evaluation> freshPreviewer,
            final PreconditionStore preconditions) {
        this.config = config;
        this.environment = environment;
        this.topology = topology;
        this.plugins = plugins;
        this.clock = clock;
        this.previewer = previewer;
        this.freshPreviewer = freshPreviewer;
        this.preconditions = preconditions;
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
        config.routes.get(AgentWire.PLAN_PREVIEW, this::preview);
        config.routes.post(AgentWire.PLAN_PRECONDITIONS, this::reservePrecondition);
        config.routes.post(AgentWire.PLAN_PRECONDITION_BIND, this::bindPrecondition);
        config.routes.post(AgentWire.PLAN_PRECONDITION_RELEASE, this::releasePrecondition);
        config.routes.post(AgentWire.PLAN_PRECONDITION_CLEAR_RUN, this::clearPreconditionRun);
        config.routes.get(AgentWire.PLUGINS, pluginsApi::list);
        config.routes.get(AgentWire.PLUGIN_SEARCH, pluginsApi::search);
        config.routes.post(AgentWire.PLUGINS, pluginsApi::add);
        final PluginFiles files = new PluginFiles(
                () -> topology.get().servers(), pluginsApi::plugins, Path.of(environment.volumesRoot()));
        config.routes.get(AgentWire.PLUGIN_FILES, files::list);
        config.routes.get(AgentWire.PLUGIN_FILE, files::read);
        config.routes.post(AgentWire.PLUGIN_FILE, files::save);
    }

    private void preview(final Context ctx) {
        final List<String> scope = validatedScope(ctx.queryParams("service"));
        ctx.json(evaluate(scope, false).preview());
    }

    private void reservePrecondition(final Context ctx) {
        final UpdatePreviewWire.PreconditionCheck check =
                InternalServer.body(ctx, UpdatePreviewWire.PreconditionCheck.class);
        if (check == null
                || check.precondition() == null
                || check.precondition().isBlank()
                || check.actor() == null) {
            throw new BadRequestResponse("a precondition check carries the reviewed precondition and actor");
        }
        final List<String> scope = validatedScope(check.scope());
        final UpdatePlanner.Evaluation fresh = evaluate(scope, true);
        final AgentWire.UpdatePreview preview = fresh.preview();
        if (!fresh.hasEligibleWork()) {
            ctx.json(new UpdatePreviewWire.PreconditionResult(
                    false,
                    null,
                    UpdatePreviewWire.PreconditionConflictReason.NO_ELIGIBLE_WORK,
                    "No eligible updates remain for this scope.",
                    preview));
            return;
        }
        if (!preview.precondition().equals(check.precondition())) {
            final UpdatePreviewWire.PreconditionConflictReason reason =
                    UpdatePlanner.localReplacementsChanged(check.precondition(), preview.precondition())
                            ? UpdatePreviewWire.PreconditionConflictReason.LOCAL_REPLACEMENT_CHANGED
                            : UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED;
            ctx.json(new UpdatePreviewWire.PreconditionResult(
                    false,
                    null,
                    reason,
                    "The update plan changed since it was reviewed. Inspect the refreshed plan and confirm again.",
                    preview));
            return;
        }
        if (!preview.localReplacements().isEmpty() && !check.replaceLocal()) {
            ctx.json(new UpdatePreviewWire.PreconditionResult(
                    false,
                    null,
                    UpdatePreviewWire.PreconditionConflictReason.LOCAL_REPLACEMENT_CONFIRMATION_REQUIRED,
                    "Explicit confirmation is required before replacing local builds.",
                    preview));
            return;
        }
        final String token = preconditions.reserve(
                scope,
                preview.precondition(),
                check.replaceLocal(),
                check.actor(),
                preview.localReplacements(),
                fresh.ownVersion(),
                preview.seasonTag(),
                fresh.holds(),
                fresh.missingSecrets());
        ctx.json(new UpdatePreviewWire.PreconditionResult(true, token, null, null, preview));
    }

    private void bindPrecondition(final Context ctx) {
        final String token = ctx.pathParam("token");
        final long runId = parsePositiveRunId(ctx.pathParam("runId"));
        if (!preconditions.bind(token, runId)) {
            ctx.status(409)
                    .json(new AgentWire.Refusal(
                            "Update precondition reservation is missing or expired.", AgentWire.SERVICE));
            return;
        }
        ctx.status(204);
    }

    private void releasePrecondition(final Context ctx) {
        preconditions.release(ctx.pathParam("token"));
        ctx.status(204);
    }

    private void clearPreconditionRun(final Context ctx) {
        preconditions.clearRun(parsePositiveRunId(ctx.pathParam("runId")));
        ctx.status(204);
    }

    private static long parsePositiveRunId(final String raw) {
        final long runId;
        try {
            runId = Long.parseLong(raw);
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse("runId must be a positive run number");
        }
        if (runId <= 0) {
            throw new BadRequestResponse("runId must be a positive run number");
        }
        return runId;
    }

    private UpdatePlanner.Evaluation evaluate(final List<String> scope, final boolean fresh) {
        final Function<List<String>, UpdatePlanner.Evaluation> fn = fresh ? freshPreviewer : previewer;
        if (fn != null) {
            return fn.apply(scope);
        }
        final AgentWire.Topology currentTopology = topology.get();
        final eu.nordtal.season.stewardagent.plan.UpdatePlan resolved =
                Runs.resolve(config.get(), environment, currentTopology, plugins);
        return UpdatePlanner.evaluate(
                resolved,
                eu.nordtal.season.internalapi.agent.ImageResult.of(Map.of()),
                currentTopology,
                scope,
                List.of(),
                List.of(),
                List.of(),
                null,
                clock.instant(),
                UpdatePlanner.resolverRevisionOf(resolved),
                Map.of());
    }

    private List<String> validatedScope(final List<String> raw) {
        if (raw.isEmpty()) {
            return List.of();
        }
        final AgentWire.Topology currentTopology = topology.get();
        final List<String> known =
                currentTopology.services().stream().map(AgentWire.Service::name).toList();
        final List<String> cleaned = new ArrayList<>();
        for (final String value : raw) {
            if (value == null || value.isBlank()) {
                continue;
            }
            final String trimmed = value.strip();
            if (!trimmed.matches(SERVICE_PATTERN)) {
                throw new BadRequestResponse("\"" + trimmed + "\" is not a service name");
            }
            if (!known.isEmpty() && !known.contains(trimmed)) {
                throw new BadRequestResponse("no service named \"" + trimmed + "\"");
            }
            if (!cleaned.contains(trimmed)) {
                cleaned.add(trimmed);
            }
        }
        return List.copyOf(cleaned);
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
