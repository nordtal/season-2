package eu.nordtal.season.steward.stack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.Sha256;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.audit.AuditEntry;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.ErrorHandlers;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.texts.WebTexts;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.plan.PluginFiles;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The plugin file routes from the browser's side: forwarded to the agent, a conflict kept, a save journaled. */
class PluginFilesForwardTest {

    @TempDir
    Path scratch;

    private AgentStandIn agent;
    private Javalin server;
    private StackApi api;
    private RestartMarkStore restartMarks;
    private Path config;
    private final List<AuditLine> journal = new ArrayList<>();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws IOException {
        config = scratch.resolve("volumes/smp/plugins/CoreProtect/config.yml");
        Files.createDirectories(config.getParent());
        Files.writeString(config, "use-mysql: false\n");
        final PluginFiles files = new PluginFiles(
                () -> List.of(new eu.nordtal.season.internalapi.agent.Topology.Service(
                        "smp", eu.nordtal.season.internalapi.agent.Topology.Kind.PAPER, List.of())),
                null,
                scratch.resolve("volumes"));
        agent = new AgentStandIn(scratch, 0, cfg -> {
            cfg.routes.get(AgentWire.PLUGIN_FILES, files::list);
            cfg.routes.get(AgentWire.PLUGIN_FILE, files::read);
            cfg.routes.post(AgentWire.PLUGIN_FILE, files::save);
        });
        final AgentClient client = new AgentClient(agent.client());
        final var database = TestDatabase.fresh().dataSource();
        restartMarks = RestartMarkStore.using(database);
        api = StackServer.over(
                client,
                FakeDirectories.updates(),
                () -> new StackApi.Nightly("04:45", List.of(), "05:15", List.of(), ZoneId.of("Europe/Berlin")),
                database);
        final Journaling journaling = new Journaling(recording(), ctx -> Optional.of(Actor.STEWARD));
        server = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(Json.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    ErrorHandlers.install(cfg, WebTexts.load().messages(), Messages.load("messages/database"));
                    api.register(cfg, StackServer.ALWAYS, new eu.nordtal.season.steward.EditorialWrites(database));
                    cfg.routes.afterMatched(journaling::write);
                })
                .start("127.0.0.1", 0);
    }

    @AfterEach
    void stop() throws IOException {
        if (server != null) {
            server.stop();
        }
        if (api != null) {
            api.close();
        }
        if (agent != null) {
            agent.close();
        }
    }

    private AuditDirectory recording() {
        return new AuditDirectory() {
            @Override
            public List<AuditEntry> recent(final int limit) {
                return List.of();
            }

            @Override
            public List<AuditEntry> entries(final List<UUID> ids) {
                return List.of();
            }

            @Override
            public Optional<AuditEntry> entry(final UUID id) {
                return Optional.empty();
            }

            @Override
            public void record(final AuditLine line) {
                journal.add(line);
            }
        };
    }

    private HttpResponse<String> send(final String method, final String path, final String body) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                        .method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static final String FILE = "/api/services/smp/plugin-file?plugin=CoreProtect&path=config.yml";

    @Test
    void theListAndTheTextComeThroughFromTheAgent() throws Exception {
        final JsonObject list = JsonParser.parseString(
                        send("GET", "/api/services/smp/plugin-files", null).body())
                .getAsJsonObject();
        assertEquals(
                "config.yml",
                list.getAsJsonArray("files")
                        .get(0)
                        .getAsJsonObject()
                        .get("path")
                        .getAsString());

        final JsonObject document =
                JsonParser.parseString(send("GET", FILE, null).body()).getAsJsonObject();
        assertEquals("use-mysql: false\n", document.get("text").getAsString());
        assertFalse(document.has("entries"), "plugin files open in raw code editor mode only");
    }

    @Test
    void invalidYamlIsRefusedWithLineAndColumnAndLeavesFileUnchanged() throws Exception {
        final String body =
                "{\"text\":\"use-mysql: [unclosed\\n\",\"revision\":\"" + Sha256.hex("use-mysql: false\n") + "\"}";

        final HttpResponse<String> refused = send("PUT", FILE, body);

        assertEquals(400, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("line"), refused.body());
        assertTrue(refused.body().contains("column"), refused.body());
        assertEquals("use-mysql: false\n", Files.readString(config));
        assertTrue(journal.isEmpty());
        assertTrue(restartMarks.listFor("smp").isEmpty());
    }

    @Test
    void invalidJsonIsRefusedWith400AndValidCommentsArePreservedInYaml() throws Exception {
        final Path jsonFile = scratch.resolve("volumes/smp/plugins/CoreProtect/settings.json");
        Files.writeString(jsonFile, "{\"enabled\": true}\n");
        final String jsonUrl = "/api/services/smp/plugin-file?plugin=CoreProtect&path=settings.json";
        final HttpResponse<String> badJson = send(
                "PUT",
                jsonUrl,
                "{\"text\":\"{\\\"enabled\\\": }\",\"revision\":\"" + Sha256.hex("{\"enabled\": true}\n") + "\"}");
        assertEquals(400, badJson.statusCode(), badJson.body());
        assertTrue(badJson.body().contains("Invalid JSON"), badJson.body());
        assertTrue(badJson.body().contains("line"), badJson.body());
        assertTrue(badJson.body().contains("column"), badJson.body());
        assertFalse(badJson.body().contains("https://"), badJson.body());
        assertFalse(badJson.body().contains("path $"), badJson.body());

        final String commented = "# keep this comment\nuse-mysql: true # inline comment\n";
        final HttpResponse<String> saved = send(
                "PUT",
                FILE,
                Json.encode(new PluginsForward.PluginFileEdit(commented, Sha256.hex("use-mysql: false\n"))));
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals(commented, Files.readString(config));
    }

    @Test
    void aSaveWritesTheFileAndIsJournaledAsASettingsSave() throws Exception {
        final String body =
                "{\"text\":\"use-mysql: true\\n\",\"revision\":\"" + Sha256.hex("use-mysql: false\n") + "\"}";

        final HttpResponse<String> saved = send("PUT", FILE, body);

        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals(
                "RESTART_REQUIRED",
                JsonParser.parseString(saved.body())
                        .getAsJsonObject()
                        .getAsJsonObject("reload")
                        .get("status")
                        .getAsString());
        assertEquals("use-mysql: true\n", Files.readString(config));
        assertEquals(1, journal.size());
        assertEquals(JournalAction.SAVE_SETTINGS, journal.getFirst().action());
        assertEquals(
                new JournalDetail.SettingsSaved("smp", "CoreProtect/config.yml"),
                journal.getFirst().detail());
        final List<RestartMarkStore.RestartMark> marks = restartMarks.listFor("smp");
        assertEquals(1, marks.size());
        assertEquals(RestartMarkStore.SourceKind.PLUGIN_FILE, marks.getFirst().kind());
        assertEquals("CoreProtect/config.yml", marks.getFirst().key());
    }

    @Test
    void aConflictReachesTheBrowserAsA409AndIsNotJournaled() throws Exception {
        final HttpResponse<String> refused =
                send("PUT", FILE, "{\"text\":\"use-mysql: true\\n\",\"revision\":\"" + Sha256.hex("older") + "\"}");

        assertEquals(409, refused.statusCode());
        assertFalse(JsonParser.parseString(refused.body()).getAsJsonObject().has("where"), refused.body());
        assertEquals("use-mysql: false\n", Files.readString(config));
        assertTrue(journal.isEmpty());
        assertTrue(restartMarks.listFor("smp").isEmpty());
    }

    @Test
    void aFileNotInTheListIsA404() throws Exception {
        assertEquals(
                404,
                send("GET", "/api/services/smp/plugin-file?plugin=CoreProtect&path=../../server.properties", null)
                        .statusCode());
    }
}
