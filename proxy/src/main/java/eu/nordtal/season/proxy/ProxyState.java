package eu.nordtal.season.proxy;

import com.zaxxer.hikari.HikariDataSource;
import eu.nordtal.season.database.access.AccessDirectory;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messagerendering.ToneColours;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.proxy.config.GateServersSpec;
import eu.nordtal.season.proxy.config.GateSpec;
import eu.nordtal.season.proxy.config.NetworkSpec;
import eu.nordtal.season.proxy.config.PackSpec;
import eu.nordtal.season.proxy.config.QueueSpec;
import eu.nordtal.season.proxy.gate.BackendHealth;
import eu.nordtal.season.proxy.gate.ExpiryWatch;
import eu.nordtal.season.proxy.gate.FallbackCache;
import eu.nordtal.season.proxy.gate.GateMessages;
import eu.nordtal.season.proxy.gate.LoginRoster;
import eu.nordtal.season.proxy.routing.SeasonRouting;
import eu.nordtal.season.proxy.season.SeasonWatch;
import eu.nordtal.season.proxy.update.Evacuation;
import eu.nordtal.season.proxy.update.Homecoming;
import eu.nordtal.season.proxy.update.ParkedSeats;
import eu.nordtal.season.proxy.update.ProxySwap;
import eu.nordtal.season.proxy.update.RestartWatch;
import eu.nordtal.season.proxy.update.SwapStore;
import eu.nordtal.season.settings.ColoursSpec;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.PlayersSpec;
import eu.nordtal.season.settings.network.PrestigeSpec;
import eu.nordtal.season.settings.network.SeasonSpec;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/** Holds the wiring records assembled while {@link ProxyPlugin} starts. */
final class ProxyState {

    private ProxyState() {}

    /** The settings groups and the pool. */
    record Loaded(
            HikariDataSource pool,
            DatabaseSpec database,
            GateSpec gate,
            GateServersSpec gateServers,
            Setting<PackSpec> pack,
            PublishedPackStore publishedPackStore,
            AtomicReference<Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack>> publishedPacks,
            NetworkSpec network,
            Messages messages,
            DatabaseSettings settings,
            Setting<ColoursSpec> coloursSetting,
            AtomicReference<ToneColours> colours,
            Setting<LanguageAndTimeSpec> languageAndTime,
            Setting<PlayersSpec> players,
            Setting<PrestigeSpec> prestigeSetting,
            Setting<SeasonSpec> season,
            Setting<QueueSpec> queue) {}

    /** The objects that several features use. */
    record Shared(
            Loaded loaded,
            AccessDirectory access,
            LoginRoster roster,
            MessageRenderer renderer,
            GateMessages gateMessages,
            FallbackCache fallback,
            NetworkServers servers,
            ProxyRole role,
            SeasonRouting routing,
            SeasonWatch seasonWatch,
            ParkedSeats parkedSeats,
            SwapStore swaps,
            @Nullable InetSocketAddress publicAddress,
            @Nullable InetSocketAddress standbyAddress,
            BackendHealth backendHealth,
            Homecoming homecoming,
            AtomicReference<PlayerRouter> routerRef) {}

    /** The two update tasks that the signal hub triggers. */
    record Updates(RestartWatch restartWatch, Evacuation evacuation) {}

    /** The two further checks that the signal hub triggers. */
    record Reads(ProxySwap swap, ExpiryWatch expiry) {}
}
