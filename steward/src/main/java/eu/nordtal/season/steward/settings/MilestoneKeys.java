package eu.nordtal.season.steward.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.rule.SettingRules;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Allocates server-owned slug keys for new milestones and objectives and rejects mutations of saved identities.
 * Client row identifiers ({@code __clientId} and {@code __savedKey}) are stripped before schema checks and persistence.
 */
final class MilestoneKeys {

    static final String CLIENT_ID = "__clientId";
    static final String SAVED_KEY = "__savedKey";

    private static final int MAX_SLUG_LENGTH = 48;
    private static final Pattern NON_SLUG = Pattern.compile("[^a-z0-9]+");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");

    private MilestoneKeys() {}

    /** Result of preparing a {@code smp/milestones} save payload before schema validation. */
    record Prepared(JsonObject cleanChanges, Map<String, String> generatedKeys) {}

    /** Allocates keys for new milestone and objective entries in {@code changes}. */
    static Prepared prepare(
            final JsonObject changes,
            final JsonObject currentMerged,
            final List<TrackStateStore.StoredMilestoneRow> storedMilestones,
            final List<TrackStateStore.StoredObjectiveRow> storedObjectives) {
        final JsonElement raw = changes.get("milestones");
        if (!(raw instanceof final JsonArray list)) {
            return new Prepared(changes, Map.of());
        }
        final Set<String> savedMilestones = savedMilestoneKeys(currentMerged, storedMilestones);
        final Map<String, Set<String>> savedObjectives = savedObjectiveKeys(currentMerged, storedObjectives);
        final Set<String> reservedMilestones = new HashSet<>(savedMilestones);
        collectNonblankKeys(list, reservedMilestones);
        final Map<String, Set<String>> reservedObjectives = new HashMap<>();
        savedObjectives.forEach((mKey, oKeys) -> reservedObjectives.put(mKey, new HashSet<>(oKeys)));

        final JsonObject cleanChanges = changes.deepCopy();
        final JsonArray cleanList = cleanChanges.getAsJsonArray("milestones");
        final Map<String, String> generated = new LinkedHashMap<>();

        for (int mIndex = 0; mIndex < cleanList.size(); mIndex++) {
            final JsonElement element = cleanList.get(mIndex);
            if (!(element instanceof final JsonObject milestone)) {
                continue;
            }
            final String milestoneKey =
                    prepareMilestone(milestone, mIndex, savedMilestones, reservedMilestones, generated);
            final Set<String> savedObjSet = savedObjectives.getOrDefault(milestoneKey, Set.of());
            final Set<String> reservedObjSet =
                    reservedObjectives.computeIfAbsent(milestoneKey, ignored -> new HashSet<>());
            final JsonElement rawObjectives = milestone.get("objectives");
            if (rawObjectives instanceof final JsonArray objectives) {
                collectNonblankKeys(objectives, reservedObjSet);
                for (int oIndex = 0; oIndex < objectives.size(); oIndex++) {
                    if (objectives.get(oIndex) instanceof final JsonObject objective) {
                        prepareObjective(objective, mIndex, oIndex, savedObjSet, reservedObjSet, generated);
                    }
                }
            }
        }
        return new Prepared(cleanChanges, Map.copyOf(generated));
    }

    private static String prepareMilestone(
            final JsonObject milestone,
            final int mIndex,
            final Set<String> savedMilestones,
            final Set<String> reservedMilestones,
            final Map<String, String> generated) {
        final String clientId = popString(milestone, CLIENT_ID);
        final String savedKey = popString(milestone, SAVED_KEY);
        final String submittedKey = stringOf(milestone, "key").strip();
        if (!savedKey.isEmpty() && !savedKey.equals(submittedKey)) {
            throw identityRefused("milestones.key", List.of(mIndex), submittedKey, generated);
        }
        if (!submittedKey.isEmpty()) {
            if (!savedMilestones.contains(submittedKey)) {
                throw identityRefused("milestones.key", List.of(mIndex), submittedKey, generated);
            }
            milestone.addProperty("key", submittedKey);
            return submittedKey;
        }
        final String englishName = stringOf(milestone, "name").strip();
        if (englishName.isEmpty()) {
            throw blankNameRefused("milestones.name", List.of(mIndex), generated);
        }
        final String allocated = allocateSlug(englishName, "milestone", reservedMilestones);
        milestone.addProperty("key", allocated);
        if (!clientId.isEmpty()) {
            generated.put(clientId, allocated);
        }
        return allocated;
    }

    private static void prepareObjective(
            final JsonObject objective,
            final int mIndex,
            final int oIndex,
            final Set<String> savedObjectives,
            final Set<String> reservedObjectives,
            final Map<String, String> generated) {
        final String clientId = popString(objective, CLIENT_ID);
        final String savedKey = popString(objective, SAVED_KEY);
        final String submittedKey = stringOf(objective, "key").strip();
        if (!savedKey.isEmpty() && !savedKey.equals(submittedKey)) {
            throw identityRefused("milestones.objectives.key", List.of(mIndex, oIndex), submittedKey, generated);
        }
        if (!submittedKey.isEmpty()) {
            if (!savedObjectives.contains(submittedKey)) {
                throw identityRefused("milestones.objectives.key", List.of(mIndex, oIndex), submittedKey, generated);
            }
            objective.addProperty("key", submittedKey);
            return;
        }
        final String englishName = stringOf(objective, "name").strip();
        if (englishName.isEmpty()) {
            throw blankNameRefused("milestones.objectives.name", List.of(mIndex, oIndex), generated);
        }
        final String allocated = allocateSlug(englishName, "objective", reservedObjectives);
        objective.addProperty("key", allocated);
        if (!clientId.isEmpty()) {
            generated.put(clientId, allocated);
        }
    }

    static String allocateSlug(final String name, final String fallback, final Set<String> reserved) {
        final String base = slugOf(name, fallback);
        if (reserved.add(base)) {
            return base;
        }
        for (int suffix = 2; suffix < 10_000; suffix++) {
            final String suffixText = "-" + suffix;
            final String trimmed = base.length() + suffixText.length() > MAX_SLUG_LENGTH
                    ? base.substring(0, MAX_SLUG_LENGTH - suffixText.length())
                    : base;
            final String candidate = trimmed + suffixText;
            if (reserved.add(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("exhausted milestone slug suffixes for " + base);
    }

    static String slugOf(final String raw, final String fallback) {
        final String decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD);
        final String ascii = DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
        final String collapsed = NON_SLUG.matcher(ascii).replaceAll("-");
        final String trimmed = stripHyphens(collapsed);
        if (trimmed.isEmpty()) {
            return fallback;
        }
        final String capped = trimmed.length() > MAX_SLUG_LENGTH ? trimmed.substring(0, MAX_SLUG_LENGTH) : trimmed;
        final String clean = stripHyphens(capped);
        return clean.isEmpty() ? fallback : clean;
    }

    private static String stripHyphens(final String value) {
        int start = 0;
        int end = value.length();
        while (start < end && value.charAt(start) == '-') {
            start++;
        }
        while (end > start && value.charAt(end - 1) == '-') {
            end--;
        }
        return value.substring(start, end);
    }

    private static Set<String> savedMilestoneKeys(
            final JsonObject currentMerged, final List<TrackStateStore.StoredMilestoneRow> storedMilestones) {
        final Set<String> keys = new HashSet<>();
        for (final TrackStateStore.StoredMilestoneRow row : storedMilestones) {
            keys.add(row.key());
        }
        if (currentMerged.get("milestones") instanceof final JsonArray list) {
            collectNonblankKeys(list, keys);
        }
        return keys;
    }

    private static Map<String, Set<String>> savedObjectiveKeys(
            final JsonObject currentMerged, final List<TrackStateStore.StoredObjectiveRow> storedObjectives) {
        final Map<String, Set<String>> keys = new HashMap<>();
        for (final TrackStateStore.StoredObjectiveRow row : storedObjectives) {
            keys.computeIfAbsent(row.milestoneKey(), ignored -> new HashSet<>()).add(row.key());
        }
        if (currentMerged.get("milestones") instanceof final JsonArray list) {
            for (final JsonElement element : list) {
                if (!(element instanceof final JsonObject milestone)) {
                    continue;
                }
                final String milestoneKey = stringOf(milestone, "key").strip();
                if (milestoneKey.isEmpty()) {
                    continue;
                }
                final Set<String> objKeys = keys.computeIfAbsent(milestoneKey, ignored -> new HashSet<>());
                if (milestone.get("objectives") instanceof final JsonArray objectives) {
                    collectNonblankKeys(objectives, objKeys);
                }
            }
        }
        return keys;
    }

    private static void collectNonblankKeys(final JsonArray list, final Set<String> into) {
        for (final JsonElement element : list) {
            if (element instanceof final JsonObject entry) {
                final String key = stringOf(entry, "key").strip();
                if (!key.isEmpty()) {
                    into.add(key);
                }
            }
        }
    }

    private static SettingsRefusal blankNameRefused(
            final String path, final List<Integer> entries, final Map<String, String> generated) {
        final SettingRules.Breach breach = new SettingRules.Breach(path, entries, SettingRule.REQUIRED, null);
        return new SettingsRefusal(
                        DatabaseMessages.MESSAGES
                                .server()
                                .settingsRefused("smp", shown(path, entries), SettingRule.REQUIRED, null),
                        breach)
                .withGeneratedKeys(generated)
                .withIssues(List.of(breach));
    }

    private static SettingsRefusal identityRefused(
            final String path, final List<Integer> entries, final String value, final Map<String, String> generated) {
        final SettingRules.Breach breach =
                new SettingRules.Breach(path, entries, SettingRule.VALID, value, "steward.milestones.keyImmutable");
        return new SettingsRefusal(
                        DatabaseMessages.MESSAGES
                                .server()
                                .settingsRefused("smp", shown(path, entries), SettingRule.VALID, value),
                        breach)
                .withGeneratedKeys(generated)
                .withIssues(List.of(breach));
    }

    private static String shown(final String path, final List<Integer> entries) {
        if (entries.isEmpty()) {
            return path;
        }
        if (entries.size() == 1 && path.startsWith("milestones.")) {
            return "milestones[" + entries.getFirst() + "]." + path.substring("milestones.".length());
        }
        if (entries.size() == 2 && path.startsWith("milestones.objectives.")) {
            return "milestones[" + entries.get(0) + "].objectives[" + entries.get(1) + "]."
                    + path.substring("milestones.objectives.".length());
        }
        return path;
    }

    private static String popString(final JsonObject object, final String field) {
        final @Nullable JsonElement removed = object.remove(field);
        return removed != null && removed.isJsonPrimitive()
                ? removed.getAsString().strip()
                : "";
    }

    private static String stringOf(final JsonObject object, final String field) {
        final @Nullable JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
