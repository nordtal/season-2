package eu.nordtal.season.proxy.config;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code gate} group of the proxy. */
@ConfigSpec
public interface GateSpec {

    /** The minutes that a link code is valid. A player who joins again within that time gets the same code. */
    @Order(2)
    @Name("Link code lifetime")
    @Key("link-code-ttl-minutes")
    @Positive
    @NoExplanationNeeded
    default int linkCodeTtlMinutes() {
        return 10;
    }

    /**
     * The minutes that the cache keeps the last state of a player.
     * The cache only allows a player whose period is running.
     */
    @Order(3)
    @Name("Offline access cache duration")
    @Key("fallback-cache-window-minutes")
    @Explain(
            "If the access database is unavailable, an account can join only while its last successful access check is still within this window.")
    @Positive
    default int fallbackCacheWindowMinutes() {
        return 15;
    }

    /** The minutes before the end of the period at which the player gets a warning. */
    @Order(5)
    @Name("Access expiry warning")
    @Key("expiry-warning-lead-minutes")
    @Positive
    @NoExplanationNeeded
    default int expiryWarningLeadMinutes() {
        return 5;
    }

    /** The seconds between two writes of the playtime of the connected players. */
    @Order(8)
    @Name("Playtime flush interval")
    @Key("playtime-flush-interval-seconds")
    @Positive
    @NoExplanationNeeded
    default int playtimeFlushIntervalSeconds() {
        return 300;
    }

    /** The seconds between two checks of the waiting players for a backend that accepts connections. */
    @Order(9)
    @Name("Limbo sweep interval")
    @Key("limbo-sweep-interval-seconds")
    @Positive
    @Explain("Keep it well below the pack's apply timeout.")
    default int limboSweepIntervalSeconds() {
        return 5;
    }

    /** The seconds after which the proxy sends a player on even without a {@code READY} message. */
    @Order(10)
    @Name("Limbo ready grace")
    @Key("limbo-ready-grace-seconds")
    @NoExplanationNeeded
    default int limboReadyGraceSeconds() {
        return 5;
    }
}
