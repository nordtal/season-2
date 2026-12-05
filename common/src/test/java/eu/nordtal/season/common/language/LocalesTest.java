package eu.nordtal.season.common.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Checks that every case of {@link Locales} ends in a locale, since it sits on the login path. */
class LocalesTest {

    @Test
    void parsesTheTagsSeasonTwoActuallyStores() {
        assertEquals(Locale.ENGLISH, Locales.parse("en"));
        assertEquals(Locale.GERMAN, Locales.parse("de"));
        assertEquals(Locale.GERMANY, Locales.parse("de-DE"));
    }

    @Test
    void degradesToEnglishInsteadOfThrowing() {
        assertEquals(Locale.ENGLISH, Locales.parse(null));
        assertEquals(Locale.ENGLISH, Locales.parse(""));
        assertEquals(Locale.ENGLISH, Locales.parse("   "));
        assertEquals(Locale.ENGLISH, Locales.parse("!!! not a language tag !!!"));
    }

    @Test
    void aPersonalChoiceOutsideTheTwoLanguagesReadsAsTheDefault() {
        assertEquals(new Locales.Preference(Locale.GERMAN, true), Locales.personal(" de-AT "));
        assertEquals(new Locales.Preference(Locale.ENGLISH, true), Locales.personal("en"));
        assertEquals(new Locales.Preference(Locale.ENGLISH, false), Locales.personal("fr"));
        assertEquals(new Locales.Preference(Locale.ENGLISH, false), Locales.personal(null));
    }

    @Test
    void namesALanguageInItselfCapitalised() {
        assertEquals("Deutsch", Locales.ownName(Locale.GERMAN));
        assertEquals("Français", Locales.ownName(Locale.FRENCH));
        assertEquals("xx", Locales.ownName(Locale.of("xx")));
    }

    @Test
    void storesTheLanguageOnly() {
        assertEquals("de", Locales.tag(Locale.GERMANY));
        assertEquals("de", Locales.tag(Locale.forLanguageTag("de-AT")));
        assertEquals("en", Locales.tag(Locale.US));
        assertEquals("en", Locales.tag(null));
        assertEquals("en", Locales.tag(Locale.ROOT));
    }

    @Test
    void validatesLowercaseBcp47LanguageTags() {
        assertTrue(Locales.isValidTag("en"));
        assertTrue(Locales.isValidTag("de"));
        assertTrue(Locales.isValidTag("pt-br"));
        assertTrue(Locales.isValidTag("zh-hans"));
        assertFalse(Locales.isValidTag(null));
        assertFalse(Locales.isValidTag(""));
        assertFalse(Locales.isValidTag("en-US"));
        assertFalse(Locales.isValidTag("english"));
        assertFalse(Locales.isValidTag("a"));
    }
}
