package eu.nordtal.season.stewardagent.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import eu.nordtal.season.common.http.HttpFailure;
import eu.nordtal.season.common.time.Waiting;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceHttpTest {

    private final List<Duration> pauses = new ArrayList<>();
    private final Waiting counted = new Waiting() {
        @Override
        public Instant now() {
            return Instant.EPOCH;
        }

        @Override
        public boolean sleep(final Duration duration) {
            pauses.add(duration);
            return true;
        }
    };

    @Test
    void aSourceThatCannotBeReachedIsTriedForHalfAMinuteBeforeTheRunGivesUp(@TempDir final Path root)
            throws IOException {
        final URI unreachable = unreachable();
        final var web = SourceHttp.client(Duration.ofSeconds(2), counted);

        assertThrows(IOException.class, () -> SourceHttp.over(web).get(unreachable));
        assertEquals(Duration.ofSeconds(31), total());

        pauses.clear();
        assertThrows(IOException.class, () -> web.download(unreachable, root.resolve("smp.jar")));
        assertEquals(Duration.ofSeconds(31), total());

        pauses.clear();
        final Http github = SourceHttp.github(Duration.ofSeconds(2), "ghp_secret", counted);
        assertThrows(IOException.class, () -> github.get(unreachable));
        assertEquals(Duration.ofSeconds(31), total());
    }

    @Test
    void onlyHttpsApiGitHubComOnDefaultPortQualifiesForGitHubAuthentication() {
        assertTrue(SourceHttp.isGitHubApi(URI.create("https://api.github.com/repos/nordtal/season-2/releases/latest")));
        assertTrue(SourceHttp.isGitHubApi(
                URI.create("https://API.GITHUB.COM:443/repos/nordtal/season-2/releases/latest")));

        assertFalse(SourceHttp.isGitHubApi(URI.create("http://api.github.com/repos/nordtal/season-2/releases/latest")));
        assertFalse(SourceHttp.isGitHubApi(
                URI.create("https://api.github.com:8443/repos/nordtal/season-2/releases/latest")));
        assertFalse(SourceHttp.isGitHubApi(
                URI.create("https://user@api.github.com/repos/nordtal/season-2/releases/latest")));
        assertFalse(SourceHttp.isGitHubApi(
                URI.create("https://github.com/nordtal/season-2/releases/download/v0.1.0/smp.jar")));
        assertFalse(SourceHttp.isGitHubApi(URI.create("https://objects.githubusercontent.com/release-asset")));
        assertFalse(SourceHttp.isGitHubApi(URI.create("https://api.modrinth.com/v2/project/HYKaKraK/version")));
        assertFalse(
                SourceHttp.isGitHubApi(URI.create("https://fill.papermc.io/v3/projects/paper/versions/26.2/builds")));
        assertFalse(SourceHttp.isGitHubApi(
                URI.create("https://api.github.com.attacker.example/repos/nordtal/season-2/releases/latest")));
        assertFalse(SourceHttp.isGitHubApi(
                URI.create("https://evilapi.github.com/repos/nordtal/season-2/releases/latest")));
    }

    @Test
    void nonGitHubHostNeverReceivesGitHubToken() throws IOException {
        final AtomicReference<String> receivedAuth = new AtomicReference<>();
        final HttpServer thirdParty = server();
        thirdParty.createContext("/v2/project", exchange -> {
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            reply(exchange, 200, "[]");
        });
        thirdParty.start();
        try {
            final URI uri = uriOf(thirdParty, "/v2/project");
            final Http github = SourceHttp.github(Duration.ofSeconds(2), "ghp_secret_token", counted);
            assertEquals("[]", github.get(uri));
            assertNull(receivedAuth.get());

            final Http publicHttp = SourceHttp.over(SourceHttp.client(Duration.ofSeconds(2), counted));
            assertEquals("[]", publicHttp.get(uri));
            assertNull(receivedAuth.get());
        } finally {
            thirdParty.stop(0);
        }
    }

    @Test
    void crossHostRedirectNeverReceivesGitHubToken() throws IOException {
        final AtomicReference<String> originAuth = new AtomicReference<>();
        final AtomicReference<String> targetAuth = new AtomicReference<>();
        final HttpServer target = server();
        target.createContext("/asset", exchange -> {
            targetAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            reply(exchange, 200, "asset-body");
        });
        final HttpServer origin = server();
        for (final int status : List.of(301, 302, 303, 307, 308)) {
            origin.createContext("/r/" + status, exchange -> {
                originAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                redirect(exchange, status, uriOf(target, "/asset").toString());
            });
        }
        target.start();
        origin.start();
        try {
            final int originPort = origin.getAddress().getPort();
            final Http scoped = SourceHttp.scoped(
                    Duration.ofSeconds(2), "ghp_secret_token", counted, uri -> uri.getPort() == originPort);
            for (final int status : List.of(301, 302, 303, 307, 308)) {
                originAuth.set(null);
                targetAuth.set(null);
                assertEquals("asset-body", scoped.get(uriOf(origin, "/r/" + status)));
                assertEquals("Bearer ghp_secret_token", originAuth.get());
                assertNull(targetAuth.get(), "redirect status " + status + " must not forward Authorization");
            }
        } finally {
            origin.stop(0);
            target.stop(0);
        }
    }

    @Test
    void sameOriginRedirectKeepsTokenAndCrossHostBounceNeverReattachesIt() throws IOException {
        final AtomicReference<String> sameOriginAuth = new AtomicReference<>();
        final AtomicReference<String> bounceHostAuth = new AtomicReference<>();
        final AtomicReference<String> returnedOriginAuth = new AtomicReference<>();
        final HttpServer origin = server();
        final HttpServer other = server();
        origin.createContext("/old", exchange -> redirect(exchange, 301, "/new"));
        origin.createContext("/new", exchange -> {
            sameOriginAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            reply(exchange, 200, "moved");
        });
        origin.createContext(
                "/bounce-start",
                exchange -> redirect(exchange, 302, uriOf(other, "/hop").toString()));
        origin.createContext("/bounce-end", exchange -> {
            returnedOriginAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            reply(exchange, 200, "bounced");
        });
        other.createContext("/hop", exchange -> {
            bounceHostAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            redirect(exchange, 302, uriOf(origin, "/bounce-end").toString());
        });
        origin.start();
        other.start();
        try {
            final int originPort = origin.getAddress().getPort();
            final Http scoped = SourceHttp.scoped(
                    Duration.ofSeconds(2), "ghp_secret_token", counted, uri -> uri.getPort() == originPort);

            assertEquals("moved", scoped.get(uriOf(origin, "/old")));
            assertEquals("Bearer ghp_secret_token", sameOriginAuth.get());

            assertEquals("bounced", scoped.get(uriOf(origin, "/bounce-start")));
            assertNull(bounceHostAuth.get());
            assertNull(returnedOriginAuth.get());
        } finally {
            origin.stop(0);
            other.stop(0);
        }
    }

    @Test
    void blankTokenNeverSendsAuthorizationHeader() throws IOException {
        final AtomicReference<String> receivedAuth = new AtomicReference<>();
        final HttpServer origin = server();
        origin.createContext("/releases/latest", exchange -> {
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            reply(exchange, 200, "{}");
        });
        origin.start();
        try {
            final Http scoped = SourceHttp.scoped(Duration.ofSeconds(2), "   ", counted, uri -> true);
            assertEquals("{}", scoped.get(uriOf(origin, "/releases/latest")));
            assertNull(receivedAuth.get());
        } finally {
            origin.stop(0);
        }
    }

    @Test
    void redirectLoopUnsupportedSchemeMissingLocationAndExplainedErrorsFailCleanly() throws IOException {
        final HttpServer origin = server();
        origin.createContext("/loop", exchange -> redirect(exchange, 302, "/loop"));
        origin.createContext("/file-redirect", exchange -> redirect(exchange, 302, "file:///etc/passwd"));
        origin.createContext("/no-location", exchange -> reply(exchange, 302, "moved"));
        origin.createContext("/rate-limited", exchange -> reply(exchange, 403, "limit"));
        origin.createContext("/redirect-404", exchange -> redirect(exchange, 302, "/missing"));
        origin.createContext("/missing", exchange -> reply(exchange, 404, "gone"));
        origin.start();
        try {
            final Http scoped = SourceHttp.scoped(Duration.ofSeconds(2), "ghp_secret_token", counted, uri -> true);

            final IOException loop = assertThrows(IOException.class, () -> scoped.get(uriOf(origin, "/loop")));
            assertTrue(String.valueOf(loop.getMessage()).contains("Too many redirects"), loop.getMessage());

            final IOException fileRedirect =
                    assertThrows(IOException.class, () -> scoped.get(uriOf(origin, "/file-redirect")));
            assertTrue(
                    String.valueOf(fileRedirect.getMessage()).contains("unsupported URI"), fileRedirect.getMessage());

            final HttpFailure noLocation =
                    assertThrows(HttpFailure.class, () -> scoped.get(uriOf(origin, "/no-location")));
            assertEquals(302, noLocation.status());

            final HttpFailure rateLimited =
                    assertThrows(HttpFailure.class, () -> scoped.get(uriOf(origin, "/rate-limited")));
            assertEquals(403, rateLimited.status());
            assertTrue(String.valueOf(rateLimited.getMessage()).contains("STEWARD_GITHUB_TOKEN"));

            final HttpFailure missing =
                    assertThrows(HttpFailure.class, () -> scoped.get(uriOf(origin, "/redirect-404")));
            assertEquals(404, missing.status());
            assertTrue(String.valueOf(missing.getMessage()).contains("does not exist"));

            final IOException downgrade = assertThrows(
                    IOException.class,
                    () -> SourceHttp.redirectTarget(
                            URI.create("https://api.github.com/repos/nordtal/season-2/releases/latest"),
                            "http://api.github.com/repos/nordtal/season-2/releases/latest"));
            assertTrue(String.valueOf(downgrade.getMessage()).contains("insecure redirect"), downgrade.getMessage());
        } finally {
            origin.stop(0);
        }
    }

    private Duration total() {
        return pauses.stream().reduce(Duration.ZERO, Duration::plus);
    }

    private static HttpServer server() throws IOException {
        return HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    }

    private static URI uriOf(final HttpServer server, final String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private static void reply(final com.sun.net.httpserver.HttpExchange exchange, final int status, final String text)
            throws IOException {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void redirect(
            final com.sun.net.httpserver.HttpExchange exchange, final int status, final String location)
            throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private static URI unreachable() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/smp.jar");
        }
    }
}
