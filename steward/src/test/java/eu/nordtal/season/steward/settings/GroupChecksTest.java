package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.steward.ErrorHandlers;
import eu.nordtal.season.steward.WireJson;
import eu.nordtal.season.steward.config.StewardSettings;
import eu.nordtal.season.steward.texts.WebTexts;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies that {@link SettingsApi#save} runs pure-data {@code checkedBy} validators before writing to PostgreSQL. */
class GroupChecksTest {

    private MemorySettingStore store;
    private List<String> trialCalls;
    private Javalin web;

    @BeforeEach
    void start() throws Exception {
        store = new MemorySettingStore();
        trialCalls = new ArrayList<>();
        store.settings("steward").load(NetworkSettings.PRICES);
        store.settings("steward").load(NetworkSettings.LANGUAGE_AND_TIME);
        store.settings("steward").load(NetworkSettings.PLAYERS);
        store.settings("steward").load(NetworkSettings.NPC_DIALOGUE);
        store.settings("steward").load(NetworkSettings.BACKUP);
        store.settings("steward").load(NetworkSettings.PRESTIGE);
        store.settings("steward").load(eu.nordtal.season.settings.Colours.GROUP);
        store.settings("steward").load(StewardSettings.webGroup());
        store.settings("steward").load(StewardSettings.stewardGroup());
        store.settings("steward").load(StewardSettings.alertsGroup());

        final SettingsApi api = new SettingsApi(
                store,
                new AgentClient(new InternalClient(AgentWire.SERVICE, "http://127.0.0.1:1", "", Duration.ofSeconds(1))),
                unread(),
                (service, change, actor) -> {
                    trialCalls.add(service + "/" + change.group());
                    return ServerTrial.Verdict.UNASKED;
                });
        web = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(WireJson.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    ErrorHandlers.install(cfg, WebTexts.load().messages(), Messages.load("messages/database"));
                    cfg.routes.post("/settings/{service}/{name}", ctx -> api.save(ctx, Actor.STEWARD));
                })
                .start("127.0.0.1", 0);
    }

    @AfterEach
    void stop() {
        if (web != null) {
            web.stop();
        }
    }

    @Test
    void networkPricesRefusesNonIncreasingTiersOnSaveWithoutWriting() throws Exception {
        final HttpResponse<String> response = save(
                SettingStore.NETWORK,
                "prices",
                "{\"tiers\":[{\"days\":7,\"price-cents\":500},{\"days\":30,\"price-cents\":400}]}");

        assertEquals(422, response.statusCode(), response.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());
        assertTrue(trialCalls.isEmpty());
    }

    @Test
    void networkLanguageAndTimeRefusesUnknownZoneOnSave() throws Exception {
        final HttpResponse<String> response =
                save(SettingStore.NETWORK, "language-and-time", "{\"default-time-zone\":\"Mars/Olympus\"}");

        assertEquals(422, response.statusCode(), response.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());
    }

    @Test
    void networkPlayersRefusesBlankCommandAllowlistEntryOnSave() throws Exception {
        final HttpResponse<String> response = save(SettingStore.NETWORK, "players", "{\"command-allowlist\":[\"/\"]}");

        assertEquals(422, response.statusCode(), response.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());
    }

    @Test
    void networkNpcDialogueRefusesOutOfRangeZoomOnSave() throws Exception {
        final HttpResponse<String> response = save(SettingStore.NETWORK, "npc-dialogue", "{\"zoom\":1.5}");

        assertEquals(422, response.statusCode(), response.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());
    }

    @Test
    void stewardWebRefusesMismatchedRelyingPartyIdOnSave() throws Exception {
        final HttpResponse<String> response =
                save("steward", "web", "{\"webauthn.relying-party-id\":\"other.example\"}");

        assertEquals(422, response.statusCode(), response.body());
        assertTrue(store.overrides(List.of("steward")).isEmpty());
    }

    @Test
    void networkBackupRefusesInvalidTimeOfDayAndAllowsBlank() throws Exception {
        final HttpResponse<String> refused = save(SettingStore.NETWORK, "backup", "{\"at\":\"25:99\"}");
        assertEquals(422, refused.statusCode(), refused.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());

        final HttpResponse<String> allowed = save(SettingStore.NETWORK, "backup", "{\"at\":\"\"}");
        assertEquals(200, allowed.statusCode(), allowed.body());
    }

    @Test
    void stewardUpdateRefusesInvalidTimeOfDayOnSave() throws Exception {
        final HttpResponse<String> refused = save("steward", "steward", "{\"update.at\":\"25:99\"}");
        assertEquals(422, refused.statusCode(), refused.body());
        assertTrue(store.overrides(List.of("steward")).isEmpty());
    }

    @Test
    void networkPrestigeAndColoursRefuseInvalidHexColourOnSave() throws Exception {
        final HttpResponse<String> prestige = save(SettingStore.NETWORK, "prestige", "{\"admin\":\"not-hex\"}");
        assertEquals(422, prestige.statusCode(), prestige.body());

        final HttpResponse<String> colours = save(SettingStore.NETWORK, "colours", "{\"good\":\"#12345\"}");
        assertEquals(422, colours.statusCode(), colours.body());
        assertTrue(store.overrides(List.of(SettingStore.NETWORK)).isEmpty());
    }

    @Test
    void stewardAlertsRefusesPercentageAboveOneHundredOnSave() throws Exception {
        final HttpResponse<String> refused = save("steward", "alerts", "{\"disk-percent\":105}");
        assertEquals(422, refused.statusCode(), refused.body());
        assertTrue(store.overrides(List.of("steward")).isEmpty());
    }

    private HttpResponse<String> save(final String service, final String name, final String changes) throws Exception {
        final String revision = SettingsDocument.revisionOf(store.overrides(List.of(service)).stream()
                .filter(v -> v.group().equals(name))
                .toList());
        final String body = "{\"revision\":\"" + revision + "\",\"changes\":" + changes + "}";
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(
                                        "http://127.0.0.1:" + web.port() + "/settings/" + service + "/" + name))
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    private static MessageOverrideStore unread() {
        return (MessageOverrideStore) Proxy.newProxyInstance(
                MessageOverrideStore.class.getClassLoader(),
                new Class<?>[] {MessageOverrideStore.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                });
    }
}
