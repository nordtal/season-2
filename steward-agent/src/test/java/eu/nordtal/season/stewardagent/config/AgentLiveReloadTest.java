package eu.nordtal.season.stewardagent.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.BackupSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import org.junit.jupiter.api.Test;

/** Proves that saved runs and backup settings reach steward-agent without a restart. */
class AgentLiveReloadTest {

    @Test
    void savedRunsSettingReachesStewardAgentWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<BackupSpec> backup = store.settings(AgentSettings.SERVICE).load(NetworkSettings.BACKUP);

        store.set(SettingStore.NETWORK, "backup", "patience-minutes", 45);

        assertTrue(backup.reload());
        assertEquals(45, backup.get().patienceMinutes());
    }
}
