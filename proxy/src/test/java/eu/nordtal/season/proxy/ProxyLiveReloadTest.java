package eu.nordtal.season.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.messagerendering.ToneColours;
import eu.nordtal.season.messages.Tone;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.ColoursSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import org.junit.jupiter.api.Test;

/** Proves that saved network colours and time settings reach the proxy without a restart. */
class ProxyLiveReloadTest {

    @Test
    void savedNetworkColoursAndLanguageReachProxyWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("proxy");
        final Setting<ColoursSpec> coloursSetting = settings.load(Colours.GROUP);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);

        store.set(SettingStore.NETWORK, "colours", "good", "#12ab34");
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");

        assertTrue(coloursSetting.reload());
        final ToneColours colours = ToneColours.parse(Colours.declared(coloursSetting.get()), warning -> {});
        assertTrue(languageAndTime.reload());

        assertEquals("#12AB34", colours.hex(Tone.GOOD));
        assertEquals("UTC", languageAndTime.get().defaultTimeZone());
    }
}
