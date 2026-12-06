package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.internalapi.InternalServer;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.TestAuthenticator;
import eu.nordtal.season.steward.config.ConnectionSpec;
import eu.nordtal.season.steward.config.StewardEnvironmentSpec;
import eu.nordtal.season.steward.settings.Settings;
import eu.nordtal.season.steward.stack.StackApi;
import eu.nordtal.season.steward.stack.StackServer;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.run.PlanView;
import eu.nordtal.season.stewardagent.run.PreconditionStore;
import eu.nordtal.season.stewardagent.run.UpdatePlanner;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** End-to-end tests of update previews, check attempts, preconditions and agent-404 translation over {@link Web}. */
class UpdatesPreviewIntegrationTest extends WebTestSupport {

    private static final UpdatePlan SAMPLE_PLAN = new UpdatePlan(
            Instant.parse("2026-12-06T12:00:00Z"),
            "v0.81.0",
            false,
            List.of(new Change(
                    Topology.SMP,
                    Topology.SMP,
                    Change.Status.OUTDATED,
                    "smp-0.80.0.jar",
                    new RemoteFile(
                            "smp", "0.81.0", "smp-0.81.0.jar", URI.create("https://example.invalid/smp.jar"), null),
                    null)),
            List.of(),
            List.of());

    @Test
    void previewCheckAndPreconditionFlowWorkEndToEnd(@TempDir final Path scratch) throws Exception {
        final PreconditionStore preconditions = PreconditionStore.inMemory(Instant::now);
        final AgentWire.Topology topology = new AgentWire.Topology(
                List.of(new AgentWire.Service(Topology.SMP, "ghcr.io/nordtal/minecraft:0.80.0", true, true)),
                List.of());
        final AtomicBoolean bindObserved = new AtomicBoolean();
        try (AgentStandIn standIn = new AgentStandIn(
                scratch, 0, cfg -> registerPreviewRoutes(cfg, topology, preconditions, bindObserved))) {
            final Web localWeb = startWebWithPreview(new AgentClient(standIn.client()));
            try {
                final String localBase = "http://127.0.0.1:" + localWeb.start(0).port();
                final HttpClient localHttp = HttpClient.newBuilder()
                        .cookieHandler(new CookieManager())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
                signInLocal(localHttp, localBase, authenticator);

                final HttpResponse<String> previewResp = localGet(localHttp, localBase, "/api/updates/preview");
                assertEquals(200, previewResp.statusCode(), previewResp.body());
                final JsonObject preview = GSON.fromJson(previewResp.body(), JsonObject.class);
                assertFalse(preview.get("precondition").getAsString().isBlank());
                assertEquals(1, preview.getAsJsonArray("items").size());

                final HttpResponse<String> checkStart =
                        localPost(localHttp, localBase, "/api/updates/checks", "{\"service\":\"smp\"}");
                assertEquals(202, checkStart.statusCode(), checkStart.body());
                final String attemptId = GSON.fromJson(checkStart.body(), JsonObject.class)
                        .get("id")
                        .getAsString();
                assertNotNull(attemptId);
                final HttpResponse<String> checkStatus =
                        localGet(localHttp, localBase, "/api/updates/checks/" + attemptId);
                assertEquals(200, checkStatus.statusCode(), checkStatus.body());
                assertEquals(
                        "smp",
                        GSON.fromJson(checkStatus.body(), JsonObject.class)
                                .get("service")
                                .getAsString());

                settleOpenRuns();
                verifyPreconditionConflictAndMatch(localHttp, localBase, bindObserved);
                settleOpenRuns();
            } finally {
                localWeb.stop();
            }
        }
    }

    private static void verifyPreconditionConflictAndMatch(
            final HttpClient localHttp, final String localBase, final AtomicBoolean bindObserved) throws Exception {
        final HttpResponse<String> conflict = localPost(
                localHttp,
                localBase,
                "/api/updates",
                "{\"kind\":\"UPDATE\",\"services\":[\"smp\"],\"precondition\":\"stale-precondition\"}");
        assertEquals(409, conflict.statusCode(), conflict.body());
        final JsonObject conflictBody = GSON.fromJson(conflict.body(), JsonObject.class);
        assertEquals("UPDATE_PRECONDITION_FAILED", conflictBody.get("code").getAsString());
        assertTrue(conflictBody.has("preview"));

        final String smpPrecondition =
                conflictBody.getAsJsonObject("preview").get("precondition").getAsString();
        final HttpResponse<String> submitted = localPost(
                localHttp,
                localBase,
                "/api/updates",
                "{\"kind\":\"UPDATE\",\"services\":[\"smp\"],\"precondition\":\"" + smpPrecondition + "\"}");
        assertEquals(202, submitted.statusCode(), submitted.body());
        assertTrue(bindObserved.get(), "matching precondition must be bound to the enqueued run");
    }

    private static void registerPreviewRoutes(
            final io.javalin.config.JavalinConfig cfg,
            final AgentWire.Topology topology,
            final PreconditionStore preconditions,
            final AtomicBoolean bindObserved) {
        cfg.routes.get(AgentWire.PLAN, ctx -> ctx.json(PlanView.of(SAMPLE_PLAN)));
        cfg.routes.get(
                AgentWire.PLAN_PREVIEW,
                ctx -> ctx.json(evaluate(topology, ctx.queryParams("service")).preview()));
        cfg.routes.post(AgentWire.PLAN_PRECONDITIONS, ctx -> {
            final UpdatePreviewWire.PreconditionCheck check =
                    InternalServer.body(ctx, UpdatePreviewWire.PreconditionCheck.class);
            final UpdatePlanner.Evaluation eval = evaluate(topology, check.scope());
            final AgentWire.UpdatePreview preview = eval.preview();
            if (!preview.precondition().equals(check.precondition())) {
                ctx.json(new UpdatePreviewWire.PreconditionResult(
                        false,
                        null,
                        UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED,
                        "Plan changed.",
                        preview));
                return;
            }
            final String token = preconditions.reserve(
                    check.scope(),
                    preview.precondition(),
                    check.replaceLocal(),
                    check.actor(),
                    preview.localReplacements(),
                    eval.ownVersion());
            ctx.json(new UpdatePreviewWire.PreconditionResult(true, token, null, null, preview));
        });
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_BIND, ctx -> {
            bindObserved.set(preconditions.bind(ctx.pathParam("token"), Long.parseLong(ctx.pathParam("runId"))));
            ctx.status(204);
        });
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_RELEASE, ctx -> {
            preconditions.release(ctx.pathParam("token"));
            ctx.status(204);
        });
        cfg.routes.post(AgentWire.PLAN_PRECONDITION_CLEAR_RUN, ctx -> {
            preconditions.clearRun(Long.parseLong(ctx.pathParam("runId")));
            ctx.status(204);
        });
    }

    @Test
    void olderAgentMissingPreviewEndpointReturns503InsteadOf404(@TempDir final Path scratch) throws Exception {
        try (AgentStandIn olderAgent = new AgentStandIn(scratch, 0, cfg -> {})) {
            final AgentClient client = new AgentClient(olderAgent.client());
            final Web localWeb = startWebWithPreview(client);
            try {
                final String localBase = "http://127.0.0.1:" + localWeb.start(0).port();
                final HttpClient localHttp = HttpClient.newBuilder()
                        .cookieHandler(new CookieManager())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
                signInLocal(localHttp, localBase, authenticator);

                final HttpResponse<String> previewResp = localGet(localHttp, localBase, "/api/updates/preview");
                assertEquals(503, previewResp.statusCode(), previewResp.body());
                assertTrue(previewResp.body().contains("steward-agent"), previewResp.body());
            } finally {
                localWeb.stop();
            }
        }
    }

    private static UpdatePlanner.Evaluation evaluate(final AgentWire.Topology topology, final List<String> scope) {
        return UpdatePlanner.evaluate(
                SAMPLE_PLAN,
                ImageResult.of(Map.of()),
                topology,
                scope,
                List.of(),
                List.of(),
                List.of(),
                "v0.80.0",
                Instant.parse("2026-12-06T12:00:00Z"),
                UpdatePlanner.resolverRevisionOf(SAMPLE_PLAN),
                Map.of());
    }

    private static Web startWebWithPreview(final AgentClient client) {
        final StackApi stack = StackServer.over(
                client,
                WebFixture.data.updates(),
                () -> new StackApi.Nightly("04:45", List.of("MONDAY"), "05:15", List.of(), ZoneId.of("Europe/Berlin")),
                WebFixture.data.dataSource(),
                client::plan);
        return new Web(
                WebFixture.config,
                WebFixture.webEnvironment,
                Settings.SystemEnvironment.of(
                        WebFixture.webEnvironment,
                        new StewardEnvironmentSpec() {
                            @Override
                            public BunqSecrets bunq() {
                                return new BunqSecrets() {};
                            }

                            @Override
                            public AgentSecrets agent() {
                                return new AgentSecrets() {
                                    @Override
                                    public String token() {
                                        return WebFixture.AGENT_TOKEN;
                                    }
                                };
                            }
                        },
                        new ConnectionSpec() {
                            @Override
                            public String agentUrl() {
                                return "http://steward-agent:8081";
                            }

                            @Override
                            public String bunqUrl() {
                                return "http://steward-bunq:8082";
                            }
                        }),
                () -> new eu.nordtal.season.steward.alert.Thresholds(85, 90, 36),
                new DiscordAuth(
                        WebFixture.config.discord(),
                        WebFixture.webEnvironment.discord().clientSecret(),
                        WebFixture.config.publicUrl(),
                        WebFixture.discordBase),
                stack,
                client,
                WebFixture.AGENT_TOKEN,
                WebFixture.data,
                eu.nordtal.season.settings.network.NetworkSettings::defaultLanguages,
                Clock.systemUTC(),
                TestScheduler.SHARED);
    }

    private static void signInLocal(final HttpClient client, final String localBase, final TestAuthenticator key)
            throws Exception {
        final String state = stateFrom(localGet(client, localBase, "/auth/login"));
        final HttpResponse<String> done = localGet(client, localBase, "/auth/callback?code=the-code&state=" + state);
        assertEquals(302, done.statusCode(), done.body());
        final HttpResponse<String> started = localPost(client, localBase, "/auth/webauthn/authenticate/start", "");
        assertEquals(200, started.statusCode(), started.body());
        final JsonObject envelope = new JsonObject();
        envelope.addProperty("credential", key.assertion(started.body(), ORIGIN));
        final HttpResponse<String> held =
                localPost(client, localBase, "/auth/webauthn/authenticate/finish", GSON.toJson(envelope));
        assertEquals(200, held.statusCode(), held.body());
    }

    private static HttpResponse<String> localGet(final HttpClient client, final String localBase, final String path)
            throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(localBase + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> localPost(
            final HttpClient client, final String localBase, final String path, final String json) throws Exception {
        final JsonObject me =
                GSON.fromJson(localGet(client, localBase, "/api/me").body(), JsonObject.class);
        final HttpRequest.Builder req =
                HttpRequest.newBuilder(URI.create(localBase + path)).header("Content-Type", "application/json");
        if (me != null && me.has("csrf") && !me.get("csrf").isJsonNull()) {
            req.header("X-Steward-CSRF", me.get("csrf").getAsString());
        }
        return client.send(
                req.POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
