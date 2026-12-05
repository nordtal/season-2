package eu.nordtal.season.limbo.config;

import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code config} group of limbo. */
@ConfigSpec
public interface LimboSpec {

    /** The name of the empty world that limbo creates on start. */
    @Order(1)
    @Name("World name")
    @Key("world-name")
    @Required
    @NoExplanationNeeded
    default String worldName() {
        return "limbo";
    }

    /** The Y coordinate of the spawn. */
    @Order(2)
    @Name("Spawn Y coordinate")
    @Key("spawn-y")
    @Between(least = -60, most = 300)
    @NoExplanationNeeded
    default int spawnY() {
        return 64;
    }

    /** The seconds between two sends of the title. */
    @Order(3)
    @Name("Title refresh interval")
    @Key("title-refresh-seconds")
    @Explain("If this interval is too long, the screen goes black between title refreshes.")
    @Positive
    default int titleRefreshSeconds() {
        return 4;
    }

    /** Gives every player the blindness effect. */
    @Order(4)
    @Name("Apply blindness")
    @Key("blindness")
    @Explain("Keep this on in production. Turning it off is for development.")
    default boolean blindness() {
        return true;
    }
}
