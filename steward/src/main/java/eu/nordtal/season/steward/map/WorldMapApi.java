package eu.nordtal.season.steward.map;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.Sha256;
import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.steward.WireJson;
import eu.nordtal.season.steward.auth.Gate;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serves read-only shared terrain metadata and raster tiles published by steward-agent.
 *
 * Steward never writes to the map directory and rejects any unauthenticated, malformed, escaped or withdrawn tile read.
 */
public final class WorldMapApi {

    private static final Logger log = LoggerFactory.getLogger(WorldMapApi.class);

    /** Extra hours beyond cadence before a published generation counts as stale. */
    static final long STALE_GRACE_HOURS = 12L;

    /** Default map tiles mount inside Steward. */
    public static final Path DEFAULT_DIR = Path.of("/map-tiles");

    private static final String TILE_CACHE = "private, no-cache";
    private static final String NO_STORE = "no-store";

    private static final Gson STATUS_GSON =
            WireJson.gson().newBuilder().serializeNulls().create();

    /** Terrain availability state for one SMP world. */
    public enum TerrainState {
        READY,
        PENDING,
        STALE,
        UNSUPPORTED
    }

    /** Inclusive block bounds covered by a world's published terrain tiles. */
    public record TerrainBounds(int minX, int maxX, int minZ, int maxZ) {}

    /** Outcome metadata of the most recent terrain render attempt. */
    public record TerrainAttempt(
            Instant startedAt,
            @Nullable Instant endedAt,
            boolean ok,
            @Nullable String reason) {}

    /** Terrain metadata for one SMP world in {@code GET /api/smp/world-map}. */
    public record WorldTerrain(
            String world,
            TerrainState state,
            @Nullable String generation,
            @Nullable Instant sourceAt,
            @Nullable Instant renderedAt,
            @Nullable TerrainAttempt lastAttempt,
            @Nullable Instant nextExpectedAt,
            @Nullable TerrainBounds bounds,
            int tileSize,
            int blocksPerPixel) {}

    /** Body of {@code GET /api/smp/world-map}. */
    public record WorldMapStatus(List<WorldTerrain> worlds) {}

    /** Configured SMP worlds read from {@code smp/worlds} and environment overrides. */
    public record ConfiguredWorlds(String overworld, List<String> all) {}

    private record Cached<T>(
            @Nullable FileTime mtime, @Nullable T value) {}

    private final Path mapsDir;
    private final Supplier<ConfiguredWorlds> configuredWorlds;
    private final Supplier<List<String>> exportedWorlds;
    private final Clock clock;
    private final Object cacheLock = new Object();
    private @Nullable Cached<TerrainManifest.Manifest> manifestCache;
    private @Nullable Cached<TerrainManifest.Attempt> attemptCache;

    public WorldMapApi(
            final Path mapsDir,
            final Supplier<ConfiguredWorlds> configuredWorlds,
            final Supplier<List<String>> exportedWorlds,
            final Clock clock) {
        this.mapsDir = Objects.requireNonNull(mapsDir, "mapsDir");
        this.configuredWorlds = Objects.requireNonNull(configuredWorlds, "configuredWorlds");
        this.exportedWorlds = Objects.requireNonNull(exportedWorlds, "exportedWorlds");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Resolves the configured map directory from {@code NORDTAL_STEWARD_MAP_TILES} or {@link #DEFAULT_DIR}. */
    public static Path defaultDir() {
        final String configured = System.getenv("NORDTAL_STEWARD_MAP_TILES");
        return configured == null || configured.isBlank() ? DEFAULT_DIR : Path.of(configured.strip());
    }

    /** Reads effective SMP worlds from {@code smp/worlds} defaults, stored overrides and environment overrides. */
    public static ConfiguredWorlds readConfiguredWorlds(final SettingStore settings) {
        String overworld = "nordtal";
        String nether = "nordtal_nether";
        String end = "nordtal_the_end";
        final List<String> extras = new ArrayList<>();
        final Optional<SettingStore.Group> group = settings.group("smp", "worlds");
        if (group.isPresent()) {
            final JsonObject tree =
                    JsonParser.parseString(group.get().defaults()).getAsJsonObject();
            for (final SettingStore.Value value : settings.overrides(List.of("smp"))) {
                if ("worlds".equals(value.group())) {
                    tree.add(value.path(), JsonParser.parseString(value.value()));
                }
            }
            for (final SettingStore.EnvOverride override : group.get().environmentOverrides()) {
                if (override.value() != null && !override.value().isBlank()) {
                    tree.addProperty(override.path(), override.value());
                }
            }
            overworld = stringOr(tree, "world-nordtal", overworld);
            nether = stringOr(tree, "world-nether", nether);
            end = stringOr(tree, "world-end", end);
            final JsonElement extraEl = tree.get("extra-worlds");
            if (extraEl != null && extraEl.isJsonArray()) {
                for (final JsonElement item : extraEl.getAsJsonArray()) {
                    if (item.isJsonPrimitive() && !item.getAsString().isBlank()) {
                        extras.add(item.getAsString().strip());
                    }
                }
            }
        }
        overworld = envOr("NORDTAL_SMP_WORLDS_WORLD_NORDTAL", overworld);
        nether = envOr("NORDTAL_SMP_WORLDS_WORLD_NETHER", nether);
        end = envOr("NORDTAL_SMP_WORLDS_WORLD_END", end);
        final Set<String> all = new LinkedHashSet<>();
        all.add(overworld);
        all.add(nether);
        all.add(end);
        all.addAll(extras);
        return new ConfiguredWorlds(overworld, List.copyOf(all));
    }

    /** Registers the terrain metadata and tile endpoints plus the no-store error header hook. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/smp/world-map", this::status, Gate.KEY_HELD);
        cfg.routes.get("/api/smp/world-map/{world}/{generation}/{tileX}/{tileZ}.png", this::tile, Gate.KEY_HELD);
        cfg.routes.after(WorldMapApi::noStoreOnError);
    }

    /** Ensures every error response from a terrain endpoint carries {@code Cache-Control: no-store}. */
    public static void noStoreOnError(final Context ctx) {
        final String path = ctx.path();
        if ((path.equals("/api/smp/world-map") || path.startsWith("/api/smp/world-map/"))
                && ctx.status().getCode() >= 400) {
            ctx.header("Cache-Control", NO_STORE);
        }
    }

    /** Handles {@code GET /api/smp/world-map}. */
    public void status(final Context ctx) {
        final byte[] body = STATUS_GSON.toJson(readStatus()).getBytes(StandardCharsets.UTF_8);
        final String etag = "\"" + Sha256.hex(body) + "\"";
        ctx.header("ETag", etag);
        ctx.header("Cache-Control", TILE_CACHE);
        if (etagMatches(ctx.header("If-None-Match"), etag)) {
            ctx.status(304);
            return;
        }
        ctx.contentType("application/json; charset=utf-8");
        ctx.result(body);
    }

    /** Returns the current terrain metadata for every known SMP world. */
    public WorldMapStatus readStatus() {
        final TerrainManifest.Manifest manifest = readManifest();
        final TerrainManifest.@Nullable Attempt attempt = readAttempt();
        final ConfiguredWorlds configured = configuredWorlds.get();
        final TerrainManifest.@Nullable Generation active =
                manifest.activeGeneration().orElse(null);

        final Set<String> worlds = new LinkedHashSet<>();
        worlds.addAll(configured.all());
        worlds.addAll(exportedWorlds.get());
        if (active != null) {
            worlds.addAll(active.worlds().keySet());
        }

        final Instant now = clock.instant();
        final @Nullable TerrainAttempt wireAttempt = attempt == null
                ? null
                : new TerrainAttempt(attempt.startedAt(), attempt.endedAt(), attempt.ok(), attempt.reason());
        final int cadenceHours =
                manifest.cadenceHours() > 0 ? manifest.cadenceHours() : TerrainManifest.DEFAULT_CADENCE_HOURS;

        final List<WorldTerrain> entries = new ArrayList<>(worlds.size());
        for (final String world : worlds) {
            entries.add(worldTerrainOf(world, configured, manifest, active, wireAttempt, cadenceHours, now));
        }
        return new WorldMapStatus(List.copyOf(entries));
    }

    private static WorldTerrain worldTerrainOf(
            final String world,
            final ConfiguredWorlds configured,
            final TerrainManifest.Manifest manifest,
            final TerrainManifest.@Nullable Generation active,
            final @Nullable TerrainAttempt wireAttempt,
            final int cadenceHours,
            final Instant now) {
        final TerrainManifest.@Nullable World activeWorld =
                active == null ? null : active.worlds().get(world);
        final boolean supported = world.equals(configured.overworld()) || activeWorld != null;
        if (!supported) {
            return new WorldTerrain(
                    world,
                    TerrainState.UNSUPPORTED,
                    null,
                    null,
                    null,
                    wireAttempt,
                    null,
                    null,
                    TerrainManifest.TILE_SIZE,
                    1);
        }
        if (active == null || activeWorld == null || manifest.active() == null) {
            return new WorldTerrain(
                    world,
                    TerrainState.PENDING,
                    null,
                    null,
                    null,
                    wireAttempt,
                    null,
                    null,
                    TerrainManifest.TILE_SIZE,
                    1);
        }
        final boolean staleByAge = active.renderedAt()
                .plus(Duration.ofHours(cadenceHours + STALE_GRACE_HOURS))
                .isBefore(now);
        final TerrainState state = staleByAge || isFailureAfter(wireAttempt, active.renderedAt())
                ? TerrainState.STALE
                : TerrainState.READY;
        final TerrainManifest.Bounds b = activeWorld.bounds();
        return new WorldTerrain(
                world,
                state,
                manifest.active(),
                active.sourceAt(),
                active.renderedAt(),
                wireAttempt,
                active.renderedAt().plus(Duration.ofHours(cadenceHours)),
                new TerrainBounds(b.minX(), b.maxXExclusive() - 1, b.minZ(), b.maxZExclusive() - 1),
                TerrainManifest.TILE_SIZE,
                1);
    }

    /** Returns the failure reason when the latest attempt failed after the active generation was rendered. */
    public Optional<String> failedRenderReason() {
        final TerrainManifest.@Nullable Attempt attempt = readAttempt();
        if (attempt == null || attempt.ok() || attempt.endedAt() == null) {
            return Optional.empty();
        }
        final TerrainManifest.Manifest manifest = readManifest();
        final @Nullable Instant renderedAt = manifest.activeGeneration()
                .map(TerrainManifest.Generation::renderedAt)
                .orElse(null);
        if (renderedAt != null && !attempt.endedAt().isAfter(renderedAt)) {
            return Optional.empty();
        }
        final String reason = attempt.reason();
        return Optional.of(reason == null || reason.isBlank() ? "render-failed" : reason);
    }

    /** Handles {@code GET /api/smp/world-map/{world}/{generation}/{tileX}/{tileZ}.png}. */
    public void tile(final Context ctx) {
        if (hasEncodedSeparator(ctx.req().getRequestURI())) {
            badTile(ctx);
            return;
        }
        final String world = ctx.pathParam("world");
        final String generation = ctx.pathParam("generation");
        final String tileXRaw = ctx.pathParam("tileX");
        final String tileZRaw = ctx.pathParam("tileZ");
        final Optional<Integer> parsedX = TerrainManifest.parseTileCoordinate(tileXRaw);
        final Optional<Integer> parsedZ = TerrainManifest.parseTileCoordinate(tileZRaw);
        if (!TerrainManifest.isValidWorldName(world)
                || !TerrainManifest.isValidGenerationId(generation)
                || parsedX.isEmpty()
                || parsedZ.isEmpty()) {
            badTile(ctx);
            return;
        }

        final TerrainManifest.Manifest manifest = readManifest();
        final TerrainManifest.@Nullable Generation gen = manifest.generations().get(generation);
        if (gen == null) {
            ctx.header("Cache-Control", NO_STORE);
            ctx.status(410).json(Map.of("reason", "generation"));
            return;
        }
        final TerrainManifest.@Nullable World worldMeta = gen.worlds().get(world);
        if (worldMeta == null || !worldMeta.bounds().containsTile(parsedX.get(), parsedZ.get())) {
            missingTile(ctx);
            return;
        }

        final Path genDir = mapsDir.resolve(TerrainManifest.GENERATIONS_DIR).resolve(generation);
        final Path tileFile = genDir.resolve(world)
                .resolve("colour")
                .resolve("1")
                .resolve(tileXRaw)
                .resolve(tileZRaw + ".png");
        final byte @Nullable [] png = readTileBytes(genDir, tileFile);
        if (png == null) {
            missingTile(ctx);
            return;
        }
        writeTile(ctx, png);
    }

    private static byte @Nullable [] readTileBytes(final Path genDir, final Path tileFile) {
        if (!Files.isRegularFile(tileFile)) {
            return null;
        }
        try {
            final Path realGenDir = genDir.toRealPath();
            final Path realTile = tileFile.toRealPath();
            if (!realTile.startsWith(realGenDir)) {
                return null;
            }
            return Files.readAllBytes(realTile);
        } catch (final IOException unreadable) {
            return null;
        }
    }

    private static void writeTile(final Context ctx, final byte[] png) {
        final String etag = "\"" + Sha256.hex(png) + "\"";
        ctx.header("ETag", etag);
        ctx.header("Cache-Control", TILE_CACHE);
        if (etagMatches(ctx.header("If-None-Match"), etag)) {
            ctx.status(304);
            return;
        }
        ctx.contentType("image/png");
        ctx.result(png);
    }

    private static void badTile(final Context ctx) {
        ctx.header("Cache-Control", NO_STORE);
        ctx.status(400).json(Map.of("error", "invalid terrain tile path"));
    }

    private static void missingTile(final Context ctx) {
        ctx.header("Cache-Control", NO_STORE);
        ctx.status(404).json(Map.of("reason", "tile"));
    }

    private static boolean hasEncodedSeparator(final @Nullable String rawUri) {
        if (rawUri == null) {
            return false;
        }
        final String lower = rawUri.toLowerCase(Locale.ROOT);
        return lower.contains("%2f") || lower.contains("%5c");
    }

    private static boolean etagMatches(final @Nullable String header, final String etag) {
        if (header == null || header.isBlank()) {
            return false;
        }
        for (final String token : header.split(",", -1)) {
            final String candidate = token.strip();
            if ("*".equals(candidate) || etag.equals(candidate) || ("W/" + etag).equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFailureAfter(final @Nullable TerrainAttempt attempt, final Instant renderedAt) {
        return attempt != null
                && !attempt.ok()
                && attempt.endedAt() != null
                && attempt.endedAt().isAfter(renderedAt);
    }

    private TerrainManifest.Manifest readManifest() {
        final Path file = mapsDir.resolve(TerrainManifest.MANIFEST_FILE);
        synchronized (cacheLock) {
            final @Nullable FileTime mtime = lastModified(file);
            if (mtime == null) {
                manifestCache = null;
                return TerrainManifest.Manifest.empty();
            }
            if (manifestCache != null && mtime.equals(manifestCache.mtime()) && manifestCache.value() != null) {
                return manifestCache.value();
            }
            try {
                final TerrainManifest.Manifest parsed =
                        TerrainManifest.readManifest(mapsDir).orElseGet(TerrainManifest.Manifest::empty);
                manifestCache = new Cached<>(mtime, parsed);
                return parsed;
            } catch (final IOException unreadable) {
                log.warn("terrain manifest unreadable: path={} cause={}", file, unreadable.getMessage());
                return TerrainManifest.Manifest.empty();
            }
        }
    }

    private TerrainManifest.@Nullable Attempt readAttempt() {
        final Path file = mapsDir.resolve(TerrainManifest.ATTEMPT_FILE);
        synchronized (cacheLock) {
            final @Nullable FileTime mtime = lastModified(file);
            if (mtime == null) {
                attemptCache = null;
                return null;
            }
            if (attemptCache != null && mtime.equals(attemptCache.mtime())) {
                return attemptCache.value();
            }
            try {
                final TerrainManifest.@Nullable Attempt parsed =
                        TerrainManifest.readAttempt(mapsDir).orElse(null);
                attemptCache = new Cached<>(mtime, parsed);
                return parsed;
            } catch (final IOException unreadable) {
                log.warn("terrain attempt unreadable: path={} cause={}", file, unreadable.getMessage());
                return null;
            }
        }
    }

    private static @Nullable FileTime lastModified(final Path file) {
        try {
            return Files.isRegularFile(file) ? Files.getLastModifiedTime(file) : null;
        } catch (final IOException ignored) {
            return null;
        }
    }

    private static String stringOr(final JsonObject obj, final String key, final String fallback) {
        final @Nullable JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive() && !el.getAsString().isBlank()) {
            return el.getAsString().strip();
        }
        return fallback;
    }

    private static String envOr(final String variable, final String fallback) {
        final @Nullable String value = System.getenv(variable);
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
