package eu.nordtal.season.stewardagent.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.BackupSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import org.junit.jupiter.api.Test;

/** Tests what the runs and backup groups refuse and start with. A refused change keeps the values in use. */
class AgentSettingsTest {

    private final MemorySettingStore store = new MemorySettingStore();

    private Setting<RunSpec> runs() throws SettingsException {
        return AgentSettings.runs(store.settings(AgentSettings.SERVICE));
    }

    private Setting<BackupSpec> backup() throws SettingsException {
        return store.settings(AgentSettings.SERVICE).load(NetworkSettings.BACKUP);
    }

    @Test
    void theReleaseRepositoryIsAbsentFromThePublishedSettings() throws Exception {
        store.set(AgentSettings.SERVICE, "runs", "season-repo", "old/repository");

        runs();

        final String schema =
                store.group(AgentSettings.SERVICE, "runs").orElseThrow().schema();
        assertFalse(schema.contains("\"season-repo\""), schema);
        assertThrows(
                IllegalArgumentException.class,
                () -> AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT.reading(key -> null)));
        assertThrows(
                IllegalArgumentException.class,
                () -> AgentSettings.seasonRepository(
                        AgentSettings.ENVIRONMENT.reading(key -> "https://evil.example/x")));
        assertEquals(
                "deployment/season",
                AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT.reading(
                        key -> key.equals("NORDTAL_STEWARD_AGENT_SEASON_REPO") ? "deployment/season" : null)));
    }

    @Test
    void aBackupWaitsHalfAnHourForTheServersByDefault() throws Exception {
        // A run ending FAILED raises an alert, so a half-hour outage is not silent.
        assertEquals(30, backup().get().patienceMinutes());
    }

    @Test
    void aRefusedChangeKeepsTheValuesInUseAndSaysWhyOnTheGroup() throws Exception {
        final Setting<RunSpec> runs = runs();
        store.set(AgentSettings.SERVICE, "runs", "http-timeout-seconds", 0);

        assertThrows(SettingsException.class, runs::reload);

        assertEquals(30, runs.get().httpTimeoutSeconds());
        assertTrue(store.group(AgentSettings.SERVICE, "runs").orElseThrow().problem() != null);
    }

    @Test
    void aDiskBudgetOfNothingIsRefusedRatherThanDeletingEveryArchive() throws Exception {
        final Setting<BackupSpec> backup = backup();
        store.set(SettingStore.NETWORK, "backup", "budget-percent", 0);

        assertThrows(SettingsException.class, backup::reload);

        assertEquals(30, backup.get().budgetPercent());
        assertEquals(10, backup.get().keepFreePercent());
    }

    @Test
    void aSlugWhereAModrinthIdBelongsIsRefused() {
        final SettingsException refused = assertThrows(
                SettingsException.class,
                () -> AgentSettings.environment(AgentSettings.ENVIRONMENT.reading(
                        key -> key.equals("NORDTAL_STEWARD_AGENT_PACKETEVENTS_PROJECT") ? "packetevents" : null)));

        final String message = String.valueOf(refused.getMessage()) + refused.getCause();
        assertTrue(message.contains("Modrinth project id"), message);
    }
}
