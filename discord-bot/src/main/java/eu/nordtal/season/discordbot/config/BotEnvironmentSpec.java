package eu.nordtal.season.discordbot.config;

import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Secret;

/** Deploy-only Discord bot token from {@code NORDTAL_BOT_TOKEN}. */
@ConfigSpec
public interface BotEnvironmentSpec {

    @Key("token")
    @Secret
    @NoExplanationNeeded
    default String token() {
        return "";
    }
}
