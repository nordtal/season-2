package eu.nordtal.season.stewardagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.run.PreconditionStore;
import eu.nordtal.season.stewardagent.run.UpdatePlanner;
import eu.nordtal.season.stewardagent.source.Checksum;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import io.javalin.Javalin;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests precondition conflict classification, fail-closed bind and run clear routes in {@link RunRoutes}. */
class RunRoutesPreconditionTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");

    private static final AgentWire.Topology TOPOLOGY = new AgentWire.Topology(
            List.of(new AgentWire.Service(
                    "smp", "ghcr.io/nordtal/smp:0.17.0", true, true, null, null, AgentWire.Renewal.RUN)),
            List.of());

    @TempDir
    Path temp;

    @Test
    void classifiesPlanChangedVsLocalReplacementChanged() throws Exception {
        final PreconditionStore store = PreconditionStore.inDirectory(temp.resolve("preconditions-a"), () -> NOW);
        final AtomicReference<UpdatePlanner.Evaluation> current = new AtomicReference<>();
        final Javalin app = startRoutes(store, current);
        try {
            final HttpClient client = HttpClient.newHttpClient();
            final String base = "http://127.0.0.1:" + app.port();
            final Actor operator = Actor.person(DiscordId.of("42"));

            final UpdatePlanner.Evaluation evalA = evaluation("chunky-1.5.4.jar", "digest-a");
            final UpdatePlanner.Evaluation evalUnrelated = evaluation("chunky-1.5.5.jar", "digest-a");
            final UpdatePlanner.Evaluation evalLocalDrift = evaluation("chunky-1.5.5.jar", "digest-b");

            // Unrelated change with identical local builds classifies as PLAN_CHANGED.
            current.set(evalUnrelated);
            final UpdatePreviewWire.PreconditionResult planChanged =
                    check(client, base, evalA.preview().precondition(), operator);
            assertFalse(planChanged.matched());
            assertEquals(UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED, planChanged.conflictReason());

            // Local jar digest change classifies as LOCAL_REPLACEMENT_CHANGED.
            current.set(evalLocalDrift);
            final UpdatePreviewWire.PreconditionResult localDrift =
                    check(client, base, evalUnrelated.preview().precondition(), operator);
            assertFalse(localDrift.matched());
            assertEquals(
                    UpdatePreviewWire.PreconditionConflictReason.LOCAL_REPLACEMENT_CHANGED,
                    localDrift.conflictReason());
        } finally {
            app.stop();
        }
    }

    @Test
    void failsClosedOnMissingBindTokenAndClearsBoundRuns() throws Exception {
        final PreconditionStore store = PreconditionStore.inDirectory(temp.resolve("preconditions-b"), () -> NOW);
        final UpdatePlanner.Evaluation eval = evaluation("chunky-1.5.5.jar", "digest-b");
        final Javalin app = startRoutes(store, new AtomicReference<>(eval));
        try {
            final HttpClient client = HttpClient.newHttpClient();
            final String base = "http://127.0.0.1:" + app.port();
            final Actor operator = Actor.person(DiscordId.of("42"));

            assertEquals(
                    409,
                    post(client, base + bindPath("missing-token", 12), "{}").statusCode());

            final UpdatePreviewWire.PreconditionResult reserved =
                    check(client, base, eval.preview().precondition(), operator);
            assertTrue(reserved.matched());

            assertEquals(
                    204,
                    post(client, base + bindPath(String.valueOf(reserved.token()), 12), "{}")
                            .statusCode());
            assertTrue(store.findForRun(12L).isPresent());

            final String clearUrl = base + AgentWire.PLAN_PRECONDITION_CLEAR_RUN.replace("{runId}", "12");
            assertEquals(204, post(client, clearUrl, "{}").statusCode());
            assertTrue(store.findForRun(12L).isEmpty());
        } finally {
            app.stop();
        }
    }

    private Javalin startRoutes(
            final PreconditionStore store, final AtomicReference<UpdatePlanner.Evaluation> current) {
        final RunRoutes routes = new RunRoutes(
                () -> Specs.createDefault(RunSpec.class),
                new AgentEnvironmentSpec() {
                    @Override
                    public String volumesRoot() {
                        return temp.resolve("volumes").toString();
                    }
                },
                PluginDirectory.NONE,
                Clock.fixed(NOW, ZoneOffset.UTC),
                () -> TOPOLOGY,
                scope -> current.get(),
                scope -> current.get(),
                store);
        return Javalin.create(cfg -> {
                    cfg.jsonMapper(new io.javalin.json.JavalinGson(Json.gson(), true));
                    routes.register(cfg);
                })
                .start("127.0.0.1", 0);
    }

    private static UpdatePreviewWire.PreconditionResult check(
            final HttpClient client, final String base, final String precondition, final Actor operator)
            throws Exception {
        final HttpResponse<String> response = post(
                client,
                base + AgentWire.PLAN_PRECONDITIONS,
                Json.encode(new UpdatePreviewWire.PreconditionCheck(List.of("smp"), precondition, true, operator)));
        assertEquals(200, response.statusCode());
        return Json.decode(response.body(), UpdatePreviewWire.PreconditionResult.class);
    }

    private static String bindPath(final String token, final long runId) {
        return AgentWire.PLAN_PRECONDITION_BIND.replace("{token}", token).replace("{runId}", Long.toString(runId));
    }

    private static UpdatePlanner.Evaluation evaluation(final String chunkyFile, final String localDigest) {
        final RemoteFile smpNew = new RemoteFile(
                "smp", "0.18.0", "smp-0.18.0.jar", URI.create("https://example.test/smp.jar"), Checksum.sha256("aa"));
        final RemoteFile chunkyNew = new RemoteFile(
                "chunky",
                chunkyFile,
                chunkyFile,
                URI.create("https://example.test/" + chunkyFile),
                Checksum.sha256("bb"));
        final UpdatePlan plan = new UpdatePlan(
                NOW,
                "v0.17.0",
                false,
                List.of(
                        new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", smpNew, null),
                        new Change("smp", "chunky", Change.Status.OUTDATED, "chunky-1.5.3.jar", chunkyNew, null)),
                List.of(),
                List.of());
        final ImageResult images = ImageResult.of(Map.of("smp", ImageResult.State.UP_TO_DATE))
                .withLocalBuilds(Map.of(
                        "smp",
                        new ImageResult.LocalBuild(
                                null, List.of("smp-0.17.0.jar"), null, Map.of("smp-0.17.0.jar", localDigest))));
        return UpdatePlanner.evaluate(
                plan,
                images,
                TOPOLOGY,
                List.of("smp"),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                NOW,
                "res-1",
                Map.of());
    }

    private static HttpResponse<String> post(final HttpClient client, final String url, final String body)
            throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
