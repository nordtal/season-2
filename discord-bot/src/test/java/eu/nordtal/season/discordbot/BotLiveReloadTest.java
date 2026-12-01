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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Proves that saved access, prices and language settings reach the Discord bot without a restart. */
class BotLiveReloadTest {

    @Test
    void savedSettingsReachDiscordBotWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings(BotSettings.SERVICE);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final AtomicReference<Languages> network =
                new AtomicReference<>(NetworkSettings.languages(languageAndTime.get()));
        final Setting<AccessSpec> accessSetting = BotSettings.access(settings, network::get);
        final Setting<PricesSpec> pricesSetting = settings.load(NetworkSettings.PRICES);

        store.set(BotSettings.SERVICE, "access", "channels.admin", "987654321");
        store.set(SettingStore.NETWORK, "prices", "tiers", List.of(Map.of("days", 21, "price-cents", 420)));
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");

        assertTrue(languageAndTime.reload());
        final Languages updatedLanguages = NetworkSettings.languages(languageAndTime.get());
        network.set(updatedLanguages);
        assertTrue(accessSetting.reload());
        final GuildLanguages guildLanguages = GuildLanguages.of(accessSetting.get(), updatedLanguages);
        assertTrue(pricesSetting.reload());
        final Tiers tiers = NetworkSettings.tiers(pricesSetting.get());

        assertEquals("987654321", accessSetting.get().channels().admin());
        assertEquals(420, tiers.byDays(21).orElseThrow().priceCents());
        assertEquals("UTC", languageAndTime.get().defaultTimeZone());
        assertEquals(2, guildLanguages.all().size());
    }
}
