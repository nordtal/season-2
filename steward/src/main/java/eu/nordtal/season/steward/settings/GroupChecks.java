package eu.nordtal.season.steward.settings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.steward.config.StewardSettings;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Runs pure-data {@link Group#checkedBy} validators directly in Steward before a save writes to PostgreSQL.
 * Live Paper server checks remain in {@link InboxTrial}.
 */
final class GroupChecks {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final int MAX_ROLE_NAME = 100;

    private static final Pattern CUSTOM_EMOJI = Pattern.compile("<a?:[A-Za-z0-9_]{2,32}:[0-9]{1,20}>");

    private static final Map<String, Group<?>> PURE_GROUPS = Map.of(
            "network/players", NetworkSettings.PLAYERS,
            "network/language-and-time", NetworkSettings.LANGUAGE_AND_TIME,
            "network/prices", NetworkSettings.PRICES,
            "network/npc-dialogue", NetworkSettings.NPC_DIALOGUE,
            "steward/web", StewardSettings.webGroup(),
            "steward/steward", StewardSettings.stewardGroup(),
            "steward/alerts", StewardSettings.alertsGroup());

    private GroupChecks() {}

    /** Runs the custom validator for {@code group} on {@code merged}, throwing 422 on refusal. */
    static void check(final SettingStore.Group group, final JsonObject merged, final SettingStore store) {
        final String id = group.service() + "/" + group.name();
        try {
            final Group<?> pure = PURE_GROUPS.get(id);
            if (pure != null) {
                pure.checkValues(merged);
                return;
            }
            if ("discord-bot/access".equals(id)) {
                validateAccess(merged, currentLanguages(store));
            } else if ("discord-bot/onboarding".equals(id)) {
                validateOnboarding(merged, currentLanguages(store));
            }
        } catch (final IllegalArgumentException refused) {
            final String detail = refused.getMessage() == null ? "invalid setting" : refused.getMessage();
            throw new RequestRefused(422, ANSWER.settingsRefused(detail));
        }
    }

    private static Languages currentLanguages(final SettingStore store) {
        final JsonObject tree = store.group(SettingStore.NETWORK, NetworkSettings.LANGUAGE_AND_TIME.name())
                .map(group -> {
                    final JsonObject merged =
                            JsonParser.parseString(group.defaults()).getAsJsonObject();
                    for (final SettingStore.Value value : store.overrides(List.of(SettingStore.NETWORK))) {
                        if (NetworkSettings.LANGUAGE_AND_TIME.name().equals(value.group())) {
                            merged.add(value.path(), JsonParser.parseString(value.value()));
                        }
                    }
                    return merged;
                })
                .orElse(null);
        if (tree == null) {
            return NetworkSettings.defaultLanguages();
        }
        final LanguageAndTimeSpec spec =
                Specs.gsonBuilder().disableHtmlEscaping().create().fromJson(tree, LanguageAndTimeSpec.class);
        return NetworkSettings.languages(spec);
    }

    private static void validateAccess(final JsonObject merged, final Languages network) {
        final Set<String> names = new HashSet<>();
        final JsonObject roleNames = objectOf(merged, "role-names");
        requireRoleName("role-names.access", stringOf(roleNames, "access"), names);
        requireRoleName("role-names.donor", stringOf(roleNames, "donor"), names);
        requireRoleName("role-names.admin", stringOf(roleNames, "admin"), names);

        final JsonObject channels = objectOf(merged, "channels");
        requireSnowflakeIfSet("channels.admin", stringOf(channels, "admin"));

        final JsonArray languages = arrayOf(merged, "languages");
        final List<String> tags = new ArrayList<>();
        for (int index = 0; index < languages.size(); index++) {
            final JsonObject language = languages.get(index).getAsJsonObject();
            final String path = "languages[" + index + "]";
            final String tag = stringOf(language, "tag");
            tags.add(tag);
            requireSnowflakeIfSet(path + ".category", stringOf(language, "category"));
            requireSnowflakeIfSet(path + ".rules-channel", stringOf(language, "rules-channel"));
            requireSnowflakeIfSet(path + ".link-channel", stringOf(language, "link-channel"));
            requireSnowflakeIfSet(path + ".hunger-games-channel", stringOf(language, "hunger-games-channel"));
            requireSnowflakeIfSet(path + ".status-channel", stringOf(language, "status-channel"));
            requireSnowflakeIfSet(path + ".announcement-channel", stringOf(language, "announcement-channel"));
            final String emoji = stringOf(language, "emoji");
            if (!emoji.isBlank()) {
                requireEmoji(path + ".emoji", emoji.strip());
            }
            final String roleName = stringOf(language, "role-name");
            requireRoleName(
                    "languages[" + tag + "].role-name",
                    roleName.isBlank() ? tag.toUpperCase(Locale.ROOT) : roleName,
                    names);
        }
        requireLanguageTags(network, tags);
    }

    private static void validateOnboarding(final JsonObject merged, final Languages network) {
        final String choose = stringOf(merged, "channel");
        final String change = stringOf(merged, "change-language-channel");
        requireSnowflakeIfSet("channel", choose);
        requireSnowflakeIfSet("change-language-channel", change);
        if (!choose.isBlank() && choose.equals(change)) {
            throw new IllegalArgumentException(
                    "change-language-channel is the choose channel. Locked members see only the choose channel, so the change channel must be another one.");
        }
        final Set<String> names = new HashSet<>();
        requireRoleName("lock-role", stringOf(merged, "lock-role"), names);
        final JsonArray countries = arrayOf(merged, "countries");
        for (int index = 0; index < countries.size(); index++) {
            final JsonObject country = countries.get(index).getAsJsonObject();
            final String path = "countries[" + index + "]";
            requireRoleName(path + ".name", stringOf(country, "name"), names);
            final String key = stringOf(country, "key");
            if (!key.matches("[a-z0-9][a-z0-9-]{0,31}")) {
                throw new IllegalArgumentException(path + ".key must contain lower-case letters, digits or hyphens.");
            }
            final String zone = stringOf(country, "zone");
            if (!zone.isEmpty() && !ZoneId.getAvailableZoneIds().contains(zone)) {
                throw new IllegalArgumentException(path + ".zone must be an IANA time zone such as Europe/Berlin.");
            }
            if (!network.tags().contains(stringOf(country, "language"))) {
                throw new IllegalArgumentException(path + ".language must be one of the network's languages.");
            }
            final String glyph = stringOf(country, "glyph");
            if (!glyph.startsWith("flag-") || glyph.length() <= 5) {
                throw new IllegalArgumentException(path + ".glyph must name a region flag.");
            }
        }
    }

    private static void requireLanguageTags(final Languages network, final List<String> tags) {
        final Set<String> seen = new HashSet<>();
        for (final String tag : tags) {
            if (!seen.add(tag)) {
                throw new IllegalArgumentException("languages holds '" + tag + "' more than once.");
            }
            if (!network.tags().contains(tag)) {
                throw new IllegalArgumentException(
                        "languages holds '" + tag + "', which is not one of the network's languages " + network.tags());
            }
        }
        for (final String required : network.tags()) {
            if (!seen.contains(required)) {
                throw new IllegalArgumentException(
                        "languages is missing '" + required + "' from the network's languages " + network.tags());
            }
        }
    }

    private static void requireEmoji(final String key, final String emoji) {
        if (CUSTOM_EMOJI.matcher(emoji).matches()) {
            return;
        }
        if (emoji.codePoints().anyMatch(point -> Character.isLetterOrDigit(point) || Character.isWhitespace(point))) {
            throw new IllegalArgumentException(key + " must be one emoji, such as a flag, or a server emoji.");
        }
    }

    private static void requireRoleName(final String key, final String name, final Set<String> taken) {
        if (name.isBlank()) {
            throw new IllegalArgumentException(key + " is empty. Name the role; the bot takes or creates it.");
        }
        if (name.strip().length() > MAX_ROLE_NAME) {
            throw new IllegalArgumentException(key + " is longer than " + MAX_ROLE_NAME + " characters: " + name);
        }
        if (!taken.add(name.strip())) {
            throw new IllegalArgumentException(
                    key + " is " + name + ", which another role already is. Every role needs its own name.");
        }
    }

    private static void requireSnowflakeIfSet(final String key, final String value) {
        if (value.isBlank()) {
            return;
        }
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                throw new IllegalArgumentException(key + " must be a Discord snowflake (digits only), was: " + value);
            }
        }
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
