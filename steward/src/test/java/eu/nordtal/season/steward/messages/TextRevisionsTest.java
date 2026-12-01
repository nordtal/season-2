package eu.nordtal.season.steward.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.messages.AdminBlock;
import io.javalin.http.BadRequestResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifies admin-block parsing and validation shared between saves and impact previews. */
class TextRevisionsTest {

    @Test
    void returnsNullWhenAdminBlockFieldIsAbsent() {
        assertNull(TextRevisions.adminBlockChange(TextRevisions.jsonObject("{\"changes\":{}}")));
    }

    @Test
    void parsesValidAdminBlockWithParameters() {
        final AdminBlock block = TextRevisions.adminBlockChange(TextRevisions.jsonObject("""
                        {
                          "adminBlock": {
                            "key": "snippets.retry",
                            "name": "Retry line",
                            "parameters": [{"name": "count", "kind": "number", "example": "3"}],
                            "texts": {"en": "Try {count} times.", "de": "retry-de {count}"}
                          }
                        }
                        """));
        assertNotNull(block);
        assertEquals("snippets.retry", block.key());
        assertEquals("Retry line", block.name());
        assertEquals(List.of(new AdminBlock.Parameter("count", "number", "3")), block.parameters());
        assertEquals(Map.of("en", "Try {count} times.", "de", "retry-de {count}"), block.texts());
    }

    @Test
    void refusesInvalidParameterKindOrBlankNameJustLikeSaveDoes() {
        assertThrows(BadRequestResponse.class, () -> TextRevisions.adminBlockChange(TextRevisions.jsonObject("""
                                {
                                  "adminBlock": {
                                    "key": "snippets.retry",
                                    "name": "Retry",
                                    "parameters": [{"name": "when", "kind": "date", "example": "today"}],
                                    "texts": {"en": "Hello"}
                                  }
                                }
                                """)));
        assertThrows(BadRequestResponse.class, () -> TextRevisions.adminBlockChange(TextRevisions.jsonObject("""
                                {
                                  "adminBlock": {
                                    "key": "snippets.retry",
                                    "name": "   ",
                                    "texts": {"en": "Hello"}
                                  }
                                }
                                """)));
    }
}
