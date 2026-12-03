package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;

/** Deploy-only Discord server ID from {@code NORDTAL_ACCESS_GUILD_ID}. */
@ConfigSpec
public interface AccessEnvironmentSpec {

    @Key("guild-id")
    @NoExplanationNeeded
    default String guildId() {
        return "";
    }
}
