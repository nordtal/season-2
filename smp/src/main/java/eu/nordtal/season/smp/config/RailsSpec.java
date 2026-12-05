package eu.nordtal.season.smp.config;

import eu.nordtal.season.settings.Position;
import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.settings.rule.Entries;
import eu.nordtal.season.settings.rule.NotNegative;
import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.List;

/** The {@code rails} group holds how a minecart rides on the rail networks and which stations it is already at. */
@ConfigSpec
public interface RailsSpec {

    @Order(1)
    @Name("Minecart acceleration")
    @Key("acceleration")
    @Help("Also sets how quickly a minecart brakes for an upcoming stop.")
    @Positive
    default double acceleration() {
        return 6.0;
    }

    @Order(2)
    @Name("Top speed")
    @Key("top-speed")
    @Positive
    @NoExplanationNeeded
    default double topSpeed() {
        return 24.0;
    }

    @Order(3)
    @Name("Station menu exclusion distance")
    @Key("station-width")
    @Help("The ride menu omits a station within this distance along the track.")
    @NotNegative
    default int stationWidth() {
        return 3;
    }

    @Order(4)
    @Name("Junction switch distance")
    @Key("junction-switch")
    @Help("A minecart switches a junction that is set the wrong way at this distance before it reaches it.")
    @Between(least = 2, most = 16)
    default int junctionSwitch() {
        return 4;
    }

    @Order(5)
    @Name("Crawl speed at a junction")
    @Key("crawl-speed")
    @Between(least = 1, most = 10)
    @NoExplanationNeeded
    default double crawlSpeed() {
        return 3.0;
    }

    /** The spawn station stands at this block; without an entry there is none. */
    @Order(20)
    @Name("Spawn station")
    @Key("spawn-station")
    @Position(Position.Shape.BLOCK)
    @Entries(most = 1)
    @Explain("The block of the spawn station, which the plugin places and keeps there. Leave it empty for none.")
    default List<StationBlockSpec> spawnStation() {
        return List.of();
    }
}
