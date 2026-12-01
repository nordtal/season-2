package eu.nordtal.season.limbo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.ColoursSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import org.junit.jupiter.api.Test;

/** Proves that saved unified network colours reach Limbo without a restart. */
class LimboLiveReloadTest {

    @Test
    void savedNetworkColoursReachLimboWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("limbo");
        final Setting<ColoursSpec> colours = settings.load(Colours.GROUP);

        store.set(SettingStore.NETWORK, "colours", "warn", "#ffaa00");

        assertTrue(colours.reload());
        assertEquals("#ffaa00", colours.get().warn());
    }
}
