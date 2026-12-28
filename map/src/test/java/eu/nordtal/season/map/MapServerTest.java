package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.game.GameDataStore;
import io.javalin.Javalin;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies SSE broadcast isolation, failure preservation, health secrecy and static caching. */
final class MapServerTest {

    private static final Instant NOW = Instant.parse("2026-12-26T02:00:00Z");

    @Test
    void worldRequestDoesNotSwallowLiveUpdateForConnectedSseClient(@TempDir final Path temp) throws Exception {
        final AtomicReference<MapModel.WorldDocument> currentWorld = new AtomicReference<>(sampleWorld("Finn"));
        final AtomicInteger readCalls = new AtomicInteger();
        final WorldStateSource source = new WorldStateSource() {
            @Override
            public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
                readCalls.incrementAndGet();
                return currentWorld.get();
            }

            @Override
            public List<WorldStateSource.TimedPlayer> readPlayers() {
                return List.of();
            }

            @Override
            public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
                return Optional.empty();
            }
        };

        try (MapServer server = new MapServer(config(temp, false, null), source, id -> true, InstantSource.fixed(NOW));
                SseRecorder sse = SseRecorder.open(server.start())) {
            final SseEvent initialWorld = sse.awaitEvent("world");
            assertTrue(initialWorld.data().contains("Finn"));
            sse.awaitEvent("players");

            final int readsAfterStart = readCalls.get();
            currentWorld.set(sampleWorld("Klara"));

            final HttpClient http = HttpClient.newHttpClient();
            final HttpResponse<String> worldResponse = http.send(
                    HttpRequest.newBuilder(URI.create(sse.baseUrl() + "/api/map/world"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, worldResponse.statusCode());
            assertTrue(worldResponse.body().contains("Finn"));
            assertEquals(readsAfterStart, readCalls.get());

            server.refreshNow();

            final SseEvent pushedWorld = sse.awaitEvent("world");
            assertTrue(pushedWorld.data().contains("Klara"));

            final HttpResponse<String> refreshedResponse = http.send(
                    HttpRequest.newBuilder(URI.create(sse.baseUrl() + "/api/map/world"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, refreshedResponse.statusCode());
            assertTrue(refreshedResponse.body().contains("Klara"));
        }
    }

    @Test
    void databaseErrorDuringRefreshPreservesLastGoodState(@TempDir final Path temp) throws Exception {
        final AtomicReference<MapModel.WorldDocument> currentWorld = new AtomicReference<>(sampleWorld("Finn"));
        final AtomicBoolean failReads = new AtomicBoolean(false);
        final WorldStateSource source = new WorldStateSource() {
            @Override
            public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
                if (failReads.get()) {
                    throw new IllegalStateException("database connection lost");
                }
                return currentWorld.get();
            }

            @Override
            public List<WorldStateSource.TimedPlayer> readPlayers() {
                return List.of();
            }

            @Override
            public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
                return Optional.empty();
            }
        };

        try (MapServer server = new MapServer(config(temp, false, null), source, id -> true, InstantSource.fixed(NOW));
                SseRecorder sse = SseRecorder.open(server.start())) {
            assertTrue(sse.awaitEvent("world").data().contains("Finn"));
            sse.awaitEvent("players");

            failReads.set(true);
            server.refreshNow();

            final HttpClient http = HttpClient.newHttpClient();
            final HttpResponse<String> duringOutage = http.send(
                    HttpRequest.newBuilder(URI.create(sse.baseUrl() + "/api/map/world"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, duringOutage.statusCode());
            assertTrue(duringOutage.body().contains("Finn"));

            currentWorld.set(sampleWorld("Recovered"));
            failReads.set(false);
            server.refreshNow();

            final SseEvent nextWorld = sse.awaitEvent("world");
            assertTrue(nextWorld.data().contains("Recovered"));
        }
    }

    @Test
    void healthEndpointHidesWorldName(@TempDir final Path temp) throws Exception {
        try (MapServer server = new MapServer(
                config(temp, true, null), fixedSource(sampleWorld("Finn")), id -> false, InstantSource.fixed(NOW))) {
            final Javalin app = server.start();
            final String base = "http://127.0.0.1:" + app.port();
            final HttpClient http = HttpClient.newHttpClient();

            final HttpResponse<String> health = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/health"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, health.statusCode());
            assertEquals("{\"status\":\"ok\"}", health.body());
            assertFalse(health.body().contains("nordtal"));
        }
    }

    @Test
    void staticRoutesSetCacheHeadersAndReturn404ForMissingPaths(@TempDir final Path temp) throws Exception {
        final Path dist = temp.resolve("dist");
        Files.createDirectories(dist.resolve("assets"));
        Files.writeString(dist.resolve("index.html"), "<!doctype html><div id=\"root\"></div>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("assets/app-abc123.js"), "console.log('ok');", StandardCharsets.UTF_8);

        try (MapServer server = new MapServer(
                config(temp, true, dist), fixedSource(sampleWorld("Finn")), id -> false, InstantSource.fixed(NOW))) {
            final Javalin app = server.start();
            final String base = "http://127.0.0.1:" + app.port();
            final HttpClient http = HttpClient.newHttpClient();

            final HttpResponse<String> index = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, index.statusCode());
            assertEquals(List.of("no-cache"), index.headers().allValues("Cache-Control"));

            final HttpResponse<String> asset = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/assets/app-abc123.js"))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, asset.statusCode());
            assertEquals(List.of("max-age=31536000, immutable"), asset.headers().allValues("Cache-Control"));

            for (final String missing : List.of("/assets/missing.js", "/flags/missing.png", "/api/unknown")) {
                final HttpResponse<String> res = http.send(
                        HttpRequest.newBuilder(URI.create(base + missing)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, res.statusCode(), "expected 404 for " + missing);
            }
        }
    }

    @Test
    void revokedAdminClosesOpenSseClientAndSendsNoFurtherEvents(@TempDir final Path temp) throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(NOW);
        final InstantSource clock = clockRef::get;
        final AtomicBoolean isAdmin = new AtomicBoolean(true);
        final AtomicReference<MapModel.WorldDocument> currentWorld = new AtomicReference<>(sampleWorld("Finn"));
        final MapConfig cfg = config(temp, true, null);
        final MapAuthGate signer = new MapAuthGate(cfg, id -> true, clock);
        final String cookie = MapAuthGate.SESSION_COOKIE
                + "="
                + signer.signSession(new MapAuthGate.Session("1", NOW.plus(Duration.ofHours(2))));

        try (MapServer server = new MapServer(cfg, mutableSource(currentWorld), id -> isAdmin.get(), clock);
                SseRecorder sse = SseRecorder.open(server.start(), cookie)) {
            assertTrue(sse.awaitEvent("world").data().contains("Finn"));
            sse.awaitEvent("players");

            isAdmin.set(false);
            clockRef.set(NOW.plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
            currentWorld.set(sampleWorld("SecretAfterRevoke"));
            server.refreshNow();

            assertTrue(sse.awaitClosed(), "SSE stream must close once access is revoked");
            assertEquals(0, sse.remainingEventCount(), "revoked SSE stream must receive no further events");
        }
    }

    @Test
    void keepaliveAndLogoutCloseUnauthorizedSseClients(@TempDir final Path temp) throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(NOW);
        final InstantSource clock = clockRef::get;
        final AtomicBoolean isAdmin = new AtomicBoolean(true);
        final MapConfig cfg = config(temp, true, null);
        final MapAuthGate signer = new MapAuthGate(cfg, id -> true, clock);
        final String cookieA = MapAuthGate.SESSION_COOKIE
                + "="
                + signer.signSession(new MapAuthGate.Session("1", NOW.plus(Duration.ofHours(2))));
        final String cookieB = MapAuthGate.SESSION_COOKIE
                + "="
                + signer.signSession(new MapAuthGate.Session("2", NOW.plus(Duration.ofHours(2))));

        try (MapServer server = new MapServer(cfg, fixedSource(sampleWorld("Finn")), id -> isAdmin.get(), clock)) {
            final Javalin app = server.start();
            try (SseRecorder logoutSse = SseRecorder.open(app, cookieA);
                    SseRecorder keepaliveSse = SseRecorder.open(app, cookieB)) {
                logoutSse.awaitEvent("world");
                logoutSse.awaitEvent("players");
                keepaliveSse.awaitEvent("world");
                keepaliveSse.awaitEvent("players");

                final HttpClient http = HttpClient.newHttpClient();
                final HttpResponse<String> logoutRes = http.send(
                        HttpRequest.newBuilder(URI.create(logoutSse.baseUrl() + "/auth/logout"))
                                .header("Cookie", cookieA)
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(204, logoutRes.statusCode());
                assertTrue(logoutSse.awaitClosed(), "logout must close the active SSE stream");

                isAdmin.set(false);
                clockRef.set(NOW.plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
                server.sendKeepalives();
                assertTrue(keepaliveSse.awaitClosed(), "keepalive must close revoked SSE stream");
            }
        }
    }

    @Test
    void throwingAdminCheckIsolatesFailingStreamFromOtherVisitors(@TempDir final Path temp) throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(NOW);
        final InstantSource clock = clockRef::get;
        final AtomicBoolean throwForVisitorTwo = new AtomicBoolean(false);
        final AtomicBoolean visitorThreeAdmin = new AtomicBoolean(true);
        final AtomicReference<MapModel.WorldDocument> currentWorld = new AtomicReference<>(sampleWorld("Finn"));
        final MapConfig cfg = config(temp, true, null);
        final MapAuthGate signer = new MapAuthGate(cfg, id -> true, clock);
        final String cookie1 = sessionCookie(signer, "1");
        final String cookie2 = sessionCookie(signer, "2");
        final String cookie3 = sessionCookie(signer, "3");
        final String cookie4 = sessionCookie(signer, "4");

        try (MapServer server = new MapServer(
                cfg,
                mutableSource(currentWorld),
                id -> {
                    if ("2".equals(id.value()) && throwForVisitorTwo.get()) {
                        throw new IllegalStateException("transient admin lookup failure");
                    }
                    return !"3".equals(id.value()) || visitorThreeAdmin.get();
                },
                clock)) {
            final Javalin app = server.start();
            try (SseRecorder sse1 = SseRecorder.open(app, cookie1);
                    SseRecorder sse2 = SseRecorder.open(app, cookie2);
                    SseRecorder sse3 = SseRecorder.open(app, cookie3);
                    SseRecorder sse4 = SseRecorder.open(app, cookie4)) {
                for (final SseRecorder rec : List.of(sse1, sse2, sse3, sse4)) {
                    assertTrue(rec.awaitEvent("world").data().contains("Finn"));
                    rec.awaitEvent("players");
                }

                throwForVisitorTwo.set(true);
                clockRef.set(NOW.plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
                currentWorld.set(sampleWorld("AfterFault"));
                server.refreshNow();

                assertTrue(sse1.awaitEvent("world").data().contains("AfterFault"));
                assertTrue(sse3.awaitEvent("world").data().contains("AfterFault"));
                assertTrue(sse4.awaitEvent("world").data().contains("AfterFault"));
                assertEquals(0, sse2.remainingEventCount(), "failing stream must receive no data");

                assertEquals(204, postLogout(sse1.baseUrl(), cookie1));
                assertTrue(sse1.awaitClosed(), "sign-out must still close visitor 1");

                visitorThreeAdmin.set(false);
                clockRef.set(clockRef.get().plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
                server.sendKeepalives();
                assertTrue(sse3.awaitClosed(), "keepalive must still close revoked visitor 3");

                currentWorld.set(sampleWorld("StillHealthy"));
                server.refreshNow();
                assertTrue(sse4.awaitEvent("world").data().contains("StillHealthy"));
                assertEquals(0, sse2.remainingEventCount(), "failing stream must still receive no data");
            }
        }
    }

    @Test
    void transientAdminFailureResyncsStreamOnNextSuccessfulCheck(@TempDir final Path temp) throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(NOW);
        final InstantSource clock = clockRef::get;
        final AtomicBoolean failAdminCheck = new AtomicBoolean(false);
        final AtomicReference<MapModel.WorldDocument> currentWorld = new AtomicReference<>(sampleWorld("Finn"));
        final AtomicReference<List<WorldStateSource.TimedPlayer>> currentPlayers = new AtomicReference<>(List.of());
        final MapConfig cfg = config(temp, true, null);
        final MapAuthGate signer = new MapAuthGate(cfg, id -> true, clock);
        final String cookie = sessionCookie(signer, "42");

        try (MapServer server = new MapServer(
                cfg,
                mutableSource(currentWorld, currentPlayers),
                id -> {
                    if (failAdminCheck.get()) {
                        throw new IllegalStateException("transient admin lookup failure");
                    }
                    return true;
                },
                clock)) {
            final Javalin app = server.start();
            try (SseRecorder sse = SseRecorder.open(app, cookie)) {
                assertTrue(sse.awaitEvent("world").data().contains("Finn"));
                assertEquals("[]", sse.awaitEvent("players").data());

                failAdminCheck.set(true);
                clockRef.set(NOW.plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
                currentWorld.set(sampleWorld("AfterFault"));
                currentPlayers.set(List.of(timedPlayer(
                        "069a79f4-44e9-4726-a5be-fca90e38aaf5",
                        "Notch",
                        3979,
                        2188,
                        "sweden",
                        "Schweden",
                        clockRef.get().plus(MapAuthGate.ADMIN_CACHE_TTL))));
                server.refreshNow();
                assertEquals(0, sse.remainingEventCount(), "skipped stream must receive no data during failure");

                failAdminCheck.set(false);
                clockRef.set(clockRef.get().plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));
                server.sendKeepalives();

                assertTrue(sse.awaitEvent("world").data().contains("AfterFault"));
                assertTrue(sse.awaitEvent("players").data().contains("Notch"));

                server.sendKeepalives();
                assertEquals(0, sse.remainingEventCount(), "resynced stream must not replay state twice");
            }
        }
    }

    @Test
    void gameIconRouteIsGatedImmutableAndRefreshesOnPainterChange(@TempDir final Path temp) throws Exception {
        final byte[] pngV1 = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x01};
        final byte[] pngV2 = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x02};
        final AtomicReference<GameDataStore.Icons> sheet =
                new AtomicReference<>(new GameDataStore.Icons(pngV1, 32, Map.of("minecraft:obsidian", 0), "p1"));
        final MapConfig cfg = config(temp, true, null);
        final String cookie = sessionCookie(new MapAuthGate(cfg, id -> true, InstantSource.fixed(NOW)), "1");

        try (MapServer server = new MapServer(cfg, iconSource(sheet), id -> true, InstantSource.fixed(NOW))) {
            final String base = "http://127.0.0.1:" + server.start().port();
            final HttpClient http = HttpClient.newHttpClient();

            final HttpResponse<byte[]> unauth = getBytes(http, base + "/api/map/game-icons/26.2/icons.png", null);
            assertEquals(401, unauth.statusCode());
            assertEquals(List.of("no-store"), unauth.headers().allValues("Cache-Control"));

            final HttpResponse<byte[]> ok =
                    getBytes(http, base + "/api/map/game-icons/26.2/icons.png?painter=p1", cookie);
            assertEquals(200, ok.statusCode());
            assertEquals(List.of("image/png"), ok.headers().allValues("Content-Type"));
            assertEquals(List.of(GameIconService.IMMUTABLE_CACHE), ok.headers().allValues("Cache-Control"));
            assertArrayEquals(pngV1, ok.body());

            sheet.set(new GameDataStore.Icons(pngV2, 32, Map.of("minecraft:obsidian", 0), "p2"));
            final HttpResponse<byte[]> redrawn =
                    getBytes(http, base + "/api/map/game-icons/26.2/icons.png?painter=p2", cookie);
            assertEquals(200, redrawn.statusCode());
            assertArrayEquals(pngV2, redrawn.body());

            final HttpResponse<byte[]> stalePainter =
                    getBytes(http, base + "/api/map/game-icons/26.2/icons.png?painter=p1", cookie);
            assertEquals(404, stalePainter.statusCode());
            assertEquals(List.of("no-store"), stalePainter.headers().allValues("Cache-Control"));

            assertEquals(
                    404,
                    getBytes(http, base + "/api/map/game-icons/99.9/icons.png", cookie)
                            .statusCode());
        }
    }

    private static HttpResponse<byte[]> getBytes(final HttpClient http, final String url, final @Nullable String cookie)
            throws Exception {
        final HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url)).GET();
        if (cookie != null) {
            req.header("Cookie", cookie);
        }
        return http.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static WorldStateSource iconSource(final AtomicReference<GameDataStore.Icons> sheet) {
        return new WorldStateSource() {
            @Override
            public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
                return sampleWorld("Finn");
            }

            @Override
            public List<WorldStateSource.TimedPlayer> readPlayers() {
                return List.of();
            }

            @Override
            public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
                return Optional.empty();
            }

            @Override
            public Optional<GameDataStore.Icons> readGameIcons(final String version) {
                return "26.2".equals(version) ? Optional.of(sheet.get()) : Optional.empty();
            }
        };
    }

    @Test
    void playerExpirySchedulesOnlyForTimedLivePlayersAndNotFixedOverlays(@TempDir final Path temp) {
        final AtomicReference<MapModel.WorldDocument> worldRef = new AtomicReference<>(sampleWorld("Finn"));
        final AtomicReference<List<WorldStateSource.TimedPlayer>> playersRef = new AtomicReference<>(List.of());
        try (MapServer server = new MapServer(
                config(temp, false, null), mutableSource(worldRef, playersRef), id -> true, InstantSource.fixed(NOW))) {
            server.start();
            assertFalse(server.hasPlayerExpiryCheckScheduled());

            playersRef.set(List.of(timedPlayer(
                    "069a79f4-44e9-4726-a5be-fca90e38aaf5",
                    "OverlayOnly",
                    3979,
                    2188,
                    "germany",
                    "Deutschland",
                    null)));
            server.refreshNow();
            assertFalse(server.hasPlayerExpiryCheckScheduled());

            playersRef.set(List.of(timedPlayer(
                    "069a79f4-44e9-4726-a5be-fca90e38aaf5", "Notch", 3979, 2188, "germany", "Deutschland", NOW)));
            server.refreshNow();
            assertTrue(server.hasPlayerExpiryCheckScheduled());

            playersRef.set(List.of());
            server.refreshNow();
            assertFalse(server.hasPlayerExpiryCheckScheduled());
        }
    }

    private static String sessionCookie(final MapAuthGate signer, final String discordId) {
        return MapAuthGate.SESSION_COOKIE
                + "="
                + signer.signSession(new MapAuthGate.Session(discordId, NOW.plus(Duration.ofHours(2))));
    }

    private static int postLogout(final String baseUrl, final String cookie) throws Exception {
        final HttpResponse<String> response = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(baseUrl + "/auth/logout"))
                                .header("Cookie", cookie)
                                .POST(HttpRequest.BodyPublishers.noBody())
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        return response.statusCode();
    }

    static WorldStateSource.TimedPlayer timedPlayer(
            final String id,
            final String name,
            final double x,
            final double z,
            final @Nullable String flag,
            final @Nullable String country,
            final @Nullable Instant updated) {
        return new WorldStateSource.TimedPlayer(new MapModel.LivePlayer(id, name, x, z, flag, country), updated);
    }

    private static WorldStateSource mutableSource(final AtomicReference<MapModel.WorldDocument> worldRef) {
        return mutableSource(worldRef, new AtomicReference<>(List.of()));
    }

    private static WorldStateSource mutableSource(
            final AtomicReference<MapModel.WorldDocument> worldRef,
            final AtomicReference<List<WorldStateSource.TimedPlayer>> playersRef) {
        return new WorldStateSource() {
            @Override
            public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
                return worldRef.get();
            }

            @Override
            public List<TimedPlayer> readPlayers() {
                return playersRef.get();
            }

            @Override
            public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
                return Optional.empty();
            }
        };
    }

    private static WorldStateSource fixedSource(final MapModel.WorldDocument world) {
        return new WorldStateSource() {
            @Override
            public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
                return world;
            }

            @Override
            public List<WorldStateSource.TimedPlayer> readPlayers() {
                return List.of();
            }

            @Override
            public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
                return Optional.empty();
            }
        };
    }

    static MapModel.WorldDocument sampleWorld(final String npcName) {
        return new MapModel.WorldDocument(
                new MapModel.TerrainInfo(null, 500, List.of(1, 2, 4, 8), new MapModel.TerrainBounds(0, 0, 9984, 9984)),
                new MapModel.Point2(3979, 2188),
                new MapModel.BorderInfo(
                        "400 \u00d7 400",
                        List.of(List.of(3779, 1988), List.of(4179, 1988), List.of(4179, 2388), List.of(3779, 2388))),
                null,
                null,
                null,
                List.of(new MapModel.NpcMarker("npc-1", npcName, 3980, 2194, "#4a63d8", "STAR", null)),
                List.of(new MapModel.StationMarker("st-1", "Marktplatz", 3985, 2200)),
                List.of());
    }

    static MapConfig config(final Path temp, final boolean gateActive, final @Nullable Path dist) {
        return new MapConfig(
                "127.0.0.1",
                0,
                "nordtal",
                temp.resolve("tiles"),
                temp.resolve("cache"),
                dist,
                "",
                "",
                "",
                gateActive,
                "",
                "",
                "http://127.0.0.1",
                "test-secret-0123456789abcdef0123456789",
                false,
                null);
    }

    record SseEvent(String name, String data) {}

    static final class SseRecorder implements AutoCloseable {

        private final String baseUrl;
        private final InputStream stream;
        private final Thread reader;
        private final BlockingQueue<SseEvent> events = new LinkedBlockingQueue<>();
        private final CountDownLatch closed = new CountDownLatch(1);

        private SseRecorder(final String baseUrl, final InputStream stream) {
            this.baseUrl = baseUrl;
            this.stream = stream;
            this.reader = new Thread(this::readLoop, "test-sse-reader");
            this.reader.setDaemon(true);
            this.reader.start();
        }

        static SseRecorder open(final Javalin app) throws Exception {
            return open(app, null);
        }

        static SseRecorder open(final Javalin app, final @Nullable String cookieHeader) throws Exception {
            final String base = "http://127.0.0.1:" + app.port();
            final HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            final HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + "/api/map/live"))
                    .header("Accept", "text/event-stream")
                    .GET();
            if (cookieHeader != null) {
                request.header("Cookie", cookieHeader);
            }
            final HttpResponse<InputStream> response =
                    client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode());
            return new SseRecorder(base, response.body());
        }

        String baseUrl() {
            return baseUrl;
        }

        boolean awaitClosed() throws InterruptedException {
            return closed.await(5, TimeUnit.SECONDS);
        }

        int remainingEventCount() {
            return events.size();
        }

        SseEvent awaitEvent(final String expectedName) throws InterruptedException {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                final long remaining = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
                final @Nullable SseEvent event = events.poll(remaining, TimeUnit.MILLISECONDS);
                if (event != null && expectedName.equals(event.name())) {
                    return event;
                }
            }
            throw new AssertionError("timed out waiting for SSE event: " + expectedName);
        }

        private void readLoop() {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String eventName = "message";
                final StringBuilder data = new StringBuilder();
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (!data.isEmpty()) {
                            events.offer(new SseEvent(eventName, data.toString()));
                            data.setLength(0);
                        }
                        eventName = "message";
                    } else if (line.startsWith("event:")) {
                        eventName = line.substring("event:".length()).strip();
                    } else if (line.startsWith("data:")) {
                        if (!data.isEmpty()) {
                            data.append('\n');
                        }
                        data.append(line.substring("data:".length()).stripLeading());
                    }
                }
            } catch (final IOException ignored) {
                // Stream closed at end of test.
            } finally {
                closed.countDown();
            }
        }

        @Override
        public void close() throws IOException {
            stream.close();
            reader.interrupt();
        }
    }
}
