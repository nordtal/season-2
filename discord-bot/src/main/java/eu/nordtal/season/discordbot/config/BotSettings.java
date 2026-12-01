package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Checks;
import eu.nordtal.season.settings.DatabasePool;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.EnvironmentSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.Settings;
import eu.nordtal.season.settings.SettingsException;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import net.dv8tion.jda.api.entities.emoji.CustomEmoji;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import org.slf4j.LoggerFactory;

/**
 * Loads and validates the bot's settings.
 * The database connection comes from the environment and every other group from the database.
 * Only the guild is required.
 */
public final class BotSettings {

    public static final String SERVICE = "discord-bot";

    /** Each group reads its environment variables under {@code NORDTAL_<GROUP>}. */
    static final Environment ENVIRONMENT = Environment.of("NORDTAL");

    static Group<OnboardingSpec> onboardingGroup(final Languages network) {
        return onboardingGroup(() -> network);
    }

    static Group<OnboardingSpec> onboardingGroup(final java.util.function.Supplier<Languages> network) {
        return Group.of("onboarding", OnboardingSpec.class)
                .checkedBy(config -> validateOnboarding(config, network.get()))
                .whileRunning();
    }

    static final int MAX_CHOICES = 25;

    private static final int MAX_ROLE_NAME = 100;

    /** The longest tag that fits {@code managed_message.kind}, a {@code varchar(32)} of {@code CONTRIBUTION_<TAG>}. */
    static final int MAX_TAG_LENGTH = 32 - 13;

    private BotSettings() {}

    public static Setting<DatabaseSpec> database() throws SettingsException {
        return EnvironmentSettings.of(ENVIRONMENT)
                .load(Group.of("database", DatabaseSpec.class).checkedBy(DatabasePool::check));
    }

    public static DatabaseSettings stored(final DataSource dataSource) {
        return DatabaseSettings.over(
                SettingStore.using(dataSource), SERVICE, ENVIRONMENT, LoggerFactory.getLogger(BotSettings.class));
    }

    /** Loads the bot token from the environment alone. */
    public static BotEnvironmentSpec botEnvironment() throws SettingsException {
        return botEnvironment(ENVIRONMENT);
    }

    /** Loads the bot token from {@code environment}. */
    public static BotEnvironmentSpec botEnvironment(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment)
                .load(Group.of("bot", BotEnvironmentSpec.class)
                        .checkedBy(config -> Checks.requireSecret("token", "NORDTAL_BOT_TOKEN", config.token())))
                .get();
    }

    /** Loads the Discord server ID from the environment alone. */
    public static AccessEnvironmentSpec accessEnvironment() throws SettingsException {
        return accessEnvironment(ENVIRONMENT);
    }

    /** Loads the Discord server ID from {@code environment}. */
    public static AccessEnvironmentSpec accessEnvironment(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment)
                .load(Group.of("access", AccessEnvironmentSpec.class)
                        .checkedBy(config -> requireSnowflake("guild-id", config.guildId())))
                .get();
    }

    /** Loads the bot group. */
    public static Setting<BotSpec> bot(final Settings settings) throws SettingsException {
        return settings.load(Group.of("bot", BotSpec.class));
    }

    static Group<AccessSpec> accessGroup(final Languages network) {
        return accessGroup(() -> network);
    }

    static Group<AccessSpec> accessGroup(final java.util.function.Supplier<Languages> network) {
        return Group.of("access", AccessSpec.class)
                .checkedBy(config -> validateAccess(config, network.get()))
                .whileRunning();
    }

    public static Setting<AccessSpec> access(final Settings settings, final Languages network)
            throws SettingsException {
        return settings.load(accessGroup(network));
    }

    public static Setting<AccessSpec> access(
            final Settings settings, final java.util.function.Supplier<Languages> network) throws SettingsException {
        return settings.load(accessGroup(network));
    }

    public static Setting<OnboardingSpec> onboarding(final Settings settings, final Languages network)
            throws SettingsException {
        return settings.load(onboardingGroup(network));
    }

    public static Setting<OnboardingSpec> onboarding(
            final Settings settings, final java.util.function.Supplier<Languages> network) throws SettingsException {
        return settings.load(onboardingGroup(network));
    }

    /** Requires every snowflake to be numeric. */
    private static void validateAccess(final AccessSpec config, final Languages network) {
        final Set<String> names = new HashSet<>();
        requireRoleName("role-names.access", config.roleNames().access(), names);
        requireRoleName("role-names.donor", config.roleNames().donor(), names);
        requireRoleName("role-names.admin", config.roleNames().admin(), names);

        // An empty admin channel switches the feature off.
        requireSnowflakeIfSet("channels.admin", config.channels().admin());

        validateLanguages(config.languages(), network);
        for (final AccessSpec.LanguageSpec language : config.languages()) {
            requireRoleName("languages[" + language.tag() + "].role-name", GuildLanguages.roleNameOf(language), names);
        }
    }

    /** Requires one entry for each network language and snowflake ids. */
    private static void validateLanguages(final List<AccessSpec.LanguageSpec> languages, final Languages network) {
        GuildLanguages.requireTagsOf(
                network, languages.stream().map(AccessSpec.LanguageSpec::tag).toList());

        for (int index = 0; index < languages.size(); index++) {
            final AccessSpec.LanguageSpec language = languages.get(index);
            final String path = "languages[" + index + "]";

            // Each channel is optional and must be a snowflake when set.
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
    }

    /** Requires country keys, known zones and network languages. */
    private static void validateOnboarding(final OnboardingSpec config, final Languages network) {
        requireSnowflakeIfSet("channel", config.channel());
        requireSnowflakeIfSet("change-language-channel", config.changeChannel());
        if (Configured.isSet(config.channel()) && config.channel().equals(config.changeChannel())) {
            throw new IllegalArgumentException(
                    "change-language-channel is the choose channel. Locked members see only the choose channel, so the change channel must be another one.");
        }
        final Set<String> names = new HashSet<>();
        requireRoleName("lock-role", config.lockRole(), names);
        for (int index = 0; index < config.countries().size(); index++) {
            final OnboardingSpec.CountrySpec country = config.countries().get(index);
            final String path = "countries[" + index + "]";
            requireRoleName(path + ".name", country.name(), names);
            if (!country.key().matches("[a-z0-9][a-z0-9-]{0,31}")) {
                throw new IllegalArgumentException(path + ".key must contain lower-case letters, digits or hyphens.");
            }
            if (!country.zone().isEmpty() && !ZoneId.getAvailableZoneIds().contains(country.zone())) {
                throw new IllegalArgumentException(path + ".zone must be an IANA time zone such as Europe/Berlin.");
            }
            if (!network.tags().contains(country.language())) {
                throw new IllegalArgumentException(path + ".language must be one of the network's languages.");
            }
            net.dv8tion.jda.api.entities.emoji.Emoji.fromFormatted(country.emoji());
            if (!country.glyph().startsWith("flag-") || country.glyph().length() <= 5) {
                throw new IllegalArgumentException(path + ".glyph must name a region flag.");
            }
        }
    }

    /** Requires a Discord server emoji, or text without letters, digits or spaces, such as a flag. */
    static void requireEmoji(final String key, final String emoji) {
        if (Emoji.fromFormatted(emoji) instanceof CustomEmoji) {
            return;
        }
        if (emoji.codePoints().anyMatch(point -> Character.isLetterOrDigit(point) || Character.isWhitespace(point))) {
            throw new IllegalArgumentException(key + " must be one emoji, such as a flag, or a server emoji.");
        }
    }

    /** Requires a role name that is not empty, within Discord's limit and unused by another role of the group. */
    private static void requireRoleName(final String key, final String name, final Set<String> taken) {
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
    private static void requireSnowflakeIfSet(final String key, final String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        requireSnowflake(key, value);
    }

    private static void requireSnowflake(final String key, final String value) {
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
