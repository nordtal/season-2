package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.settings.Refers;
import eu.nordtal.season.settings.rule.Entries;
import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.settings.rule.Unique;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import eu.nordtal.season.spec.annotation.Reload;
import java.util.List;

/** The {@code onboarding} group: the choose and change channels, countries and lock. */
@ConfigSpec
public interface OnboardingSpec {

    /** The channel where a member without a country chooses one. Only the lock role sees it. */
    @Order(1)
    @Name("Region selection channel")
    @Key("channel")
    @Help("Only members without a region see this channel. The bot posts the selection message in English.")
    @Refers(value = Refers.To.DISCORD_TEXT_CHANNEL, optional = true)
    default String channel() {
        return "";
    }

    /** The channel where a member opens their country and language settings. */
    @Order(2)
    @Name("Region and language settings channel")
    @Key("change-language-channel")
    @Help(
            "Members with the onboarding restriction cannot see this channel. The bot posts the settings message in English.")
    @Refers(value = Refers.To.DISCORD_TEXT_CHANNEL, optional = true)
    default String changeChannel() {
        return "";
    }

    @Order(3)
    @Name("Restrict members until they choose a region")
    @Key("lock")
    @Explain("While restricted, members who have yet to choose a region see only the region selection channel.")
    default boolean lock() {
        return false;
    }

    /** The bot finds the role by its exact name, creates it when missing and follows a rename. */
    @Order(4)
    @Name("Onboarding restriction role")
    @Key("lock-role")
    @NoExplanationNeeded
    @Refers(Refers.To.DISCORD_ROLE)
    default String lockRole() {
        return "Onboarding";
    }

    /** Each country is a role whose language and time zone apply to a member. */
    @Order(5)
    @Name("Regions")
    @Key("countries")
    @Required
    @Entries(most = BotSettings.MAX_CHOICES)
    @Unique("key")
    @NoExplanationNeeded
    default List<CountrySpec> countries() {
        return DefaultCountries.LIST;
    }

    @Reload
    void reload();

    @ConfigSpec
    interface CountrySpec {

        @Order(1)
        @Name("Region code")
        @Key("key")
        @Required
        @NoExplanationNeeded
        default String key() {
            return "";
        }

        @Order(1)
        @Name("Region name")
        @Key("name")
        @Required
        @NoExplanationNeeded
        default String name() {
            return "";
        }

        /** An IANA time zone, such as Europe/Berlin. */
        @Order(2)
        @Name("Time zone")
        @Key("zone")
        @NoExplanationNeeded
        default String zone() {
            return "";
        }

        @Order(3)
        @Name("Player language")
        @Key("language")
        @Required
        @NoExplanationNeeded
        default String language() {
            return "";
        }

        @Order(4)
        @Name("Discord emoji")
        @Key("emoji")
        @Required
        @NoExplanationNeeded
        default String emoji() {
            return "";
        }

        @Order(5)
        @Name("In-game flag")
        @Key("glyph")
        @Required
        @NoExplanationNeeded
        default String glyph() {
            return "";
        }
    }
}
