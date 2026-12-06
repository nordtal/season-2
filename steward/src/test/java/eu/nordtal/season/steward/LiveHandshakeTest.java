package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.steward.live.LiveFeed;
import io.javalin.Javalin;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Verifies that `/api/live` emits `session-ended` when the session is already signed out on handshake. */
class LiveHandshakeTest {

    @Test
    void signedOutInitialLiveHandshakeEmitsSessionEndedBeforeClosing() throws Exception {
        final LiveFeed live = new LiveFeed(Waiting.on(Clock.systemUTC()), new ManualScheduler());
        final Javalin server = Javalin.create(
                        cfg -> cfg.routes.sse("/api/live", client -> live.serve(client, () -> false)))
                .start("127.0.0.1", 0);
        try {
            final HttpResponse<InputStream> response = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/api/live"))
                                    .header("Accept", "text/event-stream")
                                    .timeout(Duration.ofSeconds(10))
                                    .build(),
                            HttpResponse.BodyHandlers.ofInputStream());
            final List<String> lines = new ArrayList<>();
            try (BufferedReader body =
                    new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = body.readLine()) != null) {
                    lines.add(line);
                }
            }
            assertTrue(lines.contains("event: session-ended"), "expected event: session-ended in " + lines);
            assertTrue(lines.contains("data: " + LiveFeed.SIGNED_OUT), "expected signed-out message in " + lines);
        } finally {
            server.stop();
            live.close();
        }
    }
}
