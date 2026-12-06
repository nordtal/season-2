package eu.nordtal.season.database.update;

import eu.nordtal.season.database.AdminTexts;
import eu.nordtal.season.database.DatabaseText;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Shared English search vocabulary for run kinds and statuses.
 * Combines English admin bundle labels, enum names and English kind aliases without German synonyms.
 */
public final class RunSearchVocabulary {

    /** English kind aliases shared with Steward's command palette. */
    public static final Map<UpdateKind, List<String>> KIND_ALIASES = buildAliases();

    private static final Map<UpdateKind, List<String>> KIND_TERMS = buildKindTerms();
    private static final Map<UpdateStatus, List<String>> STATUS_TERMS = buildStatusTerms();

    private RunSearchVocabulary() {}

    private static Map<UpdateKind, List<String>> buildAliases() {
        final Map<UpdateKind, List<String>> aliases = new EnumMap<>(UpdateKind.class);
        aliases.put(UpdateKind.BACKUP, List.of("backup", "dump", "report", "archive"));
        aliases.put(UpdateKind.UPDATE, List.of("update"));
        aliases.put(UpdateKind.RESTART, List.of("restart"));
        aliases.put(UpdateKind.DOWN, List.of("down", "take down", "put down", "stop", "stopped", "hold", "held"));
        aliases.put(UpdateKind.START, List.of("start", "started", "up", "release"));
        return Map.copyOf(aliases);
    }

    private static Map<UpdateKind, List<String>> buildKindTerms() {
        final Map<UpdateKind, List<String>> map = new EnumMap<>(UpdateKind.class);
        for (final UpdateKind kind : UpdateKind.values()) {
            final Set<String> terms = new LinkedHashSet<>();
            addNormalized(terms, DatabaseText.english(AdminTexts.TEXTS.run().kind(kind)));
            addNormalized(terms, kind.name());
            for (final String alias : KIND_ALIASES.getOrDefault(kind, List.of())) {
                addNormalized(terms, alias);
            }
            map.put(kind, List.copyOf(terms));
        }
        return Map.copyOf(map);
    }

    private static Map<UpdateStatus, List<String>> buildStatusTerms() {
        final Map<UpdateStatus, List<String>> map = new EnumMap<>(UpdateStatus.class);
        for (final UpdateStatus status : UpdateStatus.values()) {
            final Set<String> terms = new LinkedHashSet<>();
            addNormalized(terms, DatabaseText.english(AdminTexts.TEXTS.run().status(status)));
            addNormalized(terms, status.name());
            map.put(status, List.copyOf(terms));
        }
        return Map.copyOf(map);
    }

    private static void addNormalized(final Set<String> terms, final String raw) {
        final String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.isEmpty()) {
            terms.add(trimmed);
        }
    }

    /** Returns every English search term for {@code kind}, lowercased. */
    public static List<String> termsFor(final UpdateKind kind) {
        return KIND_TERMS.getOrDefault(kind, List.of());
    }

    /** Returns every English search term for {@code status}, lowercased. */
    public static List<String> termsFor(final UpdateStatus status) {
        return STATUS_TERMS.getOrDefault(status, List.of());
    }

    /** Returns the kinds with at least one term containing {@code query} case-insensitively. */
    public static Set<UpdateKind> matchingKinds(final String query) {
        final String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return Set.of();
        }
        final Set<UpdateKind> matched = EnumSet.noneOf(UpdateKind.class);
        for (final UpdateKind kind : UpdateKind.values()) {
            if (termsFor(kind).stream().anyMatch(term -> term.contains(needle))) {
                matched.add(kind);
            }
        }
        return matched;
    }

    /** Returns the statuses with at least one term containing {@code query} case-insensitively. */
    public static Set<UpdateStatus> matchingStatuses(final String query) {
        final String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return Set.of();
        }
        final Set<UpdateStatus> matched = EnumSet.noneOf(UpdateStatus.class);
        for (final UpdateStatus status : UpdateStatus.values()) {
            if (termsFor(status).stream().anyMatch(term -> term.contains(needle))) {
                matched.add(status);
            }
        }
        return matched;
    }
}
