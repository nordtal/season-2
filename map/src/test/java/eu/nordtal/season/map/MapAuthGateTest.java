package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.javalin.Javalin;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies pre-launch Discord admin gating, minimal status payloads and revocation after cache expiry. */
final class MapAuthGateTest {

    @Test
    void verifiesSignedSessionAndRejectsTamperedOrExpiredTokens() {
        final Instant now = Instant.parse("2026-12-26T01:00:00Z");
        final MapConfig config = config(Path.of("/tmp"), true);
        final MapAuthGate gate = new MapAuthGate(config, id -> "1".equals(id.value()), InstantSource.fixed(now));

        final MapAuthGate.Session valid = new MapAuthGate.Session("42", now.plus(Duration.ofMinutes(15)));
        final String signed = gate.signSession(valid);
        final MapAuthGate.Session parsed = gate.parseSession(signed);
        assertNotNull(parsed);
        assertEquals("42", parsed.discordId());

        assertNull(gate.parseSession(signed + "tampered"));

        final MapAuthGate.Session expired = new MapAuthGate.Session("42", now.minusSeconds(1));
        assertNull(gate.parseSession(gate.signSession(expired)));
    }

    @Test
    void refusesRevokedAdminAfterCacheWindowAndHidesMapDetails(@TempDir final Path temp) throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-26T01:00:00Z"));
        final InstantSource clock = clockRef::get;
        final AtomicBoolean isAdmin = new AtomicBoolean(true);
        final MapConfig config = config(temp, true);
        final MapAuthGate helperGate = new MapAuthGate(config, id -> isAdmin.get(), clock);

        final String adminCookie = MapAuthGate.SESSION_COOKIE
                + "="
                + helperGate.signSession(
                        new MapAuthGate.Session("1", clock.instant().plus(Duration.ofHours(2))));

        try (MapServer server = new MapServer(config, (javax.sql.DataSource) null, id -> isAdmin.get(), clock)) {
            final Javalin app = server.start();
            final String base = "http://127.0.0.1:" + app.port();
            final HttpClient http = HttpClient.newHttpClient();

            final HttpResponse<String> allowed = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/map/world"))
                            .header("Cookie", adminCookie)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, allowed.statusCode());

            isAdmin.set(false);
            clockRef.set(clockRef.get().plus(MapAuthGate.ADMIN_CACHE_TTL).plusSeconds(1));

            final HttpResponse<String> revokedWorld = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/map/world"))
                            .header("Cookie", adminCookie)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, revokedWorld.statusCode());
            assertEquals("", revokedWorld.body());

            final HttpResponse<String> revokedLive = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/map/live"))
                            .header("Cookie", adminCookie)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, revokedLive.statusCode());
            assertEquals("", revokedLive.body());

            final HttpResponse<String> revokedMe = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/map/me"))
                            .header("Cookie", adminCookie)
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, revokedMe.statusCode());
            assertTrue(revokedMe.body().contains("\"granted\":false"));
            assertTrue(revokedMe.body().contains("\"denied\":true"));
            assertFalse(revokedMe.body().contains("accountName"));
        }
    }

    private static MapConfig config(final Path temp, final boolean gateActive) {
        return new MapConfig(
                "127.0.0.1",
                0,
                "nordtal",
                temp.resolve("tiles"),
                temp.resolve("cache"),
                null,
                "",
                "",
                "",
                gateActive,
                "client-id",
                "client-secret",
                "https://map.nordtal.eu",
                "test-secret-0123456789abcdef0123456789",
                false,
                null);
    }
}
