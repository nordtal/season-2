package eu.nordtal.season.common.language;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Resolves literal English and German milestone and objective names with shared fallback precedence.
 * EN uses configured English, then English legacy text, then key; DE uses configured German, then German legacy text
 * alone, then full EN resolution.
 */
public final class MilestoneNameResolver {

    /** Resolved English and German names with whether each came directly from a legacy document. */
    public record Resolved(String en, String de, boolean enFromLegacy, boolean deFromLegacy) {

        public Resolved {
            Objects.requireNonNull(en, "en");
            Objects.requireNonNull(de, "de");
        }
    }

    private MilestoneNameResolver() {}

    /** Returns whether {@code locale} selects German; absent or unsupported locales select English. */
    public static boolean isGerman(final @Nullable Locale locale) {
        return locale != null && "de".equalsIgnoreCase(locale.getLanguage());
    }

    /** Resolves English and German names without cross-language fallback inside legacy document lookups. */
    public static Resolved resolve(
            final String key,
            final @Nullable String configuredEn,
            final @Nullable String configuredDe,
            final Supplier<@Nullable String> legacyEn,
            final Supplier<@Nullable String> legacyDeOnly) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(legacyEn, "legacyEn");
        Objects.requireNonNull(legacyDeOnly, "legacyDeOnly");
        final String en;
        final boolean enFromLegacy;
        if (configuredEn != null && !configuredEn.isBlank()) {
            en = configuredEn;
            enFromLegacy = false;
        } else {
            final String fallbackEn = legacyEn.get();
            if (fallbackEn != null && !fallbackEn.isBlank()) {
                en = fallbackEn;
                enFromLegacy = true;
            } else {
                en = key;
                enFromLegacy = false;
            }
        }
        final String de;
        final boolean deFromLegacy;
        if (configuredDe != null && !configuredDe.isBlank()) {
            de = configuredDe;
            deFromLegacy = false;
        } else {
            final String fallbackDe = legacyDeOnly.get();
            if (fallbackDe != null && !fallbackDe.isBlank()) {
                de = fallbackDe;
                deFromLegacy = true;
            } else {
                de = en;
                deFromLegacy = false;
            }
        }
        return new Resolved(en, de, enFromLegacy, deFromLegacy);
    }

    /** Resolves the literal display name for {@code locale} using {@link #isGerman}. */
    public static String forLocale(
            final @Nullable Locale locale,
            final String key,
            final @Nullable String configuredEn,
            final @Nullable String configuredDe,
            final Supplier<@Nullable String> legacyEn,
            final Supplier<@Nullable String> legacyDeOnly) {
        final Resolved resolved = resolve(key, configuredEn, configuredDe, legacyEn, legacyDeOnly);
        return isGerman(locale) ? resolved.de() : resolved.en();
    }
}
