package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

/** Checks that the frontend run search aliases match {@code RunSearchVocabulary.KIND_ALIASES}. */
class RunSearchTermsTest {

    @Test
    void theCommittedRunSearchTermsMatchTheBackendVocabulary() throws IOException {
        assertEquals(
                RunSearchTerms.render(),
                Files.readString(RunSearchTerms.TARGET, StandardCharsets.UTF_8),
                "frontend/src/lib/run-search-terms.gen.ts is stale: run ./gradlew :steward:generateApiTypes");
    }
}
