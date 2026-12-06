package eu.nordtal.season.steward.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.steward.WireJson;
import eu.nordtal.season.steward.auth.Gate;
import io.javalin.Javalin;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.UnauthorizedResponse;
import io.javalin.json.JavalinGson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises {@link WorldMapApi} through a mounted Javalin app with auth gating and error no-store headers. */
class WorldMapApiTest {

    private static final Instant NOW = Instant.parse("2026-11-13T12:00:00Z");
    private static final String GEN_A = "20261113T044812Z-8f2a";
    private static final String GEN_B = "20261112T044812Z-7a10";
    private static final byte[] PNG_BYTES = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path mapsDir;

    @TempDir
    Path outsideDir;

    private final AtomicReference<Instant> clockInstant = new AtomicReference<>(NOW);
    private final AtomicReference<String> authMode = new AtomicReference<>("held");
    private WorldMapApi api;
    private Javalin app;
    private HttpClient http;
    private String base;

    @BeforeEach
    void start() {
        final Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(final java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clockInstant.get();
            }
        };
        api = new WorldMapApi(
                mapsDir,
                () -> new WorldMapApi.ConfiguredWorlds(
                        "nordtal", List.of("nordtal", "nordtal_nether", "nordtal_the_end")),
                () -> List.of("nordtal", "nordtal_nether", "nordtal_the_end", "event_arena"),
                clock);
        app = Javalin.create(cfg -> {
                    cfg.jsonMapper(new JavalinGson(WireJson.gson(), true));
                    cfg.startup.showJavalinBanner = false;
                    cfg.routes.beforeMatched(ctx -> {
                        if (ctx.routeRoles().contains(Gate.KEY_HELD)) {
                            final String mode = authMode.get();
                            if ("anon".equals(mode)) {
                                throw new UnauthorizedResponse("sign in first");
                            }
                            if ("no-key".equals(mode)) {
                                throw new ForbiddenResponse("security key required");
                            }
                        }
                    });
                    api.register(cfg);
                    cfg.routes.get(
                            "/api/<path>", ctx -> ctx.status(404).json(Map.of("error", "not found")), Gate.ANYONE);
                })
                .start("127.0.0.1", 0);
        base = "http://127.0.0.1:" + app.port();
        http = HttpClient.newHttpClient();
    }

    @AfterEach
    void stop() {
        if (app != null) {
            app.stop();
        }
    }

    @Test
    void statusListsPendingOverworldAndUnsupportedOtherWorldsBeforeFirstRender() throws Exception {
        final HttpResponse<String> response = get("/api/smp/world-map", null);
        assertEquals(200, response.statusCode());
        assertEquals(
                "private, no-cache",
                response.headers().firstValue("Cache-Control").orElse(null));
        final String etag = response.headers().firstValue("ETag").orElse(null);
        assertNotNull(etag);

        // Conditional revalidation on status returns 304 repeating ETag and Cache-Control.
        final HttpResponse<String> revalidated = get("/api/smp/world-map", etag);
        assertEquals(304, revalidated.statusCode());
        assertEquals(etag, revalidated.headers().firstValue("ETag").orElse(null));
        assertEquals(
                "private, no-cache",
                revalidated.headers().firstValue("Cache-Control").orElse(null));

        // Unauthenticated status request with matching ETag returns 401 with no-store.
        authMode.set("anon");
        final HttpResponse<String> anon = get("/api/smp/world-map", etag);
        assertEquals(401, anon.statusCode());
        assertEquals("no-store", anon.headers().firstValue("Cache-Control").orElse(null));
        authMode.set("held");

        final JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
        final JsonArray worlds = body.getAsJsonArray("worlds");
        assertEquals(4, worlds.size());

        final JsonObject overworld = worlds.get(0).getAsJsonObject();
        assertEquals("nordtal", overworld.get("world").getAsString());
        assertEquals("pending", overworld.get("state").getAsString());
        assertTrue(overworld.get("generation").isJsonNull());
        assertTrue(overworld.get("sourceAt").isJsonNull());
        assertTrue(overworld.get("renderedAt").isJsonNull());
        assertTrue(overworld.get("lastAttempt").isJsonNull());
        assertTrue(overworld.get("nextExpectedAt").isJsonNull());
        assertTrue(overworld.get("bounds").isJsonNull());
        assertEquals(500, overworld.get("tileSize").getAsInt());
        assertEquals(1, overworld.get("blocksPerPixel").getAsInt());

        assertEquals("unsupported", worlds.get(1).getAsJsonObject().get("state").getAsString());
        assertEquals("unsupported", worlds.get(2).getAsJsonObject().get("state").getAsString());
        assertEquals("unsupported", worlds.get(3).getAsJsonObject().get("state").getAsString());
        assertEquals(Optional.empty(), api.failedRenderReason());
    }

    @Test
    void statusTransitionsAcrossReadyStaleAndAlertOpeningClosing() throws Exception {
        writeManifest(GEN_A, Map.of(GEN_A, NOW.minusSeconds(3600)));
        writeAttempt(NOW.minusSeconds(3700), NOW.minusSeconds(3600), true, null);

        final JsonObject ready = overworldFromStatus();
        assertEquals("ready", ready.get("state").getAsString());
        assertEquals(GEN_A, ready.get("generation").getAsString());
        assertEquals(Optional.empty(), api.failedRenderReason());

        // Newer failed attempt makes the world stale and opens the amber alert reason.
        writeAttempt(NOW.minusSeconds(120), NOW.minusSeconds(60), false, "timeout");
        assertEquals("stale", overworldFromStatus().get("state").getAsString());
        assertEquals(Optional.of("timeout"), api.failedRenderReason());

        // Subsequent successful render closes the alert and restores ready.
        writeManifest(GEN_A, Map.of(GEN_A, NOW.minusSeconds(10)));
        writeAttempt(NOW.minusSeconds(30), NOW.minusSeconds(10), true, null);
        assertEquals("ready", overworldFromStatus().get("state").getAsString());
        assertEquals(Optional.empty(), api.failedRenderReason());

        // Age > cadenceHours (24) + 12h marks the world stale even without a failed attempt.
        clockInstant.set(NOW.plusSeconds(37 * 3600L));
        assertEquals("stale", overworldFromStatus().get("state").getAsString());
    }

    @Test
    void tileServesPngRevalidatesEtagAndChecksAuthBeforeIfNoneMatch() throws Exception {
        writeManifest(GEN_A, Map.of(GEN_A, NOW.minusSeconds(3600), GEN_B, NOW.minusSeconds(90_000)));
        writeTile(GEN_A, "nordtal", 19, 19, PNG_BYTES);
        writeTile(GEN_B, "nordtal", 0, 0, PNG_BYTES);

        // Last partial tile 19,19 covers blocks 9500..9983 and must be served.
        final HttpResponse<byte[]> first = getBytes("/api/smp/world-map/nordtal/" + GEN_A + "/19/19.png", null);
        assertEquals(200, first.statusCode());
        assertEquals("image/png", first.headers().firstValue("Content-Type").orElse(null));
        assertEquals(
                "private, no-cache", first.headers().firstValue("Cache-Control").orElse(null));
        final String etag = first.headers().firstValue("ETag").orElse(null);
        assertNotNull(etag);
        assertEquals(PNG_BYTES.length, first.body().length);

        // Retained non-active generation still serves tiles.
        assertEquals(
                200,
                getBytes("/api/smp/world-map/nordtal/" + GEN_B + "/0/0.png", null)
                        .statusCode());

        // Conditional revalidation returns 304 repeating ETag and Cache-Control.
        final HttpResponse<byte[]> revalidated = getBytes("/api/smp/world-map/nordtal/" + GEN_A + "/19/19.png", etag);
        assertEquals(304, revalidated.statusCode());
        assertEquals(etag, revalidated.headers().firstValue("ETag").orElse(null));
        assertEquals(
                "private, no-cache",
                revalidated.headers().firstValue("Cache-Control").orElse(null));

        // Unauthenticated request with matching ETag returns 401 (never 304) with no-store.
        authMode.set("anon");
        final HttpResponse<byte[]> anon = getBytes("/api/smp/world-map/nordtal/" + GEN_A + "/19/19.png", etag);
        assertEquals(401, anon.statusCode());
        assertEquals("no-store", anon.headers().firstValue("Cache-Control").orElse(null));

        // Signed-in without held security key returns 403 with no-store.
        authMode.set("no-key");
        final HttpResponse<byte[]> noKey = getBytes("/api/smp/world-map/nordtal/" + GEN_A + "/19/19.png", etag);
        assertEquals(403, noKey.statusCode());
        assertEquals("no-store", noKey.headers().firstValue("Cache-Control").orElse(null));
        authMode.set("held");
    }

    @Test
    void tileRejectsMalformedCoordsEncodedSeparatorsWithdrawnGenerationsOutOfBoundsAndSymlinks() throws Exception {
        writeManifest(GEN_A, Map.of(GEN_A, NOW.minusSeconds(3600)));
        writeTile(GEN_A, "nordtal", 0, 0, PNG_BYTES);
        // Directory for withdrawn generation still exists on disk, but manifest does not list it.
        writeTile(GEN_B, "nordtal", 0, 0, PNG_BYTES);

        // Non-canonical coords -> 400 with no-store.
        for (final String bad : List.of(
                "/api/smp/world-map/nordtal/" + GEN_A + "/-0/0.png",
                "/api/smp/world-map/nordtal/" + GEN_A + "/+1/0.png",
                "/api/smp/world-map/nordtal/" + GEN_A + "/01/0.png",
                "/api/smp/world-map/nordtal/" + GEN_A + "/0/0%2f1.png",
                "/api/smp/world-map/nordtal/not-a-gen/0/0.png")) {
            final HttpResponse<String> res = get(bad, null);
            assertEquals(400, res.statusCode(), "expected 400 for " + bad);
            assertEquals("no-store", res.headers().firstValue("Cache-Control").orElse(null));
        }

        // Well-formed generation withdrawn from manifest -> 410 even while files remain on disk.
        final HttpResponse<String> gone = get("/api/smp/world-map/nordtal/" + GEN_B + "/0/0.png", null);
        assertEquals(410, gone.statusCode());
        assertEquals("no-store", gone.headers().firstValue("Cache-Control").orElse(null));
        assertEquals(
                "generation",
                JsonParser.parseString(gone.body())
                        .getAsJsonObject()
                        .get("reason")
                        .getAsString());

        // Tile coordinate outside bounds -> 404 with reason tile.
        final HttpResponse<String> oob = get("/api/smp/world-map/nordtal/" + GEN_A + "/20/0.png", null);
        assertEquals(404, oob.statusCode());
        assertEquals("no-store", oob.headers().firstValue("Cache-Control").orElse(null));
        assertEquals(
                "tile",
                JsonParser.parseString(oob.body())
                        .getAsJsonObject()
                        .get("reason")
                        .getAsString());

        // Symlink pointing outside the generation directory is refused with 404.
        final Path secret = outsideDir.resolve("secret.png");
        Files.write(secret, PNG_BYTES);
        final Path link = mapsDir.resolve("generations").resolve(GEN_A).resolve("nordtal/colour/1/1/1.png");
        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, secret);
        final HttpResponse<String> escaped = get("/api/smp/world-map/nordtal/" + GEN_A + "/1/1.png", null);
        assertEquals(404, escaped.statusCode());
        assertEquals("no-store", escaped.headers().firstValue("Cache-Control").orElse(null));
    }

    private JsonObject overworldFromStatus() throws Exception {
        final HttpResponse<String> res = get("/api/smp/world-map", null);
        assertEquals(200, res.statusCode());
        final JsonArray worlds =
                JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonArray("worlds");
        return worlds.get(0).getAsJsonObject();
    }

    private void writeManifest(final String active, final Map<String, Instant> gens) throws IOException {
        final Map<String, TerrainManifest.Generation> map = new java.util.LinkedHashMap<>();
        gens.forEach((id, at) -> map.put(
                id,
                new TerrainManifest.Generation(
                        at.minusSeconds(300),
                        at,
                        Map.of("nordtal", new TerrainManifest.World(TerrainManifest.PLAY_BOUNDS, 1600)))));
        final TerrainManifest.Manifest manifest =
                new TerrainManifest.Manifest(TerrainManifest.VERSION, active, map, 24);
        Files.writeString(
                mapsDir.resolve(TerrainManifest.MANIFEST_FILE),
                TerrainManifest.encode(manifest),
                StandardCharsets.UTF_8);
    }

    private void writeAttempt(final Instant startedAt, final Instant endedAt, final boolean ok, final String reason)
            throws IOException {
        final TerrainManifest.Attempt attempt = new TerrainManifest.Attempt(startedAt, endedAt, ok, reason);
        Files.writeString(
                mapsDir.resolve(TerrainManifest.ATTEMPT_FILE), TerrainManifest.encode(attempt), StandardCharsets.UTF_8);
    }

    private void writeTile(final String gen, final String world, final int tx, final int tz, final byte[] bytes)
            throws IOException {
        final Path file = mapsDir.resolve("generations")
                .resolve(gen)
                .resolve(world)
                .resolve("colour/1")
                .resolve(Integer.toString(tx))
                .resolve(tz + ".png");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private HttpResponse<String> get(final String path, final String ifNoneMatch) throws Exception {
        final HttpRequest.Builder builder =
                HttpRequest.newBuilder(URI.create(base + path)).GET();
        if (ifNoneMatch != null) {
            builder.header("If-None-Match", ifNoneMatch);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> getBytes(final String path, final String ifNoneMatch) throws Exception {
        final HttpRequest.Builder builder =
                HttpRequest.newBuilder(URI.create(base + path)).GET();
        if (ifNoneMatch != null) {
            builder.header("If-None-Match", ifNoneMatch);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
