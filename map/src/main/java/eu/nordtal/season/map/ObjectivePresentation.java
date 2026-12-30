package eu.nordtal.season.map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.game.TrackStateStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Resolves border dimension labels, milestone unlock wording, concrete German tasks and item icons. */
final class ObjectivePresentation {

    private static final String MINECRAFT = "minecraft:";
    private static final String MULTIPLY = "\u00d7";

    private static final Map<String, String> MOB_HEADS = Map.of(
            "zombie", "minecraft:zombie_head",
            "skeleton", "minecraft:skeleton_skull",
            "creeper", "minecraft:creeper_head",
            "wither_skeleton", "minecraft:wither_skeleton_skull",
            "piglin", "minecraft:piglin_head",
            "ender_dragon", "minecraft:dragon_head");

    private static final Map<String, String> ADVANCEMENT_ICONS = Map.of(
            "minecraft:story/iron_tools", "minecraft:iron_pickaxe",
            "minecraft:story/mine_diamond", "minecraft:diamond",
            "minecraft:story/form_obsidian", "minecraft:obsidian",
            "minecraft:nether/obtain_blaze_rod", "minecraft:blaze_rod",
            "minecraft:adventure/hero_of_the_village", "minecraft:white_banner",
            "minecraft:nether/netherite_armor", "minecraft:netherite_chestplate",
            "minecraft:story/enter_the_nether", "minecraft:flint_and_steel",
            "minecraft:end/kill_dragon", "minecraft:dragon_head",
            "minecraft:story/smelt_iron", "minecraft:iron_ingot",
            "minecraft:story/enchant_item", "minecraft:enchanted_book");

    private static final Map<String, String> ADVANCEMENT_TEXT_DE = Map.of(
            "minecraft:story/iron_tools", "Eisenspitzhacke herstellen",
            "minecraft:story/mine_diamond", "Ersten Diamanten finden",
            "minecraft:story/form_obsidian", "Obsidian formen",
            "minecraft:nether/obtain_blaze_rod", "Erste Lohenrute erhalten",
            "minecraft:adventure/hero_of_the_village", "Held des Dorfes werden",
            "minecraft:nether/netherite_armor", "Netheritrüstung tragen");

    private static final Map<String, String> KNOWN_OBJECTIVE_TEXT_DE = Map.of(
            "hostiles", "Monster besiegen",
            "ancient-debris", "Antiken Schrott abgeben",
            "iron-tools", "Eisenspitzhacke herstellen",
            "mine-diamond", "Ersten Diamanten finden",
            "form-obsidian", "Obsidian formen",
            "blaze-rod", "Erste Lohenrute erhalten",
            "hero-of-the-village", "Held des Dorfes werden",
            "netherite-armor", "Netheritrüstung tragen");

    private static final List<String> ACTION_VERBS_DE = List.of(
            "abgeben",
            "abbauen",
            "angeln",
            "besiegen",
            "erreichen",
            "formen",
            "herstellen",
            "finden",
            "erhalten",
            "werden",
            "tragen",
            "sammeln",
            "bauen",
            "platzieren",
            "schmieden",
            "betreten",
            "öffnen",
            "töten");

    private ObjectivePresentation() {}

    /** Objective details extracted from the applied {@code milestones} settings group. */
    record ObjectiveSpec(List<String> items, String statistic, List<String> subjects, String advancement) {

        static final ObjectiveSpec EMPTY = new ObjectiveSpec(List.of(), "", List.of(), "");

        ObjectiveSpec {
            items = List.copyOf(items);
            subjects = List.copyOf(subjects);
        }
    }

    /** German unlock label and optional Minecraft item icon for the active milestone. */
    record UnlockLabel(String name, @Nullable String icon) {}

    /** Formats a polygon's bounding width and height as {@code W × H}. */
    static String formatDimensions(final List<MapModel.Point2> corners) {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (final MapModel.Point2 corner : corners) {
            minX = Math.min(minX, corner.x());
            maxX = Math.max(maxX, corner.x());
            minZ = Math.min(minZ, corner.z());
            maxZ = Math.max(maxZ, corner.z());
        }
        final long width = Math.max(0L, (long) maxX - minX);
        final long height = Math.max(0L, (long) maxZ - minZ);
        return width + " " + MULTIPLY + " " + height;
    }

    /** Resolves the German unlock heading and item icon for {@code milestone}. */
    static UnlockLabel unlockLabel(
            final TrackStateStore.AppliedMilestone milestone, final Map<String, List<MapModel.Point2>> polygons) {
        return switch (milestone.unlocks().toUpperCase(Locale.ROOT)) {
            case "NETHER" -> new UnlockLabel("Nether freischalten", "minecraft:netherrack");
            case "END" -> new UnlockLabel("Ende freischalten", "minecraft:ender_eye");
            case "BORDER" -> {
                final String region = milestone.borderRegions().isEmpty()
                        ? milestone.key()
                        : milestone.borderRegions().getLast();
                final @Nullable List<MapModel.Point2> corners = lookupPolygon(polygons, region);
                final String label = corners != null && corners.size() >= 3
                        ? formatDimensions(corners) + " Blöcke freischalten"
                        : "Weltgrenze erweitern";
                yield new UnlockLabel(label, "minecraft:map");
            }
            default -> new UnlockLabel("Nächster Schritt", null);
        };
    }

    /** Resolves the Minecraft item icon id for one objective following {@code ObjectiveIcons} rules. */
    static String objectiveIcon(
            final String type,
            final ObjectiveSpec spec,
            final Map<String, String> advancementIcons,
            final Set<String> availableSlots) {
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "HAND_IN" -> firstMatchingIcon(spec.items(), "minecraft:chest", availableSlots);
            case "ADVANCEMENT" -> advancementIcon(spec.advancement(), advancementIcons);
            case "STATISTIC" -> statisticIcon(spec, availableSlots);
            default -> "minecraft:knowledge_book";
        };
    }

    /** Resolves the concrete German task description for an active objective. */
    static String objectiveTextDe(
            final String milestoneKey,
            final TrackStateStore.AppliedObjective objective,
            final ObjectiveSpec spec,
            final WorldNames names) {
        final String configuredDe = objective.nameDe().strip();
        if (!configuredDe.isEmpty()) {
            return configuredDe;
        }
        final @Nullable String overrideDe = names.objectiveOverrideDe(milestoneKey, objective.key());
        if (overrideDe != null && !overrideDe.isEmpty()) {
            return overrideDe;
        }
        final String normAdv = normalizeId(spec.advancement());
        if (!normAdv.isEmpty()) {
            final @Nullable String mappedAdv = ADVANCEMENT_TEXT_DE.get(normAdv);
            if (mappedAdv != null) {
                return mappedAdv;
            }
        }
        final @Nullable String known =
                KNOWN_OBJECTIVE_TEXT_DE.get(objective.key().toLowerCase(Locale.ROOT));
        if (known != null) {
            return known;
        }
        final String resolved = names.objectiveDe(milestoneKey, objective.key(), objective.nameEn(), "")
                .strip();
        final String base = resolved.isEmpty() ? fallbackSubjectLabel(objective.key(), spec) : resolved;
        return ensureVerb(base, objective.type(), spec);
    }

    /** Parses per-objective item, statistic, subject and advancement metadata from a merged {@code milestones} tree. */
    static Map<String, ObjectiveSpec> parseObjectiveSpecs(final JsonObject milestonesTree) {
        final Map<String, ObjectiveSpec> result = new LinkedHashMap<>();
        final @Nullable JsonElement milestonesEl = milestonesTree.get("milestones");
        if (milestonesEl == null || !milestonesEl.isJsonArray()) {
            return result;
        }
        for (final JsonElement mEl : milestonesEl.getAsJsonArray()) {
            if (!mEl.isJsonObject()) {
                continue;
            }
            final JsonObject mObj = mEl.getAsJsonObject();
            final String milestoneKey = stringField(mObj, "key");
            final @Nullable JsonElement objsEl = mObj.get("objectives");
            if (milestoneKey.isEmpty() || objsEl == null || !objsEl.isJsonArray()) {
                continue;
            }
            for (final JsonElement oEl : objsEl.getAsJsonArray()) {
                if (!oEl.isJsonObject()) {
                    continue;
                }
                final JsonObject oObj = oEl.getAsJsonObject();
                final String objKey = stringField(oObj, "key");
                if (objKey.isEmpty()) {
                    continue;
                }
                result.put(
                        milestoneKey + ":" + objKey,
                        new ObjectiveSpec(
                                stringList(oObj.get("items")),
                                stringField(oObj, "statistic"),
                                stringList(oObj.get("subjects")),
                                stringField(oObj, "advancement")));
            }
        }
        return result;
    }

    /** Builds a compact {@link MapModel.GameIcons} holding only slots referenced by the active milestone. */
    static MapModel.@Nullable GameIcons selectUsedIcons(
            final MapModel.@Nullable ProgressInfo progress,
            final @Nullable String version,
            final GameDataStore.@Nullable IconIndex index) {
        if (progress == null || progress.active() == null || version == null || version.isBlank()) {
            return null;
        }
        if (index == null || index.columns() <= 0 || index.slots().isEmpty()) {
            return null;
        }
        final Set<String> wanted = new LinkedHashSet<>();
        final MapModel.ActiveMilestone active = progress.active();
        if (active.icon() != null && !active.icon().isBlank()) {
            wanted.add(active.icon());
        }
        for (final MapModel.ObjectiveProgress obj : active.objectives()) {
            if (obj.icon() != null && !obj.icon().isBlank()) {
                wanted.add(obj.icon());
            }
        }
        final Map<String, Integer> filtered = new LinkedHashMap<>();
        for (final String id : wanted) {
            final @Nullable Integer slot = lookupSlot(index.slots(), id);
            if (slot != null) {
                filtered.put(id, slot);
            }
        }
        if (filtered.isEmpty()) {
            return null;
        }
        return new MapModel.GameIcons(GameIconService.iconsUrl(version, index.painter()), index.columns(), filtered);
    }

    private static @Nullable Integer lookupSlot(final Map<String, Integer> slots, final String iconId) {
        final @Nullable Integer direct = slots.get(iconId);
        if (direct != null) {
            return direct;
        }
        return slots.get("block:" + iconId);
    }

    private static String statisticIcon(final ObjectiveSpec spec, final Set<String> availableSlots) {
        if (stripNamespace(spec.statistic()).contains("kill")) {
            if (spec.subjects().size() == 1) {
                final String raw = stripNamespace(spec.subjects().getFirst());
                final @Nullable String head = MOB_HEADS.get(raw);
                if (head != null) {
                    return head;
                }
            }
            return "minecraft:iron_sword";
        }
        return firstMatchingIcon(spec.subjects(), "minecraft:iron_pickaxe", availableSlots);
    }

    private static String advancementIcon(final String advancement, final Map<String, String> advancementIcons) {
        final String key = normalizeId(advancement);
        if (!key.isEmpty()) {
            final @Nullable String fromCatalogue = advancementIcons.get(key);
            if (fromCatalogue != null && !fromCatalogue.isBlank()) {
                return normalizeId(fromCatalogue);
            }
            final @Nullable String wellKnown = ADVANCEMENT_ICONS.get(key);
            if (wellKnown != null) {
                return wellKnown;
            }
        }
        return "minecraft:knowledge_book";
    }

    private static String firstMatchingIcon(
            final List<String> candidates, final String fallback, final Set<String> availableSlots) {
        @Nullable String firstValid = null;
        for (final String candidate : candidates) {
            final String normalized = normalizeId(candidate);
            if (normalized.isEmpty()) {
                continue;
            }
            if (firstValid == null) {
                firstValid = normalized;
            }
            if (!availableSlots.isEmpty()
                    && (availableSlots.contains(normalized) || availableSlots.contains("block:" + normalized))) {
                return normalized;
            }
        }
        return firstValid != null ? firstValid : fallback;
    }

    private static String ensureVerb(final String label, final String type, final ObjectiveSpec spec) {
        final String lower = label.toLowerCase(Locale.ROOT);
        for (final String verb : ACTION_VERBS_DE) {
            if (lower.endsWith(" " + verb) || lower.equals(verb)) {
                return label;
            }
        }
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "HAND_IN" -> label + " abgeben";
            case "ADVANCEMENT" -> label + " erreichen";
            case "STATISTIC" -> statisticVerb(label, spec.statistic());
            default -> label;
        };
    }

    private static String statisticVerb(final String label, final String statistic) {
        final String lower = stripNamespace(statistic);
        if (lower.contains("kill")) {
            return label + " besiegen";
        }
        if (lower.contains("fish")) {
            return label + " angeln";
        }
        if (lower.contains("craft")) {
            return label + " herstellen";
        }
        if (lower.contains("use") || lower.contains("place")) {
            return label + " platzieren";
        }
        return label + " abbauen";
    }

    private static String fallbackSubjectLabel(final String key, final ObjectiveSpec spec) {
        if (!spec.items().isEmpty()) {
            return humanizeId(spec.items().getFirst());
        }
        if (!spec.subjects().isEmpty()) {
            return humanizeId(spec.subjects().getFirst());
        }
        if (!spec.advancement().isEmpty()) {
            return humanizeId(spec.advancement());
        }
        return humanizeId(key);
    }

    private static String humanizeId(final String raw) {
        String text = stripNamespace(raw);
        final int slash = text.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < text.length()) {
            text = text.substring(slash + 1);
        }
        text = text.replace('_', ' ').replace('-', ' ').strip();
        if (text.isEmpty()) {
            return raw;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** Normalizes a Minecraft identifier to lowercase with the {@code minecraft:} default namespace. */
    static String normalizeId(final @Nullable String raw) {
        if (raw == null) {
            return "";
        }
        final String trimmed = raw.strip().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.contains(":") ? trimmed : MINECRAFT + trimmed;
    }

    private static String stripNamespace(final String raw) {
        final String lower = raw.strip().toLowerCase(Locale.ROOT);
        final int colon = lower.indexOf(':');
        return colon >= 0 ? lower.substring(colon + 1) : lower;
    }

    static @Nullable List<MapModel.Point2> lookupPolygon(
            final Map<String, List<MapModel.Point2>> polygons, final String name) {
        final @Nullable List<MapModel.Point2> direct = polygons.get(name);
        if (direct != null) {
            return direct;
        }
        for (final Map.Entry<String, List<MapModel.Point2>> entry : polygons.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String stringField(final JsonObject obj, final String key) {
        final @Nullable JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString().strip() : "";
    }

    private static List<String> stringList(final @Nullable JsonElement el) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        final List<String> out = new ArrayList<>();
        for (final JsonElement item : el.getAsJsonArray()) {
            if (item.isJsonPrimitive()) {
                final String value = item.getAsString().strip();
                if (!value.isEmpty()) {
                    out.add(value);
                }
            }
        }
        return out;
    }
}
