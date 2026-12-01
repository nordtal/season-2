package eu.nordtal.season.stewardagent.config;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/**
 * The {@code runs} group: timeouts and bootstrap switches.
 *
 * Every default is the real value. No key pins a release, because the newest published release wins.
 */
@ConfigSpec
public interface RunSpec {

    @Order(10)
    @Name("HTTP timeout (seconds)")
    @Key("http-timeout-seconds")
    @Positive
    @NoExplanationNeeded
    default int httpTimeoutSeconds() {
        return 30;
    }

    /** Much larger than the HTTP timeout, because this bounds downloading a Paper jar of about 65 MB. */
    @Order(11)
    @Name("Download timeout (seconds)")
    @Key("download-timeout-seconds")
    @Positive
    @NoExplanationNeeded
    default int downloadTimeoutSeconds() {
        return 600;
    }

    /** Installs missing artefacts before reporting ready; never updates an existing jar. */
    @Order(12)
    @Name("Bootstrap")
    @Key("bootstrap")
    @NoExplanationNeeded
    default boolean bootstrap() {
        return true;
    }

    /** Fetches each version's client jar from Mojang to draw item icons, and keeps only the icons. */
    @Order(13)
    @Name("Mojang assets")
    @Key("mojang-assets")
    @NoExplanationNeeded
    default boolean mojangAssets() {
        return false;
    }
}
