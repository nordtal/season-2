package eu.nordtal.season.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.context.MessageEnvironment;
import eu.nordtal.season.messages.context.NetworkContext;
import eu.nordtal.season.messages.context.SeasonContext;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentCheck;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Documents;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Text;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.PlainText;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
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

    @Test
    void overrideReferencingAdminBlockAppliesAfterAdminBlocksLoadAndSurvivesDocumentMerge() {
        final Messages messages = Messages.load("messages/terms", Locale.ENGLISH, Locale.GERMAN);
        final List<String> packaged = messages.packaged("terms", "terms.access", Locale.ENGLISH);
        messages.override(List.of(new MessageOverride(
                "terms", "terms.access", "en", 0, "{@snippets.badge}", PackagedTexts.hash(packaged))));
        final AdminBlock badge = new AdminBlock("snippets.badge", "Badge", List.of(), Map.of("en", "Access+"));
        messages.adminBlocks(List.of(badge));
        assertEquals("Access+", messages.format(Locale.ENGLISH, new MessageRef("terms.access", Map.of())));

        final DocumentDeclaration docDecl = new DocumentDeclaration(
                "discord", "badge-doc", "Badge doc", false, "Test", DocumentSpec.Shape.PLAIN, 0, Map.of(), List.of());
        final Document packagedDoc = new Document(List.of(Part.text(
                List.of(new Line(new Text(Map.of("en", List.of("Plain"))), null, null, null)))));
        final Document adminDoc = new Document(List.of(Part.text(
                List.of(new Line(new Text(Map.of("en", List.of("{@snippets.badge}"))), null, null, null)))));
        final DocumentMerge.Merged merged = DocumentMerge.merge(
                new Documents.Packaged(docDecl, packagedDoc),
                adminDoc,
                "previous-hash",
                messages.blockCatalog()::forCheck);
        assertEquals(adminDoc, merged.document());
        assertTrue(merged.adaptations().isEmpty());
    }

    @Test
    void liveEnvironmentSupplierUpdatesGlobalsWithoutReloadingMessages() {
        final AtomicReference<MessageEnvironment> env = new AtomicReference<>(MessageEnvironment.of(
                "smp",
                new SeasonContext(2, "Season 2"),
                new NetworkContext("Nordtal", "play.nordtal.eu", "discord.gg/one"),
                ZoneId.of("Europe/Berlin"),
                Tone::hex));
        final Messages messages = Messages.load(
                        AdminBlockTest.class.getClassLoader(), List.of("messages/terms"), Locale.ENGLISH)
                .within(env::get);
        final AdminBlock block = new AdminBlock(
                "snippets.invite", "Invite", List.of(), Map.of("en", "{season.name} at {network.invite}"));
        messages.adminBlocks(List.of(block));
        final List<String> packaged = messages.packaged("terms", "terms.access", Locale.ENGLISH);
        messages.override(List.of(new MessageOverride(
                "terms", "terms.access", "en", 0, "{@snippets.invite}", PackagedTexts.hash(packaged))));

        assertEquals(
                "Season 2 at discord.gg/one",
                messages.format(Locale.ENGLISH, new MessageRef("terms.access", Map.of())));

        env.set(MessageEnvironment.of(
                "smp",
                new SeasonContext(3, "Season 3"),
                new NetworkContext("Nordtal", "play.nordtal.eu", "discord.gg/two"),
                ZoneId.of("Europe/Berlin"),
                Tone::hex));
        assertEquals(
                "Season 3 at discord.gg/two",
                messages.format(Locale.ENGLISH, new MessageRef("terms.access", Map.of())));
    }
}
