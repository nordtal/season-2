package eu.nordtal.season.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentCheck;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Text;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.PlainText;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Verifies that admin building blocks resolve in Messages, MessageCheck and DocumentCheck like packaged blocks. */
class AdminBlockTest {

    @Test
    void messageCheckDocumentCheckAndRenderingResolveAdminBlocksWithParameters() {
        final Messages messages = Messages.load("messages/terms", Locale.ENGLISH, Locale.GERMAN);
        final AdminBlock retry = new AdminBlock(
                "snippets.try-again",
                "Try again",
                List.of(new AdminBlock.Parameter("minutes", "number", "5")),
                Map.of("en", "Try again in {minutes} minutes.", "de", "Versuche es in {minutes} Minuten erneut."));
        messages.adminBlocks(List.of(retry));

        final Declaration caller = Declaration.of(
                Map.of("wait", new Declaration.Placeholder("number", "3", false)),
                Set.of("wait"),
                Set.of(),
                false,
                200,
                false);
        assertEquals(
                List.of(),
                MessageCheck.check(
                        "Failed. {@snippets.try-again, minutes=wait}",
                        caller,
                        MessageCheck.Mode.OVERRIDE,
                        messages.blocks(Locale.ENGLISH)));

        final Messages.Prepared prepared = messages.prepare(
                Viewer.of(Locale.GERMAN),
                "Fehler. {@snippets.try-again, minutes=wait}",
                Map.of("wait", 3),
                caller.values(),
                TextFormat.PLAIN,
                "test");
        assertEquals(
                "Fehler. Versuche es in 3 Minuten erneut.",
                PlainText.of(prepared.pieces(), prepared.language(), prepared.zone(), prepared.words()));

        final DocumentDeclaration docDecl = new DocumentDeclaration(
                "discord",
                "failed",
                "Failed",
                false,
                "Errors",
                DocumentSpec.Shape.PLAIN,
                0,
                Map.of("wait", new Value("number", "3", null)),
                List.of());
        final Document doc = new Document(List.of(Part.text(List.of(new Line(
                new Text(Map.of(
                        "en", List.of("{@snippets.try-again, minutes=wait}"),
                        "de", List.of("{@snippets.try-again, minutes=wait}"))),
                null,
                null,
                null)))));
        assertTrue(DocumentCheck.errors(
                        docDecl,
                        doc,
                        MessageCheck.Mode.OVERRIDE,
                        language -> messages.blocks(Locale.forLanguageTag(language)))
                .isEmpty());
    }
}
