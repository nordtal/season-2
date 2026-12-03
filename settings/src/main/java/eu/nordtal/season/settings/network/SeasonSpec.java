package eu.nordtal.season.settings.network;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

@ConfigSpec
public interface SeasonSpec {

    /** The tab list prints it in each player's language. */
    @Order(1)
    @Name("Number")
    @Key("number")
    @Positive
    @NoExplanationNeeded
    default int number() {
        return 2;
    }

    @Order(2)
    @Name("Name")
    @Key("name")
    @Required
    @NoExplanationNeeded
    default String name() {
        return "Season 2";
    }

    @Order(3)
    @Name("Server address")
    @Key("server-address")
    @Required
    @NoExplanationNeeded
    default String serverAddress() {
        return "play.nordtal.eu";
    }

    @Order(4)
    @Name("Discord invite")
    @Key("discord-invite")
    @Required
    @NoExplanationNeeded
    default String discordInvite() {
        return "https://nordtal.eu";
    }
}
