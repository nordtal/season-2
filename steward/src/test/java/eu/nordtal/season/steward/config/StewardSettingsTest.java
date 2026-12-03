package eu.nordtal.season.steward.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tests what the steward group refuses and what it starts with. A refused change keeps the values in use. */
class StewardSettingsTest {

    private final MemorySettingStore store = new MemorySettingStore();

    private Setting<StewardSpec> steward() throws SettingsException {
        return StewardSettings.steward(store.settings(StewardSettings.SERVICE));
    }

    @Test
    void serviceUrlsAreAbsentFromThePublishedSettings() throws Exception {
        store.set(StewardSettings.SERVICE, "steward", "agent.url", "http://old-agent")
                .set(StewardSettings.SERVICE, "steward", "bunq.url", "http://old-bank");

        steward();

        final String schema =
                store.group(StewardSettings.SERVICE, "steward").orElseThrow().schema();
        assertFalse(schema.contains("\"url\""), schema);

        assertThrows(
                SettingsException.class,
                () -> StewardSettings.connections(StewardSettings.ENVIRONMENT.reading(key -> null)));
        assertThrows(
                SettingsException.class,
                () -> StewardSettings.connections(StewardSettings.ENVIRONMENT.reading(
                        Map.of("NORDTAL_STEWARD_AGENT_URL", "http://deployment-agent:8081")::get)));

        final ConnectionSpec endpoints = StewardSettings.connections(StewardSettings.ENVIRONMENT.reading(Map.of(
                "NORDTAL_STEWARD_AGENT_URL", "http://deployment-agent:8081",
                "NORDTAL_STEWARD_BUNQ_URL", "http://deployment-bank:8082")::get));
        assertEquals("http://deployment-agent:8081", endpoints.agentUrl());
        assertEquals("http://deployment-bank:8082", endpoints.bunqUrl());
    }

    @Test
    void noBankTokenIsAValidDeployment() throws Exception {
        final StewardSpec.BunqSpec bunq = steward().get().bunq();
        final StewardEnvironmentSpec environment =
                StewardSettings.stewardEnvironment(StewardSettings.ENVIRONMENT.reading(key -> null));

        // An empty value is the default and loads, so a season without a bank account starts.
        assertEquals("", environment.bunq().token());
        assertEquals(30, bunq.pollIntervalSeconds());
        assertEquals(50, bunq.recentPaymentCount());
    }

    @Test
    void aCompleteBunqBlockLoadsWithItsTokenFromTheEnvironment() throws Exception {
        store.set(StewardSettings.SERVICE, "steward", "bunq.poll-interval-seconds", 45)
                .set(StewardSettings.SERVICE, "steward", "bunq.recent-payment-count", 10);

        final StewardSpec.BunqSpec bunq = StewardSettings.steward(store.settings(StewardSettings.SERVICE))
                .get()
                .bunq();
        final StewardEnvironmentSpec environment = StewardSettings.stewardEnvironment(
                StewardSettings.ENVIRONMENT.reading(Map.of("NORDTAL_STEWARD_BUNQ_TOKEN", "a-token")::get));

        assertEquals("a-token", environment.bunq().token());
        assertEquals(45, bunq.pollIntervalSeconds());
        assertEquals(10, bunq.recentPaymentCount());
    }
}
