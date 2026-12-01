package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PricesSpec;
import eu.nordtal.season.steward.backup.Schedules;
import eu.nordtal.season.steward.config.AlertsSpec;
import eu.nordtal.season.steward.config.ConnectionSpec;
import eu.nordtal.season.steward.config.StewardEnvironmentSpec;
import eu.nordtal.season.steward.config.StewardSettings;
import eu.nordtal.season.steward.config.StewardSpec;
import eu.nordtal.season.steward.config.WebEnvironmentSpec;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Proves that saved settings reach Steward's live holders without a restart. */
class StewardLiveReloadTest {

    @Test
    void savedSettingsReachStewardWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final Steward.Configs configs = configsOf(store);
        final Clock zoned = NetworkTime.dynamicClock(configs::currentZone);

        store.set(StewardSettings.SERVICE, "alerts", "disk-percent", 77);
        store.set(StewardSettings.SERVICE, "steward", "bunq.recent-payment-count", 25);
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");
        store.set(SettingStore.NETWORK, "language-and-time", "languages", List.of("en", "de", "nl"));
        store.set(
                SettingStore.NETWORK,
                "prices",
                "tiers",
                List.of(Map.of("days", 14, "price-cents", 350), Map.of("days", 60, "price-cents", 900)));

        try (Schedules schedules = new Schedules(
                null,
                configs.backup()::get,
                configs.handle()::get,
                Clock.systemUTC(),
                configs::currentZone,
                TestScheduler.SHARED)) {
            Steward.reReadOwn(configs, schedules, null);
        }

        assertEquals(77, configs.alerts().get().diskPercent());
        assertEquals(25, configs.handle().get().bunq().recentPaymentCount());
        assertEquals(ZoneId.of("UTC"), configs.currentZone());
        assertEquals(ZoneId.of("UTC"), zoned.getZone());
        assertEquals(List.of("en", "de", "nl"), configs.currentLanguages().tags());
        assertEquals(350, configs.currentTiers().byDays(14).orElseThrow().priceCents());
    }

    private static Steward.Configs configsOf(final MemorySettingStore store) throws SettingsException {
        final DatabaseSettings settings = store.settings(StewardSettings.SERVICE);
        final Setting<StewardSpec> handle = StewardSettings.steward(settings);
        final Setting<eu.nordtal.season.settings.network.BackupSpec> backup = settings.load(NetworkSettings.BACKUP);
        final Setting<AlertsSpec> alerts = StewardSettings.alerts(settings);
        final Setting<PricesSpec> prices = settings.load(NetworkSettings.PRICES);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final LanguageAndTimeSpec current = languageAndTime.get();
        return new Steward.Configs(
                handle,
                backup,
                StewardSettings.web(settings).get(),
                emptyWebEnv(),
                emptyStewardEnv(),
                endpoints(),
                alerts,
                prices,
                languageAndTime,
                new DatabaseSpec() {},
                settings,
                new AtomicReference<>(NetworkSettings.zone(current)),
                new AtomicReference<>(NetworkSettings.languages(current)),
                new AtomicReference<>(NetworkSettings.tiers(prices.get())));
    }

    private static WebEnvironmentSpec emptyWebEnv() {
        return new WebEnvironmentSpec() {
            @Override
            public DiscordSecrets discord() {
                return new DiscordSecrets() {};
            }

            @Override
            public GoogleDriveSecrets googleDrive() {
                return new GoogleDriveSecrets() {};
            }

            @Override
            public WebPushSecrets webPush() {
                return new WebPushSecrets() {};
            }
        };
    }

    private static StewardEnvironmentSpec emptyStewardEnv() {
        return new StewardEnvironmentSpec() {
            @Override
            public BunqSecrets bunq() {
                return new BunqSecrets() {};
            }

            @Override
            public AgentSecrets agent() {
                return new AgentSecrets() {};
            }
        };
    }

    private static ConnectionSpec endpoints() {
        return new ConnectionSpec() {
            @Override
            public String agentUrl() {
                return "http://steward-agent:8081";
            }

            @Override
            public String bunqUrl() {
                return "http://steward-bunq:8082";
            }
        };
    }
}
