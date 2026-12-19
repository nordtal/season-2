package eu.nordtal.season.common.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import eu.nordtal.season.common.time.Backoff;
import eu.nordtal.season.common.time.Waiting;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WebClientTest {

    private HttpServer server;
    private final AtomicReference<String> seenAuthorization = new AtomicReference<>();
    private final AtomicReference<String> seenBody = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok", exchange -> {
            seenAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(exchange, 200, "{\"name\":\"smp\"}");
        });
        server.createContext("/missing", exchange -> answer(exchange, 404, "no such thing"));
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            answer(exchange, 302, "");
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void answer(final com.sun.net.httpserver.HttpExchange exchange, final int status, final String body)
            throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private URI at(final String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    record Named(String name) {}

    @Test
    void theTokenTravelsWithEveryRequestAndTheBodyReadsAsJson() throws IOException {
        final WebClient client = WebClient.create(Duration.ofSeconds(5)).bearer("secret");

        assertEquals(new Named("smp"), client.get(at("/ok")).okJson(Named.class));
        assertEquals("Bearer secret", seenAuthorization.get());
    }

    @Test
    void aStatusThatIsNotSuccessIsRefusedWithItsStatusAndBody() throws IOException {
        final WebClient client = WebClient.create(Duration.ofSeconds(5));

        final HttpFailure failure = assertThrows(HttpFailure.class, () -> client.text(at("/missing")));

        assertEquals(404, failure.status());
        assertEquals("no such thing", failure.body());
    }

    @Test
    void aRedirectIsFollowedOnlyWhenAskedFor() throws IOException {
        assertEquals(
                302, WebClient.create(Duration.ofSeconds(5)).get(at("/moved")).status());
        assertEquals(
                200,
                WebClient.create(Duration.ofSeconds(5))
                        .followingRedirects()
                        .get(at("/moved"))
                        .status());
    }

    @Test
    void aFormIsEncodedInOrder() throws IOException {
        WebClient.create(Duration.ofSeconds(5)).postForm(at("/ok"), Map.of("code", "a b&c"));

        assertEquals("code=a+b%26c", seenBody.get());
    }

    @Test
    void aDownloadLandsInItsDirectory(@TempDir final Path root) throws IOException {
        final Path file = root.resolve("plugins/smp.jar");

        WebClient.create(Duration.ofSeconds(5)).download(at("/ok"), file);

        assertEquals("{\"name\":\"smp\"}", Files.readString(file));
    }

    @Test
    void aGetThatCannotConnectIsTriedAgainAsOftenAsAsked() throws IOException {
        final int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        final List<Duration> pauses = new ArrayList<>();
        final Waiting counted = new Waiting() {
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
        final WebClient client = WebClient.create(Duration.ofSeconds(2))
                .retrying(3, new Backoff(Duration.ofMillis(10), Duration.ofMillis(40)), counted);

        assertThrows(IOException.class, () -> client.get(URI.create("http://127.0.0.1:" + closed + "/")));

        assertEquals(List.of(Duration.ofMillis(10), Duration.ofMillis(20)), pauses);
    }

    @Test
    void aDownloadThatCannotConnectIsTriedAgainAsOftenAsAsked(@TempDir final Path root) throws IOException {
        final int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        final List<Duration> pauses = new ArrayList<>();
        final Waiting counted = new Waiting() {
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
        final WebClient client = WebClient.create(Duration.ofSeconds(2))
                .retrying(3, new Backoff(Duration.ofMillis(10), Duration.ofMillis(40)), counted);

        assertThrows(
                IOException.class,
                () -> client.download(URI.create("http://127.0.0.1:" + closed + "/smp.jar"), root.resolve("smp.jar")));

        assertEquals(List.of(Duration.ofMillis(10), Duration.ofMillis(20)), pauses);
    }

    @Test
    void aDownloadRefusedWithAStatusIsNotRetried(@TempDir final Path root) {
        final List<Duration> pauses = new ArrayList<>();
        final Waiting counted = new Waiting() {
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
        final WebClient client =
                WebClient.create(Duration.ofSeconds(5)).retrying(3, Backoff.fixed(Duration.ofMillis(10)), counted);

        assertThrows(HttpFailure.class, () -> client.download(at("/missing"), root.resolve("smp.jar")));
        assertTrue(pauses.isEmpty());
    }

    @Test
    void aStatusIsAnAnswerAndIsNotRetried() throws IOException {
        final List<Duration> pauses = new ArrayList<>();
        final Waiting counted = new Waiting() {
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
        final WebClient client =
                WebClient.create(Duration.ofSeconds(5)).retrying(3, Backoff.fixed(Duration.ofMillis(10)), counted);

        assertFalse(client.get(at("/missing")).ok());
        assertTrue(pauses.isEmpty());
    }

    @Test
    void webClientIsAutoCloseable() {
        assertTrue(AutoCloseable.class.isAssignableFrom(WebClient.class));
    }

    @Test
    void followingRedirectsAndDerivedClientsBuildOneHttpClientAndCloseTerminatesIt() throws IOException {
        final AtomicInteger built = new AtomicInteger();
        final List<HttpClient> created = new ArrayList<>();
        try (WebClient client = WebClient.create(
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(5),
                        HttpClient.Redirect.NEVER,
                        (connect, redirects) -> {
                            built.incrementAndGet();
                            final HttpClient http = HttpClient.newBuilder()
                                    .connectTimeout(connect)
                                    .followRedirects(redirects)
                                    .build();
                            created.add(http);
                            return http;
                        })
                .followingRedirects()
                .header("X-Test", "one")
                .bearer("secret")) {
            assertEquals(0, built.get());
            assertEquals(200, client.get(at("/moved")).status());
            assertEquals(200, client.header("X-Two", "two").get(at("/ok")).status());
            assertEquals(1, built.get());
            assertFalse(created.getFirst().isTerminated());
            client.close();
            client.close();
            assertTrue(created.getFirst().isTerminated());
            assertThrows(IllegalStateException.class, () -> client.get(at("/ok")));
        }
    }

    @Test
    void createWithRedirectPolicyFollowsRedirectsDirectly() throws IOException {
        try (WebClient client =
                WebClient.create(Duration.ofSeconds(5), Duration.ofSeconds(5), HttpClient.Redirect.NORMAL)) {
            assertEquals(200, client.get(at("/moved")).status());
        }
    }

    @Test
    void nonPositiveConnectTimeoutIsRefusedAtCreateTime() {
        assertThrows(IllegalArgumentException.class, () -> WebClient.create(Duration.ZERO));
        assertThrows(
                IllegalArgumentException.class, () -> WebClient.create(Duration.ofMillis(-1), Duration.ofSeconds(5)));
    }

    @Test
    void aFailedDownloadDoesNotOverwriteAnExistingFileOrLeaveTempFiles(@TempDir final Path root) throws IOException {
        final Path file = root.resolve("smp.jar");
        Files.writeString(file, "original");
        try (ServerSocket raw = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread responder = startTruncatedResponder(raw);
            final URI truncated = URI.create("http://127.0.0.1:" + raw.getLocalPort() + "/truncated");
            assertThrows(
                    IOException.class,
                    () -> WebClient.create(Duration.ofSeconds(5)).download(truncated, file));
            responder.join(5000);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }

        assertEquals("original", Files.readString(file));
        try (var entries = Files.list(root)) {
            assertEquals(List.of(file), entries.toList());
        }
    }

    @Test
    void aFailedDownloadLeavesNoPartialFile(@TempDir final Path root) throws IOException {
        final Path file = root.resolve("plugins/smp.jar");
        try (ServerSocket raw = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread responder = startTruncatedResponder(raw);
            final URI truncated = URI.create("http://127.0.0.1:" + raw.getLocalPort() + "/truncated");
            assertThrows(
                    IOException.class,
                    () -> WebClient.create(Duration.ofSeconds(5)).download(truncated, file));
            responder.join(5000);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }

        assertFalse(Files.exists(file));
        if (Files.exists(file.getParent())) {
            try (var entries = Files.list(file.getParent())) {
                assertEquals(List.of(), entries.toList());
            }
        }
    }

    private static Thread startTruncatedResponder(final ServerSocket raw) {
        final Thread thread = new Thread(() -> {
            try (var socket = raw.accept()) {
                final var in = socket.getInputStream();
                final byte[] buffer = new byte[1024];
                final var _ = in.read(buffer);
                final OutputStream out = socket.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\npartial"
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (final IOException ignored) {
                // test teardown
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
