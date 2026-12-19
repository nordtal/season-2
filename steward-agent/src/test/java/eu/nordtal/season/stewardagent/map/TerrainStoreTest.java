package eu.nordtal.season.stewardagent.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.ComposeFile;
import eu.nordtal.season.common.RepositoryRoot;
import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.packbuilder.map.MapRender;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TerrainStoreTest {

    private static final String PROJECT = "nordtal-s2";

    @TempDir
    Path mapsDir;

    @TempDir
    Path backupsDir;

    private final ManualScheduler scheduler = new ManualScheduler();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T05:10:00Z"));

    private TerrainStore store(final String overworld, final BlueMapRenderer renderer) {
        return new TerrainStore(
                mapsDir,
                backupsDir,
                PROJECT,
                () -> overworld,
                (archive, targetDir, timeout) -> {
                    final Path worldDir = targetDir.resolve(overworld);
                    Files.createDirectories(worldDir);
                    Files.writeString(worldDir.resolve("level.dat"), "stub", StandardCharsets.UTF_8);
                },
                renderer,
                scheduler,
                clock,
                new SecureRandom(),
                Duration.ofMinutes(5));
    }

    private Path writeArchive(final String stamp, final boolean unverified) throws IOException {
        final Path file = backupsDir.resolve(PROJECT + "_mc-smp-" + stamp + ".tar.zst");
        Files.writeString(file, "archive-" + stamp, StandardCharsets.UTF_8);
        if (unverified) {
            Files.writeString(
                    file.resolveSibling(file.getFileName() + TerrainArchives.UNVERIFIED_MARK),
                    "{}",
                    StandardCharsets.UTF_8);
        }
        return file;
    }

    private static void writeLowResTile(final Path tilesRoot, final int tx, final int tz, final int colour)
            throws IOException {
        final BufferedImage image =
                new BufferedImage(MapRender.TILE + 1, MapRender.META + MapRender.TILE + 1, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < MapRender.TILE; z++) {
            for (int x = 0; x < MapRender.TILE; x++) {
                image.setRGB(x, z, colour);
                image.setRGB(x, MapRender.META + z, 0xFF0F0040);
            }
        }
        final Path file =
                tilesRoot.resolve("1").resolve(MapRender.path("x", tx)).resolve(MapRender.path("z", tz) + ".png");
        Files.createDirectories(file.getParent());
        ImageIO.write(image, "png", file.toFile());
    }

    @Test
    void publishesVerifiedBackupGenerationWithNativeAndColourTilesAndSkipsUnverifiedArchive() throws IOException {
        writeArchive("20261204T034500Z", false);
        writeArchive("20261204T044500Z", true);

        final TerrainStore store = store("nordtal", (worldDir, tilesOut, timeout) -> {
            writeLowResTile(tilesOut, 0, 0, 0xFF338844);
            writeLowResTile(tilesOut, 19, 0, 0xFF449955);
        });
        final TerrainStore.RenderOutcome outcome = store.renderFromNewestBackup();

        assertTrue(outcome.published());
        final String genId = outcome.generation();
        assertNotNull(genId);
        assertTrue(TerrainManifest.isValidGenerationId(genId));

        final TerrainManifest.Manifest manifest =
                TerrainManifest.readManifest(mapsDir).orElseThrow();
        assertEquals(genId, manifest.active());
        final TerrainManifest.Generation gen = manifest.generations().get(genId);
        assertNotNull(gen);
        assertEquals(Instant.parse("2026-12-04T03:45:00Z"), gen.sourceAt());
        assertEquals(2, gen.worlds().get("nordtal").tiles());

        final Path genWorld = mapsDir.resolve("generations").resolve(genId).resolve("nordtal");
        assertTrue(Files.isRegularFile(genWorld.resolve("tiles/1/x1/9/z0.png")));
        assertTrue(Files.isRegularFile(genWorld.resolve("colour/1/19/0.png")));
        final BufferedImage colour =
                ImageIO.read(genWorld.resolve("colour/1/19/0.png").toFile());
        assertEquals(500, colour.getWidth());
        assertEquals(500, colour.getHeight());
        assertFalse(Files.exists(mapsDir.resolve("staging").resolve(genId)));

        final TerrainManifest.Attempt attempt =
                TerrainManifest.readAttempt(mapsDir).orElseThrow();
        assertTrue(attempt.ok());
        assertNull(attempt.reason());
    }

    @Test
    void failedTimeoutOrEmptyRenderOrMissingInPlayTilesKeepsPreviousActiveGeneration() throws IOException {
        writeArchive("20261204T034500Z", false);
        final AtomicReference<BlueMapRenderer> delegate = new AtomicReference<>((worldDir, tilesOut, timeout) -> {
            for (int x = 0; x < 10; x++) {
                writeLowResTile(tilesOut, x, 0, 0xFF338844);
            }
        });
        final TerrainStore store = store("nordtal", (w, t, d) -> delegate.get().render(w, t, d));

        final String first = store.renderFromNewestBackup().generation();
        assertNotNull(first);

        // Forced timeout preserves active generation and writes failed attempt.
        clock.advance(Duration.ofHours(1));
        writeArchive("20261204T044500Z", false);
        delegate.set((w, t, d) -> {
            throw new BlueMapRenderer.RenderTimeoutException("timeout");
        });
        final TerrainStore.RenderOutcome timedOut = store.renderFromNewestBackup();
        assertFalse(timedOut.published());
        assertEquals("timeout", timedOut.reason());
        assertEquals(first, TerrainManifest.readManifest(mapsDir).orElseThrow().active());
        assertEquals(
                "timeout", TerrainManifest.readAttempt(mapsDir).orElseThrow().reason());

        // Empty render is refused by completeness gate.
        clock.advance(Duration.ofMinutes(10));
        writeArchive("20261204T054500Z", false);
        delegate.set((w, t, d) -> Files.createDirectories(t.resolve("1")));
        final TerrainStore.RenderOutcome empty = store.renderFromNewestBackup();
        assertFalse(empty.published());
        assertEquals("empty-render", empty.reason());
        assertEquals(first, TerrainManifest.readManifest(mapsDir).orElseThrow().active());

        // Missing in-play tiles cannot be masked by unrelated out-of-play tiles.
        clock.advance(Duration.ofMinutes(10));
        writeArchive("20261204T064500Z", false);
        delegate.set((w, t, d) -> {
            for (int x = 0; x < 5; x++) {
                writeLowResTile(t, x, 0, 0xFF338844);
            }
            for (int x = 20; x < 30; x++) {
                writeLowResTile(t, x, 0, 0xFF338844);
            }
        });
        final TerrainStore.RenderOutcome dropped = store.renderFromNewestBackup();
        assertFalse(dropped.published());
        assertEquals("coverage-dropped", dropped.reason());
        assertEquals(first, TerrainManifest.readManifest(mapsDir).orElseThrow().active());
    }

    @Test
    void skipsRenderingWhenNewestVerifiedBackupIsNotNewerThanActiveGeneration() throws IOException {
        writeArchive("20261204T034500Z", false);
        final java.util.concurrent.atomic.AtomicInteger renders = new java.util.concurrent.atomic.AtomicInteger();
        final TerrainStore store = store("nordtal", (w, t, d) -> {
            renders.incrementAndGet();
            writeLowResTile(t, 0, 0, 0xFF338844);
        });

        final TerrainStore.RenderOutcome first = store.renderFromNewestBackup();
        assertTrue(first.published());
        assertEquals(1, renders.get());

        // Calling again with no newer archive must skip without invoking BlueMap.
        final TerrainStore.RenderOutcome second = store.renderFromNewestBackup();
        assertFalse(second.published());
        assertEquals("up-to-date", second.reason());
        assertEquals(first.generation(), second.generation());
        assertEquals(1, renders.get());
    }

    @Test
    void blueMapRendererReadsDeployRenderConfAndDrainsLargeSubprocessOutput() throws Exception {
        final Path workDir = mapsDir.resolve("bluemap-work");
        final Path configDir = workDir.resolve("config");
        final Path mapsConfDir = configDir.resolve("maps");
        final Path webroot = workDir.resolve("web");
        Files.createDirectories(mapsConfDir);
        Files.createDirectories(webroot);
        final Path renderConf = eu.nordtal.season.common.RepositoryRoot.resolve("deploy/bluemap/render.conf");

        BlueMapRenderer.writeConfigs(configDir, mapsConfDir, webroot, mapsDir.resolve("world"), renderConf);
        final String written = Files.readString(mapsConfDir.resolve("nordtal.conf"), StandardCharsets.UTF_8);
        assertTrue(written.contains("ignore-missing-light-data: false"));
        assertTrue(written.contains("enable-hires: false"));
        final String storageConf =
                Files.readString(configDir.resolve("storages").resolve("file.conf"), StandardCharsets.UTF_8);
        assertTrue(storageConf.contains("storage-type: file"));
        assertTrue(storageConf.contains(
                "root: \"" + webroot.resolve("maps").toAbsolutePath().toString().replace("\\", "/") + "\""));
        final String webappConf = Files.readString(configDir.resolve("webapp.conf"), StandardCharsets.UTF_8);
        assertTrue(webappConf.contains("enabled: false"));

        // Child runs inside workDir and printing > 256 KB to stdout and stderr must finish without pipe deadlock.
        final Path logFile = workDir.resolve("bluemap.log");
        BlueMapRenderer.runProcess(
                java.util.List.of(
                        "sh", "-c", "pwd; yes 'bluemap progress line 0123456789' | head -c 300000; echo err >&2"),
                workDir,
                logFile,
                Duration.ofSeconds(10));
        assertTrue(Files.size(logFile) >= 300_000L);
        assertEquals(
                workDir.toRealPath().toString(),
                Files.readAllLines(logFile, StandardCharsets.UTF_8).getFirst());
    }

    @Test
    void retentionWithdrawsGenerationsOlderThan48HoursOutsideNewestTwoAndDeletesAfterTenMinutes() throws IOException {
        writeArchive("20261201T034500Z", false);
        final TerrainStore store = store("nordtal", (w, t, d) -> writeLowResTile(t, 0, 0, 0xFF338844));

        final String gen1 = store.renderFromNewestBackup().generation();
        assertNotNull(gen1);

        clock.advance(Duration.ofHours(30));
        writeArchive("20261202T094500Z", false);
        final String gen2 = store.renderFromNewestBackup().generation();
        assertNotNull(gen2);

        clock.advance(Duration.ofHours(20));
        writeArchive("20261203T054500Z", false);
        final String gen3 = store.renderFromNewestBackup().generation();
        assertNotNull(gen3);
        assertNotEquals(gen1, gen2);
        assertNotEquals(gen2, gen3);

        final TerrainManifest.Manifest manifest =
                TerrainManifest.readManifest(mapsDir).orElseThrow();
        assertEquals(gen3, manifest.active());
        assertFalse(manifest.generations().containsKey(gen1), "gen1 is older than 48h and outside newest 2");
        assertTrue(manifest.generations().containsKey(gen2));
        assertTrue(manifest.generations().containsKey(gen3));

        // Directory stays on disk during the 10-minute grace window.
        assertTrue(Files.isDirectory(mapsDir.resolve("generations").resolve(gen1)));
        clock.advance(Duration.ofMinutes(9));
        store.pruneDue();
        assertTrue(Files.isDirectory(mapsDir.resolve("generations").resolve(gen1)));

        // Deleted once 10 minutes have elapsed.
        clock.advance(Duration.ofMinutes(1));
        store.pruneDue();
        assertFalse(Files.exists(mapsDir.resolve("generations").resolve(gen1)));
        assertTrue(Files.isDirectory(mapsDir.resolve("generations").resolve(gen2)));
    }

    @Test
    void startupReconciliationMarksInterruptedAttemptCleansStagingAndDeletesOrphans() throws IOException {
        final Path staging = mapsDir.resolve("staging/20261204T040000Z-aaaa");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve("partial"), "x", StandardCharsets.UTF_8);
        final Path orphan = mapsDir.resolve("generations/20261203T040000Z-bbbb/nordtal");
        Files.createDirectories(orphan);
        Files.writeString(
                mapsDir.resolve(TerrainManifest.ATTEMPT_FILE),
                TerrainManifest.encode(
                        new TerrainManifest.Attempt(Instant.parse("2026-12-04T04:00:00Z"), null, false, null)),
                StandardCharsets.UTF_8);

        final TerrainStore store = store("nordtal", (w, t, d) -> {});
        store.reconcileOnStart();

        final TerrainManifest.Attempt attempt =
                TerrainManifest.readAttempt(mapsDir).orElseThrow();
        assertFalse(attempt.ok());
        assertEquals("interrupted", attempt.reason());
        assertNotNull(attempt.endedAt());
        assertFalse(Files.exists(staging));
        assertFalse(Files.exists(mapsDir.resolve("generations/20261203T040000Z-bbbb")));
    }

    @Test
    void stewardAgentPackagesPinnedBlueMapCliAndRenderConf() {
        final String dockerfile = RepositoryRoot.read("deploy/jvm/Dockerfile");
        final List<String> admitted =
                RepositoryRoot.read(".dockerignore").lines().map(String::strip).toList();
        assertTrue(
                admitted.contains("!" + AgentWire.SERVICE + "/build/image/bluemap-cli.jar"),
                "/.dockerignore must admit steward-agent's pinned BlueMap CLI jar.");
        assertTrue(
                admitted.contains("!" + AgentWire.SERVICE + "/build/image/bluemap"),
                "/.dockerignore must admit steward-agent's BlueMap render.conf.");
        final String agentStage = stage(dockerfile, AgentWire.SERVICE);
        assertTrue(
                agentStage.contains("COPY steward-agent/build/image/bluemap-cli.jar /app/bluemap-cli.jar"),
                "steward-agent stage must package the pinned BlueMap CLI jar.");
        assertTrue(
                agentStage.contains("COPY steward-agent/build/image/bluemap/render.conf /app/bluemap/render.conf"),
                "steward-agent stage must package deploy/bluemap/render.conf.");
        assertTrue(
                RepositoryRoot.read("deploy/bluemap/render.conf").contains("ignore-missing-light-data: false"),
                "deploy/bluemap/render.conf must set ignore-missing-light-data: false.");
        assertTrue(
                RepositoryRoot.read("gradle/libs.versions.toml")
                        .contains("bluemap-cli = \"" + BlueMapRenderer.PINNED_VERSION + "\""),
                "gradle/libs.versions.toml must pin bluemap-cli to BlueMapRenderer.PINNED_VERSION.");
    }

    @Test
    void blueMapCliCommandBoundsHeapAndMetaspaceWithinContainerHeadroom() {
        final List<String> command =
                BlueMapRenderer.cliCommand(mapsDir.resolve("bluemap-cli.jar"), mapsDir.resolve("config"));
        assertTrue(command.contains("-Xmx" + BlueMapRenderer.CHILD_HEAP_MB + "m"), String.valueOf(command));
        assertTrue(
                command.contains("-XX:MaxMetaspaceSize=" + BlueMapRenderer.CHILD_METASPACE_MB + "m"),
                String.valueOf(command));
        final String memLimit =
                ComposeFile.get().service(AgentWire.SERVICE).text("mem_limit").orElseThrow();
        final long containerMiB = Long.parseLong(memLimit.substring(0, memLimit.length() - 1))
                * (memLimit.endsWith("g") || memLimit.endsWith("G") ? 1024L : 1L);
        assertTrue(
                BlueMapRenderer.CHILD_HEAP_MB + BlueMapRenderer.CHILD_METASPACE_MB <= containerMiB / 2,
                "BlueMap child ceiling must leave at least half of " + memLimit + " for steward-agent itself");
    }

    private static String stage(final String dockerfile, final String name) {
        final StringBuilder lines = new StringBuilder();
        boolean inside = false;
        for (final String line : dockerfile.lines().toList()) {
            if (line.startsWith("FROM ")) {
                inside = line.strip().equals("FROM jvm AS " + name);
            }
            if (inside) {
                lines.append(line).append('\n');
            }
        }
        return lines.toString();
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(final Instant start) {
            this.current = start;
        }

        void advance(final Duration by) {
            current = current.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
