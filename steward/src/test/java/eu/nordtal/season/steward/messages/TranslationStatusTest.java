package eu.nordtal.season.steward.messages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Text;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tests {@link TranslationStatus} computation for messages and documents. */
class TranslationStatusTest {

    private static MessageEntry message(
            final String bundle,
            final String key,
            final Map<String, List<String>> packaged,
            final Map<String, List<String>> overrides) {
        return new MessageEntry(
                key, bundle, packaged, overrides, true, null, null, List.of(), List.of(), null, List.of("CHAT"), 0);
    }

    @Test
    void computesChangedMissingIdenticalAndFallenBackForMessages() {
        final MessageEntry missingDe = message("smp", "a", Map.of("en", List.of("Hello")), Map.of());
        final MessageEntry identicalDe =
                message("smp", "b", Map.of("en", List.of("Hello"), "de", List.of("Hello")), Map.of());
        final MessageEntry changedDe = message(
                "smp", "c", Map.of("en", List.of("Hello"), "de", List.of("Salut")), Map.of("de", List.of("Hey")));
        final MessageEntry staleDe = message(
                "smp", "d", Map.of("en", List.of("Hello"), "de", List.of("Salut v2")), Map.of("de", List.of("Hey")));

        final Map<String, List<String>> expected = TranslationStatus.bundleLanguages(
                List.of(missingDe, identicalDe, changedDe, staleDe), List.of("en", "de"));
        assertEquals(List.of("en", "de"), expected.get("smp"));

        final TranslationStatus sMissing = TranslationStatus.ofMessage(missingDe, expected.get("smp"), Map.of());
        assertFalse(sMissing.changed());
        assertTrue(sMissing.missing());
        assertFalse(sMissing.identical());
        assertFalse(sMissing.fallenBack());
        assertTrue(sMissing.languages().get("de").missing());
        assertFalse(sMissing.languages().get("en").missing());

        final TranslationStatus sIdentical = TranslationStatus.ofMessage(identicalDe, expected.get("smp"), Map.of());
        assertFalse(sIdentical.missing());
        assertTrue(sIdentical.identical());
        assertTrue(sIdentical.languages().get("de").identical());
        assertFalse(sIdentical.languages().get("en").identical());

        final MessageOverride freshRow =
                new MessageOverride("smp", "c", "de", 0, "Hey", PackagedTexts.hash(List.of("Salut")));
        final TranslationStatus sChanged =
                TranslationStatus.ofMessage(changedDe, expected.get("smp"), Map.of("de", List.of(freshRow)));
        assertTrue(sChanged.changed());
        assertFalse(sChanged.fallenBack());
        assertTrue(sChanged.languages().get("de").changed());
        assertFalse(sChanged.languages().get("en").changed());

        final MessageOverride staleRow =
                new MessageOverride("smp", "d", "de", 0, "Hey", PackagedTexts.hash(List.of("Salut v1")));
        final TranslationStatus sStale =
                TranslationStatus.ofMessage(staleDe, expected.get("smp"), Map.of("de", List.of(staleRow)));
        assertTrue(sStale.changed());
        assertTrue(sStale.fallenBack());
        assertTrue(sStale.languages().get("de").fallenBack());
    }

    @Test
    void englishOnlyBundleIsNotFlaggedAsMissingGerman() {
        final MessageEntry stewardText = message("steward", "title", Map.of("en", List.of("Steward")), Map.of());
        final Map<String, List<String>> expected =
                TranslationStatus.bundleLanguages(List.of(stewardText), List.of("en", "de"));
        assertEquals(List.of("en"), expected.get("steward"));

        final TranslationStatus status = TranslationStatus.ofMessage(stewardText, expected.get("steward"), Map.of());
        assertFalse(status.missing());
        assertFalse(status.identical());
        assertEquals(1, status.languages().size());
    }

    @Test
    void computesDocumentStatusAcrossLanguagesAndEnglishOnly() {
        final DocumentDeclaration bilingual = new DocumentDeclaration(
                "discord", "notice", "Notice", false, "General", DocumentSpec.Shape.MESSAGE, 0, Map.of(), List.of());
        final Document missingDe = new Document(List.of(Part.text(
                List.of(new Line(new Text(Map.of("en", List.of("Welcome"))), null, null, null)))));
        final TranslationStatus sMissing =
                TranslationStatus.ofDocument(bilingual, missingDe, null, List.of(), List.of("en", "de"));
        assertFalse(sMissing.changed());
        assertTrue(sMissing.missing());
        assertFalse(sMissing.identical());
        assertFalse(sMissing.fallenBack());

        final Document identicalDoc = new Document(List.of(Part.text(List.of(
                new Line(new Text(Map.of("en", List.of("Nordtal"), "de", List.of("Nordtal"))), null, null, null)))));
        final TranslationStatus sAdapted = TranslationStatus.ofDocument(
                bilingual,
                missingDe,
                identicalDoc,
                List.of(new DocumentMerge.Adaptation(DocumentMerge.Change.SLOT_ADDED, "extra")),
                List.of("en", "de"));
        assertTrue(sAdapted.changed());
        assertFalse(sAdapted.missing());
        assertTrue(sAdapted.identical());
        assertFalse(sAdapted.fallenBack());
        assertFalse(sAdapted.languages().get("en").fallenBack());
        assertFalse(sAdapted.languages().get("de").fallenBack());

        final TranslationStatus sSetAside = TranslationStatus.ofDocument(
                bilingual,
                missingDe,
                identicalDoc,
                List.of(new DocumentMerge.Adaptation(DocumentMerge.Change.SET_ASIDE, "broken")),
                List.of("en", "de"));
        assertTrue(sSetAside.fallenBack());
        assertTrue(sSetAside.languages().get("en").fallenBack());
        assertTrue(sSetAside.languages().get("de").fallenBack());

        final DocumentDeclaration englishOnly = new DocumentDeclaration(
                "discord", "admin", "Admin", true, "Admin", DocumentSpec.Shape.MESSAGE, 0, Map.of(), List.of());
        final TranslationStatus sEnglishOnly =
                TranslationStatus.ofDocument(englishOnly, missingDe, null, List.of(), List.of("en", "de"));
        assertFalse(sEnglishOnly.missing());
        assertFalse(sEnglishOnly.identical());
        assertFalse(sEnglishOnly.fallenBack());
    }

    @Test
    void formatOnlyDocumentIsNotFlaggedAsMissingGerman() {
        final DocumentDeclaration chatLine = new DocumentDeclaration(
                "smp", "chat.line", "Chat line", false, "Chat", DocumentSpec.Shape.MESSAGE, 0, Map.of(), List.of());
        final Document packaged = new Document(List.of(Part.text(List.of(new Line(
                new Text(Map.of("en", List.of("{sender.name} <glyph:separator> {message}"))), null, null, null)))));
        final TranslationStatus status =
                TranslationStatus.ofDocument(chatLine, packaged, null, List.of(), List.of("en", "de"));
        assertFalse(status.missing());
        assertFalse(status.languages().get("de").missing());
        assertFalse(status.identical());
    }
}
