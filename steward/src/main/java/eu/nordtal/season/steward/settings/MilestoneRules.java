package eu.nordtal.season.steward.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.rule.SettingRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Pure validation of {@code smp/milestones} and reciprocal {@code smp/custom-border} references. */
final class MilestoneRules {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");

    private MilestoneRules() {}

    /** Validates {@code milestones} together with {@code customBorder} and stored live rows. */
    static void validate(
            final JsonObject milestones,
            final @Nullable JsonObject customBorder,
            final List<TrackStateStore.StoredMilestoneRow> storedMilestones,
            final List<TrackStateStore.StoredObjectiveRow> storedObjectives,
            final Map<String, String> generatedKeys) {
        validate(milestones, customBorder, "nordtal", storedMilestones, storedObjectives, generatedKeys);
    }

    /** Validates {@code milestones} together with {@code customBorder}'s Overworld and stored live rows. */
    static void validate(
            final JsonObject milestones,
            final @Nullable JsonObject customBorder,
            final String overworldName,
            final List<TrackStateStore.StoredMilestoneRow> storedMilestones,
            final List<TrackStateStore.StoredObjectiveRow> storedObjectives,
            final Map<String, String> generatedKeys) {
        final List<SettingRules.Breach> issues = new ArrayList<>();
        final JsonArray list = arrayOf(milestones, "milestones");
        if (list.isEmpty()) {
            issues.add(new SettingRules.Breach("milestones", List.of(), SettingRule.REQUIRED, null));
            fail(issues, generatedKeys, "smp/milestones");
        }
        final Set<String> polygons = customBorder == null ? null : polygonNames(customBorder, overworldName);
        final Map<String, Integer> milestoneIndices = new LinkedHashMap<>();
        final Map<String, Map<String, ObjectiveMeta>> objectiveMetas = new HashMap<>();

        for (int mIndex = 0; mIndex < list.size(); mIndex++) {
            if (!(list.get(mIndex) instanceof final JsonObject entry)) {
                continue;
            }
            checkMilestone(list, entry, mIndex, polygons, milestoneIndices, objectiveMetas, issues);
        }
        checkStoredProgress(milestoneIndices, objectiveMetas, storedMilestones, storedObjectives, issues);
        if (!issues.isEmpty()) {
            fail(issues, generatedKeys, "smp/milestones");
        }
    }

    private record ObjectiveMeta(String type, int index) {}

    /** Validates that every border region referenced by {@code milestones} still exists in {@code customBorder}. */
    static void validateBorderAgainstMilestones(final @Nullable JsonObject milestones, final JsonObject customBorder) {
        validateBorderAgainstMilestones(milestones, customBorder, "nordtal");
    }

    /** Validates that every border region referenced by {@code milestones} exists in {@code overworldName}. */
    static void validateBorderAgainstMilestones(
            final @Nullable JsonObject milestones, final JsonObject customBorder, final String overworldName) {
        if (milestones == null) {
            return;
        }
        final Set<String> polygons = polygonNames(customBorder, overworldName);
        final List<SettingRules.Breach> issues = new ArrayList<>();
        final JsonArray list = arrayOf(milestones, "milestones");
        for (int mIndex = 0; mIndex < list.size(); mIndex++) {
            if (!(list.get(mIndex) instanceof final JsonObject entry)) {
                continue;
            }
            if (!"BORDER".equals(stringOf(entry, "unlocks"))) {
                continue;
            }
            for (final JsonElement regionEl : arrayOf(entry, "border-regions")) {
                if (!regionEl.isJsonPrimitive()) {
                    continue;
                }
                final String region = regionEl.getAsString().strip();
                if (!region.isEmpty() && !polygons.contains(region)) {
                    issues.add(new SettingRules.Breach(
                            "worlds", List.of(), SettingRule.VALID, region, "steward.milestones.borderRegionInUse"));
                }
            }
        }
        if (!issues.isEmpty()) {
            fail(issues, Map.of(), "smp/custom-border");
        }
    }

    private static void checkMilestone(
            final JsonArray list,
            final JsonObject entry,
            final int mIndex,
            final @Nullable Set<String> polygons,
            final Map<String, Integer> milestoneIndices,
            final Map<String, Map<String, ObjectiveMeta>> objectiveMetas,
            final List<SettingRules.Breach> issues) {
        final String key = stringOf(entry, "key").strip();
        if (key.isEmpty()) {
            issues.add(new SettingRules.Breach("milestones.key", List.of(mIndex), SettingRule.REQUIRED, null));
        } else {
            if (!ID.matcher(key).matches()) {
                issues.add(new SettingRules.Breach("milestones.key", List.of(mIndex), SettingRule.VALID, key));
            }
            if (milestoneIndices.putIfAbsent(key, mIndex) != null) {
                issues.add(new SettingRules.Breach("milestones.key", List.of(mIndex), SettingRule.UNIQUE, key));
            }
        }
        final String unlocks = stringOf(entry, "unlocks");
        final JsonArray regions = arrayOf(entry, "border-regions");
        if ("BORDER".equals(unlocks)) {
            if (regions.isEmpty()) {
                issues.add(new SettingRules.Breach(
                        "milestones.border-regions", List.of(mIndex), SettingRule.REQUIRED, null));
            } else if (polygons != null) {
                for (final JsonElement regionEl : regions) {
                    if (!regionEl.isJsonPrimitive()) {
                        continue;
                    }
                    final String region = regionEl.getAsString().strip();
                    if (!region.isEmpty() && !polygons.contains(region)) {
                        issues.add(new SettingRules.Breach(
                                "milestones.border-regions", List.of(mIndex), SettingRule.VALID, region));
                    }
                }
            }
        }
        final JsonArray objectives = arrayOf(entry, "objectives");
        if (mIndex > 0
                && objectives.isEmpty()
                && list.get(mIndex - 1) instanceof final JsonObject previous
                && arrayOf(previous, "objectives").isEmpty()) {
            issues.add(new SettingRules.Breach(
                    "milestones.objectives",
                    List.of(mIndex),
                    SettingRule.REQUIRED,
                    null,
                    "steward.milestones.consecutiveEmpty"));
        }
        checkObjectives(key, objectives, mIndex, objectiveMetas, issues);
    }

    private static void checkObjectives(
            final String milestoneKey,
            final JsonArray objectives,
            final int mIndex,
            final Map<String, Map<String, ObjectiveMeta>> objectiveMetas,
            final List<SettingRules.Breach> issues) {
        final Set<String> keys = new HashSet<>();
        final Map<String, ObjectiveMeta> byKey =
                objectiveMetas.computeIfAbsent(milestoneKey, ignored -> new HashMap<>());
        final List<Integer> advancementIndices = new ArrayList<>();
        for (int oIndex = 0; oIndex < objectives.size(); oIndex++) {
            if (!(objectives.get(oIndex) instanceof final JsonObject obj)) {
                continue;
            }
            final List<Integer> pathEntries = List.of(mIndex, oIndex);
            final String objKey = stringOf(obj, "key").strip();
            if (objKey.isEmpty()) {
                issues.add(
                        new SettingRules.Breach("milestones.objectives.key", pathEntries, SettingRule.REQUIRED, null));
            } else {
                if (!ID.matcher(objKey).matches()) {
                    issues.add(new SettingRules.Breach(
                            "milestones.objectives.key", pathEntries, SettingRule.VALID, objKey));
                }
                if (!keys.add(objKey)) {
                    issues.add(new SettingRules.Breach(
                            "milestones.objectives.key", pathEntries, SettingRule.UNIQUE, objKey));
                }
            }
            if (longOf(obj, "target") <= 0) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives.target", pathEntries, SettingRule.POSITIVE, null));
            }
            if (longOf(obj, "aura-budget") < 0) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives.aura-budget", pathEntries, SettingRule.NOT_NEGATIVE, null));
            }
            if (longOf(obj, "spin-budget") < 0) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives.spin-budget", pathEntries, SettingRule.NOT_NEGATIVE, null));
            }
            final String type = stringOf(obj, "type");
            if (!objKey.isEmpty()) {
                byKey.putIfAbsent(objKey, new ObjectiveMeta(type, oIndex));
            }
            checkObjectiveType(obj, type, pathEntries, issues);
            if ("ADVANCEMENT".equals(type)) {
                advancementIndices.add(oIndex);
            }
        }
        checkParticipationGates(objectives, advancementIndices, mIndex, issues);
    }

    private static void checkParticipationGates(
            final JsonArray objectives,
            final List<Integer> advancementIndices,
            final int mIndex,
            final List<SettingRules.Breach> issues) {
        if (objectives.isEmpty()) {
            return;
        }
        if (advancementIndices.isEmpty()) {
            issues.add(new SettingRules.Breach(
                    "milestones.objectives",
                    List.of(mIndex),
                    SettingRule.REQUIRED,
                    "ADVANCEMENT",
                    "steward.milestones.participationGateMissing"));
        } else if (advancementIndices.size() > 1) {
            for (int i = 1; i < advancementIndices.size(); i++) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives.type",
                        List.of(mIndex, advancementIndices.get(i)),
                        SettingRule.UNIQUE,
                        "ADVANCEMENT",
                        "steward.milestones.participationGateMultiple"));
            }
        }
    }

    private static void checkObjectiveType(
            final JsonObject obj,
            final String type,
            final List<Integer> entries,
            final List<SettingRules.Breach> issues) {
        final boolean hasItems = !arrayOf(obj, "items").isEmpty();
        final boolean hasStatistic = !stringOf(obj, "statistic").isBlank();
        final boolean hasSubjects = !arrayOf(obj, "subjects").isEmpty();
        final boolean hasAdvancement = !stringOf(obj, "advancement").isBlank();
        switch (type) {
            case "HAND_IN" -> {
                if (!hasItems) {
                    issues.add(new SettingRules.Breach(
                            "milestones.objectives.items", entries, SettingRule.REQUIRED, null));
                }
                forbid(hasStatistic, "milestones.objectives.statistic", entries, issues);
                forbid(hasSubjects, "milestones.objectives.subjects", entries, issues);
                forbid(hasAdvancement, "milestones.objectives.advancement", entries, issues);
            }
            case "STATISTIC" -> {
                if (!hasStatistic) {
                    issues.add(new SettingRules.Breach(
                            "milestones.objectives.statistic", entries, SettingRule.REQUIRED, null));
                }
                forbid(hasItems, "milestones.objectives.items", entries, issues);
                forbid(hasAdvancement, "milestones.objectives.advancement", entries, issues);
            }
            case "ADVANCEMENT" -> {
                if (!hasAdvancement) {
                    issues.add(new SettingRules.Breach(
                            "milestones.objectives.advancement", entries, SettingRule.REQUIRED, null));
                }
                forbid(hasItems, "milestones.objectives.items", entries, issues);
                forbid(hasStatistic, "milestones.objectives.statistic", entries, issues);
                forbid(hasSubjects, "milestones.objectives.subjects", entries, issues);
            }
            default ->
                issues.add(new SettingRules.Breach("milestones.objectives.type", entries, SettingRule.VALID, type));
        }
    }

    private static void forbid(
            final boolean present,
            final String path,
            final List<Integer> entries,
            final List<SettingRules.Breach> issues) {
        if (present) {
            issues.add(new SettingRules.Breach(path, entries, SettingRule.VALID, null));
        }
    }

    private static void checkStoredProgress(
            final Map<String, Integer> milestoneIndices,
            final Map<String, Map<String, ObjectiveMeta>> objectiveMetas,
            final List<TrackStateStore.StoredMilestoneRow> storedMilestones,
            final List<TrackStateStore.StoredObjectiveRow> storedObjectives,
            final List<SettingRules.Breach> issues) {
        final Set<String> unlockedKeys = new HashSet<>();
        for (final TrackStateStore.StoredMilestoneRow stored : storedMilestones) {
            if (!milestoneIndices.containsKey(stored.key())) {
                issues.add(new SettingRules.Breach(
                        "milestones",
                        List.of(),
                        SettingRule.VALID,
                        stored.key(),
                        "steward.milestones.storedMilestoneRemoval"));
            }
            if ("UNLOCKED".equals(stored.state())) {
                unlockedKeys.add(stored.key());
            }
        }
        boolean seenNonUnlocked = false;
        for (final Map.Entry<String, Integer> entry : milestoneIndices.entrySet()) {
            final boolean unlocked = unlockedKeys.contains(entry.getKey());
            if (unlocked && seenNonUnlocked) {
                issues.add(new SettingRules.Breach(
                        "milestones",
                        List.of(entry.getValue()),
                        SettingRule.VALID,
                        entry.getKey(),
                        "steward.milestones.unlockedOrder"));
            } else if (!unlocked) {
                seenNonUnlocked = true;
            }
        }
        for (final TrackStateStore.StoredObjectiveRow stored : storedObjectives) {
            final Integer mIndex = milestoneIndices.get(stored.milestoneKey());
            final Map<String, ObjectiveMeta> byKey = objectiveMetas.get(stored.milestoneKey());
            final ObjectiveMeta meta = byKey == null ? null : byKey.get(stored.key());
            if (mIndex == null || meta == null) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives",
                        mIndex == null ? List.of() : List.of(mIndex),
                        SettingRule.VALID,
                        stored.milestoneKey() + "." + stored.key(),
                        "steward.milestones.storedObjectiveRemoval"));
                continue;
            }
            if (stored.completed() == null && !stored.type().equals(meta.type())) {
                issues.add(new SettingRules.Breach(
                        "milestones.objectives.type",
                        List.of(mIndex, meta.index()),
                        SettingRule.VALID,
                        stored.type(),
                        "steward.milestones.openObjectiveTypeFrozen"));
            }
        }
    }

    static Set<String> polygonNames(final JsonObject customBorder, final String overworldName) {
        final String targetWorld = overworldName.strip().isEmpty() ? "nordtal" : overworldName.strip();
        final Set<String> polygons = new HashSet<>();
        for (final JsonElement worldEl : arrayOf(customBorder, "worlds")) {
            if (!(worldEl instanceof final JsonObject world)) {
                continue;
            }
            if (!stringOf(world, "world").strip().equals(targetWorld)) {
                continue;
            }
            for (final JsonElement polyEl : arrayOf(world, "polygons")) {
                if (polyEl instanceof final JsonObject poly) {
                    final String name = stringOf(poly, "name").strip();
                    if (!name.isEmpty()) {
                        polygons.add(name);
                    }
                }
            }
        }
        return polygons;
    }

    private static void fail(
            final List<SettingRules.Breach> issues, final Map<String, String> generatedKeys, final String groupKey) {
        final SettingRules.Breach first = issues.getFirst();
        final String[] parts = groupKey.split("/", 2);
        throw new SettingsRefusal(
                        DatabaseMessages.MESSAGES
                                .server()
                                .settingsRefused(parts[0], shown(first), first.rule(), first.value()),
                        first)
                .inGroup(parts[0], parts[1])
                .withGeneratedKeys(generatedKeys)
                .withIssues(issues);
    }

    private static String shown(final SettingRules.Breach breach) {
        final List<Integer> entries = breach.entries();
        final String path = breach.setting();
        if (entries.size() == 1 && path.startsWith("milestones.")) {
            return "milestones[" + entries.getFirst() + "]." + path.substring("milestones.".length());
        }
        if (entries.size() == 2 && path.startsWith("milestones.objectives.")) {
            return "milestones[" + entries.get(0) + "].objectives[" + entries.get(1) + "]."
                    + path.substring("milestones.objectives.".length());
        }
        return path;
    }

    private static JsonArray arrayOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        return child instanceof final JsonArray arr ? arr : new JsonArray();
    }

    private static String stringOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        return child != null && child.isJsonPrimitive() ? child.getAsString() : "";
    }

    private static long longOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        if (child != null
                && child.isJsonPrimitive()
                && child.getAsJsonPrimitive().isNumber()) {
            return child.getAsLong();
        }
        return 0L;
    }
}
