package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Checks;
import eu.nordtal.season.settings.DatabasePool;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.DiscordSettingRules;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.EnvironmentSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.Settings;
import eu.nordtal.season.settings.SettingsException;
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
        DiscordSettingRules.validateAccess(
                config.roleNames().access(),
                config.roleNames().donor(),
                config.roleNames().admin(),
                config.channels().admin(),
                config.languages().stream()
                        .map(language -> new DiscordSettingRules.AccessLanguage(
                                language.tag(),
                                language.roleName(),
                                language.category(),
                                language.rulesChannel(),
                                language.linkChannel(),
                                language.hungerGamesChannel(),
                                language.statusChannel(),
                                language.announcementChannel(),
                                language.emoji()))
                        .toList(),
                network);
    }

    /** Requires country keys, known zones and network languages. */
    private static void validateOnboarding(final OnboardingSpec config, final Languages network) {
        DiscordSettingRules.validateOnboarding(
                config.channel(),
                config.changeChannel(),
                config.lockRole(),
                config.countries().stream()
                        .map(country -> new DiscordSettingRules.OnboardingCountry(
                                country.key(),
                                country.name(),
                                country.zone(),
                                country.language(),
                                country.emoji(),
                                country.glyph()))
                        .toList(),
                network);
        for (final OnboardingSpec.CountrySpec country : config.countries()) {
            Emoji.fromFormatted(country.emoji());
        }
    }

    /** Requires a Discord server emoji, or text without letters, digits or spaces, such as a flag. */
    static void requireEmoji(final String key, final String emoji) {
        if (Emoji.fromFormatted(emoji) instanceof CustomEmoji) {
            return;
        }
        DiscordSettingRules.requireEmoji(key, emoji);
    }

    private static void requireSnowflake(final String key, final String value) {
        DiscordSettingRules.requireSnowflake(key, value);
    }
}
