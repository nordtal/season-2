package eu.nordtal.season.steward.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.DiscordSettingRules;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.settings.WorldsCheck;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.steward.config.StewardSettings;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Runs pure-data {@link Group#checkedBy} validators directly in Steward before a save writes to PostgreSQL.
 * Live Paper server checks remain in {@link InboxTrial}.
 */
final class GroupChecks {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final Map<String, Group<?>> PURE_GROUPS = Map.of(
            "network/players", NetworkSettings.PLAYERS,
            "network/language-and-time", NetworkSettings.LANGUAGE_AND_TIME,
            "network/prestige", NetworkSettings.PRESTIGE,
            "network/colours", Colours.GROUP,
            "network/prices", NetworkSettings.PRICES,
            "network/npc-dialogue", NetworkSettings.NPC_DIALOGUE,
            "network/backup", NetworkSettings.BACKUP,
            "steward/web", StewardSettings.webGroup(),
            "steward/steward", StewardSettings.stewardGroup(),
            "steward/alerts", StewardSettings.alertsGroup());

    private GroupChecks() {}

    /** Runs the custom validator for {@code group} on {@code merged}, throwing 422 on refusal. */
    static void check(final SettingStore.Group group, final JsonObject merged, final SettingStore store) {
        check(group, merged, store, Map.of());
    }

    /**
     * Runs the custom and cross-group validators for {@code group} on {@code merged}, consulting {@code pending}
     * before {@code store} so atomic batch saves validate against candidate values of sibling groups.
     */
    static void check(
            final SettingStore.Group group,
            final JsonObject merged,
            final SettingStore store,
            final Map<String, JsonObject> pending) {
        final String id = group.service() + "/" + group.name();
        try {
            final Group<?> pure = PURE_GROUPS.get(id);
            if (pure != null) {
                pure.checkValues(merged);
                return;
            }
            if ("discord-bot/access".equals(id)) {
                validateAccess(merged, currentLanguages(store, pending));
            } else if ("discord-bot/onboarding".equals(id)) {
                validateOnboarding(merged, currentLanguages(store, pending));
            } else if ("smp/milestones".equals(id)) {
                validateMilestoneRegions(merged, mergedOf("smp", "custom-border", store, pending));
            } else if ("smp/custom-border".equals(id)) {
                validateMilestoneRegions(mergedOf("smp", "milestones", store, pending), merged);
            } else if ("smp/worlds".equals(id)) {
                validateWorlds(merged);
            }
        } catch (final SettingRefused refused) {
            throw SettingsRefusal.ofCheck(group.service(), refused);
        } catch (final IllegalArgumentException refused) {
            final String detail = refused.getMessage() == null ? "invalid setting" : refused.getMessage();
            throw new RequestRefused(422, ANSWER.settingsRefused(detail));
        }
    }

    private static @Nullable JsonObject mergedOf(
            final String service, final String name, final SettingStore store, final Map<String, JsonObject> pending) {
        final JsonObject candidate = pending.get(service + "/" + name);
        if (candidate != null) {
            return candidate;
        }
        return store.group(service, name)
                .map(group -> {
                    final JsonObject tree =
                            JsonParser.parseString(group.defaults()).getAsJsonObject();
                    for (final SettingStore.Value value : store.overrides(List.of(service))) {
                        if (name.equals(value.group())) {
                            tree.add(value.path(), JsonParser.parseString(value.value()));
                        }
                    }
                    return tree;
                })
                .orElse(null);
    }

    private static void validateMilestoneRegions(
            final @Nullable JsonObject milestones, final @Nullable JsonObject customBorder) {
        if (milestones == null || customBorder == null) {
            return;
        }
        final java.util.Set<String> polygons = new java.util.HashSet<>();
        for (final JsonElement worldEl : arrayOf(customBorder, "worlds")) {
            if (!(worldEl instanceof final JsonObject world)) {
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
        for (final JsonElement entryEl : arrayOf(milestones, "milestones")) {
            if (!(entryEl instanceof final JsonObject entry)) {
                continue;
            }
            if (!"BORDER".equals(stringOf(entry, "unlocks"))) {
                continue;
            }
            final String milestoneKey = stringOf(entry, "key");
            for (final JsonElement regionEl : arrayOf(entry, "border-regions")) {
                if (!regionEl.isJsonPrimitive()) {
                    continue;
                }
                final String region = regionEl.getAsString().strip();
                if (!region.isEmpty() && !polygons.contains(region)) {
                    throw new IllegalArgumentException("milestone '" + milestoneKey + "' references border region '"
                            + region + "', which is not a polygon in smp/custom-border");
                }
            }
        }
    }

    private static Languages currentLanguages(final SettingStore store, final Map<String, JsonObject> pending) {
        final JsonObject tree =
                mergedOf(SettingStore.NETWORK, NetworkSettings.LANGUAGE_AND_TIME.name(), store, pending);
        if (tree == null) {
            return NetworkSettings.defaultLanguages();
        }
        final LanguageAndTimeSpec spec =
                Specs.gsonBuilder().disableHtmlEscaping().create().fromJson(tree, LanguageAndTimeSpec.class);
        return NetworkSettings.languages(spec);
    }

    private static void validateAccess(final JsonObject merged, final Languages network) {
        final JsonObject roleNames = objectOf(merged, "role-names");
        final JsonObject channels = objectOf(merged, "channels");
        final JsonArray rawLanguages = arrayOf(merged, "languages");
        final List<DiscordSettingRules.AccessLanguage> languages = new ArrayList<>(rawLanguages.size());
        for (int index = 0; index < rawLanguages.size(); index++) {
            final JsonObject language = rawLanguages.get(index).getAsJsonObject();
            languages.add(new DiscordSettingRules.AccessLanguage(
                    stringOf(language, "tag"),
                    stringOf(language, "role-name"),
                    stringOf(language, "category"),
                    stringOf(language, "rules-channel"),
                    stringOf(language, "link-channel"),
                    stringOf(language, "hunger-games-channel"),
                    stringOf(language, "status-channel"),
                    stringOf(language, "announcement-channel"),
                    stringOf(language, "emoji")));
        }
        DiscordSettingRules.validateAccess(
                stringOf(roleNames, "access"),
                stringOf(roleNames, "donor"),
                stringOf(roleNames, "admin"),
                stringOf(channels, "admin"),
                languages,
                network);
    }

    private static void validateOnboarding(final JsonObject merged, final Languages network) {
        final JsonArray rawCountries = arrayOf(merged, "countries");
        final List<DiscordSettingRules.OnboardingCountry> countries = new ArrayList<>(rawCountries.size());
        for (int index = 0; index < rawCountries.size(); index++) {
            final JsonObject country = rawCountries.get(index).getAsJsonObject();
            countries.add(new DiscordSettingRules.OnboardingCountry(
                    stringOf(country, "key"),
                    stringOf(country, "name"),
                    stringOf(country, "zone"),
                    stringOf(country, "language"),
                    stringOf(country, "emoji"),
                    stringOf(country, "glyph")));
        }
        DiscordSettingRules.validateOnboarding(
                stringOf(merged, "channel"),
                stringOf(merged, "change-language-channel"),
                stringOf(merged, "lock-role"),
                countries,
                network);
    }

    private static void validateWorlds(final JsonObject merged) {
        WorldsCheck.check(
                stringOf(merged, "world-nordtal"),
                stringOf(merged, "world-nether"),
                stringOf(merged, "world-end"),
                stringsOf(merged, "extra-worlds"),
                stringsOf(merged, "required-datapacks"));
    }

    private static List<String> stringsOf(final JsonObject parent, final String key) {
        final List<String> out = new ArrayList<>();
        for (final JsonElement element : arrayOf(parent, key)) {
            if (element.isJsonPrimitive()) {
                out.add(element.getAsString());
            }
        }
        return out;
    }

    private static JsonObject objectOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        return child instanceof final JsonObject obj ? obj : new JsonObject();
    }

    private static JsonArray arrayOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        return child instanceof final JsonArray arr ? arr : new JsonArray();
    }

    private static String stringOf(final JsonObject parent, final String key) {
        final @Nullable JsonElement child = parent.get(key);
        return child != null && child.isJsonPrimitive() ? child.getAsString() : "";
    }
}
