package eu.nordtal.season.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.time.ProcessScheduler;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.sse.SseClient;
import io.javalin.http.staticfiles.Location;
import io.javalin.json.JavalinGson;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Serves the map frontend, shaded terrain tiles, world state, SSE updates and Discord gate. */
public final class MapServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MapServer.class);

    private static final Gson GSON = new GsonBuilder().create();
    static final List<Channel> WORLD_CHANNELS =
            List.of(Channel.SMP, Channel.NPC, Channel.SETTINGS, Channel.MESSAGES, Channel.IDENTITY);
    private static final Duration SSE_KEEPALIVE = Duration.ofSeconds(15);
    private static final int SIGNAL_SOCKET_TIMEOUT_SECONDS = 75;

    private final MapConfig config;
    private final WorldStateSource stateReader;
    private final InstantSource clock;
    private final MapAuthGate authGate;
    private final ProcessScheduler scheduler;
    private final Executor refreshLane;
    private final TerrainService terrainService;
    private final NpcHeadService npcHeadService;
    private final GameIconService gameIconService;
    private final HeadProxy headProxy;
    private final Map<SseClient, ClientEntry> clients = new ConcurrentHashMap<>();
    private final AtomicReference<@Nullable CachedState> cachedState = new AtomicReference<>();
    private final AtomicBoolean worldRefreshQueued = new AtomicBoolean();
    private final AtomicBoolean playersRefreshQueued = new AtomicBoolean();
    private final AtomicBoolean gameDataDirty = new AtomicBoolean(true);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object refreshLock = new Object();

    private @Nullable Javalin app;
    private @Nullable SignalHub signalHub;
    private Scheduler.@Nullable Task keepaliveTask;
    private Scheduler.@Nullable Task playerExpiryTask;

    public MapServer(
            final MapConfig config,
            final @Nullable DataSource dataSource,
            final Predicate<DiscordId> isAdmin,
            final InstantSource clock) {
        this(config, new MapStateReader(dataSource, config.overworld(), config.demoOverlay(), clock), isAdmin, clock);
    }

    MapServer(
            final MapConfig config,
            final WorldStateSource stateReader,
            final Predicate<DiscordId> isAdmin,
            final InstantSource clock) {
        this.config = Objects.requireNonNull(config, "config");
        this.stateReader = Objects.requireNonNull(stateReader, "stateReader");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.authGate = new MapAuthGate(config, isAdmin, clock);
        this.scheduler = new ProcessScheduler("map", error -> log.warn("map task failed", error));
        this.refreshLane = scheduler.serial();
        this.terrainService = new TerrainService(
                config.tilesDir(),
                config.tileCacheDir(),
                config.overworld(),
                authGate::allowsData,
                scheduler,
                this::scheduleWorldRefresh);
        this.npcHeadService =
                new NpcHeadService(authGate::allowsData, this::allowedNpcSkins, stateReader::readNpcSkinPng);
        this.gameIconService = new GameIconService(authGate::allowsData, stateReader::readGameIcons);
        this.headProxy = new HeadProxy(clock, authGate::allowsData, this::allowedPlayerUuids);
        this.authGate.onSessionRevoked(this::closeUnauthorizedClients);
    }

    /** Starts the Javalin HTTP server, initial world read and PostgreSQL signal hub. */
    public Javalin start() {
        if (config.demoOverlay() != null) {
            log.warn("MAP_DEMO_OVERLAY is active, serving review overlay data: path={}", config.demoOverlay());
        }
        refreshNow();
        final Javalin created = Javalin.create(this::configure);
        app = created.start(config.host(), config.port());
        keepaliveTask = scheduler.every(SSE_KEEPALIVE, SSE_KEEPALIVE, this::sendKeepalives);
        startSignalHub();
        log.info(
                "map listening: host={} port={} world={} tiles={} gate={}",
                config.host(),
                app.port(),
                config.overworld(),
                config.tilesDir(),
                config.prelaunchGate());
        return app;
    }

    private void configure(final JavalinConfig cfg) {
        cfg.jsonMapper(new JavalinGson(GSON, true));
        cfg.startup.showJavalinBanner = false;
        configureStaticFiles(cfg);

        cfg.routes.get("/api/health", ctx -> {
            ctx.header("Cache-Control", "no-store");
            ctx.json(new Health("ok"));
        });
        authGate.register(cfg);
        cfg.routes.get("/api/map/world", this::world);
        cfg.routes.before("/api/map/live", this::gateLive);
        cfg.routes.sse("/api/map/live", this::live);
        terrainService.register(cfg);
        npcHeadService.register(cfg);
        gameIconService.register(cfg);
        headProxy.register(cfg);
        cfg.routes.after(MapServer::applyStaticCacheHeaders);
    }

    private void configureStaticFiles(final JavalinConfig cfg) {
        final @Nullable Path externalDist = config.frontendDistDir();
        if (externalDist != null && Files.isDirectory(externalDist)) {
            cfg.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory = externalDist.toAbsolutePath().toString();
                staticFiles.location = Location.EXTERNAL;
            });
        } else if (MapServer.class.getResource("/web/index.html") != null) {
            cfg.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory = "/web";
                staticFiles.location = Location.CLASSPATH;
            });
        }
    }

    private static void applyStaticCacheHeaders(final Context ctx) {
        final String path = ctx.path();
        if (path.startsWith("/api/") || path.startsWith("/auth/") || path.equals("/api") || path.equals("/auth")) {
            if (ctx.statusCode() >= 400 && ctx.res().getHeader("Cache-Control") == null) {
                ctx.header("Cache-Control", "no-store");
            }
            return;
        }
        if (ctx.statusCode() == 200) {
            ctx.header("Cache-Control", path.startsWith("/assets/") ? "max-age=31536000, immutable" : "no-cache");
        } else if (ctx.statusCode() >= 400) {
            ctx.header("Cache-Control", "no-store");
        }
    }

    private void startSignalHub() {
        if (config.databaseUrl().isBlank()) {
            return;
        }
        final SignalHub hub = SignalHub.open(
                config.databaseUrl(),
                config.databaseUser(),
                config.databasePassword(),
                SIGNAL_SOCKET_TIMEOUT_SECONDS,
                "map-signals",
                log);
        bindSignals(hub);
        hub.start();
        signalHub = hub;
    }

    /** Binds PostgreSQL signal channels to their targeted refresh lanes on {@code hub}. */
    void bindSignals(final SignalHub hub) {
        hub.on(Channel.GAME_DATA, "map game data refresh", this::scheduleGameDataRefresh);
        for (final Channel channel : WORLD_CHANNELS) {
            hub.on(channel, "map world refresh (" + channel.name() + ")", this::scheduleWorldRefresh);
        }
        hub.on(Channel.IDENTITY, "map player identity refresh", this::schedulePlayersRefresh);
        hub.on(Channel.PLAYER_POSITION, "map players refresh", this::schedulePlayersRefresh);
    }

    private void world(final Context ctx) {
        if (!authGate.allowsData(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", "no-store");
            return;
        }
        final @Nullable CachedState state = cachedState.get();
        ctx.header("Cache-Control", "no-store");
        if (state == null) {
            ctx.status(503);
            return;
        }
        ctx.contentType("application/json; charset=utf-8");
        ctx.result(state.worldJson());
    }

    private void gateLive(final Context ctx) {
        if (!authGate.allowsData(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", "no-store");
            ctx.skipRemainingHandlers();
        }
    }

    private void live(final SseClient client) {
        final String sessionToken = Objects.requireNonNullElse(client.ctx().cookie(MapAuthGate.SESSION_COOKIE), "");
        final boolean allowed;
        try {
            allowed = authGate.allowsSessionToken(sessionToken);
        } catch (final RuntimeException error) {
            log.warn("sse initial admin check failed, closing stream: {}", error.getMessage());
            closeQuietly(client);
            return;
        }
        if (!allowed) {
            closeQuietly(client);
            return;
        }
        client.keepAlive();
        final ClientEntry entry = new ClientEntry(sessionToken);
        synchronized (entry) {
            clients.put(client, entry);
            client.onClose(() -> clients.remove(client));
            final @Nullable CachedState state = cachedState.get();
            if (state != null) {
                try {
                    client.sendEvent("world", state.worldJson());
                    client.sendEvent("players", state.playersJson());
                    entry.lastSent = state;
                } catch (final RuntimeException error) {
                    log.debug("sse client removed after initial write error: {}", error.getMessage());
                    clients.remove(client);
                }
            }
        }
    }

    private void scheduleGameDataRefresh() {
        gameDataDirty.set(true);
        scheduleWorldRefresh();
    }

    private void scheduleWorldRefresh() {
        if (worldRefreshQueued.compareAndSet(false, true)) {
            refreshLane.execute(() -> {
                worldRefreshQueued.set(false);
                refreshWorldNow();
            });
        }
    }

    private void schedulePlayersRefresh() {
        if (playersRefreshQueued.compareAndSet(false, true)) {
            refreshLane.execute(() -> {
                playersRefreshQueued.set(false);
                refreshPlayersNow();
            });
        }
    }

    private void schedulePlayerExpiry() {
        refreshLane.execute(this::expireStalePlayersNow);
    }

    /** Reads fresh world and player state, preserving the last good state on error and notifying SSE clients. */
    void refreshNow() {
        final @Nullable CachedState previous;
        final CachedState updated;
        synchronized (refreshLock) {
            previous = cachedState.get();
            try {
                refreshGameDataIfDirty();
                updated = readFreshState();
            } catch (final RuntimeException error) {
                logRefreshFailure(previous, error);
                return;
            }
            cachedState.set(updated);
            scheduleNextPlayerExpiry(updated.timedPlayers());
        }
        notifyIfChanged(previous, updated);
    }

    /** Reads only world state (plus game data when dirty), preserving cached players on success or error. */
    void refreshWorldNow() {
        final @Nullable CachedState previous;
        final CachedState updated;
        synchronized (refreshLock) {
            previous = cachedState.get();
            try {
                refreshGameDataIfDirty();
                final MapModel.WorldDocument world = stateReader.readWorld(terrainService);
                final List<WorldStateSource.TimedPlayer> existing =
                        previous == null ? List.of() : previous.timedPlayers();
                final List<MapModel.LivePlayer> players = previous == null ? List.of() : previous.players();
                final String playersJson = previous == null ? "[]" : previous.playersJson();
                final Set<UUID> playerUuids = previous == null ? Set.of() : previous.playerUuids();
                updated = new CachedState(
                        world,
                        GSON.toJson(world),
                        existing,
                        players,
                        playersJson,
                        extractSkinUuids(world.npcs()),
                        playerUuids);
            } catch (final RuntimeException error) {
                logRefreshFailure(previous, error);
                return;
            }
            cachedState.set(updated);
        }
        notifyIfChanged(previous, updated);
    }

    /** Reads only live players without calling {@code readWorld}, preserving the cached world document. */
    void refreshPlayersNow() {
        final @Nullable CachedState previous;
        final CachedState updated;
        synchronized (refreshLock) {
            previous = cachedState.get();
            if (previous == null) {
                refreshNow();
                return;
            }
            final List<WorldStateSource.TimedPlayer> timedPlayers;
            try {
                timedPlayers = stateReader.readPlayers();
            } catch (final RuntimeException error) {
                log.warn("map player refresh failed, keeping last good players: {}", error.getMessage());
                return;
            }
            updated = withPlayers(previous, timedPlayers);
            cachedState.set(updated);
            scheduleNextPlayerExpiry(timedPlayers);
        }
        notifyIfChanged(previous, updated);
    }

    /** Drops cached players whose {@code updated + 10 s} deadline has elapsed without touching PostgreSQL. */
    void expireStalePlayersNow() {
        final @Nullable CachedState previous;
        final CachedState updated;
        synchronized (refreshLock) {
            previous = cachedState.get();
            if (previous == null) {
                refreshNow();
                return;
            }
            final Instant now = clock.instant();
            final List<WorldStateSource.TimedPlayer> kept =
                    new ArrayList<>(previous.timedPlayers().size());
            for (final WorldStateSource.TimedPlayer entry : previous.timedPlayers()) {
                final @Nullable Instant updatedAt = entry.updated();
                if (updatedAt == null
                        || updatedAt.plus(MapStateReader.LIVE_PLAYER_MAX_AGE).isAfter(now)) {
                    kept.add(entry);
                }
            }
            if (kept.size() == previous.timedPlayers().size()) {
                scheduleNextPlayerExpiry(previous.timedPlayers());
                return;
            }
            updated = withPlayers(previous, List.copyOf(kept));
            cachedState.set(updated);
            scheduleNextPlayerExpiry(updated.timedPlayers());
        }
        notifyIfChanged(previous, updated);
    }

    private void refreshGameDataIfDirty() {
        if (!gameDataDirty.getAndSet(false)) {
            return;
        }
        try {
            stateReader.refreshGameData();
        } catch (final RuntimeException error) {
            gameDataDirty.set(true);
            throw error;
        }
    }

    private static void logRefreshFailure(final @Nullable CachedState previous, final RuntimeException error) {
        if (previous != null) {
            log.warn("map state refresh failed, keeping last good state: {}", error.getMessage());
        } else {
            log.warn("initial map state read failed: {}", error.getMessage());
        }
    }

    private void notifyIfChanged(final @Nullable CachedState previous, final CachedState updated) {
        if (clients.isEmpty()) {
            return;
        }
        final boolean worldChanged = previous == null || !updated.worldJson().equals(previous.worldJson());
        final boolean playersChanged =
                previous == null || !updated.playersJson().equals(previous.playersJson());
        if (!worldChanged && !playersChanged) {
            return;
        }
        broadcastUpdate(updated, worldChanged, playersChanged);
    }

    private void broadcastUpdate(final CachedState updated, final boolean worldChanged, final boolean playersChanged) {
        for (final Map.Entry<SseClient, ClientEntry> item : List.copyOf(clients.entrySet())) {
            final SseClient client = item.getKey();
            final ClientEntry entry = item.getValue();
            if (client.terminated()) {
                clients.remove(client);
                continue;
            }
            final AccessResult access = checkStreamAccess(client, entry);
            if (access == AccessResult.DENIED) {
                continue;
            }
            if (access == AccessResult.ERROR) {
                entry.needsSync.set(true);
                continue;
            }
            synchronized (entry) {
                if (clients.get(client) != entry || client.terminated()) {
                    continue;
                }
                final boolean replay = entry.needsSync.getAndSet(false);
                if (!replay && Objects.equals(entry.lastSent, updated)) {
                    continue;
                }
                try {
                    if (replay || worldChanged || entry.lastSent == null) {
                        client.sendEvent("world", updated.worldJson());
                    }
                    if (replay || playersChanged || entry.lastSent == null) {
                        client.sendEvent("players", updated.playersJson());
                    }
                    entry.lastSent = updated;
                } catch (final RuntimeException error) {
                    log.debug("sse client removed after write error: {}", error.getMessage());
                    clients.remove(client);
                }
            }
        }
    }

    /** Sends SSE keepalives, replays missed state after transient check errors and closes revoked streams. */
    void sendKeepalives() {
        for (final Map.Entry<SseClient, ClientEntry> item : List.copyOf(clients.entrySet())) {
            final SseClient client = item.getKey();
            final ClientEntry entry = item.getValue();
            if (client.terminated()) {
                clients.remove(client);
                continue;
            }
            if (checkStreamAccess(client, entry) != AccessResult.ALLOWED) {
                continue;
            }
            synchronized (entry) {
                if (clients.get(client) != entry || client.terminated()) {
                    continue;
                }
                try {
                    if (entry.needsSync.getAndSet(false)) {
                        final @Nullable CachedState state = cachedState.get();
                        if (state != null) {
                            client.sendEvent("world", state.worldJson());
                            client.sendEvent("players", state.playersJson());
                            entry.lastSent = state;
                        }
                    }
                    client.sendComment("keepalive");
                } catch (final RuntimeException error) {
                    clients.remove(client);
                }
            }
        }
    }

    private void closeUnauthorizedClients() {
        for (final Map.Entry<SseClient, ClientEntry> item : List.copyOf(clients.entrySet())) {
            final SseClient client = item.getKey();
            if (client.terminated()) {
                clients.remove(client);
                continue;
            }
            checkStreamAccess(client, item.getValue());
        }
    }

    private AccessResult checkStreamAccess(final SseClient client, final ClientEntry entry) {
        try {
            if (!authGate.allowsSessionToken(entry.sessionToken)) {
                clients.remove(client);
                closeQuietly(client);
                return AccessResult.DENIED;
            }
            return AccessResult.ALLOWED;
        } catch (final RuntimeException error) {
            log.warn("sse admin check failed, skipping stream: {}", error.getMessage());
            return AccessResult.ERROR;
        }
    }

    private static void closeQuietly(final SseClient client) {
        if (client.terminated()) {
            return;
        }
        try {
            client.close();
        } catch (final RuntimeException error) {
            log.debug("sse client close failed: {}", error.getMessage());
        }
    }

    private CachedState readFreshState() {
        final MapModel.WorldDocument world = stateReader.readWorld(terrainService);
        final List<WorldStateSource.TimedPlayer> timedPlayers = List.copyOf(stateReader.readPlayers());
        final List<MapModel.LivePlayer> players = extractLivePlayers(timedPlayers);
        return new CachedState(
                world,
                GSON.toJson(world),
                timedPlayers,
                players,
                GSON.toJson(players),
                extractSkinUuids(world.npcs()),
                extractPlayerUuids(players));
    }

    private static CachedState withPlayers(
            final CachedState previous, final List<WorldStateSource.TimedPlayer> timedPlayers) {
        final List<WorldStateSource.TimedPlayer> copy = List.copyOf(timedPlayers);
        final List<MapModel.LivePlayer> players = extractLivePlayers(copy);
        return new CachedState(
                previous.world(),
                previous.worldJson(),
                copy,
                players,
                GSON.toJson(players),
                previous.npcSkins(),
                extractPlayerUuids(players));
    }

    private static List<MapModel.LivePlayer> extractLivePlayers(final List<WorldStateSource.TimedPlayer> timed) {
        final List<MapModel.LivePlayer> out = new ArrayList<>(timed.size());
        for (final WorldStateSource.TimedPlayer entry : timed) {
            out.add(entry.player());
        }
        return List.copyOf(out);
    }

    private Set<UUID> allowedNpcSkins() {
        final @Nullable CachedState state = cachedState.get();
        return state == null ? Set.of() : state.npcSkins();
    }

    private Set<UUID> allowedPlayerUuids() {
        final @Nullable CachedState state = cachedState.get();
        return state == null ? Set.of() : state.playerUuids();
    }

    private static Set<UUID> extractSkinUuids(final List<MapModel.NpcMarker> npcs) {
        final Set<UUID> skins = new LinkedHashSet<>();
        for (final MapModel.NpcMarker npc : npcs) {
            final @Nullable String head = npc.head();
            if (head == null || !head.startsWith("/api/map/npc-head/") || !head.endsWith(".png")) {
                continue;
            }
            final String raw = head.substring("/api/map/npc-head/".length(), head.length() - ".png".length());
            try {
                skins.add(UUID.fromString(raw));
            } catch (final IllegalArgumentException ignored) {
                // Ignore non-UUID sample overlay URLs.
            }
        }
        return Set.copyOf(skins);
    }

    private static Set<UUID> extractPlayerUuids(final List<MapModel.LivePlayer> players) {
        final Set<UUID> uuids = new LinkedHashSet<>();
        for (final MapModel.LivePlayer player : players) {
            try {
                uuids.add(UUID.fromString(player.id()));
            } catch (final IllegalArgumentException ignored) {
                // Ignore non-UUID sample overlay ids.
            }
        }
        return Set.copyOf(uuids);
    }

    /** Returns whether a one-shot player expiry timer is currently scheduled. */
    boolean hasPlayerExpiryCheckScheduled() {
        synchronized (refreshLock) {
            return playerExpiryTask != null;
        }
    }

    private void scheduleNextPlayerExpiry(final List<WorldStateSource.TimedPlayer> timedPlayers) {
        if (playerExpiryTask != null) {
            playerExpiryTask.cancel();
            playerExpiryTask = null;
        }
        if (closed.get()) {
            return;
        }
        final @Nullable Instant oldest = oldestUpdated(timedPlayers);
        if (oldest == null) {
            return;
        }
        final Duration remaining = Duration.between(clock.instant(), oldest.plus(MapStateReader.LIVE_PLAYER_MAX_AGE));
        final Duration delay = remaining.isNegative() ? Duration.ZERO : remaining;
        playerExpiryTask = scheduler.after(delay, this::schedulePlayerExpiry);
    }

    private static @Nullable Instant oldestUpdated(final List<WorldStateSource.TimedPlayer> timedPlayers) {
        @Nullable Instant oldest = null;
        for (final WorldStateSource.TimedPlayer entry : timedPlayers) {
            final @Nullable Instant updated = entry.updated();
            if (updated != null && (oldest == null || updated.isBefore(oldest))) {
                oldest = updated;
            }
        }
        return oldest;
    }

    @Override
    public void close() {
        closed.set(true);
        synchronized (refreshLock) {
            if (playerExpiryTask != null) {
                playerExpiryTask.cancel();
                playerExpiryTask = null;
            }
        }
        if (keepaliveTask != null) {
            keepaliveTask.cancel();
        }
        if (signalHub != null) {
            signalHub.close();
        }
        terrainService.close();
        scheduler.close();
        for (final SseClient client : List.copyOf(clients.keySet())) {
            client.close();
        }
        clients.clear();
        if (app != null) {
            app.stop();
        }
    }

    private enum AccessResult {
        ALLOWED,
        DENIED,
        ERROR
    }

    private static final class ClientEntry {
        final String sessionToken;
        final AtomicBoolean needsSync = new AtomicBoolean();

        @Nullable
        CachedState lastSent;

        ClientEntry(final String sessionToken) {
            this.sessionToken = sessionToken;
        }
    }

    private record Health(String status) {}

    private record CachedState(
            MapModel.WorldDocument world,
            String worldJson,
            List<WorldStateSource.TimedPlayer> timedPlayers,
            List<MapModel.LivePlayer> players,
            String playersJson,
            Set<UUID> npcSkins,
            Set<UUID> playerUuids) {}
}
