package eu.nordtal.season.steward;

import eu.nordtal.season.internalapi.InternalServer;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.run.PlanView;
import eu.nordtal.season.stewardagent.run.PreconditionStore;
import eu.nordtal.season.stewardagent.run.UpdatePlanner;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Registers stand-in update plan, preview and precondition routes for {@link StewardPreview}. */
final class StewardPreviewPlanRoutes {

    private static final AgentWire.Topology TOPOLOGY = new AgentWire.Topology(
            List.of(
                    new AgentWire.Service(Topology.SMP, "ghcr.io/nordtal/minecraft:0.80.0", true, true),
                    new AgentWire.Service(Topology.LIMBO, "ghcr.io/nordtal/minecraft:0.80.0", true, false),
                    new AgentWire.Service(Topology.HUNGER_GAMES, "ghcr.io/nordtal/minecraft:0.80.0", true, false),
                    new AgentWire.Service(Topology.PROXY, "ghcr.io/nordtal/proxy:0.80.0", true, false),
                    new AgentWire.Service(Topology.DISCORD_BOT, "ghcr.io/nordtal/discord-bot:0.80.0", false, false)),
            List.of());

    private StewardPreviewPlanRoutes() {}

    static void register(final JavalinConfig cfg, final UpdatePlan plan) {
        final PreconditionStore preconditions = PreconditionStore.inMemory(Instant::now);
        cfg.routes.get(AgentWire.PLAN, ctx -> ctx.json(PlanView.of(plan)));
        cfg.routes.get(AgentWire.PLAN_PREVIEW, ctx -> {
            final List<String> scope = cleaned(ctx.queryParams("service"));
            ctx.json(evaluate(plan, scope).preview());
        });
        cfg.routes.post(AgentWire.PLAN_PRECONDITIONS, ctx -> reserve(ctx, plan, preconditions));
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_BIND, ctx -> bind(ctx, preconditions));
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_RELEASE, ctx -> {
            preconditions.release(ctx.pathParam("token"));
            ctx.status(204);
        });
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_CLEAR_RUN, ctx -> {
            preconditions.clearRun(Long.parseLong(ctx.pathParam("runId")));
            ctx.status(204);
        });
    }

    private static void reserve(final Context ctx, final UpdatePlan plan, final PreconditionStore preconditions) {
        final UpdatePreviewWire.PreconditionCheck check =
                InternalServer.body(ctx, UpdatePreviewWire.PreconditionCheck.class);
        if (check == null
                || check.precondition() == null
                || check.precondition().isBlank()
                || check.actor() == null) {
            throw new BadRequestResponse("a precondition check carries the reviewed precondition and actor");
        }
        final List<String> scope = check.scope() == null ? List.of() : cleaned(check.scope());
        final UpdatePlanner.Evaluation fresh = evaluate(plan, scope);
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
                fresh.ownVersion());
        ctx.json(new UpdatePreviewWire.PreconditionResult(true, token, null, null, preview));
    }

    private static void bind(final Context ctx, final PreconditionStore preconditions) {
        final String token = ctx.pathParam("token");
        final long runId = Long.parseLong(ctx.pathParam("runId"));
        if (!preconditions.bind(token, runId)) {
            ctx.status(409)
                    .json(new AgentWire.Refusal(
                            "Update precondition reservation is missing or expired.", AgentWire.SERVICE));
            return;
        }
        ctx.status(204);
    }

    private static UpdatePlanner.Evaluation evaluate(final UpdatePlan plan, final List<String> scope) {
        return UpdatePlanner.evaluate(
                plan,
                ImageResult.of(Map.of()),
                TOPOLOGY,
                scope,
                List.of(),
                List.of(),
                List.of(),
                "v0.80.0",
                Instant.now(),
                UpdatePlanner.resolverRevisionOf(plan),
                Map.of());
    }

    private static List<String> cleaned(final List<String> raw) {
        return raw.stream()
                .filter(name -> name != null && !name.isBlank())
                .map(String::strip)
                .distinct()
                .toList();
    }
}
