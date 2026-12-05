package eu.nordtal.season.proxy.config;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code pack} group: how the proxy offers published resource packs in the waiting room. */
@ConfigSpec
public interface PackSpec {

    /** Whether the proxy offers the pack. */
    @Order(1)
    @Name("Offer the resource pack")
    @Key("enabled")
    @NoExplanationNeeded
    default boolean enabled() {
        return true;
    }

    @Order(2)
    @Name("Prompt again after a decline")
    @Key("force")
    @Explain("With this off, players who declined the pack are disconnected without another prompt.")
    default boolean force() {
        return true;
    }

    /** The seconds until the proxy disconnects a player who has not answered the offer. */
    @Order(3)
    @Name("Resource pack response timeout")
    @Key("apply-timeout-seconds")
    @Help("The proxy disconnects a waiting player if the resource pack has not finished loading by this deadline.")
    @Positive
    default int applyTimeoutSeconds() {
        return 180;
    }
}
