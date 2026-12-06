package eu.nordtal.season.smp.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.ComposeFile;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The world that {@code compose.yml} tells Paper to generate is the world this plugin looks for.
 *
 * A mismatch leaves the datapacks unloaded and the season world vanilla for good.
 */
class ComposeWorldTest {

    @Test
    void composeGeneratesTheWorldTheSpecNames() throws Exception {
        final String composed = ComposeFile.get().service("smp").defaultedEnvironment("LEVEL_NAME");
        final String named = new MemorySettingStore()
                .checked("smp", Group.of("worlds", WorldsSpec.class), Map.of())
                .worldNordtal();

        assertEquals(
                named,
                composed,
                "compose.yml starts the SMP on level-name '" + composed + "' while the worlds group's"
                        + " world-nordtal defaults to '" + named + "'. Paper would generate one"
                        + " world, put the datapacks in it, and the plugin would look for another.");
    }

    @Test
    void composePinsTheCoreWorldsToTheSpecsDefaultsAndSharesThemWithSteward() throws Exception {
        final ComposeFile.Service smp = ComposeFile.get().service("smp");
        final ComposeFile.Service steward = ComposeFile.get().service("steward");
        final WorldsSpec defaults =
                new MemorySettingStore().checked("smp", Group.of("worlds", WorldsSpec.class), Map.of());

        assertEquals(
                smp.defaultedEnvironment("LEVEL_NAME"), smp.defaultedEnvironment("NORDTAL_SMP_WORLDS_WORLD_NORDTAL"));
        assertEquals(defaults.worldNether(), smp.defaultedEnvironment("NORDTAL_SMP_WORLDS_WORLD_NETHER"));
        assertEquals(defaults.worldEnd(), smp.defaultedEnvironment("NORDTAL_SMP_WORLDS_WORLD_END"));
        for (final String variable : List.of(
                "NORDTAL_SMP_WORLDS_WORLD_NORDTAL",
                "NORDTAL_SMP_WORLDS_WORLD_NETHER",
                "NORDTAL_SMP_WORLDS_WORLD_END")) {
            assertEquals(
                    smp.environment().get(variable),
                    steward.environment().get(variable),
                    "smp and steward must share " + variable + " through x-smp-worlds");
        }
    }
}
