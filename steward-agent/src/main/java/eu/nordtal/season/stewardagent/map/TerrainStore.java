package eu.nordtal.season.stewardagent.map;

import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.packbuilder.map.MapArea;
import eu.nordtal.season.packbuilder.map.MapRender;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns shared terrain renders, manifest publication, generation retention, and pruning under one process lock.
 *
 * Only steward-agent writes the shared map directory; Steward reads it read-only.
 */
public final class TerrainStore {

    private static final Logger log = LoggerFactory.getLogger(TerrainStore.class);

    /** Generations older than this leave the manifest once outside the newest two and not active. */
    static final Duration RETENTION_AGE = Duration.ofDays(2);

    /** Delay between withdrawing a generation from the manifest and deleting its directory on disk. */
    static final Duration WITHDRAWAL_GRACE = Duration.ofMinutes(10);

    /** Minimum fraction of the previous active generation's play-area tile count required for publication. */
    static final int MIN_COVERAGE_PERCENT = 90;

    /** Maximum number of newest generations kept in the manifest alongside the active one. */
    static final int KEEP_NEWEST = 2;

    /** Active tiles directory resolved under the store lock, either a published generation or the legacy root. */
    public record ActiveTiles(@Nullable String generation, String world, Path tilesDir) {}

    /** Result of one render attempt. */
    public record RenderOutcome(
            boolean published,
            @Nullable String generation,
            @Nullable String reason) {}

    private final Path mapsDir;
    private final Path backupsDir;
    private final String project;
    private final Supplier<String> overworldName;
    private final TerrainArchives.Extractor extractor;
    private final BlueMapRenderer renderer;
    private final Scheduler scheduler;
    private final Clock clock;
    private final SecureRandom random;
    private final Duration renderTimeout;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Instant> withdrawnAt = new HashMap<>();
    private volatile Runnable onPublished = () -> {};

    public TerrainStore(
            final Path mapsDir,
            final Path backupsDir,
            final String project,
            final Supplier<String> overworldName,
            final BlueMapRenderer renderer,
            final Scheduler scheduler,
            final Clock clock) {
        this(
                mapsDir,
                backupsDir,
                project,
                overworldName,
                TerrainArchives::extractTarZst,
                renderer,
                scheduler,
                clock,
                new SecureRandom(),
                BlueMapRenderer.RENDER_TIMEOUT);
    }

    TerrainStore(
            final Path mapsDir,
            final Path backupsDir,
            final String project,
            final Supplier<String> overworldName,
            final TerrainArchives.Extractor extractor,
            final BlueMapRenderer renderer,
            final Scheduler scheduler,
            final Clock clock,
            final SecureRandom random,
            final Duration renderTimeout) {
        this.mapsDir = Objects.requireNonNull(mapsDir, "mapsDir");
        this.backupsDir = Objects.requireNonNull(backupsDir, "backupsDir");
        this.project = Objects.requireNonNull(project, "project");
        this.overworldName = Objects.requireNonNull(overworldName, "overworldName");
        this.extractor = Objects.requireNonNull(extractor, "extractor");
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
        this.renderTimeout = Objects.requireNonNull(renderTimeout, "renderTimeout");
    }

    /** Registers a callback invoked immediately after a new terrain generation is published. */
    public void onPublished(final Runnable listener) {
        this.onPublished = Objects.requireNonNull(listener, "listener");
    }

    /** Reconciles interrupted state at startup and schedules a render when a newer verified backup exists. */
    public void start() {
        reconcileOnStart();
        if (needsRender()) {
            scheduler.after(Duration.ZERO, this::renderAndNotify);
        }
    }

    /** Schedules a render from the newest verified backup after a backup run completes. */
    public void triggerAfterBackup() {
        scheduler.after(Duration.ZERO, this::renderAndNotify);
    }

    /** Marks any unfinished attempt interrupted, cleans staging, and deletes unreferenced generation directories. */
    public void reconcileOnStart() {
        lock.lock();
        try {
            final Optional<TerrainManifest.Attempt> attempt = readAttemptQuietly();
            if (attempt.isPresent() && attempt.get().endedAt() == null) {
                deleteQuietly(mapsDir.resolve(TerrainManifest.STAGING_DIR));
                writeAttempt(
                        new TerrainManifest.Attempt(attempt.get().startedAt(), clock.instant(), false, "interrupted"));
                log.warn("interrupted terrain render reconciled on startup");
            }
            final TerrainManifest.Manifest manifest = readManifestOrEmpty();
            deleteOrphanGenerations(manifest);
        } catch (final IOException failure) {
            log.warn("terrain startup reconciliation failed: cause={}", failure.getMessage());
        } finally {
            lock.unlock();
        }
    }

    /** Returns whether the newest verified SMP backup is newer than the active generation's source timestamp. */
    public boolean needsRender() {
        lock.lock();
        try {
            final Optional<TerrainArchives.VerifiedArchive> newest =
                    TerrainArchives.newestVerifiedSmp(backupsDir, project);
            if (newest.isEmpty()) {
                return false;
            }
            final Optional<TerrainManifest.Generation> active =
                    readManifestOrEmpty().activeGeneration();
            return active.isEmpty()
                    || newest.get().sourceAt().isAfter(active.get().sourceAt());
        } catch (final IOException failure) {
            log.warn("terrain backup check failed: cause={}", failure.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    /** Renders from the newest verified backup and triggers the post-publish callback when published. */
    public RenderOutcome renderAndNotify() {
        final RenderOutcome outcome = renderFromNewestBackup();
        if (outcome.published()) {
            try {
                onPublished.run();
            } catch (final RuntimeException failure) {
                log.warn("post-publish terrain callback failed: cause={}", failure.getMessage());
            }
        }
        return outcome;
    }

    /** Renders, validates, and atomically publishes a new generation from the newest verified SMP backup archive. */
    public RenderOutcome renderFromNewestBackup() {
        lock.lock();
        try {
            pruneDueLocked();
            final Optional<TerrainArchives.VerifiedArchive> archive =
                    TerrainArchives.newestVerifiedSmp(backupsDir, project);
            if (archive.isEmpty()) {
                return new RenderOutcome(false, null, "no-verified-backup");
            }
            final TerrainManifest.Manifest manifest = readManifestOrEmpty();
            final Optional<TerrainManifest.Generation> active = manifest.activeGeneration();
            if (active.isPresent()
                    && !archive.get().sourceAt().isAfter(active.get().sourceAt())) {
                return new RenderOutcome(false, manifest.active(), "up-to-date");
            }
            return executeRender(archive.get());
        } catch (final IOException failure) {
            log.warn("terrain render setup failed: cause={}", failure.getMessage());
            return new RenderOutcome(false, null, shortReason(failure));
        } finally {
            lock.unlock();
        }
    }

    /** Executes {@code action} under the terrain lock with the active generation's tiles or the legacy root. */
    public <T> Optional<T> withActiveTiles(final Function<ActiveTiles, T> action) {
        lock.lock();
        try {
            final TerrainManifest.Manifest manifest = readManifestOrEmpty();
            final String world = overworldName.get();
            if (manifest.active() != null) {
                final Path tilesDir = mapsDir.resolve(TerrainManifest.GENERATIONS_DIR)
                        .resolve(manifest.active())
                        .resolve(world)
                        .resolve("tiles");
                if (!Files.isDirectory(tilesDir.resolve("1"))) {
                    return Optional.empty();
                }
                return Optional.ofNullable(action.apply(new ActiveTiles(manifest.active(), world, tilesDir)));
            }
            if (Files.isDirectory(mapsDir.resolve("1"))) {
                return Optional.ofNullable(action.apply(new ActiveTiles(null, world, mapsDir)));
            }
            return Optional.empty();
        } catch (final IOException failure) {
            log.warn("active terrain tiles unreadable: cause={}", failure.getMessage());
            return Optional.empty();
        } finally {
            lock.unlock();
        }
    }

    /** Deletes any withdrawn generation directories whose ten-minute grace window has elapsed. */
    public void pruneDue() {
        lock.lock();
        try {
            pruneDueLocked();
        } finally {
            lock.unlock();
        }
    }

    private RenderOutcome executeRender(final TerrainArchives.VerifiedArchive archive) {
        final Instant startedAt = clock.instant();
        final String id = TerrainManifest.generateId(startedAt, random);
        final String world = overworldName.get();
        final Path stagingRoot = mapsDir.resolve(TerrainManifest.STAGING_DIR).resolve(id);
        final Path sourceDir = stagingRoot.resolve("source");
        final Path rawRenderDir = stagingRoot.resolve("render");
        final Path stagedWorldDir = stagingRoot.resolve(world);
        try {
            Files.createDirectories(mapsDir);
            writeAttempt(new TerrainManifest.Attempt(startedAt, null, false, null));
            extractor.extract(archive.file(), sourceDir, renderTimeout);
            final Path worldDir = sourceDir.resolve(world);
            if (!Files.isDirectory(worldDir)) {
                return failAttempt(startedAt, stagingRoot, "missing-world");
            }
            renderer.render(worldDir, rawRenderDir, renderTimeout);
            final TerrainManifest.Manifest before = readManifestOrEmpty();
            final int playTiles = stageAndValidateTiles(rawRenderDir, stagedWorldDir, before, world);
            publishGeneration(id, world, archive.sourceAt(), playTiles, stagedWorldDir, before);
            writeAttempt(new TerrainManifest.Attempt(startedAt, clock.instant(), true, null));
            log.info(
                    "terrain generation published: generation={} world={} tiles={} source={}",
                    id,
                    world,
                    playTiles,
                    archive.sourceAt());
            return new RenderOutcome(true, id, null);
        } catch (final GateFailedException gate) {
            return failAttempt(startedAt, stagingRoot, gate.getMessage());
        } catch (final BlueMapRenderer.RenderTimeoutException timeout) {
            return failAttempt(startedAt, stagingRoot, "timeout");
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return failAttempt(startedAt, stagingRoot, "interrupted");
        } catch (final IOException | RuntimeException failure) {
            return failAttempt(startedAt, stagingRoot, shortReason(failure));
        } finally {
            deleteQuietly(stagingRoot);
        }
    }

    private int stageAndValidateTiles(
            final Path rawRenderDir,
            final Path stagedWorldDir,
            final TerrainManifest.Manifest before,
            final String world)
            throws IOException {
        final Path levelOne = rawRenderDir.resolve("1");
        if (!Files.isDirectory(levelOne)) {
            throw new GateFailedException("empty-render");
        }
        final Path stagedTiles = stagedWorldDir.resolve("tiles").resolve("1");
        final Path stagedColour = stagedWorldDir.resolve("colour").resolve("1");
        int playTiles = 0;
        boolean hasPlayPixel = false;
        final List<Path> files;
        try (Stream<Path> walk = Files.walk(levelOne)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        if (files.isEmpty()) {
            throw new GateFailedException("empty-render");
        }
        for (final Path file : files) {
            final Path relative = levelOne.relativize(file);
            final Optional<MapRender.TileCoord> coord = MapRender.parseTilePath(relative);
            if (coord.isEmpty()) {
                continue;
            }
            final Path nativeDest = stagedTiles.resolve(relative);
            final Path parent = nativeDest.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(file, nativeDest, StandardCopyOption.REPLACE_EXISTING);
            final Path colourDest = stagedColour
                    .resolve(Integer.toString(coord.get().x()))
                    .resolve(coord.get().z() + ".png");
            try {
                if (MapRender.extractColourPlane(
                        file, colourDest, coord.get().x(), coord.get().z(), MapArea.PLAY)) {
                    hasPlayPixel = true;
                }
            } catch (final IOException invalidTile) {
                throw new GateFailedException("invalid-tile");
            }
            if (TerrainManifest.PLAY_BOUNDS.containsTile(
                    coord.get().x(), coord.get().z())) {
                playTiles++;
            }
        }
        if (playTiles == 0 || !hasPlayPixel) {
            throw new GateFailedException("empty-render");
        }
        final int previousTiles = previousPlayTiles(before, world);
        if (previousTiles > 0 && playTiles * 100 < previousTiles * MIN_COVERAGE_PERCENT) {
            throw new GateFailedException("coverage-dropped");
        }
        return playTiles;
    }

    private void publishGeneration(
            final String id,
            final String world,
            final Instant sourceAt,
            final int playTiles,
            final Path stagedWorldDir,
            final TerrainManifest.Manifest before)
            throws IOException {
        final Instant renderedAt = clock.instant();
        final Path genDir = mapsDir.resolve(TerrainManifest.GENERATIONS_DIR).resolve(id);
        Files.createDirectories(genDir);
        Files.move(stagedWorldDir, genDir.resolve(world), StandardCopyOption.REPLACE_EXISTING);

        final Map<String, TerrainManifest.Generation> nextGenerations = new LinkedHashMap<>(before.generations());
        nextGenerations.put(
                id,
                new TerrainManifest.Generation(
                        sourceAt,
                        renderedAt,
                        Map.of(world, new TerrainManifest.World(TerrainManifest.PLAY_BOUNDS, playTiles))));
        final List<String> withdrawn = retainGenerations(nextGenerations, id, renderedAt);
        final TerrainManifest.Manifest updated =
                new TerrainManifest.Manifest(TerrainManifest.VERSION, id, nextGenerations, before.cadenceHours());
        writeAtomic(mapsDir.resolve(TerrainManifest.MANIFEST_FILE), TerrainManifest.encode(updated));

        if (!withdrawn.isEmpty()) {
            for (final String oldId : withdrawn) {
                withdrawnAt.put(oldId, renderedAt);
            }
            scheduler.after(WITHDRAWAL_GRACE, this::pruneDue);
        }
    }

    private static List<String> retainGenerations(
            final Map<String, TerrainManifest.Generation> generations, final String active, final Instant now) {
        final Set<String> newestTwo = generations.entrySet().stream()
                .sorted(Map.Entry.<String, TerrainManifest.Generation>comparingByValue(
                                Comparator.comparing(TerrainManifest.Generation::renderedAt))
                        .reversed())
                .limit(KEEP_NEWEST)
                .map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toSet());
        final Instant cutoff = now.minus(RETENTION_AGE);
        final List<String> withdrawn = generations.entrySet().stream()
                .filter(entry -> !entry.getKey().equals(active)
                        && !newestTwo.contains(entry.getKey())
                        && entry.getValue().renderedAt().isBefore(cutoff))
                .map(Map.Entry::getKey)
                .toList();
        withdrawn.forEach(generations::remove);
        return withdrawn;
    }

    private void pruneDueLocked() {
        final Instant now = clock.instant();
        final List<String> due = withdrawnAt.entrySet().stream()
                .filter(entry -> !now.isBefore(entry.getValue().plus(WITHDRAWAL_GRACE)))
                .map(Map.Entry::getKey)
                .toList();
        for (final String id : due) {
            deleteQuietly(mapsDir.resolve(TerrainManifest.GENERATIONS_DIR).resolve(id));
            withdrawnAt.remove(id);
            log.info("withdrawn terrain generation deleted: generation={}", id);
        }
    }

    private void deleteOrphanGenerations(final TerrainManifest.Manifest manifest) throws IOException {
        final Path generationsDir = mapsDir.resolve(TerrainManifest.GENERATIONS_DIR);
        if (!Files.isDirectory(generationsDir)) {
            return;
        }
        final Set<String> kept = new HashSet<>(manifest.generations().keySet());
        kept.addAll(withdrawnAt.keySet());
        try (Stream<Path> entries = Files.list(generationsDir)) {
            for (final Path entry : entries.toList()) {
                final String name = entry.getFileName().toString();
                if (!kept.contains(name)) {
                    deleteQuietly(entry);
                    log.info("orphan terrain generation removed: generation={}", name);
                }
            }
        }
    }

    private RenderOutcome failAttempt(final Instant startedAt, final Path stagingRoot, final @Nullable String reason) {
        deleteQuietly(stagingRoot);
        final String safeReason = reason == null || reason.isBlank() ? "render-failed" : reason;
        try {
            writeAttempt(new TerrainManifest.Attempt(startedAt, clock.instant(), false, safeReason));
        } catch (final IOException unwritable) {
            log.warn("terrain attempt not recorded: cause={}", unwritable.getMessage());
        }
        log.warn("terrain render failed, active generation kept: reason={}", safeReason);
        return new RenderOutcome(false, null, safeReason);
    }

    private static int previousPlayTiles(final TerrainManifest.Manifest manifest, final String world) {
        return manifest.activeGeneration()
                .map(gen -> gen.worlds().get(world))
                .map(TerrainManifest.World::tiles)
                .orElse(0);
    }

    private TerrainManifest.Manifest readManifestOrEmpty() throws IOException {
        return TerrainManifest.readManifest(mapsDir).orElseGet(TerrainManifest.Manifest::empty);
    }

    private Optional<TerrainManifest.Attempt> readAttemptQuietly() {
        try {
            return TerrainManifest.readAttempt(mapsDir);
        } catch (final IOException unreadable) {
            log.warn("terrain attempt unreadable: cause={}", unreadable.getMessage());
            return Optional.empty();
        }
    }

    private void writeAttempt(final TerrainManifest.Attempt attempt) throws IOException {
        writeAtomic(mapsDir.resolve(TerrainManifest.ATTEMPT_FILE), TerrainManifest.encode(attempt));
    }

    private static void writeAtomic(final Path target, final String content) throws IOException {
        final Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        final Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (final AtomicMoveNotSupportedException fallback) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(final Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (final Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (final IOException ignored) {
            log.warn("terrain directory cleanup incomplete: path={}", root);
        }
    }

    private static String shortReason(final Throwable failure) {
        final String message = failure.getMessage();
        if (message == null || message.isBlank()) {
            return "render-failed";
        }
        return message.length() > 120 ? message.substring(0, 120) : message;
    }

    private static final class GateFailedException extends IOException {
        private GateFailedException(final String reason) {
            super(reason);
        }
    }
}
