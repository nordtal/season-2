package eu.nordtal.season.smp.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.settings.SettingsException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorldsCheckTest {

    @Test
    void acceptsTheDefaultsAndANewExtraWorld() {
        assertDoesNotThrow(() -> SmpSettings.checkWorlds(spec(Map.of())));
        assertDoesNotThrow(() -> SmpSettings.checkWorlds(spec(Map.of("extra-worlds", List.of("event_arena")))));
    }

    @Test
    void refusesAnExtraWorldNamedAsACoreWorld() {
        final SettingRefused refused = assertThrows(
                SettingRefused.class,
                () -> SmpSettings.checkWorlds(
                        spec(Map.of("world-nether", "hell", "extra-worlds", List.of("nordtal_nether", "hell")))));
        assertEquals("extra-worlds", refused.setting());
        assertEquals("hell", refused.value());
    }

    @Test
    void refusesANameMinecraftCannotHold() {
        for (final String name : List.of("Event Arena", " event", "event/arena", "..", "")) {
            final SettingRefused refused = assertThrows(
                    SettingRefused.class,
                    () -> SmpSettings.checkWorlds(spec(Map.of("extra-worlds", List.of(name)))),
                    name);
            assertEquals("extra-worlds", refused.setting(), name);
        }
    }

    @Test
    void refusesTwoCoreWorldsOfOneName() {
        final SettingRefused refused =
                assertThrows(SettingRefused.class, () -> SmpSettings.checkWorlds(spec(Map.of("world-end", "nordtal"))));
        assertEquals("world-end", refused.setting());
    }

    @Test
    void refusesADatapackNameWithUnusualWhitespaceOrControls() {
        for (final String pack : List.of(" Terralith", "Terralith\u00a0", "Terra\tlith", "Terra\u0085lith", "")) {
            assertThrows(
                    SettingRefused.class,
                    () -> SmpSettings.checkWorlds(spec(Map.of("required-datapacks", List.of(pack)))),
                    pack);
        }
        assertDoesNotThrow(() ->
                SmpSettings.checkWorlds(spec(Map.of("required-datapacks", List.of("Big Pack", "İstanbul", "Straße")))));
    }

    private static WorldsSpec spec(final Map<String, Object> values) throws SettingsException {
        return new MemorySettingStore().checked("smp", Group.of("worlds", WorldsSpec.class), values);
    }
}
