package eu.nordtal.season.proxy.config;

import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;

/** Deploy-only backend server names matching {@code velocity.toml}, read from the environment alone. */
@ConfigSpec
public interface GateServersSpec {

    @Key("server-limbo")
    @Required
    @NoExplanationNeeded
    default String serverLimbo() {
        return "limbo";
    }

    @Key("server-hunger-games")
    @Required
    @NoExplanationNeeded
    default String serverHungerGames() {
        return "hunger-games";
    }

    @Key("server-smp")
    @Required
    @NoExplanationNeeded
    default String serverSmp() {
        return "smp";
    }

    @Key("server-limbo-standby")
    @NoExplanationNeeded
    default String serverLimboStandby() {
        return "limbo-standby";
    }
}
