package eu.nordtal.season.limbo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.NetworkTime;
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
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Proves that saved unified network colours and language/time settings reach Limbo without a restart. */
class LimboLiveReloadTest {

    @Test
    void savedNetworkColoursAndTimeZoneReachLimboWithoutARestart() throws Exception {
        final MemorySettingStore store = new MemorySettingStore();
        final DatabaseSettings settings = store.settings("limbo");
        final Setting<ColoursSpec> coloursSetting = settings.load(Colours.GROUP);
        final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
        final Clock clock = NetworkTime.dynamicClock(() -> NetworkSettings.zone(languageAndTime.get()));

        store.set(SettingStore.NETWORK, "colours", "warn", "#ffaa00");
        store.set(SettingStore.NETWORK, "language-and-time", "default-time-zone", "UTC");
        store.set(SettingStore.NETWORK, "language-and-time", "languages", List.of("en", "de", "fr"));

        assertTrue(coloursSetting.reload());
        assertTrue(languageAndTime.reload());
        final ToneColours colours = ToneColours.parse(Colours.declared(coloursSetting.get()), warning -> {});

        assertEquals("#FFAA00", colours.hex(Tone.WARN));
        assertEquals(ZoneId.of("UTC"), clock.getZone());
        assertEquals(
                List.of("en", "de", "fr"),
                NetworkSettings.languages(languageAndTime.get()).tags());
    }
}
