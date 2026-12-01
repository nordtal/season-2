package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.displaytags.config.spec.NameTagConfigurationSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.SoundsSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Proves that saved settings reach SMP and that DisplayTags reloads on the main-thread executor. */
class SmpLiveReloadTest {

    @Test
    void savedNameTagsReloadDispatchesOntoPaperMainThreadWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("smp");
        final Setting<SoundsSpec> sounds = settings.load(NetworkSettings.SOUNDS);
        final Setting<NameTagConfigurationSpec> nametags = settings.load(
                Group.of("nametags", NameTagConfigurationSpec.class).whileRunning());

        store.set(SettingStore.NETWORK, "sounds", "small-success.volume", 0.5);
        store.set("smp", "nametags", "visibility-distance", 24);

        final List<String> problems = new ArrayList<>();
        final List<Runnable> mainThreadQueue = new ArrayList<>();
        final AtomicReference<NameTagConfigurationSpec> applied = new AtomicReference<>();

        assertTrue(sounds.reload());
        SmpSettingsReload.reloadNameTags(problems, nametags, mainThreadQueue::add, applied::set);

        assertTrue(problems.isEmpty());
        assertEquals(0.5, sounds.get().smallSuccess().volume());
        assertNull(applied.get(), "DisplayTags must not reload synchronously off the main thread");
        assertEquals(1, mainThreadQueue.size());

        mainThreadQueue.getFirst().run();
        assertEquals(24, applied.get().visibilityDistance());
    }
}
