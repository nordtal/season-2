package eu.nordtal.season.database.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.document.Document;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies that {@link AppliedDocuments#remerge()} re-evaluates stored documents when admin blocks change. */
class AppliedDocumentsTest {

    private static final String DECLARATIONS = """
            [{"namespace":"test","name":"banner","title":"Banner","area":"Test","shape":"PLAIN",
              "values":{},"slots":[]}]
            """;

    private static final String PACKAGED = """
            {"parts":[{"type":"TEXT","lines":[{"text":{"en":"Packaged banner"}}]}]}
            """;

    private static final String ADMIN = """
            {"parts":[{"type":"TEXT","lines":[{"text":{"en":"{@snippets.tag}"}}]}]}
            """;

    @Test
    void remergeAdoptsStoredDocumentOnceAdminBlockBecomesAvailable(@TempDir final Path dir) throws IOException {
        final Path docsDir = dir.resolve("documents/test");
        Files.createDirectories(docsDir);
        Files.writeString(docsDir.resolve("declarations.json"), DECLARATIONS);
        Files.writeString(docsDir.resolve("banner.json"), PACKAGED);

        final Messages messages = Messages.load("messages/terms", Locale.ENGLISH);
        try (URLClassLoader loader =
                new URLClassLoader(new URL[] {dir.toUri().toURL()}, getClass().getClassLoader())) {
            final AppliedDocuments applied = new AppliedDocuments(loader, Set.of("test"), messages);
            final Document adminDoc = Document.decode(ADMIN);
            applied.hold(List.of(new DocumentStore.StoredDocument("test", "banner", adminDoc, "hash")));

            // Before snippets.tag exists, the invalid override falls back to the packaged line.
            assertEquals(
                    Document.decode(PACKAGED), applied.applied("test", "banner").document());
            assertFalse(applied.remerge());

            messages.adminBlocks(List.of(new AdminBlock("snippets.tag", "Tag", List.of(), Map.of("en", "Live tag"))));
            assertTrue(applied.remerge());
            assertEquals(adminDoc, applied.applied("test", "banner").document());
            assertFalse(applied.remerge());
        }
    }
}
