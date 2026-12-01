package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code bot} group. */
@ConfigSpec
public interface BotSpec {

    /** The link on a run's card in the admin channel. An empty value shows no link. */
    @Order(1)
    @Name("Steward's address")
    @Key("steward-url")
    @NoExplanationNeeded
    default String stewardUrl() {
        return "";
    }
}
