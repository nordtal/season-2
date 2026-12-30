package eu.nordtal.season.map;

import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.packbuilder.map.MapArea;
import eu.nordtal.season.packbuilder.map.MapRender;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Renders, caches and serves shaded 500x500 terrain PNG tiles from steward-agent generations. */
public final class TerrainService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TerrainService.class);

    public static final List<Integer> LEVELS = List.of(1, 2, 4, 8);
    private static final Set<Integer> ALLOWED_LEVELS = Set.of(1, 2, 4, 8);
    private static final String IMMUTABLE_CACHE = "private, immutable, max-age=31536000";
    private static final String NO_STORE = "no-store";
    private static final int MAX_PARALLEL_RENDERS = 2;

    /** Result of resolving a single terrain tile request. */
    public static final class TileResult {

        private final int status;
        private final byte @Nullable [] png;

        private TileResult(final int status, final byte @Nullable [] png) {
            this.status = status;
            this.png = png;
        }

        public int status() {
            return status;
        }

        public byte @Nullable [] png() {
            return png;
        }

        static TileResult ok(final byte[] png) {
            return new TileResult(200, png);
        }

        static TileResult notFound() {
            return new TileResult(404, null);
        }

        static TileResult gone() {
            return new TileResult(410, null);
        }

        static TileResult serviceUnavailable() {
            return new TileResult(503, null);
        }
    }

    private record TileKey(String generation, int level, int tx, int tz) {}

    private record CachedManifest(@Nullable FileTime mtime, TerrainManifest.Manifest value) {}

    private final Path tilesDir;
    private final Path cacheDir;
    private final String overworld;
    private final Predicate<Context> allowed;
    private final @Nullable Executor prewarmLane;
    private final Runnable onGenerationChanged;
    private final Semaphore renderPermits = new Semaphore(MAX_PARALLEL_RENDERS, true);
    private final ConcurrentHashMap<TileKey, CompletableFuture<byte[]>> inFlight = new ConcurrentHashMap<>();
    private final AtomicInteger renderCount = new AtomicInteger();
    private final Object manifestLock = new Object();

    private @Nullable CachedManifest cachedManifest;
    private volatile @Nullable String lastActiveGeneration;
    private volatile boolean closed;

    public TerrainService(
            final Path tilesDir,
            final Path cacheDir,
            final String overworld,
            final Predicate<Context> allowed,
            final @Nullable Scheduler scheduler) {
        this(tilesDir, cacheDir, overworld, allowed, scheduler, () -> {});
    }

    public TerrainService(
            final Path tilesDir,
            final Path cacheDir,
            final String overworld,
            final Predicate<Context> allowed,
            final @Nullable Scheduler scheduler,
            final Runnable onGenerationChanged) {
        this.tilesDir = Objects.requireNonNull(tilesDir, "tilesDir");
        this.cacheDir = Objects.requireNonNull(cacheDir, "cacheDir");
        this.overworld = Objects.requireNonNull(overworld, "overworld");
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.prewarmLane = scheduler == null ? null : scheduler.serial();
        this.onGenerationChanged = Objects.requireNonNull(onGenerationChanged, "onGenerationChanged");
    }

    /** Registers {@code GET /api/map/terrain/{generation}/{level}/{tx}/{tz}.png}. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/map/terrain/{generation}/{level}/{tx}/{tz}.png", this::serve);
    }

    /** Returns active terrain metadata for the world document and checks for generation changes. */
    public MapModel.TerrainInfo activeTerrain(final MapModel.@Nullable BorderInfo activeBorder) {
        final TerrainManifest.Manifest manifest = readManifest();
        final @Nullable String activeId = manifest.active();
        final TerrainManifest.@Nullable Generation generation =
                manifest.activeGeneration().orElse(null);
        final TerrainManifest.@Nullable World world =
                generation == null ? null : generation.worlds().get(overworld);
        if (activeId == null || world == null) {
            final TerrainManifest.Bounds fallback = TerrainManifest.PLAY_BOUNDS;
            return new MapModel.TerrainInfo(
                    null,
                    TerrainManifest.TILE_SIZE,
                    LEVELS,
                    new MapModel.TerrainBounds(
                            fallback.minX(), fallback.minZ(), fallback.maxXExclusive(), fallback.maxZExclusive()));
        }
        maybeOnGenerationChanged(manifest, activeId, world.bounds(), activeBorder);
        final TerrainManifest.Bounds b = world.bounds();
        return new MapModel.TerrainInfo(
                activeId,
                TerrainManifest.TILE_SIZE,
                LEVELS,
                new MapModel.TerrainBounds(b.minX(), b.minZ(), b.maxXExclusive(), b.maxZExclusive()));
    }

    /** Resolves one tile request to HTTP status 200 with PNG bytes, 404, 410 or 503. */
    public TileResult resolveTile(final String generationId, final int level, final int tx, final int tz) {
        if (!ALLOWED_LEVELS.contains(level) || !TerrainManifest.isValidGenerationId(generationId)) {
            return TileResult.notFound();
        }
        final TerrainManifest.Manifest manifest = readManifest();
        final @Nullable String activeId = manifest.active();
        if (activeId != null && !activeId.equals(lastActiveGeneration)) {
            onGenerationChanged.run();
        }
        final TerrainManifest.@Nullable Generation generation =
                manifest.generations().get(generationId);
        if (generation == null) {
            return TileResult.gone();
        }
        final TerrainManifest.@Nullable World world = generation.worlds().get(overworld);
        if (world == null || !intersectsBounds(world.bounds(), level, tx, tz)) {
            return TileResult.notFound();
        }
        final Path sourceTiles = tilesDir.resolve(TerrainManifest.GENERATIONS_DIR)
                .resolve(generationId)
                .resolve(overworld)
                .resolve("tiles");
        if (!Files.isDirectory(sourceTiles)) {
            return TileResult.gone();
        }
        try {
            return TileResult.ok(loadOrRender(sourceTiles, new TileKey(generationId, level, tx, tz)));
        } catch (final IOException error) {
            log.warn(
                    "failed to render terrain tile: gen={} level={} tx={} tz={} cause={}",
                    generationId,
                    level,
                    tx,
                    tz,
                    error.getMessage());
            return TileResult.serviceUnavailable();
        }
    }

    /** Returns how many times {@link MapRender#draw} ran since creation, for tests. */
    int renderCount() {
        return renderCount.get();
    }

    /** Returns whether a tile at {@code level} and {@code (tx, tz)} intersects {@code bounds}. */
    static boolean intersectsBounds(final TerrainManifest.Bounds bounds, final int level, final int tx, final int tz) {
        final long span = (long) TerrainManifest.TILE_SIZE * level;
        final long startX = tx * span;
        final long endX = startX + span;
        final long startZ = tz * span;
        final long endZ = startZ + span;
        return endX > bounds.minX()
                && startX < bounds.maxXExclusive()
                && endZ > bounds.minZ()
                && startZ < bounds.maxZExclusive();
    }

    private void serve(final Context ctx) {
        if (!allowed.test(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final Optional<Integer> level = parseLevel(ctx.pathParam("level"));
        final Optional<Integer> tx = TerrainManifest.parseTileCoordinate(ctx.pathParam("tx"));
        final Optional<Integer> tz = TerrainManifest.parseTileCoordinate(ctx.pathParam("tz"));
        if (level.isEmpty() || tx.isEmpty() || tz.isEmpty()) {
            ctx.status(404);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final TileResult result = resolveTile(ctx.pathParam("generation"), level.get(), tx.get(), tz.get());
        if (result.status() != 200 || result.png() == null) {
            ctx.status(result.status());
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        ctx.contentType("image/png");
        ctx.header("Cache-Control", IMMUTABLE_CACHE);
        ctx.result(result.png());
    }

    private byte[] loadOrRender(final Path sourceTiles, final TileKey key) throws IOException {
        final Path cached = cacheFile(key);
        if (Files.isRegularFile(cached)) {
            return Files.readAllBytes(cached);
        }
        final CompletableFuture<byte[]> created = new CompletableFuture<>();
        final @Nullable CompletableFuture<byte[]> existing = inFlight.putIfAbsent(key, created);
        if (existing != null) {
            return awaitFuture(existing);
        }
        try {
            final byte[] bytes =
                    Files.isRegularFile(cached) ? Files.readAllBytes(cached) : renderAndStore(sourceTiles, key, cached);
            created.complete(bytes);
            return bytes;
        } catch (final IOException error) {
            created.completeExceptionally(error);
            throw error;
        } catch (final RuntimeException error) {
            created.completeExceptionally(error);
            throw error;
        } finally {
            inFlight.remove(key, created);
        }
    }

    private byte[] renderAndStore(final Path sourceTiles, final TileKey key, final Path cached) throws IOException {
        try {
            renderPermits.acquire();
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting to render terrain tile", interrupted);
        }
        try {
            if (Files.isRegularFile(cached)) {
                return Files.readAllBytes(cached);
            }
            final byte[] png = renderTilePng(sourceTiles, key.level(), key.tx(), key.tz());
            renderCount.incrementAndGet();
            writeAtomic(cached, png);
            return png;
        } finally {
            renderPermits.release();
        }
    }

    /** Draws one shaded 500x500 tile with a one-pixel north and west apron so tile borders stay seamless. */
    static byte[] renderTilePng(final Path sourceTiles, final int level, final int tx, final int tz)
            throws IOException {
        final int span = TerrainManifest.TILE_SIZE * level;
        final MapArea area = new MapArea(tx * span - level, tz * span - level, span + level);
        final @Nullable BufferedImage drawn =
                MapRender.draw(sourceTiles, area, List.of(level)).get(level);
        if (drawn == null) {
            throw new IOException("MapRender returned no image for level " + level);
        }
        final BufferedImage tile = drawn.getSubimage(1, 1, TerrainManifest.TILE_SIZE, TerrainManifest.TILE_SIZE);
        final ByteArrayOutputStream out = new ByteArrayOutputStream(32_768);
        ImageIO.write(tile, "png", out);
        return out.toByteArray();
    }

    private void maybeOnGenerationChanged(
            final TerrainManifest.Manifest manifest,
            final String activeId,
            final TerrainManifest.Bounds bounds,
            final MapModel.@Nullable BorderInfo activeBorder) {
        if (activeId.equals(lastActiveGeneration)) {
            return;
        }
        synchronized (manifestLock) {
            if (activeId.equals(lastActiveGeneration)) {
                return;
            }
            lastActiveGeneration = activeId;
            pruneWithdrawnCaches(manifest.generations().keySet());
            if (prewarmLane != null && !closed) {
                prewarmLane.execute(() -> prewarm(activeId, bounds, activeBorder));
            }
        }
    }

    private void prewarm(
            final String generationId,
            final TerrainManifest.Bounds bounds,
            final MapModel.@Nullable BorderInfo activeBorder) {
        final Path sourceTiles = tilesDir.resolve(TerrainManifest.GENERATIONS_DIR)
                .resolve(generationId)
                .resolve(overworld)
                .resolve("tiles");
        if (!Files.isDirectory(sourceTiles)) {
            return;
        }
        for (final int level : List.of(8, 4, 2)) {
            prewarmRange(generationId, sourceTiles, level, bounds);
        }
        final TerrainManifest.Bounds focus = focusBounds(bounds, activeBorder);
        prewarmRange(generationId, sourceTiles, 1, focus);
    }

    private void prewarmRange(
            final String generationId, final Path sourceTiles, final int level, final TerrainManifest.Bounds area) {
        final int span = TerrainManifest.TILE_SIZE * level;
        final int minTx = Math.floorDiv(area.minX(), span);
        final int maxTx = Math.floorDiv(area.maxXExclusive() - 1, span);
        final int minTz = Math.floorDiv(area.minZ(), span);
        final int maxTz = Math.floorDiv(area.maxZExclusive() - 1, span);
        for (int tz = minTz; tz <= maxTz; tz++) {
            for (int tx = minTx; tx <= maxTx; tx++) {
                if (closed || !generationId.equals(lastActiveGeneration)) {
                    return;
                }
                try {
                    loadOrRender(sourceTiles, new TileKey(generationId, level, tx, tz));
                } catch (final IOException ignored) {
                    return;
                }
            }
        }
    }

    private static TerrainManifest.Bounds focusBounds(
            final TerrainManifest.Bounds worldBounds, final MapModel.@Nullable BorderInfo border) {
        if (border == null || border.points().isEmpty()) {
            return new TerrainManifest.Bounds(
                    Math.max(worldBounds.minX(), 3500),
                    Math.max(worldBounds.minZ(), 1500),
                    Math.min(worldBounds.maxXExclusive(), 4500),
                    Math.min(worldBounds.maxZExclusive(), 2500));
        }
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (final List<Integer> point : border.points()) {
            if (point.size() >= 2) {
                minX = Math.min(minX, point.get(0));
                maxX = Math.max(maxX, point.get(0));
                minZ = Math.min(minZ, point.get(1));
                maxZ = Math.max(maxZ, point.get(1));
            }
        }
        final int pad = TerrainManifest.TILE_SIZE;
        return new TerrainManifest.Bounds(
                Math.max(worldBounds.minX(), minX - pad),
                Math.max(worldBounds.minZ(), minZ - pad),
                Math.min(worldBounds.maxXExclusive(), maxX + pad),
                Math.min(worldBounds.maxZExclusive(), maxZ + pad));
    }

    private void pruneWithdrawnCaches(final Set<String> activeGenerations) {
        if (!Files.isDirectory(cacheDir)) {
            return;
        }
        try (Stream<Path> entries = Files.list(cacheDir)) {
            for (final Path entry : entries.toList()) {
                final String name = entry.getFileName().toString();
                if (Files.isDirectory(entry) && !activeGenerations.contains(name)) {
                    deleteRecursively(entry);
                }
            }
        } catch (final IOException error) {
            log.warn("could not prune withdrawn terrain caches: {}", error.getMessage());
        }
    }

    private TerrainManifest.Manifest readManifest() {
        final Path file = tilesDir.resolve(TerrainManifest.MANIFEST_FILE);
        synchronized (manifestLock) {
            try {
                if (!Files.isRegularFile(file)) {
                    cachedManifest = new CachedManifest(null, TerrainManifest.Manifest.empty());
                    return cachedManifest.value();
                }
                final FileTime mtime = Files.getLastModifiedTime(file);
                if (cachedManifest != null && Objects.equals(cachedManifest.mtime(), mtime)) {
                    return cachedManifest.value();
                }
                final TerrainManifest.Manifest manifest =
                        TerrainManifest.readManifest(tilesDir).orElseGet(TerrainManifest.Manifest::empty);
                cachedManifest = new CachedManifest(mtime, manifest);
                return manifest;
            } catch (final IOException error) {
                log.warn("could not read terrain manifest: {}", error.getMessage());
                return cachedManifest != null ? cachedManifest.value() : TerrainManifest.Manifest.empty();
            }
        }
    }

    private Path cacheFile(final TileKey key) {
        return cacheDir.resolve(key.generation())
                .resolve(Integer.toString(key.level()))
                .resolve(key.tx() + "_" + key.tz() + ".png");
    }

    private static byte[] awaitFuture(final CompletableFuture<byte[]> future) throws IOException {
        try {
            return future.join();
        } catch (final CompletionException error) {
            if (error.getCause() instanceof final IOException io) {
                throw io;
            }
            throw new IOException("terrain tile computation failed", error.getCause());
        }
    }

    private static void writeAtomic(final Path target, final byte[] bytes) throws IOException {
        final Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        final Path tmp = Files.createTempFile(parent, "tile-", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void deleteRecursively(final Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            for (final Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Optional<Integer> parseLevel(final @Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return switch (raw) {
            case "1" -> Optional.of(1);
            case "2" -> Optional.of(2);
            case "4" -> Optional.of(4);
            case "8" -> Optional.of(8);
            default -> Optional.empty();
        };
    }

    @Override
    public void close() {
        closed = true;
    }
}
