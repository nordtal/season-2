package eu.nordtal.season.steward.messages;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Documents;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.steward.ErrorHandlers;
import eu.nordtal.season.steward.texts.WebTexts;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.PluginJars;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests {@link TranslationBlocksApi} catalog, admin block CRUD, usage guard, versions and check integration. */
class TranslationBlocksApiIntegrationTest {

    private static final Gson GSON = Json.gson();

    private static final String NOTICE_DOC = """
            {"parts":[{"type":"TEXT","lines":[{"text":{"en":"Notice","de":"Hinweis"}}]}]}""";

    private Path scratch;
    private AgentStandIn agent;
    private Javalin app;
    private HttpClient http;
    private int port;
    private AnnouncementBook announcements;

    @BeforeEach
    void start() throws IOException {
        scratch = Files.createTempDirectory(Path.of("/tmp"), "blocks");
        agent = new AgentStandIn(scratch, 0, config -> {});
        seedPluginJar();

        final DataSource database = TestDatabase.fresh().dataSource();
        final AgentClient client = new AgentClient(agent.client());
        final SettingStore settings = SettingStore.using(database);
        final MessageOverrideStore overrides = MessageOverrideStore.using(database);
        final AdminBlockStore adminBlocks = AdminBlockStore.using(database);
        final DocumentStore documentStore = DocumentStore.using(database);
        announcements = AnnouncementBook.using(database);
        final eu.nordtal.season.steward.PackagedCatalog catalog =
                eu.nordtal.season.steward.PackagedCatalog.uncached(client);
        final DocumentsApi documents = new DocumentsApi(catalog, documentStore, settings, overrides, adminBlocks);
        final MessagesApi messages =
                new MessagesApi(catalog, overrides, settings, documents, announcements::all, announcements::templates);
        final TranslationBlocksApi blocks = new TranslationBlocksApi(adminBlocks, messages, documents);

        app = Javalin.create(config -> {
                    config.jsonMapper(new JavalinGson(Json.gson(), true));
                    ErrorHandlers.install(config, WebTexts.load().messages(), Messages.load("messages/database"));
                    config.routes.get("/api/translation-blocks", blocks::list);
                    config.routes.put("/api/translation-blocks/{key}", ctx -> blocks.save(ctx, Actor.STEWARD));
                    config.routes.delete("/api/translation-blocks/{key}", ctx -> blocks.remove(ctx, Actor.STEWARD));
                    config.routes.get("/api/translation-blocks/{key}/versions", blocks::versions);
                    config.routes.post(
                            "/api/translation-blocks/{key}/versions/{id}/restore",
                            ctx -> blocks.restore(ctx, Actor.STEWARD));
                    config.routes.get("/api/message-check", messages::check);
                    config.routes.put("/api/messages", ctx -> messages.save(ctx, Actor.STEWARD));
                    config.routes.get("/api/documents", documents::list);
                    config.routes.put("/api/documents/{namespace}/{name}", ctx -> documents.save(ctx, Actor.STEWARD));
                })
                .start("127.0.0.1", 0);
        port = app.port();
        http = HttpClient.newHttpClient();
    }

    private void seedPluginJar() throws IOException {
        final DocumentDeclaration declaration = new DocumentDeclaration(
                "discord",
                "notice",
                "Notice",
                false,
                "General",
                DocumentSpec.Shape.MESSAGE,
                0,
                Map.of("wait", new Value("number", "5", null)),
                List.of());
        PluginJars.smp(
                agent.configs.resolve("smp/smp-0.9.1.jar"),
                Map.of(
                        "messages/terms/en.properties",
                        "terms.access=access\n",
                        "messages/terms/de.properties",
                        "terms.access=Zugang\n",
                        "messages/terms/schema.json",
                        """
                        {"bundle":"terms","messages":[
                          {"key":"terms.access","name":"Access","format":"PLAIN","shown":["CHAT"],"section":[],"args":[]}
                        ],"contexts":{},"globals":[]}
                        """,
                        "messages/smp/en.properties",
                        "fail=Failed.\n",
                        "messages/smp/de.properties",
                        "fail=Fehlgeschlagen.\n",
                        "messages/smp/schema.json",
                        """
                        {"bundle":"smp","messages":[
                          {"key":"fail","name":"Fail","format":"MINIMESSAGE","shown":["CHAT"],"section":[],
                           "args":[{"name":"wait","kind":"number","example":"5","action":false}]}
                        ],"contexts":{},"globals":[]}
                        """,
                        Documents.declarations("discord"),
                        Json.encode(List.of(declaration)),
                        Documents.resource("discord", "notice"),
                        NOTICE_DOC));
    }

    @AfterEach
    void stop() throws IOException {
        if (app != null) {
            app.stop();
        }
        agent.close();
        try (var files = Files.walk(scratch)) {
            files.sorted(Comparator.reverseOrder())
                    .forEach(path -> path.toFile().delete());
        }
    }

    @Test
    void catalogListsPackagedAndAdminBlocksWithExamplesAndChecksResolveAdminBlocks() throws Exception {
        final JsonObject created = createTryAgainBlock();

        final JsonObject packaged = findBlock(created, "terms.access");
        assertFalse(packaged.get("custom").getAsBoolean());
        assertEquals("access", packaged.getAsJsonObject("examples").get("en").getAsString());
        assertEquals("Zugang", packaged.getAsJsonObject("examples").get("de").getAsString());

        final JsonObject custom = findBlock(created, "snippets.try-again");
        assertTrue(custom.get("custom").getAsBoolean());
        assertEquals(
                "Try again in 5 minutes.",
                custom.getAsJsonObject("examples").get("en").getAsString());
        assertEquals(
                "Versuche es in 5 Minuten erneut.",
                custom.getAsJsonObject("examples").get("de").getAsString());

        final JsonArray checkProblems = GSON.fromJson(
                send(
                        "GET",
                        "/api/message-check?bundle=smp/smp&key=fail&text=Failed.+%7B@snippets.try-again,+minutes%3Dwait%7D",
                        "",
                        200),
                JsonArray.class);
        assertEquals(0, checkProblems.size(), checkProblems.toString());

        send("PUT", "/api/documents/discord/notice", """
                {"parts":[{"type":"TEXT","lines":[{"text":{
                  "en":"{@snippets.try-again, minutes=wait}",
                  "de":"{@snippets.try-again, minutes=wait}"
                }}]}]}
                """, 200);
    }

    @Test
    void editRestoreAndDeleteRespectUsageGuards() throws Exception {
        createTryAgainBlock();
        send("PUT", "/api/documents/discord/notice", """
                {"parts":[{"type":"TEXT","lines":[{"text":{
                  "en":"{@snippets.try-again, minutes=wait}",
                  "de":"{@snippets.try-again, minutes=wait}"
                }}]}]}
                """, 200);

        final String refused = send("DELETE", "/api/translation-blocks/snippets.try-again", "", 400);
        assertTrue(refused.contains("discord/notice"), refused);

        send("PUT", "/api/translation-blocks/snippets.try-again", """
                {
                  "name": "Try again updated",
                  "parameters": [{"name": "minutes", "kind": "number", "example": "10"}],
                  "texts": {
                    "en": "Please wait {minutes} minutes.",
                    "de": "Warte {minutes} Minuten."
                  }
                }
                """, 200);
        final JsonArray versions = GSON.fromJson(
                send("GET", "/api/translation-blocks/snippets.try-again/versions", "", 200), JsonArray.class);
        assertEquals(2, versions.size());
        final long firstVersionId = versions.get(1).getAsJsonObject().get("id").getAsLong();

        final JsonObject restored = GSON.fromJson(
                send(
                        "POST",
                        "/api/translation-blocks/snippets.try-again/versions/" + firstVersionId + "/restore",
                        "",
                        200),
                JsonObject.class);
        assertEquals(
                "Try again in 5 minutes.",
                findBlock(restored, "snippets.try-again")
                        .getAsJsonObject("examples")
                        .get("en")
                        .getAsString());

        send("PUT", "/api/documents/discord/notice", NOTICE_DOC, 200);
        final long announcementId = announcements.create(Document.decode("""
                        {"parts":[{"type":"TEXT","lines":[{"text":{"en":"{@snippets.try-again, minutes=5}"}}]}]}"""), Map.of());
        final String refusedByAnnouncement = send("DELETE", "/api/translation-blocks/snippets.try-again", "", 400);
        assertTrue(refusedByAnnouncement.contains("announcement #" + announcementId), refusedByAnnouncement);

        announcements.delete(announcementId);
        final JsonObject afterDelete =
                GSON.fromJson(send("DELETE", "/api/translation-blocks/snippets.try-again", "", 200), JsonObject.class);
        assertTrue(afterDelete.getAsJsonArray("blocks").asList().stream()
                .noneMatch(e -> "snippets.try-again"
                        .equals(e.getAsJsonObject().get("key").getAsString())));
    }

    private JsonObject createTryAgainBlock() throws Exception {
        return GSON.fromJson(send("PUT", "/api/translation-blocks/snippets.try-again", """
                {
                  "name": "Try again",
                  "parameters": [{"name": "minutes", "kind": "number", "example": "5"}],
                  "texts": {
                    "en": "Try again in {minutes} minutes.",
                    "de": "Versuche es in {minutes} Minuten erneut."
                  }
                }
                """, 200), JsonObject.class);
    }

    private static JsonObject findBlock(final JsonObject catalog, final String key) {
        for (final JsonElement element : catalog.getAsJsonArray("blocks")) {
            final JsonObject obj = element.getAsJsonObject();
            if (key.equals(obj.get("key").getAsString())) {
                return obj;
            }
        }
        throw new AssertionError("block not found: " + key + " in " + catalog);
    }

    private String send(final String method, final String path, final String body, final int expectedStatus)
            throws Exception {
        final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(
                        method,
                        body.isEmpty()
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(body, UTF_8));
        if (!body.isEmpty()) {
            builder.header("Content-Type", "application/json");
        }
        if (!method.equals("GET") && path.startsWith("/api/translation-blocks/")) {
            final String key =
                    path.substring("/api/translation-blocks/".length()).replaceFirst("/.*$", "");
            final JsonObject catalog = GSON.fromJson(send("GET", "/api/translation-blocks", "", 200), JsonObject.class);
            catalog.getAsJsonArray("blocks").asList().stream()
                    .map(JsonElement::getAsJsonObject)
                    .filter(block -> key.equals(block.get("key").getAsString()) && block.has("revision"))
                    .findFirst()
                    .ifPresent(block ->
                            builder.header("If-Match", block.get("revision").getAsString()));
        }
        if (method.equals("PUT") && path.equals("/api/documents/discord/notice")) {
            final JsonObject documents = GSON.fromJson(send("GET", "/api/documents", "", 200), JsonObject.class);
            builder.header(
                    "If-Match",
                    documents
                            .getAsJsonArray("documents")
                            .get(0)
                            .getAsJsonObject()
                            .get("revision")
                            .getAsString());
        }
        final HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(UTF_8));
        assertEquals(expectedStatus, response.statusCode(), method + " " + path + " -> " + response.body());
        return response.body();
    }
}
