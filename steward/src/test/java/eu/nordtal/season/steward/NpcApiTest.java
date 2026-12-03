package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifications;
import eu.nordtal.season.database.notify.PostgresNotifications;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Tests every action of Steward's NPC editor against its routes and the real database. */
class NpcApiTest extends WebTestSupport {

    private static final String ADMIN_PLAYER = "00000000-0000-0000-0000-0000000000c1";

    @Test
    void anNpcIsPublishedAsItsNextVersionAndTheGameIsTold() throws Exception {
        final UUID id = UUID.randomUUID();
        final long journaled = count("SELECT count(*) FROM journal_entry WHERE action = 'SAVE_NPC'");
        try (Notifications listening = PostgresNotifications.connector(
                        postgres.jdbcUrl(), postgres.username(), postgres.password(), 5, "npc-api-test")
                .listen(Set.of(Channel.NPC))) {
            final HttpResponse<String> first = put(npcs(id), publication(id, "Hello there.", 0));
            assertEquals(200, first.statusCode(), first.body());
            assertEquals(
                    1,
                    GSON.fromJson(first.body(), JsonObject.class).get("version").getAsInt());
            assertTrue(
                    listening.awaitNotification(Duration.ofSeconds(10)).contains(Channel.NPC),
                    "the game heard of no change");
        }
        final HttpResponse<String> second = put(npcs(id), publication(id, "Welcome back.", 1));
        assertEquals(200, second.statusCode(), second.body());

        final JsonObject read = GSON.fromJson(get(npcs(id)).body(), JsonObject.class);
        assertEquals(2, read.get("version").getAsInt());
        assertEquals("Welcome back.", greeting(read.getAsJsonObject("npc")));
        assertTrue(
                GSON.fromJson(get("/api/npcs").body(), JsonArray.class).asList().stream()
                        .anyMatch(view -> view.getAsJsonObject()
                                .getAsJsonObject("npc")
                                .get("id")
                                .getAsString()
                                .equals(id.toString())),
                "the list holds the new NPC");
        assertEquals(journaled + 2, count("SELECT count(*) FROM journal_entry WHERE action = 'SAVE_NPC'"));

        final HttpResponse<String> stale = put(npcs(id), publication(id, "Good day.", 1));
        assertEquals(409, stale.statusCode(), stale.body());
        assertTrue(stale.body().contains("Ida"), stale.body());
        assertTrue(stale.body().contains("\"code\":\"NPC_CHANGED\""), stale.body());

        removedKeepingItsVersions(id);
    }

    @Test
    void plainEquipmentMustBeInTheSmpItemRegistryWhenItIsAvailable() throws Exception {
        final UUID id = UUID.randomUUID();
        final String plain = publication(id, "Hello.", 0).replace("AAAA", "");
        final GameDataStore game = GameDataStore.using(postgres.dataSource());
        game.publish(
                "smp",
                new GameCatalogue(
                        "26.2",
                        List.of(),
                        Map.of("item", List.of(GameCatalogue.Entry.named("minecraft:stone", null, null))),
                        Map.of(),
                        List.of()));
        try {
            final HttpResponse<String> refused = put(npcs(id), plain);
            assertEquals(400, refused.statusCode(), refused.body());
            assertTrue(refused.body().contains("equipment.HAND"), refused.body());
            assertEquals(404, get(npcs(id)).statusCode());

            final HttpResponse<String> known = put(npcs(id), plain.replace("minecraft:iron_sword", "stone"));
            assertEquals(200, known.statusCode(), known.body());
            final HttpResponse<String> captured = put(npcs(id), publication(id, "Hello.", 1));
            assertEquals(200, captured.statusCode(), captured.body());
        } finally {
            removeEditorial(npcs(id));
            try (var connection = postgres.dataSource().getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DELETE FROM game_catalogue WHERE server = 'smp'");
            }
        }

        final UUID withoutCatalogue = UUID.randomUUID();
        final HttpResponse<String> accepted =
                put(npcs(withoutCatalogue), plain.replace(id.toString(), withoutCatalogue.toString()));
        assertEquals(200, accepted.statusCode(), accepted.body());
        removeEditorial(npcs(withoutCatalogue));
    }

    @Test
    void aBuildingBlockEditOrRestoreCannotOverflowAPublishedNpcPage() throws Exception {
        final UUID id = UUID.randomUUID();
        final String leaf = "/api/translation-blocks/snippets.npc-leaf";
        final String nested = "/api/translation-blocks/snippets.npc-nested";
        final String tall = blockWithGerman("Hallo ".repeat(80).strip());
        final String shortText = blockWithGerman("Hallo.");
        try {
            assertEquals(200, put(leaf, tall).statusCode());
            assertEquals(
                    200, mutate("PUT", leaf, shortText, blockRevision(leaf)).statusCode());
            assertEquals(
                    200, put(nested, blockWithGerman("{@snippets.npc-leaf}")).statusCode());
            final HttpResponse<String> live =
                    put(npcs(id), publication(id, "Hello.", 0).replace("[de] Hello.", "{@snippets.npc-nested}"));
            assertEquals(200, live.statusCode(), live.body());

            final HttpResponse<String> refused = mutate("PUT", leaf, tall, blockRevision(leaf));
            assertEquals(400, refused.statusCode(), refused.body());
            assertTrue(refused.body().contains("German"), refused.body());

            final JsonArray versions = GSON.fromJson(get(leaf + "/versions").body(), JsonArray.class);
            assertEquals(2, versions.size());
            final long first = versions.get(1).getAsJsonObject().get("id").getAsLong();
            final HttpResponse<String> restored =
                    mutate("POST", leaf + "/versions/" + first + "/restore", "", blockRevision(leaf));
            assertEquals(400, restored.statusCode(), restored.body());
            assertTrue(restored.body().contains("German"), restored.body());
            assertEquals(
                    200,
                    mutate("PUT", leaf, blockWithGerman("Hi."), blockRevision(leaf))
                            .statusCode());
        } finally {
            removeEditorial(npcs(id));
            removeEditorial(nested);
            removeEditorial(leaf);
        }
    }

    private static HttpResponse<String> removeEditorial(final String path) throws Exception {
        if (path.startsWith("/api/npcs/")) {
            final HttpResponse<String> found = get(path);
            final String revision = found.statusCode() == 404
                    ? "0"
                    : GSON.fromJson(found.body(), JsonObject.class)
                            .get("version")
                            .getAsString();
            return mutate("DELETE", path, "", revision);
        }
        return mutate("DELETE", path, "", blockRevision(path));
    }

    private static String blockRevision(final String path) throws Exception {
        final String key = path.substring(path.lastIndexOf('/') + 1);
        return GSON
                .fromJson(get("/api/translation-blocks").body(), JsonObject.class)
                .getAsJsonArray("blocks")
                .asList()
                .stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(row -> row.get("key").getAsString().equals(key))
                .map(row -> row.get("revision").getAsString())
                .findFirst()
                .orElse("0");
    }

    private static String blockWithGerman(final String german) {
        return GSON.toJson(Map.of("name", "NPC greeting", "texts", Map.of("en", "Hello.", "de", german)));
    }

    private static void removedKeepingItsVersions(final UUID id) throws Exception {
        final JsonArray versions = GSON.fromJson(get(npcs(id) + "/versions").body(), JsonArray.class);
        assertEquals(2, versions.size());
        assertEquals(2, versions.get(0).getAsJsonObject().get("number").getAsInt());
        assertFalse(versions.get(0).getAsJsonObject().get("removal").getAsBoolean());
        assertEquals("Hello there.", greeting(versions.get(1).getAsJsonObject().getAsJsonObject("npc")));

        assertEquals(428, mutate("DELETE", npcs(id), "", "").statusCode());
        assertEquals(409, mutate("DELETE", npcs(id), "", "1").statusCode());
        assertEquals(204, removeEditorial(npcs(id)).statusCode());
        assertEquals(404, get(npcs(id)).statusCode());
        assertEquals(404, removeEditorial(npcs(id)).statusCode());
        final JsonArray kept = GSON.fromJson(get(npcs(id) + "/versions").body(), JsonArray.class);
        assertEquals(3, kept.size());
        assertTrue(kept.get(0).getAsJsonObject().get("removal").getAsBoolean());
    }

    @Test
    void aDraftThatTheGameCannotPlayIsRefusedWithItsProblem() throws Exception {
        final UUID id = UUID.randomUUID();
        final HttpResponse<String> menu =
                put(npcs(id), publication(id, "Hi.", 0).replace("\"menu\":\"objectives\"", "\"menu\":\"bank\""));
        assertEquals(400, menu.statusCode(), menu.body());
        assertTrue(menu.body().contains("bank"), menu.body());

        final HttpResponse<String> pitch =
                put(npcs(id), publication(id, "Hi.", 0).replace("1.2", "7"));
        assertEquals(400, pitch.statusCode(), pitch.body());
        assertTrue(pitch.body().contains("pitch"), pitch.body());
        assertTrue(pitch.body().contains("\"code\":\"NPC_REFUSED\""), pitch.body());

        final HttpResponse<String> skin = put(
                npcs(id),
                publication(id, "Hi.", 0).replace("\"pose\"", "\"skin\":\"" + UUID.randomUUID() + "\",\"pose\""));
        assertEquals(400, skin.statusCode(), skin.body());

        final HttpResponse<String> tall = put(npcs(id), publication(id, "word ".repeat(80), 0));
        assertEquals(400, tall.statusCode(), tall.body());
        assertTrue(tall.body().contains("exceeds"), tall.body());
        assertTrue(tall.body().contains("\"code\":\"NPC_REFUSED\""), tall.body());

        final HttpResponse<String> elsewhere = put(npcs(UUID.randomUUID()), publication(id, "Hi.", 0));
        assertEquals(400, elsewhere.statusCode(), elsewhere.body());
        assertEquals(400, put(npcs(id), "{\"npc\":").statusCode());
        assertEquals(404, get(npcs(id)).statusCode(), "a refused NPC is not written");
    }

    @Test
    void multipleValidationProblemsAreReturnedTogetherWithStepIndices() throws Exception {
        final UUID id = UUID.randomUUID();
        final String broken = publication(id, "", 0)
                .replace("\"pitch\":1.2", "\"pitch\":7")
                .replace("\"menu\":\"objectives\"", "\"menu\":\"bank\"");
        final HttpResponse<String> refused = put(npcs(id), broken);
        assertEquals(400, refused.statusCode(), refused.body());
        final JsonObject body = GSON.fromJson(refused.body(), JsonObject.class);
        assertEquals("NPC_REFUSED", body.get("code").getAsString());
        final JsonArray problems = body.getAsJsonArray("problems");
        assertTrue(problems.size() >= 3, refused.body());
        assertTrue(
                problems.asList().stream()
                        .anyMatch(item -> item.getAsJsonObject()
                                .get("field")
                                .getAsString()
                                .equals("pitch")),
                refused.body());
        assertTrue(
                problems.asList().stream()
                        .anyMatch(item -> item.getAsJsonObject()
                                        .get("field")
                                        .getAsString()
                                        .equals("pages[0].en")
                                && item.getAsJsonObject().get("stepIndex").getAsInt() == 0),
                refused.body());
        assertTrue(
                problems.asList().stream()
                        .anyMatch(item -> item.getAsJsonObject()
                                        .get("field")
                                        .getAsString()
                                        .equals("menu")
                                && item.getAsJsonObject().get("stepIndex").getAsInt() == 1),
                refused.body());
    }

    @Test
    void duplicatingAnNpcPublishesACopyUnderANewId() throws Exception {
        final UUID sourceId = UUID.randomUUID();
        assertEquals(
                200,
                put(npcs(sourceId), publication(sourceId, "Hello there.", 0)).statusCode());

        final HttpResponse<String> created = post(npcs(sourceId) + "/duplicate", "");
        assertEquals(201, created.statusCode(), created.body());
        final JsonObject copy = GSON.fromJson(created.body(), JsonObject.class);
        assertEquals(1, copy.get("version").getAsInt());
        final JsonObject npc = copy.getAsJsonObject("npc");
        final String copyId = npc.get("id").getAsString();
        assertFalse(sourceId.toString().equals(copyId));
        assertEquals("Ida (Copy)", npc.getAsJsonObject("name").get("en").getAsString());
        assertEquals("Ida (Kopie)", npc.getAsJsonObject("name").get("de").getAsString());
        assertEquals("Hello there.", greeting(npc));

        assertEquals(404, post(npcs(UUID.randomUUID()) + "/duplicate", "").statusCode());
        assertEquals(204, removeEditorial(npcs(sourceId)).statusCode());
        assertEquals(204, removeEditorial("/api/npcs/" + copyId).statusCode());
    }

    @Test
    void theMenusAreThoseTheGameRegistered() throws Exception {
        final JsonArray menus = GSON.fromJson(get("/api/npc-menus").body(), JsonArray.class);
        final JsonObject objectives = menus.asList().stream()
                .map(menu -> menu.getAsJsonObject())
                .filter(menu -> menu.get("key").getAsString().equals("objectives"))
                .findFirst()
                .orElseThrow();
        assertEquals("Ziele", objectives.getAsJsonObject("hint").get("de").getAsString());
    }

    @Test
    void aTextIsMeasuredAgainstThePanel() throws Exception {
        final HttpResponse<String> measured = post(
                "/api/npc-text/measure",
                "[{\"text\":\"Ida\",\"kind\":\"NAME\",\"answers\":0}," + "{\"text\":\"" + "word ".repeat(80)
                        + "\",\"kind\":\"BODY\",\"answers\":2}]");
        assertEquals(200, measured.statusCode(), measured.body());
        final JsonArray answers = GSON.fromJson(measured.body(), JsonArray.class);
        assertTrue(answers.get(0).getAsJsonObject().get("fits").getAsBoolean());
        assertFalse(answers.get(1).getAsJsonObject().get("fits").getAsBoolean(), "an oversized page is refused");
        assertEquals(4, answers.get(1).getAsJsonObject().get("lineLimit").getAsInt());
        assertEquals(
                400,
                post("/api/npc-text/measure", "[{\"text\":\"Hi\",\"kind\":\"BODY\",\"answers\":5}]")
                        .statusCode());
    }

    @Test
    void anUploadedPortraitIsStoredServedAndWornAndAnythingElseRefused() throws Exception {
        final byte[] png = png(64, 64);
        final HttpResponse<String> uploaded = uploadTo("/api/npc-artworks", png);
        assertEquals(201, uploaded.statusCode(), uploaded.body());
        final JsonObject artwork = GSON.fromJson(uploaded.body(), JsonObject.class);
        final HttpResponse<byte[]> served = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort
                                + artwork.get("address").getAsString()))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, served.statusCode());
        assertTrue(java.util.Arrays.equals(png, served.body()));

        assertEquals(400, uploadTo("/api/npc-artworks", png(64, 32)).statusCode(), "not square");
        assertEquals(400, uploadTo("/api/npc-artworks", png(32, 32)).statusCode(), "too small to draw");
        assertEquals(400, uploadTo("/api/npc-artworks", png(1025, 1025)).statusCode(), "too large");
        assertEquals(400, uploadTo("/api/npc-artworks", oversized()).statusCode(), "over 1 MB");
        assertEquals(400, uploadTo("/api/npc-artworks", new byte[] {1, 2, 3}).statusCode(), "no PNG");
        assertEquals(404, get("/api/npc-artworks/" + UUID.randomUUID()).statusCode());

        final UUID id = UUID.randomUUID();
        final String plated = "\"plate\":{\"colour\":\"ROSE\",\"icon\":\"HEART\"},\"pose\"";
        final HttpResponse<String> worn = put(
                npcs(id),
                publication(id, "Hi.", 0)
                        .replace(
                                "\"pose\"", "\"artwork\":\"" + artwork.get("id").getAsString() + "\"," + plated));
        assertEquals(200, worn.statusCode(), worn.body());
        final JsonObject npc = GSON.fromJson(worn.body(), JsonObject.class).getAsJsonObject("npc");
        assertEquals(artwork.get("id").getAsString(), npc.get("artwork").getAsString());
        assertEquals("HEART", npc.getAsJsonObject("plate").get("icon").getAsString());

        final UUID other = UUID.randomUUID();
        final HttpResponse<String> lost = put(
                npcs(other),
                publication(other, "Hi.", 0).replace("\"pose\"", "\"artwork\":\"" + UUID.randomUUID() + "\",\"pose\""));
        assertEquals(400, lost.statusCode(), lost.body());
    }

    @Test
    void anUploadedSkinIsStoredAndServedAndAnythingElseRefused() throws Exception {
        final byte[] png = png(64, 64);
        final HttpResponse<String> uploaded = upload(png, "SLIM");
        assertEquals(201, uploaded.statusCode(), uploaded.body());
        final JsonObject skin = GSON.fromJson(uploaded.body(), JsonObject.class);
        assertEquals("SLIM", skin.get("model").getAsString());
        final HttpResponse<byte[]> served = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort
                                + skin.get("address").getAsString()))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, served.statusCode());
        assertTrue(java.util.Arrays.equals(png, served.body()));

        assertEquals(400, upload(png(64, 32), "CLASSIC").statusCode());
        assertEquals(400, upload(png, "WIDE").statusCode());
        assertEquals(404, get("/api/npc-skins/" + UUID.randomUUID()).statusCode());
        final HttpResponse<String> nobody = post("/api/npc-skins/copy", "{\"player\":\"not a name!\"}");
        assertEquals(404, nobody.statusCode(), nobody.body());

        final UUID id = UUID.randomUUID();
        final HttpResponse<String> dressed = put(
                npcs(id),
                publication(id, "Hi.", 0)
                        .replace("\"pose\"", "\"skin\":\"" + skin.get("id").getAsString() + "\",\"pose\""));
        assertEquals(200, dressed.statusCode(), dressed.body());
        assertEquals(
                "SLIM",
                GSON.fromJson(dressed.body(), JsonObject.class)
                        .getAsJsonObject("npc")
                        .get("skinModel")
                        .getAsString(),
                "the model is the skin's, not the draft's");
    }

    @Test
    void aPreviewIsAskedOfTheSmpForTheAdminsOwnPlayerOnly() throws Exception {
        final UUID id = UUID.randomUUID();
        final String preview = "{\"npc\":" + npc(id, "Hi.") + ",\"language\":\"de\"}";
        sql("INSERT INTO discord_user (discord_id) VALUES ('1') ON CONFLICT DO NOTHING");
        try {
            assertEquals(409, post("/api/npc-preview", preview).statusCode(), "the admin is not linked");
            sql("INSERT INTO account_link (discord_id, mc_uuid, mc_name) VALUES ('1', '" + ADMIN_PLAYER + "', 'Ada')");
            assertEquals(409, post("/api/npc-preview", preview).statusCode(), "the admin is not on the SMP");
            sql("INSERT INTO online_player (mc_uuid, mc_name, subject, updated) VALUES ('" + ADMIN_PLAYER
                    + "', 'Ada', 'smp', now())");
            assertEquals(
                    400,
                    post("/api/npc-preview", preview.replace("\"de\"", "\"fr\""))
                            .statusCode());
            assertEquals(
                    400, post("/api/npc-preview", preview.replace("1.2", "9")).statusCode());

            final Inbox<SmpRequest> smp = Inbox.over(WebFixture.postgres.dataSource(), SmpRequest.TABLE);
            final CompletableFuture<HttpResponse<String>> asked = CompletableFuture.supplyAsync(() -> {
                try {
                    return post("/api/npc-preview", preview);
                } catch (final Exception failed) {
                    throw new IllegalStateException(failed);
                }
            });
            final SmpRequest.PreviewNpc shown = claim(smp);
            assertEquals(202, asked.get().statusCode(), asked.get().body());
            assertEquals(ADMIN_PLAYER, shown.player().value().toString());
            assertEquals("de", shown.language());
            assertEquals(id, shown.npc().id());
            assertEquals(404, get(npcs(id)).statusCode(), "a preview publishes nothing");
        } finally {
            sql("DELETE FROM online_player WHERE mc_uuid = '" + ADMIN_PLAYER + "'");
            sql("DELETE FROM account_link WHERE discord_id = '1'");
        }
    }

    private static String greeting(final JsonObject npc) {
        return npc.getAsJsonObject("dialogue")
                .getAsJsonArray("steps")
                .get(0)
                .getAsJsonObject()
                .getAsJsonArray("pages")
                .get(0)
                .getAsJsonObject()
                .get("en")
                .getAsString();
    }

    /** Claims requests the way the SMP does and settles the first preview. */
    private static SmpRequest.PreviewNpc claim(final Inbox<SmpRequest> smp) throws Exception {
        for (int tries = 0; tries < 100; tries++) {
            final Optional<Request<SmpRequest>> claimed = smp.claim();
            if (claimed.isEmpty()) {
                Thread.sleep(20);
            } else if (claimed.get().payload() instanceof final SmpRequest.PreviewNpc preview) {
                smp.settle(claimed.get().id(), Outcome.done(null));
                return preview;
            } else {
                smp.settle(claimed.get().id(), Outcome.failed(null));
            }
        }
        throw new AssertionError("Steward asked the SMP for no preview");
    }

    private static HttpResponse<String> upload(final byte[] png, final String model) throws Exception {
        return uploadTo("/api/npc-skins?model=" + model, png);
    }

    private static HttpResponse<String> uploadTo(final String path, final byte[] png) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + webPort + path))
                        .header("Content-Type", "image/png")
                        .header(
                                "X-Steward-CSRF",
                                GSON.fromJson(get("/api/me").body(), JsonObject.class)
                                        .get("csrf")
                                        .getAsString())
                        .POST(HttpRequest.BodyPublishers.ofByteArray(png))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String npcs(final UUID id) {
        return "/api/npcs/" + id;
    }

    private static String publication(final UUID id, final String greeting, final int version) {
        return "{\"npc\":" + npc(id, greeting) + ",\"version\":" + version + "}";
    }

    private static String npc(final UUID id, final String greeting) {
        return "{\"id\":\"" + id + "\",\"name\":{\"en\":\"Ida\",\"de\":\"Ida\"},"
                + "\"place\":{\"world\":\"world\",\"x\":1.5,\"y\":64,\"z\":-3.5,\"yaw\":90},"
                + "\"pose\":\"STAND\",\"pitch\":1.2,"
                + "\"equipment\":{\"HAND\":{\"item\":\"minecraft:iron_sword\",\"data\":\"AAAA\"}},"
                + "\"dialogue\":{\"start\":\"hello\",\"steps\":["
                + "{\"id\":\"hello\",\"x\":0,\"y\":0,\"pages\":[{\"en\":\"" + greeting + "\",\"de\":\"[de] Hello.\"}],"
                + "\"answers\":[{\"text\":{\"en\":\"Show me\",\"de\":\"[de] Show me\"},\"next\":\"menu\"},"
                + "{\"text\":{\"en\":\"Bye\",\"de\":\"[de] Bye\"}}]},"
                + "{\"id\":\"menu\",\"x\":200,\"y\":0,\"pages\":[{\"en\":\"Here.\",\"de\":\"[de] Here.\"}],"
                + "\"answers\":[],\"menu\":\"objectives\"}]}}";
    }

    /** A drawable 64 pixel square padded past the 1 MiB limit, so only its size refuses it. */
    private static byte[] oversized() throws Exception {
        return java.util.Arrays.copyOf(png(64, 64), 1024 * 1024 + 1);
    }

    private static byte[] png(final int width, final int height) throws Exception {
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }
}
