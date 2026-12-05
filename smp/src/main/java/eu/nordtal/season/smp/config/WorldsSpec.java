package eu.nordtal.season.smp.config;

import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.settings.rule.Unique;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.List;

/**
 * The {@code worlds} group names the worlds and the datapacks.
 * It applies at the next start, because a running server keeps the worlds and datapacks it loaded.
 */
@ConfigSpec
public interface WorldsSpec {

    @Order(1)
    @Name("Nordtal world")
    @Key("world-nordtal")
    @Required
    @NoExplanationNeeded
    default String worldNordtal() {
        return "nordtal";
    }

    @Order(3)
    @Name("Nether world")
    @Key("world-nether")
    @NoExplanationNeeded
    default String worldNether() {
        return "nordtal_nether";
    }

    @Order(4)
    @Name("End world")
    @Key("world-end")
    @NoExplanationNeeded
    default String worldEnd() {
        return "nordtal_the_end";
    }

    @Order(5)
    @Name("Extra worlds")
    @Key("extra-worlds")
    @Explain("At the next start, the server creates any missing world here from Nordtal's seed.")
    @Help("Players enter by command. Portals lead to the same destinations as Nordtal's.")
    @Unique
    default List<String> extraWorlds() {
        return List.of();
    }

    @Order(14)
    @Name("Required data packs")
    @Key("required-datapacks")
    @Explain("SMP cannot start if a required data pack is missing.")
    default List<String> requiredDatapacks() {
        return List.of("Incendium", "Nullscape", "nordtal");
    }
}
