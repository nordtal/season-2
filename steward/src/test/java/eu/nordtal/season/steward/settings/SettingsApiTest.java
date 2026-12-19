package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.steward.ErrorHandlers;
import eu.nordtal.season.steward.PackagedCatalog;
import eu.nordtal.season.steward.WireJson;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.steward.texts.WebTexts;
import eu.nordtal.season.stewardagent.config.AgentSettings;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tests that a save is refused by the rules the spec declares before the server is asked, and how it is answered. */
class SettingsApiTest {

    private static final Group<ExampleGroupSpec> EXAMPLE = Group.of("example", ExampleGroupSpec.class);

    private final MemorySettingStore store = new MemorySettingStore();
    private final List<String> asked = new ArrayList<>();
    private final List<String> restartMarks = new ArrayList<>();
    private ServerTrial.Verdict verdict = new ServerTrial.Verdict(ServerTrial.Verdict.Kind.TAKEN, null);
    private Javalin web = Javalin.create();

    @AfterEach
    void stop() {
        web.stop();
    }

    @Test
    void aBadRequestReturnsJsonErrorEvenWithoutAnAcceptHeader() throws Exception {
        store.settings("smp").load(EXAMPLE);

        final HttpResponse<String> answer = save("{\"stages\":[{\"key\":\"first\",\"obsolete\":1}]}");

        assertEquals(400, answer.statusCode());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("stages has no field obsolete", body.get("error").getAsString());
    }

    @Test
    void aBrokenRuleIsRefusedWithItsSettingAndRuleBeforeTheServerIsAsked() throws Exception {
        store.settings("smp").load(EXAMPLE);

        final HttpResponse<String> answer = save("{\"max-players\": 0}");

        assertEquals(422, answer.statusCode());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("SETTINGS_REFUSED", body.get("code").getAsString());
        assertEquals(
                JsonParser.parseString("{\"setting\":\"max-players\",\"entries\":[],\"rule\":\"POSITIVE\"}"),
                body.get("refusal"));
        assertTrue(body.get("error").getAsString().contains("max-players must be greater than zero"), answer.body());
        assertEquals(List.of(), asked, "the server is not asked about a change its rules refuse");
        assertEquals(List.of(), store.overrides(List.of("smp")));
    }

    @Test
    void aBreachInAnEntryNamesTheEntryByItsIndex() throws Exception {
        store.settings("smp").load(EXAMPLE);

        final HttpResponse<String> answer =
                save("{\"stages\": [{\"key\": \"a\"}, {\"key\": \"b\"}, {\"key\": \"a\"}]}");

        assertEquals(422, answer.statusCode());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals(
                JsonParser.parseString(
                        "{\"setting\":\"stages.key\",\"entries\":[2],\"rule\":\"UNIQUE\",\"value\":\"a\"}"),
                body.get("refusal"));
        assertTrue(body.get("error").getAsString().contains("stages[2].key contains a more than once"), answer.body());
    }

    @Test
    void anEntryIsCheckedWithTheFieldsItLacksFromItsTemplateAsTheServerReadsIt() throws Exception {
        store.settings("smp").load(EXAMPLE);

        final HttpResponse<String> answer = save("{\"stages\": [{\"kind\": \"GIVEN\"}, {\"kind\": \"GIVEN\"}]}");

        assertEquals(422, answer.statusCode());
        assertEquals(
                JsonParser.parseString(
                        "{\"setting\":\"stages.key\",\"entries\":[1],\"rule\":\"UNIQUE\",\"value\":\"\"}"),
                JsonParser.parseString(answer.body()).getAsJsonObject().get("refusal"));
    }

    @Test
    void aSettingTheEnvironmentHoldsIsRefusedBeforeTheServerIsAsked() throws Exception {
        store.settings(
                        "smp",
                        Environment.of("NORDTAL").withMain("example").reading(Map.of("NORDTAL_MAX_PLAYERS", "5")::get))
                .load(EXAMPLE);

        store.set("smp", "example", "max-players", "10");
        final var held = store.overrides(List.of("smp"));

        final HttpResponse<String> answer = save("{\"max-players\": 20}");
        assertEquals(422, answer.statusCode(), answer.body());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("SETTINGS_REFUSED", body.get("code").getAsString());
        assertEquals(
                JsonParser.parseString("{\"setting\":\"max-players\",\"entries\":[],\"rule\":\"VALID\","
                        + "\"value\":\"NORDTAL_MAX_PLAYERS\",\"reason\":\"steward.settings.pinned\"}"),
                body.get("refusal"));
        assertTrue(body.get("error").getAsString().contains("NORDTAL_MAX_PLAYERS"), answer.body());
        assertEquals(List.of(), asked);
        assertEquals(held, store.overrides(List.of("smp")));
    }

    @Test
    void resettingAnOverrideEqualToTheDefaultRemovesItsStoredRow() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.set("smp", "example", "motd", "Nordtal");

        final HttpResponse<String> answer = save("{\"motd\": {\"reset\": \"Nordtal\"}}");

        assertEquals(200, answer.statusCode(), answer.body());
        assertEquals(List.of("smp"), asked);
        assertEquals(List.of(), store.overrides(List.of("smp")));
    }

    @Test
    void theServersRefusalCarriesTheSettingAndRuleItNamed() throws Exception {
        store.settings("smp").load(EXAMPLE);
        verdict = new ServerTrial.Verdict(
                ServerTrial.Verdict.Kind.REFUSED,
                ServerRefusal.SETTINGS_REFUSED
                        .with("smp", "stages", SettingRule.OBJECTIVE_NAMES, "stone_axes")
                        .message());

        final HttpResponse<String> answer = save("{\"motd\": \"Welcome\"}");

        assertEquals(422, answer.statusCode());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals(
                JsonParser.parseString("{\"setting\":\"stages\",\"entries\":[],\"rule\":\"OBJECTIVE_NAMES\","
                        + "\"value\":\"stone_axes\"}"),
                body.get("refusal"));
        assertTrue(body.get("error").getAsString().contains("stone_axes names something"), answer.body());
    }

    @Test
    void deployOnlySecretsAreAbsentFromPublishedSettingsGroups() throws Exception {
        store.settings("steward").load(Group.of("web", WebSpec.class));
        store.set("steward", "web", "discord.client-secret", "stored-discord-secret");
        store.settings("steward-agent").load(AgentSettings.runsGroup());
        store.set("steward-agent", "runs", "github-token", "stored-github-token");

        startServer();

        final HttpResponse<String> webAnswer = read("steward", "web");
        assertEquals(200, webAnswer.statusCode());
        assertFalse(webAnswer.body().contains("stored-discord-secret"), webAnswer.body());
        assertFalse(webAnswer.body().contains("\"discord.client-secret\""), webAnswer.body());

        final HttpResponse<String> runsAnswer = read("steward-agent", "runs");
        assertEquals(200, runsAnswer.statusCode());
        assertFalse(runsAnswer.body().contains("stored-github-token"), runsAnswer.body());
        assertFalse(runsAnswer.body().contains("\"github-token\""), runsAnswer.body());
    }

    @Test
    void theGroupListCarriesEachChangedValueByItsPathAndNoSecret() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.set("smp", "example", "motd", "Hi");
        store.set("smp", "example", "token", "stored-token");
        store.settings("steward").load(Group.of("web", WebSpec.class));

        final Map<String, Map<String, JsonElement>> overrides = api().summaries().stream()
                .collect(Collectors.toMap(SettingsDocument.Location::path, SettingsDocument.Location::overrides));

        assertEquals(Map.of("motd", JsonParser.parseString("\"Hi\"")), overrides.get("smp/example"));
        assertEquals(Map.of(), overrides.get("steward/web"));
    }

    @Test
    void theGroupListCarriesEnvironmentPinnedPathsFromPublisherAndConsumers() throws Exception {
        store.settings(
                        "smp",
                        Environment.of("NORDTAL").withMain("example").reading(Map.of("NORDTAL_MAX_PLAYERS", "5")::get))
                .load(EXAMPLE);
        store.reportConsumer("smp", "example", "proxy", List.of("motd"));

        final Map<String, List<String>> env = api().summaries().stream()
                .collect(Collectors.toMap(SettingsDocument.Location::path, SettingsDocument.Location::environment));

        assertEquals(List.of("max-players", "motd"), env.get("smp/example"));
    }

    @Test
    void liveVersionsChangeWhenSecretRowOrConsumerEnvironmentLockChanges() throws Exception {
        store.settings("smp").load(EXAMPLE);
        final SettingsApi api = api();

        final List<SettingsApi.GroupVersion> baseline = api.liveVersions();
        final List<SettingsDocument.Location> baselineSummaries = api.summaries();

        store.set("smp", "example", "token", "secret-v1");
        final List<SettingsApi.GroupVersion> afterSecret = api.liveVersions();
        assertEquals(baselineSummaries, api.summaries(), "summaries omit secret rows");
        assertNotEquals(baseline, afterSecret, "live version changes when a secret row changes");

        store.set("smp", "example", "token", "secret-v2");
        final List<SettingsApi.GroupVersion> afterSecretUpdate = api.liveVersions();
        assertNotEquals(afterSecret, afterSecretUpdate, "live version changes when a secret row updates");

        store.reportConsumer("smp", "example", "proxy", List.of("max-players"));
        final List<SettingsApi.GroupVersion> afterConsumerEnv = api.liveVersions();
        assertNotEquals(afterSecretUpdate, afterConsumerEnv, "live version changes when a consumer env lock changes");
        assertEquals(List.of("max-players"), afterConsumerEnv.getFirst().environment());
    }

    @Test
    void batchSaveCommitsAtomicallyAndRollsBackOnRevisionConflict() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.settings("steward").load(Group.of("web", WebSpec.class));
        final String smpRev = SettingsDocument.revisionOf(store.overrides(List.of("smp")));
        final String webRev = SettingsDocument.revisionOf(store.overrides(List.of("steward")));

        startServer();

        final String conflictBody = "{\"groups\":["
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + smpRev
                + "\",\"changes\":{\"motd\":\"Hi\"}},"
                + "{\"service\":\"steward\",\"name\":\"web\",\"revision\":\"stale\",\"changes\":{\"session-days\":14}}"
                + "]}";
        final HttpResponse<String> conflict = putBatch(conflictBody);
        assertEquals(409, conflict.statusCode());
        assertEquals(
                "steward/web",
                JsonParser.parseString(conflict.body())
                        .getAsJsonObject()
                        .get("group")
                        .getAsString());
        assertEquals(List.of(), asked);
        assertEquals(List.of(), store.overrides(List.of("smp")), "first group rolled back on second conflict");

        final String okBody = "{\"groups\":["
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + smpRev
                + "\",\"changes\":{\"motd\":\"Hi\"}},"
                + "{\"service\":\"steward\",\"name\":\"web\",\"revision\":\"" + webRev
                + "\",\"changes\":{\"session-days\":14}}"
                + "]}";
        final HttpResponse<String> ok = putBatch(okBody);
        assertEquals(200, ok.statusCode(), ok.body());
        assertEquals(1, store.overrides(List.of("smp")).size());
        assertEquals(1, store.overrides(List.of("steward")).size());
    }

    @Test
    void aBatchWithAnEnvironmentPinnedWriteRefusesTheWholeBatchBeforeTrial() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.settings("steward").load(Group.of("web", WebSpec.class));
        store.reportConsumer("smp", "example", "proxy", List.of("max-players"));
        final String revision = SettingsDocument.revisionOf(List.of());
        startServer();

        final HttpResponse<String> answer = putBatch("""
                {"groups":[
                  {"service":"steward","name":"web","revision":"%s","changes":{"session-days":14}},
                  {"service":"smp","name":"example","revision":"%s","changes":{"max-players":24}}
                ]}
                """.formatted(revision, revision));

        assertEquals(422, answer.statusCode(), answer.body());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("SETTINGS_REFUSED", body.get("code").getAsString(), answer.body());
        assertEquals("smp/example", body.get("group").getAsString(), answer.body());
        assertEquals(
                JsonParser.parseString("{\"setting\":\"max-players\",\"entries\":[],\"rule\":\"VALID\","
                        + "\"reason\":\"steward.settings.pinned\"}"),
                body.get("refusal"));
        assertTrue(body.get("error").getAsString().contains("set by the deployment"), answer.body());
        assertEquals(List.of(), asked);
        assertEquals(List.of(), store.overrides(List.of("smp", "steward")));
    }

    @Test
    void aSingleAndBatchSaveOfAPinnedSettingWithValidSiblingChangesRefuseWithoutWriting() throws Exception {
        store.settings(
                        "smp",
                        Environment.of("NORDTAL_SMP").reading(Map.of("NORDTAL_SMP_EXAMPLE_MAX_PLAYERS", "42")::get))
                .load(EXAMPLE);
        final String revision = SettingsDocument.revisionOf(List.of());
        startServer();

        final HttpResponse<String> single = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + "/settings/smp/example"))
                                .POST(HttpRequest.BodyPublishers.ofString("""
                                        {"revision":"%s","changes":{"max-players":10,"motd":"Updated"}}
                                        """.formatted(revision)))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(422, single.statusCode(), single.body());
        final JsonObject singleBody = JsonParser.parseString(single.body()).getAsJsonObject();
        assertEquals(
                "NORDTAL_SMP_EXAMPLE_MAX_PLAYERS",
                singleBody.getAsJsonObject("refusal").get("value").getAsString());
        assertEquals(List.of(), asked);
        assertEquals(List.of(), store.overrides(List.of("smp")));

        final HttpResponse<String> batch = putBatch("""
                {"groups":[
                  {"service":"smp","name":"example","revision":"%s","changes":{"max-players":10,"motd":"Updated"}}
                ]}
                """.formatted(revision));
        assertEquals(422, batch.statusCode(), batch.body());
        final JsonObject batchBody = JsonParser.parseString(batch.body()).getAsJsonObject();
        assertEquals("smp/example", batchBody.get("group").getAsString());
        assertEquals(
                "NORDTAL_SMP_EXAMPLE_MAX_PLAYERS",
                batchBody.getAsJsonObject("refusal").get("value").getAsString());
        assertEquals(List.of(), asked);
        assertEquals(List.of(), store.overrides(List.of("smp")));
    }

    @Test
    void aBatchRefusalNamesTheGroupItRefused() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.settings("steward").load(Group.of("web", WebSpec.class));
        final String smpRev = SettingsDocument.revisionOf(store.overrides(List.of("smp")));
        final String webRev = SettingsDocument.revisionOf(store.overrides(List.of("steward")));

        startServer();

        final HttpResponse<String> answer = putBatch("{\"groups\":["
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + smpRev
                + "\",\"changes\":{\"motd\":\"Hi\"}},"
                + "{\"service\":\"steward\",\"name\":\"web\",\"revision\":\"" + webRev
                + "\",\"changes\":{\"session-days\":0}}"
                + "]}");

        assertEquals(422, answer.statusCode(), answer.body());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("steward/web", body.get("group").getAsString(), answer.body());
        assertEquals(
                "session-days", body.getAsJsonObject("refusal").get("setting").getAsString());
    }

    @Test
    void aBatchRefusalFromACustomValidatorNamesTheGroupAndLeavesTheOtherDraftUnwritten() throws Exception {
        store.settings("smp").load(EXAMPLE);
        store.settings("steward").load(NetworkSettings.LANGUAGE_AND_TIME);
        final String revision = SettingsDocument.revisionOf(List.of());
        startServer();

        final HttpResponse<String> answer = putBatch("""
                {"groups":[
                  {"service":"smp","name":"example","revision":"%s","changes":{"motd":"Hi"}},
                  {"service":"network","name":"language-and-time","revision":"%s",
                   "changes":{"default-time-zone":"Invalid/Zone"}}
                ]}
                """.formatted(revision, revision));

        assertEquals(422, answer.statusCode(), answer.body());
        final JsonObject body = JsonParser.parseString(answer.body()).getAsJsonObject();
        assertEquals("network/language-and-time", body.get("group").getAsString());
        assertTrue(body.get("error").getAsString().contains("Invalid/Zone"));
        assertTrue(store.overrides(List.of("smp", "network")).isEmpty());
    }

    @Test
    void theRetiredDefaultLanguageIsAbsentAndCannotBeWritten() throws Exception {
        store.settings("steward").load(NetworkSettings.LANGUAGE_AND_TIME);
        store.set("network", "language-and-time", "default-language", "en");
        final var held = store.overrides(List.of("network"));
        final String revision = SettingsDocument.revisionOf(held);
        startServer();

        final HttpResponse<String> current = read("network", "language-and-time");
        assertEquals(200, current.statusCode(), current.body());
        assertFalse(current.body().contains("\"default-language\""), current.body());

        final HttpResponse<String> answer = putBatch("""
                {"groups":[
                  {"service":"network","name":"language-and-time","revision":"%s",
                   "changes":{"default-language":"de"}}
                ]}
                """.formatted(revision));

        assertEquals(400, answer.statusCode(), answer.body());
        assertEquals(List.of(), asked);
        assertEquals(held, store.overrides(List.of("network")));
    }

    @Test
    void aBatchSaveRejectsDuplicateGroups() throws Exception {
        store.settings("smp").load(EXAMPLE);
        final String smpRev = SettingsDocument.revisionOf(store.overrides(List.of("smp")));

        startServer();

        final HttpResponse<String> answer = putBatch("{\"groups\":["
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + smpRev
                + "\",\"changes\":{\"motd\":\"First\"}},"
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + smpRev
                + "\",\"changes\":{\"motd\":\"Second\"}}"
                + "]}");

        assertEquals(400, answer.statusCode(), answer.body());
        assertEquals(List.of(), store.overrides(List.of("smp")));
    }

    @Test
    void nonLiveSaveAndResetMarkRestartWhileLiveSaveDoesNot() throws Exception {
        final Group<ExampleGroupSpec> live =
                Group.of("live", ExampleGroupSpec.class).whileRunning();
        store.settings("smp").load(EXAMPLE);
        store.settings("smp").load(live);

        final HttpResponse<String> saved = save("{\"motd\": \"Changed\"}");
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals(List.of("smp:SETTING:smp/example"), restartMarks);

        restartMarks.clear();
        final String resetRevision = JsonParser.parseString(saved.body())
                .getAsJsonObject()
                .getAsJsonObject("document")
                .get("revision")
                .getAsString();
        final HttpResponse<String> reset = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + "/settings/smp/example"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"revision\":\"" + resetRevision
                                        + "\",\"changes\":{\"motd\":{\"reset\":\"Nordtal\"}}}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(200, reset.statusCode(), reset.body());
        assertEquals(List.of("smp:SETTING:smp/example"), restartMarks);

        restartMarks.clear();
        final String liveRevision = JsonParser.parseString(read("smp", "live").body())
                .getAsJsonObject()
                .get("revision")
                .getAsString();
        final HttpResponse<String> liveSaved = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + "/settings/smp/live"))
                                .POST(HttpRequest.BodyPublishers.ofString(
                                        "{\"revision\":\"" + liveRevision + "\",\"changes\":{\"motd\":\"Instant\"}}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(200, liveSaved.statusCode(), liveSaved.body());
        assertEquals(List.of(), restartMarks);
    }

    @Test
    void networkNonLiveSaveMarksEachConsumerService() throws Exception {
        final Group<ExampleGroupSpec> shared =
                Group.of("shared", ExampleGroupSpec.class).networkWide();
        store.settings("steward").load(shared);
        store.settings("smp").load(shared);
        store.settings("proxy").load(shared);
        startServer();
        final String revision = JsonParser.parseString(read("network", "shared").body())
                .getAsJsonObject()
                .get("revision")
                .getAsString();

        final HttpResponse<String> answer = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(
                                        URI.create("http://127.0.0.1:" + web.port() + "/settings/network/shared"))
                                .POST(HttpRequest.BodyPublishers.ofString(
                                        "{\"revision\":\"" + revision + "\",\"changes\":{\"motd\":\"Shared\"}}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        assertEquals(200, answer.statusCode(), answer.body());
        assertEquals(
                List.of("proxy:SETTING:network/shared", "smp:SETTING:network/shared", "steward:SETTING:network/shared"),
                restartMarks);
    }

    @Test
    void batchSaveMarksNonLiveGroupsAndSkipsLiveOnes() throws Exception {
        final Group<ExampleGroupSpec> live =
                Group.of("live", ExampleGroupSpec.class).whileRunning();
        store.settings("smp").load(EXAMPLE);
        store.settings("smp").load(live);
        final String rev = SettingsDocument.revisionOf(store.overrides(List.of("smp")));
        startServer();

        final HttpResponse<String> answer = putBatch("{\"groups\":["
                + "{\"service\":\"smp\",\"name\":\"example\",\"revision\":\"" + rev
                + "\",\"changes\":{\"motd\":\"Restart\"}},"
                + "{\"service\":\"smp\",\"name\":\"live\",\"revision\":\"" + rev
                + "\",\"changes\":{\"motd\":\"Live\"}}"
                + "]}");

        assertEquals(200, answer.statusCode(), answer.body());
        assertEquals(List.of("smp:SETTING:smp/example"), restartMarks);
    }

    private SettingsApi api() {
        return new SettingsApi(
                store,
                PackagedCatalog.uncached(new AgentClient(
                        new InternalClient(AgentWire.SERVICE, "http://127.0.0.1:1", "", Duration.ofSeconds(1)))),
                unread(),
                (service, change, actor) -> {
                    asked.add(service);
                    return verdict;
                },
                null,
                (service, kind, key, actor) -> restartMarks.add(service + ":" + kind + ":" + key));
    }

    private void startServer() {
        final SettingsApi api = api();
        web = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(WireJson.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    ErrorHandlers.install(cfg, WebTexts.load().messages(), Messages.load("messages/database"));
                    cfg.routes.get("/settings/{service}/{name}", api::one);
                    cfg.routes.post("/settings/{service}/{name}", ctx -> api.save(ctx, Actor.STEWARD));
                    cfg.routes.put(
                            "/settings", ctx -> ctx.json(api.saveBatch(api.parseBatch(ctx.body()), Actor.STEWARD)));
                })
                .start("127.0.0.1", 0);
    }

    private HttpResponse<String> putBatch(final String body) throws Exception {
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + "/settings"))
                                .PUT(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> read(final String service, final String name) throws Exception {
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(
                                        "http://127.0.0.1:" + web.port() + "/settings/" + service + "/" + name))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> save(final String changes) throws Exception {
        final String revision = SettingsDocument.revisionOf(
                store.overrides(List.of("smp")).stream().toList());
        startServer();
        final String body = "{\"revision\": \"" + revision + "\", \"changes\": " + changes + "}";
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + "/settings/smp/example"))
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    /** A store of overrides that no refused save reads. */
    private static MessageOverrideStore unread() {
        return (MessageOverrideStore) Proxy.newProxyInstance(
                MessageOverrideStore.class.getClassLoader(),
                new Class<?>[] {MessageOverrideStore.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
