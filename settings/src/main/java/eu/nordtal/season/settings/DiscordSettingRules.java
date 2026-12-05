package eu.nordtal.season.settings;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.common.language.Locales;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Pure validation rules shared by the Discord bot and Steward for access and onboarding settings. */
public final class DiscordSettingRules {

    private static final int MAX_ROLE_NAME = 100;

    private static final Pattern ROLE_ID = Pattern.compile("[0-9]{17,20}");

    private static final Pattern CUSTOM_EMOJI = Pattern.compile("<a?:[A-Za-z0-9_]{2,32}:[0-9]{1,20}>");

    private DiscordSettingRules() {}

    /** Language entry fields validated for {@code discord-bot/access}. */
    public record AccessLanguage(
            String tag,
            @Nullable String roleName,
            @Nullable String category,
            @Nullable String rulesChannel,
            @Nullable String linkChannel,
            @Nullable String hungerGamesChannel,
            @Nullable String statusChannel,
            @Nullable String announcementChannel,
            @Nullable String emoji) {}

    /** Country entry fields validated for {@code discord-bot/onboarding}. */
    public record OnboardingCountry(
            String key,
            @Nullable String name,
            @Nullable String zone,
            @Nullable String language,
            @Nullable String emoji,
            @Nullable String glyph) {}

    /** Returns the configured role name, or the language's own name when none is configured. */
    public static String roleNameOf(final @Nullable String tag, final @Nullable String configured) {
        final String trimmed = configured == null ? "" : configured.strip();
        if (!trimmed.isEmpty()) {
            return trimmed;
        }
        return Locales.ownName(Locales.parse(tag == null ? "" : tag));
    }

    /**
     * Requires every listed tag to be unique and spoken by the network. Unbound network languages are allowed.
     *
     * @throws IllegalArgumentException naming the first tag that is listed twice or not spoken
     */
    public static void requireTagsOf(final Languages network, final List<String> tags) {
        final Set<String> seen = new HashSet<>();
        for (final String tag : tags) {
            if (!seen.add(tag)) {
                throw new IllegalArgumentException(
                        "languages has two entries for '" + tag + "'. Tags identify a language and must be unique.");
            }
            if (!network.tags().contains(tag)) {
                throw new IllegalArgumentException(
                        "languages has an entry for '" + tag
                                + "', which the network does not speak. Add it to the network's languages or remove the entry.");
            }
        }
    }

    /** Validates {@code discord-bot/access} against the network's languages. */
    public static void validateAccess(
            final @Nullable String accessRole,
            final @Nullable String donorRole,
            final @Nullable String adminRole,
            final @Nullable String adminChannel,
            final List<AccessLanguage> languages,
            final Languages network) {
        final Set<String> names = new HashSet<>();
        final Set<String> ids = new HashSet<>();
        requireRoleReference("role-names.access", accessRole, names, ids);
        requireRoleReference("role-names.donor", donorRole, names, ids);
        requireRoleReference("role-names.admin", adminRole, names, ids);
        requireSnowflakeIfSet("channels.admin", adminChannel);

        requireTagsOf(network, languages.stream().map(AccessLanguage::tag).toList());
        for (int index = 0; index < languages.size(); index++) {
            final AccessLanguage language = languages.get(index);
            final String path = "languages[" + index + "]";
            requireSnowflakeIfSet(path + ".category", language.category());
            requireSnowflakeIfSet(path + ".rules-channel", language.rulesChannel());
            requireSnowflakeIfSet(path + ".link-channel", language.linkChannel());
            requireSnowflakeIfSet(path + ".hunger-games-channel", language.hungerGamesChannel());
            requireSnowflakeIfSet(path + ".status-channel", language.statusChannel());
            requireSnowflakeIfSet(path + ".announcement-channel", language.announcementChannel());
            if (language.emoji() != null && !language.emoji().isBlank()) {
                requireEmoji(path + ".emoji", language.emoji().strip());
            }
        }
        for (final AccessLanguage language : languages) {
            requireRoleName(
                    "languages[" + language.tag() + "].role-name",
                    roleNameOf(language.tag(), language.roleName()),
                    names);
        }
    }

    /** Validates {@code discord-bot/onboarding} against the network's languages. */
    public static void validateOnboarding(
            final @Nullable String chooseChannel,
            final @Nullable String changeChannel,
            final @Nullable String lockRole,
            final List<OnboardingCountry> countries,
            final Languages network) {
        requireSnowflakeIfSet("channel", chooseChannel);
        requireSnowflakeIfSet("change-language-channel", changeChannel);
        if (chooseChannel != null && !chooseChannel.isBlank() && chooseChannel.equals(changeChannel)) {
            throw new IllegalArgumentException(
                    "change-language-channel is the choose channel. Locked members see only the choose channel, so the change channel must be another one.");
        }
        final Set<String> names = new HashSet<>();
        requireRoleReference("lock-role", lockRole, names, new HashSet<>());
        for (int index = 0; index < countries.size(); index++) {
            final OnboardingCountry country = countries.get(index);
            final String path = "countries[" + index + "]";
            requireRoleName(path + ".name", country.name(), names);
            if (!country.key().matches("[a-z0-9][a-z0-9-]{0,31}")) {
                throw new IllegalArgumentException(path + ".key must contain lower-case letters, digits or hyphens.");
            }
            final String zone = country.zone() == null ? "" : country.zone();
            if (!zone.isEmpty() && !ZoneId.getAvailableZoneIds().contains(zone)) {
                throw new IllegalArgumentException(path + ".zone must be an IANA time zone such as Europe/Berlin.");
            }
            if (!network.tags().contains(country.language() == null ? "" : country.language())) {
                throw new IllegalArgumentException(path + ".language must be one of the network's languages.");
            }
            final String emoji = country.emoji() == null ? "" : country.emoji().strip();
            if (emoji.isEmpty()) {
                throw new IllegalArgumentException(path + ".emoji must not be empty.");
            }
            requireEmoji(path + ".emoji", emoji);
            final String glyph = country.glyph() == null ? "" : country.glyph();
            if (!glyph.startsWith("flag-") || glyph.length() <= 5) {
                throw new IllegalArgumentException(path + ".glyph must name a region flag.");
            }
        }
    }

    /** Requires a Discord server emoji, or text without letters, digits or spaces, such as a flag. */
    public static void requireEmoji(final String key, final String emoji) {
        if (CUSTOM_EMOJI.matcher(emoji).matches()) {
            return;
        }
        if (emoji.codePoints().anyMatch(point -> Character.isLetterOrDigit(point) || Character.isWhitespace(point))) {
            throw new IllegalArgumentException(key + " must be one emoji, such as a flag, or a server emoji.");
        }
    }

    /** Whether a configured role reference is an ID. Named language and region roles never use this rule. */
    public static boolean isRoleId(final String value) {
        return ROLE_ID.matcher(value).matches();
    }

    private static void requireRoleReference(
            final String key, final @Nullable String value, final Set<String> names, final Set<String> ids) {
        final String trimmed = value == null ? "" : value.strip();
        if (!isRoleId(trimmed)) {
            requireRoleName(key, trimmed, names);
            return;
        }
        if (trimmed.startsWith("0")) {
            throw new IllegalArgumentException(key + " must be a Discord role ID without leading zeroes.");
        }
        try {
            Long.parseUnsignedLong(trimmed);
        } catch (final NumberFormatException invalid) {
            throw new IllegalArgumentException(key + " exceeds the largest Discord role ID.");
        }
        if (!ids.add(trimmed)) {
            throw new IllegalArgumentException(key + " uses the same Discord role ID as another role.");
        }
    }

    /** Requires a role name that is not empty, within Discord's limit and unused by another role of the group. */
    public static void requireRoleName(final String key, final @Nullable String name, final Set<String> taken) {
        if (name == null || name.isBlank()) {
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

    /** Accepts an empty value and requires a snowflake otherwise. */
    public static void requireSnowflakeIfSet(final String key, final @Nullable String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        requireSnowflake(key, value);
    }

    /** Requires a non-empty numeric Discord snowflake. */
    public static void requireSnowflake(final String key, final @Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " is empty. Fill in the Discord id; the bot will not guess one.");
        }
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                throw new IllegalArgumentException(key + " must be a Discord snowflake (digits only), was: " + value);
            }
        }
    }
}
