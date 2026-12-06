package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonObject;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/** Tests preview/check validation and legacy update submission over the full {@link Web} route table. */
class UpdatesPreviewApiTest extends WebTestSupport {

    @Test
    void previewAndCheckRoutesValidateInputsBeforeRoutingToRunId() throws Exception {
        settleOpenRuns();

        final HttpResponse<String> badService = get("/api/updates/preview?service=INVALID_NAME!!");
        assertEquals(400, badService.statusCode(), badService.body());

        final HttpResponse<String> missingService = get("/api/updates/preview?service=does-not-exist");
        assertEquals(404, missingService.statusCode(), missingService.body());

        final HttpResponse<String> unconfiguredCheck = get("/api/updates/checks/unknown-attempt");
        assertEquals(503, unconfiguredCheck.statusCode(), unconfiguredCheck.body());

        final HttpResponse<String> blankPrecondition =
                post(http, "/api/updates", "{\"kind\":\"UPDATE\",\"precondition\":\"   \"}");
        assertEquals(400, blankPrecondition.statusCode(), blankPrecondition.body());

        final HttpResponse<String> nonUpdatePrecondition =
                post(http, "/api/updates", "{\"kind\":\"RESTART\",\"services\":[\"smp\"],\"precondition\":\"abc\"}");
        assertEquals(400, nonUpdatePrecondition.statusCode(), nonUpdatePrecondition.body());
    }

    @Test
    void legacyUpdateWithoutPreconditionStillSubmits() throws Exception {
        settleOpenRuns();
        holdTheKey(http, authenticator);
        final HttpResponse<String> asked = post(http, "/api/updates", "{\"kind\":\"UPDATE\",\"services\":[\"smp\"]}");
        assertEquals(202, asked.statusCode(), asked.body());
        final JsonObject run = GSON.fromJson(asked.body(), JsonObject.class);
        assertEquals("UPDATE", run.get("kind").getAsString());
        settleOpenRuns();
    }
}
