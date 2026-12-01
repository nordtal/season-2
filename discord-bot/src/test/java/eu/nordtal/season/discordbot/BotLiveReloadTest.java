package eu.nordtal.season.discordbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.discordbot.config.AccessSpec;
import eu.nordtal.season.discordbot.config.BotSettings;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PricesSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Proves that saved access, prices and language settings flow through {@link AccessBot#reloadCore} without restart. */
class BotLiveReloadTest {

    @Test
    void savedSettingsFlowThroughAccessBotReloadWiringWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings(BotSettings.SERVICE);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final AccessBot.Live<Languages> network =
                new AccessBot.Live<>(NetworkSettings.languages(languageAndTime.get()));
        final Setting<AccessSpec> accessSetting = BotSettings.access(settings, network::get);
        final AccessBot.Live<GuildLanguages> languages =
                new AccessBot.Live<>(GuildLanguages.of(accessSetting.get(), network.get()));
        final Setting<PricesSpec> pricesSetting = settings.load(NetworkSettings.PRICES);
        final AccessBot.Live<Tiers> tiers = new AccessBot.Live<>(NetworkSettings.tiers(pricesSetting.get()));

        store.set(BotSettings.SERVICE, "access", "channels.admin", "987654321");
        store.set(SettingStore.NETWORK, "prices", "tiers", List.of(Map.of("days", 21, "price-cents", 420)));
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");

        final boolean changed =
                AccessBot.reloadCore(languageAndTime, network, accessSetting, languages, pricesSetting, tiers);

        assertTrue(changed);
        assertEquals("987654321", accessSetting.get().channels().admin());
        assertEquals(420, tiers.get().byDays(21).orElseThrow().priceCents());
        assertEquals("UTC", languageAndTime.get().defaultTimeZone());
        assertEquals(2, languages.get().all().size());
    }
}
