package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.common.time.TestScheduler;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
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
        final DatabaseSettings settings = store.settings(StewardSettings.SERVICE);
        final Setting<StewardSpec> handle = StewardSettings.steward(settings);
        final Setting<AlertsSpec> alerts = StewardSettings.alerts(settings);
        final Setting<PricesSpec> prices = settings.load(NetworkSettings.PRICES);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final AtomicReference<ZoneId> zone = new AtomicReference<>(NetworkSettings.zone(languageAndTime.get()));
        final AtomicReference<Languages> languages =
                new AtomicReference<>(NetworkSettings.languages(languageAndTime.get()));
        final AtomicReference<Tiers> tiers = new AtomicReference<>(NetworkSettings.tiers(prices.get()));

        final Steward.Configs configs = new Steward.Configs(
                handle,
                StewardSettings.web(settings).get(),
                new WebEnvironmentSpec() {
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
                },
                new StewardEnvironmentSpec() {
                    @Override
                    public BunqSecrets bunq() {
                        return new BunqSecrets() {};
                    }

                    @Override
                    public AgentSecrets agent() {
                        return new AgentSecrets() {};
                    }
                },
                new ConnectionSpec() {
                    @Override
                    public String agentUrl() {
                        return "http://steward-agent:8081";
                    }

                    @Override
                    public String bunqUrl() {
                        return "http://steward-bunq:8082";
                    }
                },
                alerts,
                prices,
                languageAndTime,
                new DatabaseSpec() {},
                settings,
                zone,
                languages,
                tiers);

        store.set(StewardSettings.SERVICE, "alerts", "disk-percent", 77);
        store.set(StewardSettings.SERVICE, "steward", "bunq.recent-payment-count", 25);
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");
        store.set(
                SettingStore.NETWORK,
                "prices",
                "tiers",
                List.of(Map.of("days", 14, "price-cents", 350), Map.of("days", 60, "price-cents", 900)));

        try (Schedules schedules =
                new Schedules(null, handle::get, Clock.systemUTC(), zone::get, TestScheduler.SHARED)) {
            Steward.reReadOwn(configs, schedules, null);
        }

        assertEquals(77, alerts.get().diskPercent());
        assertEquals(25, handle.get().bunq().recentPaymentCount());
        assertEquals(ZoneId.of("UTC"), zone.get());
        assertEquals(350, tiers.get().byDays(14).orElseThrow().priceCents());
    }
}
