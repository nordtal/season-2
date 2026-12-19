package eu.nordtal.season.stewardbunq;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.bunq.sdk.exception.ExceptionFactory;
import com.bunq.sdk.exception.UncaughtExceptionError;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.BankWire;
import eu.nordtal.season.internalapi.InternalServer;
import io.javalin.Javalin;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What steward is told when bunq or steward-bunq makes no tab: bunq's status, if it answered one, and the words. */
class RefusedTest {

    @Test
    void bunqsRefusalCrossesWithTheStatusBunqAnswered() {
        final BankWire.Refused refused = StewardBunq.refused(
                ExceptionFactory.createExceptionForResponse(400, List.of("Amount too high."), "response-1"));

        assertEquals(400, refused.bunqStatus());
    }

    @Test
    void aMissingKeyAsksNoBunqAndSoCarriesNoStatus() {
        assertEquals(null, StewardBunq.refused(new BunqGateway.NotConfigured()).bunqStatus());
    }

    @Test
    void anUncaughtExceptionErrorFromBunqAnswers502WithRefusedBody() throws Exception {
        final Map<String, String> env = Map.of("NORDTAL_STEWARD_BUNQ_TOKEN", "test-secret");
        final InternalServer server = new InternalServer(BankWire.SERVICE, env::get);
        final Javalin app = server.start("127.0.0.1", 0, config -> {
            config.routes.get(
                    "/uncaught",
                    ctx -> StewardBunq.answer(ctx, () -> {
                        throw new UncaughtExceptionError(
                                new UnknownHostException("api.bunq.com: No address associated with hostname"));
                    }));
            config.routes.get(
                    "/jvm-error",
                    ctx -> StewardBunq.answer(ctx, () -> {
                        throw new AssertionError("unexpected jvm error");
                    }));
        });
        try (HttpClient client = HttpClient.newHttpClient()) {
            final HttpResponse<String> uncaught = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/uncaught"))
                            .header(InternalServer.TOKEN_HEADER, "test-secret")
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(502, uncaught.statusCode());
            final BankWire.Refused refused = Json.gson().fromJson(uncaught.body(), BankWire.Refused.class);
            assertEquals(null, refused.bunqStatus());
            assertEquals(
                    "Uncaught exception \"api.bunq.com: No address associated with hostname\".", refused.message());

            final HttpResponse<String> jvmError = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + "/jvm-error"))
                            .header(InternalServer.TOKEN_HEADER, "test-secret")
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(500, jvmError.statusCode());
        } finally {
            app.stop();
        }
    }
}
