package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.steward.game.GameDataRoutes;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Checks that signed-in admins get the servers' catalogues as one, and a version's icons, cached for good. */
class GameDataApiTest extends WebTestSupport {

    private static final byte[] SHEET = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @AfterEach
    void forget() throws Exception {
        try (var connection = WebFixture.postgres.dataSource().getConnection();
                var statement = connection.createStatement()) {
            statement.execute("DELETE FROM game_catalogue");
            statement.execute("DELETE FROM game_assets");
        }
    }

    private static GameCatalogue catalogue(final String... advancements) {
        return catalogue(List.of(), advancements);
    }

    private static GameCatalogue catalogue(final List<String> worlds, final String... advancements) {
        return new GameCatalogue(
                "26.2",
                List.of("vanilla"),
                Map.of(
                        "advancement",
                        java.util.Arrays.stream(advancements)
                                .map(id -> GameCatalogue.Entry.named(id, null, null))
                                .toList()),
                Map.of(),
                worlds);
    }

    @Test
    void eachServerKeepsTheWorldsItReportedLast() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish("smp", catalogue(List.of("world-nordtal", "world-nether"), "minecraft:story/root"));
        store.publish("limbo", catalogue(List.of("limbo"), "minecraft:story/root"));
        // smp stops; its row, and so its worlds, stay until it exports again.
        store.publish("hunger-games", new GameCatalogue("26.3", List.of(), Map.of(), Map.of(), List.of("arena")));

        final JsonObject read = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);

        assertEquals("26.3", read.get("version").getAsString());
        assertEquals(
                GSON.toJsonTree(Map.of(
                        "smp", List.of("world-nordtal", "world-nether"),
                        "limbo", List.of("limbo"),
                        "hunger-games", List.of("arena"))),
                read.get("worlds"));
    }

    @Test
    void theServersCatalogueIsOneAndItsIconsFollowOnceDrawn() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish("limbo", catalogue("minecraft:story/root"));
        store.publish("smp", catalogue("minecraft:story/root", "nordtal:smp/first_night"));

        final JsonObject before = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        assertEquals("26.2", before.get("version").getAsString());
        assertEquals(
                2,
                before.getAsJsonObject("registries")
                        .getAsJsonArray("advancement")
                        .size());
        assertTrue(before.get("icons") == null || before.get("icons").isJsonNull(), "no icons before they are drawn");

        store.storeIcons("26.2", new GameDataStore.Icons(SHEET, 32, Map.of("minecraft:stone", 0), "first"));
        final JsonObject after = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        final String url = after.getAsJsonObject("icons").get("url").getAsString();
        assertEquals("/api/game-data/26.2/icons.png?painter=first", url);

        final HttpResponse<byte[]> sheet = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + url))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, sheet.statusCode());
        assertArrayEquals(SHEET, sheet.body());
        assertEquals("image/png", sheet.headers().firstValue("Content-Type").orElse(""));
        assertEquals(
                GameDataRoutes.ICONS_CACHE,
                sheet.headers().firstValue("Cache-Control").orElse(""));
    }

    @Test
    void aSheetDrawnAgainIsUnderAnotherUrlAndTheLiveTopicSeesIt() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish("smp", catalogue("minecraft:story/root"));
        store.storeIcons("26.2", new GameDataStore.Icons(SHEET, 32, Map.of("minecraft:stone", 0), "first"));
        final GameDataRoutes routes = new GameDataRoutes(store);
        final Object drawnFirst = routes.changes();

        store.storeIcons("26.2", new GameDataStore.Icons(SHEET, 32, Map.of("minecraft:stone", 0), "second"));

        assertEquals(
                "/api/game-data/26.2/icons.png?painter=second",
                routes.read().icons().url());
        assertNotEquals(drawnFirst, routes.changes(), "a redrawn sheet is a change the open pages hear of");
    }

    @Test
    void nobodySignedOutSeesTheIcons() throws Exception {
        GameDataStore.using(WebFixture.postgres.dataSource())
                .storeIcons("26.2", new GameDataStore.Icons(SHEET, 32, Map.of(), "first"));

        final int status = get(browser(), "/api/game-data/26.2/icons.png").statusCode();

        assertTrue(status == 401 || status == 403, "answered " + status);
    }

    @Test
    void aVersionWithoutIconsIsNotFound() throws Exception {
        assertEquals(404, get("/api/game-data/26.9/icons.png").statusCode());
    }

    @Test
    void smpExportCarriesOnlySmpsDatapacksAndTimestamp() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish(
                "hunger-games",
                new GameCatalogue("26.3", List.of("vanilla", "file/ArenaPack.zip"), Map.of(), Map.of(), List.of()));

        final JsonObject before = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        assertTrue(before.get("smp") == null || before.get("smp").isJsonNull(), "no smp export before smp reports");

        store.publish(
                "smp",
                new GameCatalogue(
                        "26.3",
                        List.of("vanilla", "file/Incendium_Legacy.zip"),
                        Map.of(),
                        Map.of(),
                        List.of("nordtal"),
                        Map.of("nordtal", new GameCatalogue.WorldHeight(-64, 320))));

        final JsonObject after = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        final JsonObject smp = after.getAsJsonObject("smp");
        assertEquals(GSON.toJsonTree(List.of("vanilla", "file/Incendium_Legacy.zip")), smp.get("datapacks"));
        assertTrue(!smp.get("exportedAt").getAsString().isBlank());
        final JsonObject nordtalHeight = smp.getAsJsonObject("worldHeights").getAsJsonObject("nordtal");
        assertEquals(-64, nordtalHeight.get("minY").getAsInt());
        assertEquals(320, nordtalHeight.get("maxYExclusive").getAsInt());
    }

    @Test
    void eachServerExposesItsOwnUnfilteredCatalogueVersionAndCompleteRegistries() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish(
                "smp",
                new GameCatalogue(
                        "26.2",
                        List.of("vanilla"),
                        Map.of(
                                "advancement",
                                List.of(
                                        new GameCatalogue.Entry(
                                                "minecraft:story/root",
                                                "advancements.story.root.title",
                                                "Minecraft",
                                                null,
                                                null,
                                                "task",
                                                "minecraft:grass_block",
                                                false,
                                                null),
                                        GameCatalogue.Entry.named("minecraft:recipes/misc/charcoal", null, null)),
                                "biome",
                                List.of()),
                        Map.of(),
                        List.of("nordtal")));
        store.publish(
                "hunger-games",
                new GameCatalogue(
                        "26.3",
                        List.of("vanilla"),
                        Map.of("item", List.of(GameCatalogue.Entry.named("minecraft:stone", null, "Stone"))),
                        Map.of(),
                        List.of("arena")));

        final JsonObject read = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        final JsonObject servers = read.getAsJsonObject("servers");
        final JsonObject smp = servers.getAsJsonObject("smp");
        assertEquals("26.2", smp.get("version").getAsString());
        assertEquals(GSON.toJsonTree(List.of("advancement", "biome")), smp.get("completeRegistries"));
        assertEquals(
                2,
                smp.getAsJsonObject("registries").getAsJsonArray("advancement").size());
        assertEquals(
                0, smp.getAsJsonObject("registries").getAsJsonArray("biome").size());
        assertEquals(
                "26.3", servers.getAsJsonObject("hunger-games").get("version").getAsString());
    }

    @Test
    void recipeAdvancementsStayInUnfilteredServerCataloguesAndOutOfPickerRegistries() throws Exception {
        final GameDataStore store = GameDataStore.using(WebFixture.postgres.dataSource());
        store.publish(
                "smp",
                new GameCatalogue(
                        "26.3",
                        List.of("vanilla"),
                        Map.of(
                                "advancement",
                                List.of(
                                        new GameCatalogue.Entry(
                                                "minecraft:story/root",
                                                "advancements.story.root.title",
                                                "Minecraft",
                                                null,
                                                null,
                                                "task",
                                                "minecraft:grass_block",
                                                false,
                                                null),
                                        GameCatalogue.Entry.named("minecraft:recipes/decorations/torch", null, null))),
                        Map.of(),
                        List.of("nordtal")));

        final JsonObject read = GSON.fromJson(get("/api/game-data").body(), JsonObject.class);
        final var pickerAdvancements = read.getAsJsonObject("registries").getAsJsonArray("advancement");
        assertEquals(1, pickerAdvancements.size());
        assertEquals(
                "minecraft:story/root",
                pickerAdvancements.get(0).getAsJsonObject().get("id").getAsString());

        final var smpAdvancements = read.getAsJsonObject("servers")
                .getAsJsonObject("smp")
                .getAsJsonObject("registries")
                .getAsJsonArray("advancement");
        assertEquals(2, smpAdvancements.size());
    }
}
