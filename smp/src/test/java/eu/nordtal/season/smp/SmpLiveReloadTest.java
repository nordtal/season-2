package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.displaytags.config.spec.NameTagConfigurationSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.SoundsSpec;
import org.junit.jupiter.api.Test;

/** Proves that saved network sounds and nametag settings reach SMP without a restart. */
class SmpLiveReloadTest {

    @Test
    void savedSettingsReachSmpWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("smp");
        final Setting<SoundsSpec> sounds = settings.load(NetworkSettings.SOUNDS);
        final Setting<NameTagConfigurationSpec> nametags = settings.load(
                Group.of("nametags", NameTagConfigurationSpec.class).whileRunning());

        store.set(SettingStore.NETWORK, "sounds", "small-success.volume", 0.5);
        store.set("smp", "nametags", "visibility-distance", 24);

        assertTrue(sounds.reload());
        assertTrue(nametags.reload());
        assertEquals(0.5, sounds.get().smallSuccess().volume());
        assertEquals(24, nametags.get().visibilityDistance());
    }
}
