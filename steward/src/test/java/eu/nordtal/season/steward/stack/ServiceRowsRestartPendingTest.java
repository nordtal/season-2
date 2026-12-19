package eu.nordtal.season.steward.stack;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.steward.settings.ExampleGroupSpec;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Verifies server-side restart marks appear on service rows and clear after the container restarts. */
class ServiceRowsRestartPendingTest {

    private static final Logger log = LoggerFactory.getLogger(ServiceRowsRestartPendingTest.class);
    private static final Group<ExampleGroupSpec> NON_LIVE = Group.of("example", ExampleGroupSpec.class);
    private static final Group<ExampleGroupSpec> SHARED =
            Group.of("shared", ExampleGroupSpec.class).networkWide();

    private final AtomicReference<String> smpStartedAt = new AtomicReference<>("2026-08-01T10:00:00.123456Z");
    private final AtomicReference<String> proxyStartedAt = new AtomicReference<>("2026-08-01T10:00:00.654321Z");
    private final HttpClient http = HttpClient.newHttpClient();

    private DataSource database;
    private SettingStore settingStore;
    private RestartMarkStore restartMarkStore;
    private Javalin agentServer;
    private StackApi api;
    private Javalin server;

    @BeforeEach
    void start() {
        database = TestDatabase.fresh().dataSource();
        settingStore = SettingStore.using(database);
        restartMarkStore = RestartMarkStore.using(database);

        final AgentWire.Topology topology = testTopology();
        final ImageResult images = new ImageResult(true, Map.of(), Set.of(), null, Map.of());
        agentServer = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(Json.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    cfg.routes.get(AgentWire.TOPOLOGY, ctx -> ctx.json(topology));
                    cfg.routes.get(AgentWire.IMAGES, ctx -> ctx.json(images));
                    cfg.routes.get(
                            AgentWire.CONTAINERS,
                            ctx -> ctx.json(new AgentWire.Containers(
                                    true, null, List.of(container("smp"), container("proxy")))));
                    cfg.routes.get(AgentWire.CONTAINER, ctx -> {
                        final String name = ctx.pathParam("service");
                        if ("smp".equals(name) || "proxy".equals(name)) {
                            ctx.json(container(name));
                            return;
                        }
                        ctx.status(404);
                    });
                    cfg.routes.get(AgentWire.LOG_CAPACITY, ctx -> ctx.json(Map.of("lines", 0)));
                    cfg.routes.get(AgentWire.DISK, ctx -> ctx.status(404));
                })
                .start("127.0.0.1", 0);
        final AgentClient client = new AgentClient(new InternalClient(
                AgentWire.SERVICE, "http://127.0.0.1:" + agentServer.port(), "", Duration.ofSeconds(5)));
        api = StackServer.over(
                client,
                FakeDirectories.updates(),
                () -> new StackApi.Nightly("04:45", List.of(), "05:15", List.of(), ZoneId.of("Europe/Berlin")),
                database);
        server = StackServer.start(api, 0);
    }

    private static AgentWire.Topology testTopology() {
        return new AgentWire.Topology(
                List.of(
                        new AgentWire.Service(
                                "smp",
                                null,
                                true,
                                true,
                                null,
                                null,
                                null,
                                null,
                                false,
                                List.of(),
                                AgentWire.ServiceGroup.GAME),
                        new AgentWire.Service(
                                "proxy",
                                null,
                                true,
                                false,
                                null,
                                null,
                                null,
                                null,
                                false,
                                List.of(),
                                AgentWire.ServiceGroup.NETWORK)),
                List.of());
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop();
        }
        if (api != null) {
            api.close();
        }
        if (agentServer != null) {
            agentServer.stop();
        }
    }

    @Test
    void nonLiveSaveMarksServiceAndClearsWhenContainerRestarts() throws Exception {
        DatabaseSettings.over(settingStore, "smp", Environment.of("NORDTAL"), log)
                .load(NON_LIVE);

        assertFalse(serviceFromTable("smp").has("restartPending"));
        assertFalse(singleService("smp").has("restartPending"));

        final String revision = readRevision("smp", "example");
        final HttpResponse<String> saved = put(
                "/api/setting-groups/smp/example",
                "{\"revision\":\"" + revision + "\",\"changes\":{\"motd\":\"Restart me\"}}");
        assertEquals(200, saved.statusCode(), saved.body());

        final JsonObject tablePending = serviceFromTable("smp").getAsJsonObject("restartPending");
        final JsonObject singlePending = singleService("smp").getAsJsonObject("restartPending");
        assertNotNull(tablePending);
        assertNotNull(singlePending);
        assertEquals(tablePending.get("since"), singlePending.get("since"));
        final JsonArray reasons = tablePending.getAsJsonArray("reasons");
        assertEquals(1, reasons.size());
        assertEquals("SETTING", reasons.get(0).getAsJsonObject().get("kind").getAsString());
        assertEquals("smp/example", reasons.get(0).getAsJsonObject().get("key").getAsString());

        final String resetRevision = JsonParser.parseString(saved.body())
                .getAsJsonObject()
                .getAsJsonObject("document")
                .get("revision")
                .getAsString();
        final HttpResponse<String> reset = put(
                "/api/setting-groups/smp/example",
                "{\"revision\":\"" + resetRevision + "\",\"changes\":{\"motd\":{\"reset\":\"Nordtal\"}}}");
        assertEquals(200, reset.statusCode(), reset.body());
        assertTrue(serviceFromTable("smp").has("restartPending"));

        smpStartedAt.set("2026-08-01T10:05:00.000000Z");

        assertFalse(serviceFromTable("smp").has("restartPending"));
        assertFalse(singleService("smp").has("restartPending"));
        assertTrue(restartMarkStore.listFor("smp").isEmpty());
    }

    @Test
    void networkNonLiveSaveMarksConsumersAndClearsEachIndependently() throws Exception {
        DatabaseSettings.over(settingStore, "steward", Environment.of("NORDTAL"), log)
                .load(SHARED);
        DatabaseSettings.over(settingStore, "smp", Environment.of("NORDTAL"), log)
                .load(SHARED);
        DatabaseSettings.over(settingStore, "proxy", Environment.of("NORDTAL"), log)
                .load(SHARED);

        final String revision = readRevision("network", "shared");
        final HttpResponse<String> saved = put(
                "/api/setting-groups/network/shared",
                "{\"revision\":\"" + revision + "\",\"changes\":{\"motd\":\"Network wide\"}}");
        assertEquals(200, saved.statusCode(), saved.body());

        assertTrue(serviceFromTable("smp").has("restartPending"));
        assertTrue(serviceFromTable("proxy").has("restartPending"));

        smpStartedAt.set("2026-08-01T10:10:00.000000Z");

        assertFalse(serviceFromTable("smp").has("restartPending"));
        assertTrue(serviceFromTable("proxy").has("restartPending"));
        assertTrue(restartMarkStore.listFor("smp").isEmpty());
        assertEquals(1, restartMarkStore.listFor("proxy").size());
    }

    @Test
    void markStoreFailureDoesNotAbortCaller() {
        final RestartMarkStore failing = new RestartMarkStore() {
            @Override
            public void mark(
                    final String service,
                    final SourceKind kind,
                    final String key,
                    final @Nullable Instant startedAt,
                    final Actor actor) {
                throw new IllegalStateException("database unavailable");
            }

            @Override
            public List<RestartMark> listFor(final String service) {
                return List.of();
            }

            @Override
            public List<RestartMark> listAll() {
                return List.of();
            }

            @Override
            public int clearApplied(final String service, final @Nullable Instant currentStartedAt) {
                return 0;
            }

            @Override
            public int clearService(final String service) {
                return 0;
            }
        };
        final AgentClient client = new AgentClient(new InternalClient(
                AgentWire.SERVICE, "http://127.0.0.1:" + agentServer.port(), "", Duration.ofSeconds(5)));
        final RestartMarks marks = new RestartMarks(failing, client, ServiceRowsRestartPendingTest::testTopology);

        assertDoesNotThrow(() -> marks.mark(
                "smp", RestartMarkStore.SourceKind.PLUGIN_FILE, "plugin/" + "a".repeat(300) + ".yml", Actor.STEWARD));
    }

    private AgentWire.Container container(final String name) {
        final String started = "smp".equals(name) ? smpStartedAt.get() : proxyStartedAt.get();
        return new AgentWire.Container(
                name,
                "id-" + name,
                "nordtal/" + name,
                null,
                "running",
                "Up",
                "healthy",
                started,
                null,
                List.of(),
                null,
                null,
                0);
    }

    private String readRevision(final String service, final String group) throws Exception {
        final HttpResponse<String> response = get("/api/setting-groups/" + service + "/" + group);
        assertEquals(200, response.statusCode(), response.body());
        return JsonParser.parseString(response.body())
                .getAsJsonObject()
                .get("revision")
                .getAsString();
    }

    private JsonObject serviceFromTable(final String name) throws Exception {
        final HttpResponse<String> response = get("/api/services");
        assertEquals(200, response.statusCode(), response.body());
        final JsonArray rows =
                JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("services");
        for (final var element : rows) {
            final JsonObject row = element.getAsJsonObject();
            if (name.equals(row.get("service").getAsString())) {
                return row;
            }
        }
        throw new AssertionError("missing service row " + name);
    }

    private JsonObject singleService(final String name) throws Exception {
        final HttpResponse<String> response = get("/api/services/" + name);
        assertEquals(200, response.statusCode(), response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private HttpResponse<String> get(final String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> put(final String path, final String body) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                        .PUT(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
