package eu.nordtal.season.stewardagent.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import org.junit.jupiter.api.Test;

/** Proves that a saved runs setting reaches steward-agent without a restart. */
class AgentLiveReloadTest {

    @Test
    void savedRunsSettingReachesStewardAgentWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Setting<RunSpec> runs = AgentSettings.runs(store.settings(AgentSettings.SERVICE));

        store.set(AgentSettings.SERVICE, "runs", "backup.patience-minutes", 45);

        assertTrue(runs.reload());
        assertEquals(45, runs.get().backup().patienceMinutes());
    }
}
