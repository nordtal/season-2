package eu.nordtal.season.common.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class MilestoneNameResolverTest {

    @Test
    void renamingEnglishWhileGermanIsBlankDoesNotFallBackToEnglishLegacyLine() {
        final MilestoneNameResolver.Resolved resolved =
                MilestoneNameResolver.resolve("foothold", "Base Camp", "", () -> "Legacy Foothold", () -> "");
        assertEquals("Base Camp", resolved.en());
        assertEquals("Base Camp", resolved.de());
        assertFalse(resolved.enFromLegacy());
        assertFalse(resolved.deFromLegacy());
    }

    @Test
    void blankGermanUsesGermanLegacyLineWhenPresent() {
        final MilestoneNameResolver.Resolved resolved = MilestoneNameResolver.resolve(
                "foothold", "Base Camp", "", () -> "Legacy Foothold", () -> "Brückenkopf");
        assertEquals("Base Camp", resolved.en());
        assertEquals("Brückenkopf", resolved.de());
        assertFalse(resolved.enFromLegacy());
        assertTrue(resolved.deFromLegacy());
    }

    @Test
    void missingConfiguredAndLegacyNamesFallBackToKeyInBothLanguages() {
        final MilestoneNameResolver.Resolved resolved =
                MilestoneNameResolver.resolve("harbour", "", "", () -> "", () -> "");
        assertEquals("harbour", resolved.en());
        assertEquals("harbour", resolved.de());
        assertFalse(resolved.enFromLegacy());
        assertFalse(resolved.deFromLegacy());
    }

    @Test
    void localeSelectionUsesGermanOnlyForGermanAndEnglishForAbsentOrUnsupported() {
        assertTrue(MilestoneNameResolver.isGerman(Locale.GERMAN));
        assertTrue(MilestoneNameResolver.isGerman(Locale.forLanguageTag("de-AT")));
        assertFalse(MilestoneNameResolver.isGerman(Locale.ENGLISH));
        assertFalse(MilestoneNameResolver.isGerman(Locale.FRENCH));
        assertFalse(MilestoneNameResolver.isGerman(null));

        assertEquals(
                "Basislager",
                MilestoneNameResolver.forLocale(
                        Locale.GERMAN, "foothold", "Base Camp", "Basislager", () -> "", () -> ""));
        assertEquals(
                "Base Camp",
                MilestoneNameResolver.forLocale(
                        Locale.FRENCH, "foothold", "Base Camp", "Basislager", () -> "", () -> ""));
        assertEquals(
                "Base Camp",
                MilestoneNameResolver.forLocale(null, "foothold", "Base Camp", "Basislager", () -> "", () -> ""));
    }
}
