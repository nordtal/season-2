package eu.nordtal.season.steward.messages;

import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.Text;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Per-item and per-language status metadata for a translation item.
 *
 * @param changed    whether any language has an override or saved document
 * @param missing    whether any expected language lacks a text
 * @param identical  whether any non-English expected language matches English
 * @param fallenBack whether a release or check caused an override or document to fall back
 * @param languages  status per expected language tag
 */
public record TranslationStatus(
        boolean changed,
        boolean missing,
        boolean identical,
        boolean fallenBack,
        Map<String, LanguageStatus> languages) {

    private static final String ENGLISH = "en";

    /**
     * Status of one language of a translation item.
     *
     * @param changed    whether this language is overridden from the packaged text
     * @param missing    whether this language has no text
     * @param identical  whether this non-English language matches the English text
     * @param fallenBack whether this language fell back after a release or check error
     */
    public record LanguageStatus(boolean changed, boolean missing, boolean identical, boolean fallenBack) {}

    /** Computes the expected language tags per bundle from the shipped entries and network languages. */
    static Map<String, List<String>> bundleLanguages(
            final List<MessageEntry> entries, final List<String> networkLanguages) {
        final Map<String, Set<String>> shipped = new LinkedHashMap<>();
        final Map<String, Set<String>> overridden = new LinkedHashMap<>();
        for (final MessageEntry entry : entries) {
            shipped.computeIfAbsent(entry.bundle(), ignored -> new LinkedHashSet<>())
                    .addAll(entry.texts().keySet());
            overridden
                    .computeIfAbsent(entry.bundle(), ignored -> new LinkedHashSet<>())
                    .addAll(entry.overrides().keySet());
        }
        final Map<String, List<String>> result = new LinkedHashMap<>();
        shipped.forEach((bundle, langs) -> {
            final boolean englishOnly = langs.stream().allMatch(ENGLISH::equals);
            final Set<String> expected = new LinkedHashSet<>();
            expected.add(ENGLISH);
            if (!englishOnly) {
                expected.addAll(networkLanguages);
            }
            expected.addAll(langs);
            expected.addAll(overridden.getOrDefault(bundle, Set.of()));
            result.put(bundle, List.copyOf(expected));
        });
        return result;
    }

    /** Computes status metadata for one message entry across its bundle's expected languages. */
    static TranslationStatus ofMessage(
            final MessageEntry entry,
            final List<String> expectedLanguages,
            final Map<String, List<MessageOverride>> overrideRows) {
        return ofMessage(entry, expectedLanguages, overrideRows, language -> MessageCheck.PACKAGED_BLOCKS);
    }

    /** Computes status metadata for one message entry against the building blocks of each language. */
    static TranslationStatus ofMessage(
            final MessageEntry entry,
            final List<String> expectedLanguages,
            final Map<String, List<MessageOverride>> overrideRows,
            final Function<String, Filling.Blocks> blocks) {
        final List<String> english = effectiveOf(entry, ENGLISH);
        final Map<String, LanguageStatus> byLanguage = new LinkedHashMap<>();
        boolean anyChanged = false;
        boolean anyMissing = false;
        boolean anyIdentical = false;
        boolean anyFallenBack = false;
        for (final String language : expectedLanguages) {
            final @Nullable List<String> override = entry.overrides().get(language);
            final List<String> packaged = entry.packaged(language);
            final List<String> effective = override != null ? override : packaged;
            final boolean changed = override != null;
            final boolean missing = isBlankList(effective);
            final boolean identical =
                    !ENGLISH.equals(language) && !missing && !isBlankList(english) && effective.equals(english);
            final boolean fallenBack =
                    isMessageFallenBack(entry, packaged, overrideRows.get(language), blocks.apply(language));
            byLanguage.put(language, new LanguageStatus(changed, missing, identical, fallenBack));
            anyChanged |= changed;
            anyMissing |= missing;
            anyIdentical |= identical;
            anyFallenBack |= fallenBack;
        }
        return new TranslationStatus(anyChanged, anyMissing, anyIdentical, anyFallenBack, Map.copyOf(byLanguage));
    }

    /** Computes status metadata for one document across its expected languages. */
    static TranslationStatus ofDocument(
            final DocumentDeclaration declaration,
            final Document packaged,
            final @Nullable Document written,
            final List<DocumentMerge.Adaptation> adaptations,
            final List<String> networkLanguages) {
        final Document active = Objects.requireNonNullElse(written, packaged);
        final boolean fallenBack =
                adaptations.stream().anyMatch(adaptation -> adaptation.change() == DocumentMerge.Change.SET_ASIDE);
        final Set<String> expected = new LinkedHashSet<>();
        expected.add(ENGLISH);
        if (!declaration.englishOnly()) {
            expected.addAll(networkLanguages);
            expected.addAll(active.languages());
        }
        final List<Text> texts = active.texts();
        final boolean hasEnglishTexts = texts.stream().anyMatch(text -> hasLanguageText(text, ENGLISH));
        final boolean documentChanged = written != null;
        final Map<String, Boolean> languageChanged =
                written != null ? changedDocumentLanguages(packaged, written, expected) : Map.of();
        final Map<String, LanguageStatus> byLanguage = new LinkedHashMap<>();
        boolean anyMissing = false;
        boolean anyIdentical = false;
        for (final String language : expected) {
            final boolean changed = documentChanged && languageChanged.getOrDefault(language, false);
            final boolean missing = !declaration.englishOnly()
                    && !ENGLISH.equals(language)
                    && hasEnglishTexts
                    && texts.stream()
                            .anyMatch(text -> hasTranslatableEnglish(text) && !hasLanguageText(text, language));
            final boolean identical = !declaration.englishOnly()
                    && !ENGLISH.equals(language)
                    && hasEnglishTexts
                    && !missing
                    && texts.stream()
                            .filter(text -> hasLanguageText(text, ENGLISH))
                            .allMatch(text -> sameText(text, ENGLISH, language));
            byLanguage.put(language, new LanguageStatus(changed, missing, identical, fallenBack));
            anyMissing |= missing;
            anyIdentical |= identical;
        }
        return new TranslationStatus(documentChanged, anyMissing, anyIdentical, fallenBack, Map.copyOf(byLanguage));
    }

    private static List<String> effectiveOf(final MessageEntry entry, final String language) {
        final @Nullable List<String> override = entry.overrides().get(language);
        return override != null ? override : entry.packaged(language);
    }

    private static boolean hasTranslatableEnglish(final Text text) {
        final @Nullable List<String> lines = text.languages().get(ENGLISH);
        if (lines == null) {
            return false;
        }
        for (final String line : lines) {
            final String plain = line.replaceAll("<[^>]+>|\\{[^{}]+\\}", "");
            if (plain.codePoints().anyMatch(Character::isLetter)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlankList(final List<String> values) {
        return values.isEmpty() || values.stream().allMatch(String::isBlank);
    }

    private static boolean isMessageFallenBack(
            final MessageEntry entry,
            final List<String> packaged,
            final @Nullable List<MessageOverride> rows,
            final Filling.Blocks blocks) {
        if (rows == null || rows.isEmpty()) {
            return false;
        }
        if (rows.getFirst().staleOver(packaged)) {
            return true;
        }
        for (final MessageOverride row : rows) {
            for (final MessageCheck.Problem problem : OverrideCheck.problems(entry, row.text(), blocks)) {
                if (problem.error()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasLanguageText(final Text text, final String language) {
        final @Nullable List<String> versions = text.languages().get(language);
        return versions != null && !isBlankList(versions);
    }

    private static boolean sameText(final Text text, final String left, final String right) {
        final @Nullable List<String> a = text.languages().get(left);
        final @Nullable List<String> b = text.languages().get(right);
        return a != null && b != null && a.equals(b);
    }

    private static Map<String, Boolean> changedDocumentLanguages(
            final Document packaged, final Document written, final Set<String> expected) {
        final List<Text> packagedTexts = packaged.texts();
        final List<Text> writtenTexts = written.texts();
        final Map<String, Boolean> changed = new LinkedHashMap<>();
        boolean anyDiff = false;
        for (final String language : expected) {
            final boolean differs = packagedTexts.size() != writtenTexts.size()
                    || textsDifferInLanguage(packagedTexts, writtenTexts, language);
            changed.put(language, differs);
            anyDiff |= differs;
        }
        if (!anyDiff) {
            for (final String language : expected) {
                changed.put(language, true);
            }
        }
        return changed;
    }

    private static boolean textsDifferInLanguage(
            final List<Text> packagedTexts, final List<Text> writtenTexts, final String language) {
        for (int index = 0; index < packagedTexts.size(); index++) {
            final @Nullable List<String> before =
                    packagedTexts.get(index).languages().get(language);
            final @Nullable List<String> after =
                    writtenTexts.get(index).languages().get(language);
            if (!Objects.equals(before, after)) {
                return true;
            }
        }
        return false;
    }
}
