package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Sessions;
import eu.nordtal.season.steward.update.Updates;
import io.javalin.Javalin;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Tests precondition matching, 409 conflict preview refresh and reservation release on {@code POST /api/updates}. */
class UpdatesPreconditionFlowTest extends WebTestSupport {

    private static AgentWire.UpdatePreview freshPreview(final String precondition) {
        final Instant now = Instant.parse("2026-12-06T09:15:00Z");
        return new AgentWire.UpdatePreview(
                List.of("smp"),
                now,
                now,
                "res-2",
                "prev-9",
                "v0.18.0",
                false,
                UpdatePreviewWire.Coverage.COMPLETE,
                false,
                false,
                precondition,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    @Test
    void matchingPreconditionReservesAndBindsWhileMismatchReturns409WithFreshPreview() throws Exception {
        settleOpenRuns();
        final List<String> boundTokens = new ArrayList<>();
        final List<Long> clearedRuns = new ArrayList<>();
        final AtomicReference<UpdatePreviewWire.PreconditionResult> nextResult = new AtomicReference<>();
        final Javalin local = startLocalUpdates(
                nextResult, boundTokens, new ArrayList<>(), clearedRuns, new ArrayList<>(), new AtomicBoolean(false));
        try {
            final HttpClient client = HttpClient.newHttpClient();
            final URI endpoint = URI.create("http://127.0.0.1:" + local.port() + "/api/updates");

            nextResult.set(new UpdatePreviewWire.PreconditionResult(
                    false,
                    null,
                    UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED,
                    "The update plan changed.",
                    freshPreview("plan-v2")));
            final HttpResponse<String> conflict = postJson(
                    client, endpoint, "{\"kind\":\"UPDATE\",\"services\":[\"smp\"],\"precondition\":\"plan-v1\"}");
            assertEquals(409, conflict.statusCode(), conflict.body());
            final JsonObject conflictJson = GSON.fromJson(conflict.body(), JsonObject.class);
            assertEquals("UPDATE_PRECONDITION_FAILED", conflictJson.get("code").getAsString());
            assertEquals("PLAN_CHANGED", conflictJson.get("conflictReason").getAsString());
            assertEquals(
                    "plan-v2",
                    conflictJson.getAsJsonObject("preview").get("precondition").getAsString());
            assertTrue(boundTokens.isEmpty());

            nextResult.set(
                    new UpdatePreviewWire.PreconditionResult(true, "tok-123", null, null, freshPreview("plan-v2")));
            final HttpResponse<String> accepted = postJson(
                    client, endpoint, "{\"kind\":\"UPDATE\",\"services\":[\"smp\"],\"precondition\":\"plan-v2\"}");
            assertEquals(202, accepted.statusCode(), accepted.body());
            final long runId =
                    GSON.fromJson(accepted.body(), JsonObject.class).get("id").getAsLong();
            assertEquals(List.of("tok-123:" + runId), boundTokens);
            assertFalse(boundTokens.isEmpty());
            assertNotNull(accepted.body());

            // Cancelling a pending update run clears its bound precondition on the agent.
            final HttpResponse<String> cancelled = postJson(
                    client,
                    URI.create("http://127.0.0.1:" + local.port() + "/api/updates/cancel"),
                    "{\"runId\":" + runId + "}");
            assertEquals(200, cancelled.statusCode(), cancelled.body());
            assertEquals(List.of(runId), clearedRuns);
            settleOpenRuns();
        } finally {
            local.stop();
        }
    }

    @Test
    void bindFailureRollsBackEnqueueAndMultiServiceConflictDoesNotPoisonWholeStackCache() throws Exception {
        settleOpenRuns();
        final List<String> boundTokens = new ArrayList<>();
        final List<String> releasedTokens = new ArrayList<>();
        final List<Long> clearedRuns = new ArrayList<>();
        final List<String> recordedCacheScopes = new ArrayList<>();
        final AtomicBoolean failBind = new AtomicBoolean(false);
        final AtomicReference<UpdatePreviewWire.PreconditionResult> nextResult = new AtomicReference<>();
        final Javalin local =
                startLocalUpdates(nextResult, boundTokens, releasedTokens, clearedRuns, recordedCacheScopes, failBind);
        try {
            final HttpClient client = HttpClient.newHttpClient();
            final URI endpoint = URI.create("http://127.0.0.1:" + local.port() + "/api/updates");

            // Multi-service 409 conflict must not write into the whole-stack cache entry.
            nextResult.set(new UpdatePreviewWire.PreconditionResult(
                    false,
                    null,
                    UpdatePreviewWire.PreconditionConflictReason.PLAN_CHANGED,
                    "Changed.",
                    freshPreview("plan-multi")));
            final HttpResponse<String> multiConflict = postJson(
                    client,
                    endpoint,
                    "{\"kind\":\"UPDATE\",\"services\":[\"smp\",\"limbo\"],\"precondition\":\"plan-v1\"}");
            assertEquals(409, multiConflict.statusCode(), multiConflict.body());
            assertTrue(recordedCacheScopes.isEmpty(), "multi-service 409 must not write to whole-stack cache");

            // Bind failure must fail closed and roll back the enqueue transaction.
            failBind.set(true);
            nextResult.set(
                    new UpdatePreviewWire.PreconditionResult(true, "tok-fail", null, null, freshPreview("plan-v2")));
            final HttpResponse<String> failedBind = postJson(
                    client,
                    endpoint,
                    "{\"kind\":\"UPDATE\",\"services\":[\"smp\"],\"replaceLocal\":true,\"precondition\":\"plan-v2\"}");
            assertEquals(500, failedBind.statusCode(), failedBind.body());
            assertTrue(data.updates().open().isEmpty(), "failed bind must roll back the inbox insert");
            assertEquals(List.of("tok-fail"), releasedTokens);
        } finally {
            local.stop();
        }
    }

    private static Javalin startLocalUpdates(
            final AtomicReference<UpdatePreviewWire.PreconditionResult> nextResult,
            final List<String> boundTokens,
            final List<String> releasedTokens,
            final List<Long> clearedRuns,
            final List<String> recordedCacheScopes,
            final AtomicBoolean failBind) {
        final Updates.PreconditionVerifier verifier = new Updates.PreconditionVerifier() {
            @Override
            public UpdatePreviewWire.PreconditionResult reserve(final UpdatePreviewWire.PreconditionCheck check) {
                return nextResult.get();
            }

            @Override
            public void bind(final String token, final long runId) {
                if (failBind.get()) {
                    throw new IllegalStateException("reservation expired");
                }
                boundTokens.add(token + ":" + runId);
            }

            @Override
            public void release(final String token) {
                releasedTokens.add(token);
            }

            @Override
            public void clearRun(final long runId) {
                clearedRuns.add(runId);
            }

            @Override
            public AgentWire.UpdatePreview recordFresh(
                    final @Nullable String service, final AgentWire.UpdatePreview preview) {
                recordedCacheScopes.add(service == null ? "" : service);
                return preview;
            }
        };
        final DiscordAuth.Account admin = new DiscordAuth.Account("1", "Admin");
        final Updates updates = new Updates(
                data,
                ctx -> admin,
                ctx -> {},
                new ActorRef.Resolver(new Sessions(data.dataSource(), java.time.Duration.ofDays(1)), data.access()),
                eu.nordtal.season.common.time.NetworkTime.clock(),
                verifier);
        return Javalin.create(cfg -> {
                    cfg.jsonMapper(new io.javalin.json.JavalinGson(WireJson.gson(), true));
                    cfg.routes.post("/api/updates", updates::ask);
                    cfg.routes.post("/api/updates/cancel", updates::cancel);
                })
                .start("127.0.0.1", 0);
    }

    private static HttpResponse<String> postJson(final HttpClient client, final URI endpoint, final String body)
            throws Exception {
        return client.send(
                HttpRequest.newBuilder(endpoint)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
