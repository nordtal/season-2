package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.ErrorHandlers;
import eu.nordtal.season.steward.PackagedCatalog;
import eu.nordtal.season.steward.WireJson;
import eu.nordtal.season.steward.game.GameActions;
import eu.nordtal.season.steward.game.MilestonesEditorRead;
import eu.nordtal.season.steward.game.TrackNames;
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
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Verifies server-owned milestone keys, coupled Border and Track validation, offline trials and composite reads. */
class CoupledMilestonesSaveIntegrationTest {

    private static final String MILESTONES_SCHEMA = """
            {
              "kind": "MAP",
              "label": "Milestones",
              "order": ["milestones"],
              "children": {
                "milestones": {
                  "kind": "LIST",
                  "label": "Milestones",
                  "order": ["key", "name", "name-de", "unlocks", "border-regions", "objectives"],
                  "defaults": {
                    "key": "", "name": "", "name-de": "", "unlocks": "NONE",
                    "border-regions": [], "objectives": []
                  },
                  "children": {
                    "key": {"kind": "SCALAR", "type": "STRING", "label": "Key"},
                    "name": {"kind": "SCALAR", "type": "STRING", "label": "Name"},
                    "name-de": {"kind": "SCALAR", "type": "STRING", "label": "Name DE"},
                    "unlocks": {"kind": "SCALAR", "type": "STRING", "label": "Unlocks"},
                    "border-regions": {"kind": "LIST", "type": "STRING", "label": "Border regions"},
                    "objectives": {
                      "kind": "LIST",
                      "label": "Objectives",
                      "order": ["key", "name", "name-de", "type", "target", "items", "statistic", "subjects", "advancement", "aura-budget", "spin-budget"],
                      "defaults": {
                        "key": "", "name": "", "name-de": "", "type": "HAND_IN", "target": 1,
                        "items": [], "statistic": "", "subjects": [], "advancement": "",
                        "aura-budget": 0, "spin-budget": 0
                      },
                      "children": {
                        "key": {"kind": "SCALAR", "type": "STRING", "label": "Key"},
                        "name": {"kind": "SCALAR", "type": "STRING", "label": "Name"},
                        "name-de": {"kind": "SCALAR", "type": "STRING", "label": "Name DE"},
                        "type": {"kind": "SCALAR", "type": "STRING", "label": "Type"},
                        "target": {"kind": "SCALAR", "type": "INTEGER", "label": "Target"},
                        "items": {"kind": "LIST", "type": "STRING", "label": "Items"},
                        "statistic": {"kind": "SCALAR", "type": "STRING", "label": "Statistic"},
                        "subjects": {"kind": "LIST", "type": "STRING", "label": "Subjects"},
                        "advancement": {"kind": "SCALAR", "type": "STRING", "label": "Advancement"},
                        "aura-budget": {"kind": "SCALAR", "type": "INTEGER", "label": "Aura"},
                        "spin-budget": {"kind": "SCALAR", "type": "INTEGER", "label": "Spins"}
                      }
                    }
                  }
                }
              }
            }
            """;

    private static final String BORDER_SCHEMA = """
            {
              "kind": "MAP",
              "label": "Custom border",
              "order": ["worlds"],
              "children": {
                "worlds": {
                  "kind": "LIST",
                  "label": "Worlds",
                  "order": ["world", "polygons"],
                  "defaults": {"world": "nordtal", "polygons": []},
                  "children": {
                    "world": {"kind": "SCALAR", "type": "STRING", "label": "World"},
                    "polygons": {
                      "kind": "LIST",
                      "label": "Polygons",
                      "order": ["name"],
                      "defaults": {"name": ""},
                      "children": {
                        "name": {"kind": "SCALAR", "type": "STRING", "label": "Name"}
                      }
                    }
                  }
                }
              }
            }
            """;

    private TestDatabase fresh;
    private DataSource dataSource;
    private Jdbi jdbi;
    private SettingStore store;
    private List<String> pairedTrialCalls;
    private ServerTrial.Verdict nextVerdict;
    private Runnable onTrial;
    private SettingsApi api;
    private Javalin web;

    @BeforeEach
    void start() {
        fresh = TestDatabase.fresh();
        dataSource = fresh.dataSource();
        jdbi = Jdbis.over(dataSource);
        store = SettingStore.using(dataSource);
        pairedTrialCalls = new ArrayList<>();
        nextVerdict = new ServerTrial.Verdict(ServerTrial.Verdict.Kind.TAKEN, null, "reg-1");
        onTrial = () -> {};

        store.publish(
                "smp",
                "custom-border",
                BORDER_SCHEMA,
                "{\"worlds\":[{\"world\":\"nordtal\",\"polygons\":[{\"name\":\"ring-1\"},{\"name\":\"ring-2\"}]}]}",
                List.of(),
                true);
        store.publish("smp", "milestones", MILESTONES_SCHEMA, """
                {"milestones":[{
                  "key":"foothold","name":"","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                  "objectives":[
                    {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                    {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                  ]
                }]}
                """, List.of(), true);

        final AgentClient agent =
                new AgentClient(new InternalClient(AgentWire.SERVICE, "http://127.0.0.1:1", "", Duration.ofSeconds(1)));
        final ServerTrial trial = new ServerTrial() {
            @Override
            public Verdict ask(final String service, final SettingsChange change, final Actor actor) {
                pairedTrialCalls.add("single:" + service + "/" + change.group());
                return nextVerdict;
            }

            @Override
            public Verdict askPaired(
                    final String service,
                    final SettingsChange primary,
                    final List<SettingsChange> paired,
                    final Actor actor) {
                final String names = paired.stream().map(SettingsChange::group).reduce("", (a, b) -> a + "," + b);
                pairedTrialCalls.add("paired:" + service + "/" + primary.group() + names);
                onTrial.run();
                return nextVerdict;
            }
        };
        api = new SettingsApi(store, PackagedCatalog.uncached(agent), unread(), trial, dataSource);
        web = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(WireJson.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    ErrorHandlers.install(cfg, WebTexts.load().messages(), Messages.load("messages/database"));
                    cfg.routes.put("/settings/{service}/{name}", ctx -> api.save(ctx, Actor.STEWARD));
                    cfg.routes.put(
                            "/settings", ctx -> ctx.json(api.saveBatch(api.parseBatch(ctx.body()), Actor.STEWARD)));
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
    void allocatesServerOwnedSlugsWithCollisionSuffixingAndRejectsIdentityMutation() throws Exception {
        final String rev = revision("milestones");
        final HttpResponse<String> saved = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                   "objectives":[
                     {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                     {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                   ]},
                  {"__clientId":"m-new-1","key":"","name":"Foothold","name-de":"","unlocks":"NONE","border-regions":[],"objectives":[]},
                  {"__clientId":"m-new-2","key":"","name":"Foothold","name-de":"Brückenkopf","unlocks":"NONE","border-regions":[],
                   "objectives":[
                     {"__clientId":"o-new-1","key":"","name":"Mine Iron","name-de":"","type":"HAND_IN","target":32,"items":["minecraft:iron_ingot"],"statistic":"","subjects":[],"advancement":"","aura-budget":5,"spin-budget":0},
                     {"__clientId":"o-new-2","key":"","name":"Mine Iron","name-de":"","type":"ADVANCEMENT","target":3,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/smelt_iron","aura-budget":5,"spin-budget":0}
                   ]}
                ]}}
                """.formatted(rev));

        assertEquals(200, saved.statusCode(), saved.body());
        final JsonObject body = JsonParser.parseString(saved.body()).getAsJsonObject();
        final JsonObject keys = body.getAsJsonObject("generatedKeys");
        assertEquals("foothold-2", keys.get("m-new-1").getAsString());
        assertEquals("foothold-3", keys.get("m-new-2").getAsString());
        assertEquals("mine-iron", keys.get("o-new-1").getAsString());
        assertEquals("mine-iron-2", keys.get("o-new-2").getAsString());
        assertEquals(List.of("paired:smp/milestones,custom-border"), pairedTrialCalls);

        // Mutating a saved milestone key is refused.
        final String rev2 = revision("milestones");
        final HttpResponse<String> mutated = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"__savedKey":"foothold","key":"renamed-foothold","name":"Foothold","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],"objectives":[]}
                ]}}
                """.formatted(rev2));
        assertEquals(422, mutated.statusCode(), mutated.body());

        // Blank EN name on a brand-new row is refused while legacy saved rows may stay blank.
        final HttpResponse<String> blankNew = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],"objectives":[]},
                  {"__clientId":"m-blank","key":"","name":"   ","name-de":"","unlocks":"NONE","border-regions":[],"objectives":[]}
                ]}}
                """.formatted(rev2));
        assertEquals(422, blankNew.statusCode(), blankNew.body());
    }

    @Test
    void coupledBorderAndTrackBatchCommitsTogetherWhileRemovingUsedRegionAloneFails() throws Exception {
        final String borderRev = revision("custom-border");
        final String milestonesRev = revision("milestones");

        // Removing ring-1 alone is refused because foothold still references it.
        final HttpResponse<String> alone = put("/settings/smp/custom-border", """
                {"revision":"%s","changes":{"worlds":[{"world":"nordtal","polygons":[{"name":"ring-2"}]}]}}
                """.formatted(borderRev));
        assertEquals(422, alone.statusCode(), alone.body());

        // Updating both in one batch (Save all) commits atomically with one paired trial.
        final HttpResponse<String> pair = put("/settings", """
                {"groups":[
                  {"service":"smp","name":"custom-border","revision":"%s",
                   "changes":{"worlds":[{"world":"nordtal","polygons":[{"name":"ring-2"}]}]}},
                  {"service":"smp","name":"milestones","revision":"%s",
                   "changes":{"milestones":[
                     {"key":"foothold","name":"Foothold","name-de":"","unlocks":"BORDER","border-regions":["ring-2"],
                      "objectives":[
                        {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                        {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                      ]}
                   ]}}
                ]}
                """.formatted(borderRev, milestonesRev));
        assertEquals(200, pair.statusCode(), pair.body());
        assertEquals(List.of("paired:smp/milestones,custom-border"), pairedTrialCalls);
    }

    @Test
    void enforcesStoredProgressInvariantsAndOfflineUnverifiedNote() throws Exception {
        jdbi.useHandle(handle -> {
            handle.execute("INSERT INTO smp_milestone (key, state) VALUES ('foothold', 'ACTIVE')");
            handle.execute("INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES"
                    + " ('foothold', 'logs', 'HAND_IN', 0, 64),"
                    + " ('foothold', 'gate', 'ADVANCEMENT', 0, 2)");
        });

        // Open stored objective type is frozen even at 0 progress.
        final HttpResponse<String> changedType = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                   "objectives":[
                     {"key":"logs","name":"","name-de":"","type":"STATISTIC","target":64,"items":[],"statistic":"minecraft:mine_block","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                     {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                   ]}
                ]}}
                """.formatted(revision("milestones")));
        assertEquals(422, changedType.statusCode(), changedType.body());
        assertTrue(changedType.body().contains("openObjectiveTypeFrozen"), changedType.body());

        // Offline server (UNANSWERED) still persists with explicit unverified note.
        nextVerdict = new ServerTrial.Verdict(ServerTrial.Verdict.Kind.UNANSWERED, null, null);
        final HttpResponse<String> offline = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"Foothold Renamed","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                   "objectives":[
                     {"key":"logs","name":"Oak Logs","name-de":"","type":"HAND_IN","target":128,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                     {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                   ]}
                ]}}
                """.formatted(revision("milestones")));
        assertEquals(200, offline.statusCode(), offline.body());
        assertTrue(offline.body().contains("setting-unchecked"), offline.body());
    }

    @Test
    void compositeEditorReadSeparatesNamesAndSurfacesLiveReadFailures() {
        final TrackNames dynamicNames = TrackNames.withLiterals(
                args -> "foothold".equals(args.get("milestone")) ? "Legacy Foothold" : "",
                args -> "logs".equals(args.get("objective")) ? "Legacy Logs" : "",
                args -> "",
                args -> "logs".equals(args.get("objective")) ? "Alte Stämme" : "",
                api.readGroup("smp", "milestones").orElseThrow().values());
        // Renaming EN while DE is blank resolves DE to EN, never legacy EN; exact legacy DE still wins when present.
        assertEquals(
                "New Foothold",
                dynamicNames.resolveMilestone("foothold", "New Foothold", "").de());
        assertEquals(
                "Alte Stämme",
                dynamicNames
                        .resolveObjective("foothold", "logs", "New Logs", "")
                        .de());

        final DataSource broken = (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(), new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                    throw new java.sql.SQLException("simulated live db outage");
                });
        final GameActions brokenActions = new GameActions(broken, null, () -> dynamicNames, api);
        final MilestonesEditorRead.View view = brokenActions.readMilestonesEditor();
        assertNotNull(view.settings());
        assertEquals(List.of("ring-1", "ring-2"), view.borderRegions());
        assertFalse(view.live().available());
        assertNotNull(view.live().error());
        assertTrue(view.live().milestones().isEmpty());
    }

    @Test
    void rejectsBorderSaveWhenReferencedPolygonOnlyRemainsInNonOverworld() throws Exception {
        final String borderRev = revision("custom-border");
        final HttpResponse<String> response = put("/settings/smp/custom-border", """
                {"revision":"%s","changes":{"worlds":[
                  {"world":"nordtal","polygons":[{"name":"ring-2"}]},
                  {"world":"world_nether","polygons":[{"name":"ring-1"}]}
                ]}}
                """.formatted(borderRev));
        assertEquals(422, response.statusCode(), response.body());
    }

    @Test
    void lockedCommitRechecksEnvironmentPinsPublishedAfterPrepare() throws Exception {
        final String rev = revision("milestones");
        onTrial = () -> store.publish(
                "smp",
                "milestones",
                MILESTONES_SCHEMA,
                store.group("smp", "milestones").orElseThrow().defaults(),
                List.of("milestones"),
                true);
        final HttpResponse<String> response = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"Renamed","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                   "objectives":[
                     {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                     {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                   ]}
                ]}}
                """.formatted(rev));
        assertEquals(422, response.statusCode(), response.body());
    }

    @Test
    void lockedCommitRefusesWhenRuntimeRegistryIdentityChangedSinceTrial() throws Exception {
        jdbi.useHandle(
                handle -> handle.execute(
                        "INSERT INTO smp_track_state (id, reset_generation, registry_identity) VALUES (true, 0, 'reg-live-2')"));
        final String rev = revision("milestones");
        nextVerdict = new ServerTrial.Verdict(ServerTrial.Verdict.Kind.TAKEN, null, "reg-1");
        final HttpResponse<String> response = put("/settings/smp/milestones", """
                {"revision":"%s","changes":{"milestones":[
                  {"key":"foothold","name":"Renamed","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                   "objectives":[
                     {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                     {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                   ]}
                ]}}
                """.formatted(rev));
        assertEquals(409, response.statusCode(), response.body());
    }

    @Test
    void coupledBatchWithWheelReturnsPackWatchOnBatchAndWheelEntry() throws Exception {
        store.publish("smp", "wheel", """
                {"kind":"MAP","label":"Wheel","order":["prizes"],"children":{"prizes":{"kind":"LIST","type":"STRING","label":"Prizes"}}}
                """, """
                {"prizes":["A"]}
                """, List.of(), true);
        final String milestonesRev = revision("milestones");
        final String wheelRev = revision("wheel");
        final HttpResponse<String> response = put("/settings", """
                {"groups":[
                  {"service":"smp","name":"milestones","revision":"%s","changes":{"milestones":[
                    {"key":"foothold","name":"Renamed with wheel","name-de":"","unlocks":"BORDER","border-regions":["ring-1"],
                     "objectives":[
                       {"key":"logs","name":"","name-de":"","type":"HAND_IN","target":64,"items":["minecraft:oak_log"],"statistic":"","subjects":[],"advancement":"","aura-budget":10,"spin-budget":1},
                       {"key":"gate","name":"","name-de":"","type":"ADVANCEMENT","target":2,"items":[],"statistic":"","subjects":[],"advancement":"minecraft:story/root","aura-budget":10,"spin-budget":1}
                     ]}
                  ]}},
                  {"service":"smp","name":"wheel","revision":"%s","changes":{"prizes":["A","B"]}}
                ]}
                """.formatted(milestonesRev, wheelRev));
        assertEquals(200, response.statusCode(), response.body());
        final JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
        assertTrue(body.has("packWatch") && !body.get("packWatch").isJsonNull(), response.body());
        final JsonObject batchWatch = body.getAsJsonObject("packWatch");
        assertTrue(
                batchWatch.has("saveXid")
                        && !batchWatch.get("saveXid").getAsString().isBlank(),
                response.body());
        final JsonObject wheelSaved = body.getAsJsonArray("groups").get(1).getAsJsonObject();
        assertTrue(wheelSaved.has("packWatch") && !wheelSaved.get("packWatch").isJsonNull(), response.body());
        assertEquals(
                batchWatch.get("saveXid").getAsString(),
                wheelSaved.getAsJsonObject("packWatch").get("saveXid").getAsString());
    }

    private String revision(final String group) {
        return SettingsDocument.revisionOf(store.overrides(List.of("smp")).stream()
                .filter(v -> group.equals(v.group()))
                .toList());
    }

    private HttpResponse<String> put(final String path, final String body) throws Exception {
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web.port() + path))
                                .PUT(HttpRequest.BodyPublishers.ofString(body))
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
