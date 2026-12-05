package eu.nordtal.season.smp.config;

import eu.nordtal.season.settings.Position;
import eu.nordtal.season.settings.rule.Entries;
import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.List;

/**
 * The {@code duels} group holds the negotiation area, the one arena, the fighters' positions and the kits.
 * A running duel keeps the arena and kit it started with.
 */
@ConfigSpec
public interface DuelsSpec {

    @Order(21)
    @Name("Negotiation area")
    @Key("negotiation-area")
    @Help("Other players cannot enter while the fighters choose a kit or duel.")
    default List<DuelAreaSpec> negotiationArea() {
        return DefaultSmp.DUEL_NEGOTIATION_AREA;
    }

    @Order(22)
    @Name("Arena")
    @Key("arena")
    @Explain(
            "The arena is saved before each duel and restored after it. Fighters can place and break blocks inside it.")
    default List<DuelAreaSpec> arena() {
        return DefaultSmp.DUEL_ARENA;
    }

    @Order(23)
    @Name("First fighter's start")
    @Key("fighter-start-first")
    @Position(Position.Shape.SPOT)
    @NoExplanationNeeded
    default SpotSpec fighterStartFirst() {
        return DefaultSmp.DUEL_START_FIRST;
    }

    @Order(24)
    @Name("Second fighter's start")
    @Key("fighter-start-second")
    @Position(Position.Shape.SPOT)
    @NoExplanationNeeded
    default SpotSpec fighterStartSecond() {
        return DefaultSmp.DUEL_START_SECOND;
    }

    @Order(25)
    @Name("Exit")
    @Key("exit")
    @Position(Position.Shape.SPOT)
    @Explain("Both fighters return here after the duel. Set the exit beside the negotiation area, not on it.")
    default SpotSpec exit() {
        return DefaultSmp.DUEL_EXIT;
    }

    /** The kit dialog has four tiles. */
    @Order(38)
    @Name("Duel kits")
    @Key("duel-kits")
    @Required
    @Entries(most = 4)
    @Explain("One to four kits: the kit dialog shows a tile for each.")
    default List<DuelKitSpec> duelKits() {
        return DefaultSmp.DUEL_KITS;
    }
}
