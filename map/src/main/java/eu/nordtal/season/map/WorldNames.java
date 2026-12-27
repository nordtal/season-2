package eu.nordtal.season.map;

import eu.nordtal.season.common.language.MilestoneNameResolver;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.messages.document.Condition;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.Line;
import eu.nordtal.season.messages.document.Part;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Resolves German milestone, objective and country names from packaged documents and stored overrides. */
final class WorldNames {

    private static final String MILESTONE_DOC = "documents/smp/milestone-name.json";
    private static final String OBJECTIVE_DOC = "documents/smp/objective-name.json";
    private static final Document PACKAGED_MILESTONES = loadPackaged(MILESTONE_DOC);
    private static final Document PACKAGED_OBJECTIVES = loadPackaged(OBJECTIVE_DOC);

    private static final Map<String, String> COUNTRY_NAMES_DE = Map.of(
            "germany", "Deutschland",
            "austria", "Österreich",
            "switzerland", "Schweiz",
            "netherlands", "Niederlande",
            "unitedkingdom", "Vereinigtes Königreich",
            "unitedstates", "Vereinigte Staaten",
            "other", "Andere Region");

    private final Document milestoneDoc;
    private final Document objectiveDoc;

    private WorldNames(final Document milestoneDoc, final Document objectiveDoc) {
        this.milestoneDoc = Objects.requireNonNull(milestoneDoc, "milestoneDoc");
        this.objectiveDoc = Objects.requireNonNull(objectiveDoc, "objectiveDoc");
    }

    /** Returns a resolver backed by packaged documents alone. */
    static WorldNames packaged() {
        return new WorldNames(PACKAGED_MILESTONES, PACKAGED_OBJECTIVES);
    }

    /** Returns a resolver using {@code objectiveDoc} over the packaged objective document. */
    static WorldNames withObjectiveDocument(final Document objectiveDoc) {
        return new WorldNames(PACKAGED_MILESTONES, objectiveDoc);
    }

    /** Returns a resolver preferring admin document overrides over packaged SMP name documents. */
    static WorldNames fromStore(final @Nullable DocumentStore store) {
        if (store == null) {
            return packaged();
        }
        Document milestones = PACKAGED_MILESTONES;
        Document objectives = PACKAGED_OBJECTIVES;
        for (final DocumentStore.StoredDocument doc : store.documents(List.of("smp"))) {
            if ("milestone-name".equals(doc.name())) {
                milestones = doc.document();
            } else if ("objective-name".equals(doc.name())) {
                objectives = doc.document();
            }
        }
        return new WorldNames(milestones, objectives);
    }

    /** Resolves the German display name for a milestone via {@link MilestoneNameResolver}. */
    String milestoneDe(final String key, final String configuredEn, final String configuredDe) {
        final Map<String, Object> args = Map.of("milestone", key);
        return MilestoneNameResolver.forLocale(
                Locale.GERMAN,
                key,
                configuredEn,
                configuredDe,
                () -> lookup(milestoneDoc, PACKAGED_MILESTONES, args, "en"),
                () -> lookup(milestoneDoc, PACKAGED_MILESTONES, args, "de"));
    }

    /** Returns a German objective override when the stored document differs from the packaged entry. */
    @Nullable
    String objectiveOverrideDe(final String milestoneKey, final String key) {
        if (objectiveDoc.equals(PACKAGED_OBJECTIVES)) {
            return null;
        }
        final Map<String, Object> args = Map.of("milestone", milestoneKey, "objective", key);
        final String stored = extractLine(objectiveDoc, args, "de");
        if (stored.isEmpty()) {
            return null;
        }
        final String packaged = extractLine(PACKAGED_OBJECTIVES, args, "de");
        return stored.equals(packaged) ? null : stored;
    }

    /** Resolves the German display name for an objective via {@link MilestoneNameResolver}. */
    String objectiveDe(
            final String milestoneKey, final String key, final String configuredEn, final String configuredDe) {
        final Map<String, Object> args = Map.of("milestone", milestoneKey, "objective", key);
        return MilestoneNameResolver.forLocale(
                Locale.GERMAN,
                key,
                configuredEn,
                configuredDe,
                () -> lookup(objectiveDoc, PACKAGED_OBJECTIVES, args, "en"),
                () -> lookup(objectiveDoc, PACKAGED_OBJECTIVES, args, "de"));
    }

    /** Normalizes a stored glyph name such as {@code flag-united-kingdom} into its flag asset key. */
    static @Nullable String normalizeFlag(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = raw.strip().toLowerCase(Locale.ROOT);
        if (key.startsWith("flag-")) {
            key = key.substring("flag-".length());
        }
        key = key.replace("-", "");
        return COUNTRY_NAMES_DE.containsKey(key) ? key : null;
    }

    /** Returns the German country name for a normalized flag key, or {@code null} when unknown. */
    static @Nullable String countryNameDe(final @Nullable String normalizedFlag) {
        return normalizedFlag == null ? null : COUNTRY_NAMES_DE.get(normalizedFlag);
    }

    private static String lookup(
            final Document primary, final Document fallback, final Map<String, Object> args, final String lang) {
        final String found = extractLine(primary, args, lang);
        if (!found.isEmpty() || primary.equals(fallback)) {
            return found;
        }
        return extractLine(fallback, args, lang);
    }

    private static String extractLine(final Document document, final Map<String, Object> args, final String lang) {
        for (final Part part : document.parts()) {
            final String match = extractFromPart(part, args, lang);
            if (!match.isEmpty()) {
                return match;
            }
        }
        return "";
    }

    private static String extractFromPart(final Part part, final Map<String, Object> args, final String lang) {
        if (!Condition.holds(part.when(), args)) {
            return "";
        }
        for (final Line line : part.allLines()) {
            if (!Condition.holds(line.when(), args)) {
                continue;
            }
            final List<String> versions = line.text().exactVersions(lang);
            if (!versions.isEmpty() && !versions.getFirst().isBlank()) {
                return versions.getFirst().strip();
            }
        }
        for (final Part child : part.inner()) {
            final String nested = extractFromPart(child, args, lang);
            if (!nested.isEmpty()) {
                return nested;
            }
        }
        return "";
    }

    private static Document loadPackaged(final String resource) {
        try (InputStream in = WorldNames.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                return new Document(List.of());
            }
            return Document.decode(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (final IOException unreadable) {
            return new Document(List.of());
        }
    }
}
