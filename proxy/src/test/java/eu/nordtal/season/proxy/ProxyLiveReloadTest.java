package eu.nordtal.season.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.access.Prestige;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.messagerendering.ToneColours;
import eu.nordtal.season.messages.Tone;
import eu.nordtal.season.proxy.config.PackSpec;
import eu.nordtal.season.proxy.config.QueueSpec;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.ColoursSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PlayersSpec;
import eu.nordtal.season.settings.network.PrestigeSpec;
import eu.nordtal.season.settings.network.SeasonSpec;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Proves that saved network settings flow through {@link ProxySettingsReload#reloadAll} without a restart. */
class ProxyLiveReloadTest {

    @Test
    void savedNetworkSettingsFlowThroughProxyReloadWiringWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("proxy");
        final Setting<PackSpec> pack =
                settings.load(Group.of("pack", PackSpec.class).whileRunning());
        final Setting<ColoursSpec> coloursSetting = settings.load(Colours.GROUP);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final Setting<PlayersSpec> players = settings.load(NetworkSettings.PLAYERS);
        final Setting<PrestigeSpec> prestigeSetting = settings.load(NetworkSettings.PRESTIGE);
        final Setting<SeasonSpec> season = settings.load(NetworkSettings.SEASON);
        final Setting<QueueSpec> queue =
                settings.load(Group.of("queue", QueueSpec.class).whileRunning());

        final AtomicReference<ToneColours> colours =
                new AtomicReference<>(ToneColours.parse(Colours.declared(coloursSetting.get()), warning -> {}));
        final AtomicReference<Languages> languages =
                new AtomicReference<>(NetworkSettings.languages(languageAndTime.get()));
        final AtomicReference<Prestige> prestige =
                new AtomicReference<>(NetworkSettings.prestige(prestigeSetting.get()));

        store.set(SettingStore.NETWORK, "colours", "good", "#12ab34");
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");
        store.set(SettingStore.NETWORK, "language-and-time", "languages", List.of("en", "de", "nl"));
        store.set(SettingStore.NETWORK, "players", "max-players", 150);

        ProxySettingsReload.reloadAll(
                LoggerFactory.getLogger(ProxyLiveReloadTest.class),
                pack,
                new AtomicReference<>(Map.of()),
                null,
                coloursSetting,
                colours,
                languageAndTime,
                languages::set,
                players,
                prestigeSetting,
                prestige::set,
                season,
                queue);

        assertEquals("#12AB34", colours.get().hex(Tone.GOOD));
        assertEquals("UTC", languageAndTime.get().defaultTimeZone());
        assertEquals(List.of("en", "de", "nl"), languages.get().tags());
        assertEquals(150, players.get().maxPlayers());
    }
}
