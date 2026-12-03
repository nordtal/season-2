package eu.nordtal.season.proxy;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.messagerendering.ToneColours;
import eu.nordtal.season.proxy.config.PackSpec;
import eu.nordtal.season.proxy.pack.PackKind;
import eu.nordtal.season.proxy.pack.PackStation;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.ColoursSpec;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PlayersSpec;
import eu.nordtal.season.settings.network.PrestigeSpec;
import eu.nordtal.season.settings.network.SeasonSpec;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.slf4j.Logger;

/** Reloads the proxy's live setting groups and logs resource pack changes. */
final class ProxySettingsReload {

    private ProxySettingsReload() {}

    static void reloadAll(
            final Logger logger,
            final Setting<PackSpec> pack,
            final AtomicReference<Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack>> publishedPacks,
            final PackStation packs,
            final Setting<ColoursSpec> coloursSetting,
            final AtomicReference<ToneColours> colours,
            final Setting<LanguageAndTimeSpec> languageAndTime,
            final Consumer<Languages> onLanguages,
            final Setting<PlayersSpec> players,
            final Setting<PrestigeSpec> prestigeSetting,
            final Consumer<eu.nordtal.season.database.access.Prestige> onPrestige,
            final Setting<SeasonSpec> season,
            final Setting<?> queue) {
        if (reload(logger, "resource pack setting", pack)) {
            logPack(
                    logger,
                    pack.get(),
                    Objects.requireNonNullElse(publishedPacks.get(), Map.of()),
                    "resource pack changed");
            final var _ = packs.packChanged();
        }
        if (reload(logger, "network colours", coloursSetting)) {
            colours.set(ToneColours.parse(Colours.declared(coloursSetting.get()), logger::warn));
        }
        if (reload(logger, "language and time", languageAndTime)) {
            onLanguages.accept(NetworkSettings.languages(languageAndTime.get()));
        }
        reload(logger, "network setting", players);
        if (reload(logger, "prestige tiers", prestigeSetting)) {
            onPrestige.accept(NetworkSettings.prestige(prestigeSetting.get()));
        }
        reload(logger, "season setting", season);
        reload(logger, "queue interval", queue);
    }

    static boolean reload(final Logger logger, final String label, final Setting<?> setting) {
        try {
            return setting.reload();
        } catch (final SettingsException refused) {
            logger.warn("{} refused, running value kept: cause={}", label, refused.getMessage());
            return false;
        }
    }

    static void logPack(
            final Logger logger,
            final PackSpec pack,
            final Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> published,
            final String event) {
        if (pack.enabled()) {
            logger.info(
                    "{}: sha1={} map_sha1={} force={}",
                    event,
                    PackKind.LANGUAGE.sha1(published),
                    PackKind.MAP.sha1(published),
                    pack.force());
        } else {
            logger.warn("resource pack disabled");
        }
    }
}
