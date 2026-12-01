package eu.nordtal.season.proxy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.settings.DatabasePool;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.EnvironmentSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.SettingsException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every invalid value in the proxy's own settings is refused by name. */
class ProxySettingsTest {

    private final MemorySettingStore store = new MemorySettingStore();

    /** What an admin stored, taken by the next load. */
    private final Map<String, Object> values = new LinkedHashMap<>();

    // database, from the environment

    @Test
    void aFreshDirectoryGetsWorkingDefaults() throws Exception {
        final DatabaseSpec config = database();

        assertEquals("nordtal", config.username());
        assertEquals(5, config.maximumPoolSize());
        assertEquals(3, config.queryTimeoutSeconds());
    }

    @Test
    void aNonPostgresqlJdbcUrlIsRejected() throws Exception {
        values.put("NORDTAL_PROXY_DATABASE_JDBC_URL", "jdbc:mysql://localhost:3306/access");

        final SettingsException error = assertThrows(SettingsException.class, () -> database());
        assertTrue(error.getMessage().contains("jdbc-url"), error.getMessage());
    }

    @Test
    void aZeroQueryTimeoutIsRejected() throws Exception {
        values.put("NORDTAL_PROXY_DATABASE_QUERY_TIMEOUT_SECONDS", "0");

        final SettingsException error = assertThrows(SettingsException.class, () -> database());
        assertTrue(error.getMessage().contains("query-timeout-seconds"), error.getMessage());
    }

    // gate

    @Test
    void aFreshGateConfigGetsTheDocumentedDefaults() throws Exception {
        final GateSpec config = store.checked("proxy", Group.of("gate", GateSpec.class), values);

        assertEquals(10, config.linkCodeTtlMinutes());
        assertEquals(15, config.fallbackCacheWindowMinutes());
        assertEquals(5, config.expiryWarningLeadMinutes());
        assertEquals(
                300,
                config.playtimeFlushIntervalSeconds(),
                "five minutes is the decided flush interval - a proxy crash "
                        + "costing up to five minutes of playtime is the accepted trade");
        assertEquals("limbo", config.serverLimbo());
        assertEquals("hunger-games", config.serverHungerGames());
        assertEquals("smp", config.serverSmp());
    }

    @Test
    void theServerNamesDefaultToTheModuleDirectoryNames() throws Exception {
        // The defaults are the module directory names, the runtime identity of the three Paper plugins.
        final GateSpec config = store.checked("proxy", Group.of("gate", GateSpec.class), values);

        assertEquals("limbo", config.serverLimbo(), "MAINTENANCE routes here");
        assertEquals("hunger-games", config.serverHungerGames(), "Hunger Games routes here");
        assertEquals("smp", config.serverSmp(), "SMP routes here");
    }

    @Test
    void aBlankServerNameIsRejected() throws Exception {
        // A name that could never resolve to a registered server is a mistake; a velocity.toml mismatch is not.
        values.put("server-limbo", "");

        final SettingsException error = assertThrows(
                SettingsException.class, () -> store.checked("proxy", Group.of("gate", GateSpec.class), values));
        assertTrue(error.getMessage().contains("server-limbo"), error.getMessage());
    }

    @Test
    void aNegativeFallbackWindowIsRejected() throws Exception {
        values.put("fallback-cache-window-minutes", -1);

        final SettingsException error = assertThrows(
                SettingsException.class, () -> store.checked("proxy", Group.of("gate", GateSpec.class), values));
        assertTrue(error.getMessage().contains("fallback-cache-window-minutes"), error.getMessage());
    }

    @Test
    void aZeroLinkCodeTtlIsRejected() throws Exception {
        values.put("link-code-ttl-minutes", 0);

        final SettingsException error = assertThrows(
                SettingsException.class, () -> store.checked("proxy", Group.of("gate", GateSpec.class), values));
        assertTrue(error.getMessage().contains("link-code-ttl-minutes"), error.getMessage());
    }

    @Test
    void aNegativePlaytimeFlushIntervalIsRejected() throws Exception {
        values.put("playtime-flush-interval-seconds", -30);

        final SettingsException error = assertThrows(
                SettingsException.class, () -> store.checked("proxy", Group.of("gate", GateSpec.class), values));
        assertTrue(error.getMessage().contains("playtime-flush-interval-seconds"), error.getMessage());
    }

    // pack

    @Test
    void aFreshPackConfigGetsTheDocumentedDefaults() throws Exception {
        final PackSpec config = store.checked("proxy", Group.of("pack", PackSpec.class), values);

        assertTrue(config.enabled());
        assertTrue(config.force(), "the pack offer is forced");
        assertEquals(180, config.applyTimeoutSeconds());
    }

    @Test
    void aZeroApplyTimeoutIsRejectedEvenWhenThePackIsOff() throws Exception {
        values.put("enabled", false);
        values.put("force", true);
        values.put("apply-timeout-seconds", 0);

        final SettingsException error = assertThrows(
                SettingsException.class, () -> store.checked("proxy", Group.of("pack", PackSpec.class), values));
        assertTrue(error.getMessage().contains("apply-timeout-seconds"), error.getMessage());
    }

    // network

    @Test
    void aFreshNetworkGroupIsTheMainProxyWithoutATransferAddress() throws Exception {
        final NetworkSpec config =
                store.checked("proxy", Group.of("network", NetworkSpec.class).whileRunning(), values);

        assertFalse(config.standby());
        assertEquals("", config.publicAddress());
    }

    /** Takes the proxy's database settings from an environment holding what {@link #values} names. */
    private DatabaseSpec database() throws SettingsException {
        return EnvironmentSettings.of(
                        Environment.of("NORDTAL_PROXY").withMain("proxy").reading(name -> {
                            final Object value = values.get(name);
                            return value == null ? null : value.toString();
                        }))
                .load(Group.of("database", DatabaseSpec.class).checkedBy(DatabasePool::check))
                .get();
    }
}
