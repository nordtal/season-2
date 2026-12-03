package eu.nordtal.season.steward.config;

import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Secret;

/** Deploy-only internal service tokens for Steward, read from the environment alone. */
@ConfigSpec
public interface StewardEnvironmentSpec {

    @Key("bunq")
    @NoExplanationNeeded
    BunqSecrets bunq();

    @Key("agent")
    @NoExplanationNeeded
    AgentSecrets agent();

    /** Deploy-only shared token for steward-bunq from {@code NORDTAL_STEWARD_BUNQ_TOKEN}. */
    @ConfigSpec
    interface BunqSecrets {

        @Key("token")
        @Secret
        @NoExplanationNeeded
        default String token() {
            return "";
        }
    }

    /** Deploy-only shared token for steward-agent from {@code NORDTAL_STEWARD_AGENT_TOKEN}. */
    @ConfigSpec
    interface AgentSecrets {

        @Key("token")
        @Secret
        @NoExplanationNeeded
        default String token() {
            return "";
        }
    }
}
