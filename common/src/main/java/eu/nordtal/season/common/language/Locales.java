package eu.nordtal.season.common.language;

import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Converts a stored language tag to a {@link Locale} and back. It never throws. */
public final class Locales {

    /** The tag of {@link #DEFAULT}. */
    public static final String DEFAULT_TAG = "en";

    public static final Locale DEFAULT = Locale.of(DEFAULT_TAG);

    /** The canonical lowercase BCP-47 language tag pattern shared by checks and SQL constraints. */
    public static final String LANGUAGE_TAG_REGEX = "[a-z]{2,3}(-[a-z0-9]+)*";

    /** Compiled form of {@link #LANGUAGE_TAG_REGEX}. */
    public static final Pattern LANGUAGE_TAG = Pattern.compile(LANGUAGE_TAG_REGEX);

    private Locales() {}

    /** Returns whether {@code tag} matches {@link #LANGUAGE_TAG}. */
    public static boolean isValidTag(final @Nullable String tag) {
        return tag != null && LANGUAGE_TAG.matcher(tag).matches();
    }

    /** Returns the locale of a stored tag, or {@link #DEFAULT} if the tag is null, blank or unreadable. */
    public static Locale parse(final @Nullable String tag) {
        if (tag == null || tag.isBlank()) {
            return DEFAULT;
        }

        final Locale locale = Locale.forLanguageTag(tag.trim());
        return locale.getLanguage().isEmpty() ? DEFAULT : locale;
    }

    /** The effective personal language and whether the person chose it in Discord. */
    public record Preference(Locale language, boolean chosen) {}

    /** Resolves a stored personal choice to one of the network's two supported languages. */
    public static Preference personal(final @Nullable String stored) {
        final Locale locale = stored == null ? Locale.ROOT : Locale.forLanguageTag(stored.trim());
        return switch (locale.getLanguage()) {
            case "de" -> new Preference(Locale.GERMAN, true);
            case "en" -> new Preference(DEFAULT, true);
            default -> new Preference(DEFAULT, false);
        };
    }

    /** Returns the lower-case language tag that {@code discord_user.locale} stores. */
    public static String tag(final Locale locale) {
        if (locale == null || locale.getLanguage().isEmpty()) {
            return DEFAULT.getLanguage();
        }
        return locale.getLanguage().toLowerCase(Locale.ROOT);
    }

    /** Returns the capitalised name of a language in itself, such as Deutsch, or its tag when the JDK has none. */
    public static String ownName(final Locale locale) {
        final String own = locale.getDisplayLanguage(locale);
        return own.isEmpty() || own.equals(locale.getLanguage())
                ? tag(locale)
                : own.substring(0, 1).toUpperCase(locale) + own.substring(1);
    }

    /** Returns the capitalised English name of a language, such as German, or its tag when the JDK has none. */
    public static String englishName(final Locale locale) {
        final String name = locale.getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() || name.equals(locale.getLanguage())
                ? tag(locale)
                : name.substring(0, 1).toUpperCase(Locale.ENGLISH) + name.substring(1);
    }
}
