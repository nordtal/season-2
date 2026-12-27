package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import eu.nordtal.season.common.map.TerrainManifest;
import eu.nordtal.season.packbuilder.map.MapArea;
import eu.nordtal.season.packbuilder.map.MapRender;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies terrain bounds, withdrawn generations, single-flight rendering and seamless tile edges. */
final class TerrainServiceTest {

    private static final String ACTIVE_GEN = "20261206T205008Z-ad47";
    private static final String WITHDRAWN_GEN = "20261205T205008Z-1111";

    @Test
    void returns404OutsideBoundsAnd410ForWithdrawnGeneration(@TempDir final Path temp) throws Exception {
        final Path tilesDir = temp.resolve("tiles");
        final Path cacheDir = temp.resolve("cache");
        writeGeneration(tilesDir, ACTIVE_GEN, new TerrainManifest.Bounds(0, 0, 1000, 1000));

        try (TerrainService service = new TerrainService(tilesDir, cacheDir, "nordtal", ctx -> true, null)) {
            assertEquals(404, service.resolveTile(ACTIVE_GEN, 1, -1, 0).status());
            assertEquals(404, service.resolveTile(ACTIVE_GEN, 1, 2, 0).status());
            assertEquals(404, service.resolveTile(ACTIVE_GEN, 3, 0, 0).status());
            assertEquals(404, service.resolveTile("bad-gen", 1, 0, 0).status());
            assertEquals(410, service.resolveTile(WITHDRAWN_GEN, 1, 0, 0).status());
            assertEquals(200, service.resolveTile(ACTIVE_GEN, 1, 0, 0).status());
        }
    }

    @Test
    void returns503WhenRenderingFailsOnCorruptSourceTile(@TempDir final Path temp) throws Exception {
        final Path tilesDir = temp.resolve("tiles");
        final Path cacheDir = temp.resolve("cache");
        writeGeneration(tilesDir, ACTIVE_GEN, new TerrainManifest.Bounds(0, 0, 1000, 1000));
        final Path corrupt = tilesDir.resolve(TerrainManifest.GENERATIONS_DIR)
                .resolve(ACTIVE_GEN)
                .resolve("nordtal")
                .resolve("tiles")
                .resolve("1")
                .resolve(MapRender.path("x", 0))
                .resolve(MapRender.path("z", 0) + ".png");
        Files.writeString(corrupt, "not a png", StandardCharsets.UTF_8);

        try (TerrainService service = new TerrainService(tilesDir, cacheDir, "nordtal", ctx -> true, null)) {
            assertEquals(503, service.resolveTile(ACTIVE_GEN, 1, 0, 0).status());
        }
    }

    @Test
    void computesOnceForParallelRequestsOfSameTile(@TempDir final Path temp) throws Exception {
        final Path tilesDir = temp.resolve("tiles");
        final Path cacheDir = temp.resolve("cache");
        writeGeneration(tilesDir, ACTIVE_GEN, new TerrainManifest.Bounds(0, 0, 1000, 1000));

        try (TerrainService service = new TerrainService(tilesDir, cacheDir, "nordtal", ctx -> true, null)) {
            final int callers = 6;
            final CountDownLatch ready = new CountDownLatch(callers);
            final CountDownLatch go = new CountDownLatch(1);
            final List<Thread> threads = new ArrayList<>();
            final AtomicReference<Throwable> failure = new AtomicReference<>();
            for (int i = 0; i < callers; i++) {
                final Thread thread = new Thread(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        final TerrainService.TileResult result = service.resolveTile(ACTIVE_GEN, 1, 0, 0);
                        assertEquals(200, result.status());
                        assertNotNull(result.png());
                    } catch (final Throwable error) {
                        failure.compareAndSet(null, error);
                    }
                });
                thread.start();
                threads.add(thread);
            }
            ready.await();
            go.countDown();
            for (final Thread thread : threads) {
                thread.join();
            }
            if (failure.get() != null) {
                throw new AssertionError(failure.get());
            }
            assertEquals(1, service.renderCount());
        }
    }

    @Test
    void tileEdgesMatchOneLargeRenderedImageExactly(@TempDir final Path temp) throws Exception {
        final Path tilesDir = temp.resolve("tiles");
        writeGeneration(tilesDir, ACTIVE_GEN, new TerrainManifest.Bounds(0, 0, 1000, 1000));
        final Path sourceTiles = tilesDir.resolve(TerrainManifest.GENERATIONS_DIR)
                .resolve(ACTIVE_GEN)
                .resolve("nordtal")
                .resolve("tiles");

        final BufferedImage whole =
                MapRender.draw(sourceTiles, new MapArea(0, 0, 1000), List.of(1)).get(1);
        assertNotNull(whole);

        final BufferedImage east =
                ImageIO.read(new ByteArrayInputStream(TerrainService.renderTilePng(sourceTiles, 1, 1, 0)));
        final BufferedImage south =
                ImageIO.read(new ByteArrayInputStream(TerrainService.renderTilePng(sourceTiles, 1, 0, 1)));
        assertNotNull(east);
        assertNotNull(south);

        for (int z = 0; z < TerrainManifest.TILE_SIZE; z++) {
            assertEquals(whole.getRGB(500, z), east.getRGB(0, z), "east seam pixel mismatch at z=" + z);
            assertEquals(whole.getRGB(501, z), east.getRGB(1, z), "east neighbour mismatch at z=" + z);
        }
        for (int x = 0; x < TerrainManifest.TILE_SIZE; x++) {
            assertEquals(whole.getRGB(x, 500), south.getRGB(x, 0), "south seam pixel mismatch at x=" + x);
            assertEquals(whole.getRGB(x, 501), south.getRGB(x, 1), "south neighbour mismatch at x=" + x);
        }
    }

    private static void writeGeneration(final Path tilesDir, final String genId, final TerrainManifest.Bounds bounds)
            throws IOException {
        final Path sourceRoot = tilesDir.resolve(TerrainManifest.GENERATIONS_DIR)
                .resolve(genId)
                .resolve("nordtal")
                .resolve("tiles")
                .resolve("1");
        writeNativeTile(sourceRoot, 0, 0);
        writeNativeTile(sourceRoot, 1, 0);
        writeNativeTile(sourceRoot, 0, 1);
        writeNativeTile(sourceRoot, 1, 1);

        final Instant now = Instant.parse("2026-12-06T21:00:00Z");
        final TerrainManifest.Manifest manifest = new TerrainManifest.Manifest(
                TerrainManifest.VERSION,
                genId,
                Map.of(
                        genId,
                        new TerrainManifest.Generation(
                                now, now, Map.of("nordtal", new TerrainManifest.World(bounds, 4)))),
                24);
        Files.createDirectories(tilesDir);
        Files.writeString(
                tilesDir.resolve(TerrainManifest.MANIFEST_FILE),
                TerrainManifest.encode(manifest),
                StandardCharsets.UTF_8);
    }

    private static void writeNativeTile(final Path levelOneDir, final int tx, final int tz) throws IOException {
        final BufferedImage img = new BufferedImage(
                TerrainManifest.TILE_SIZE, TerrainManifest.MIN_TILE_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        for (int z = 0; z < TerrainManifest.TILE_SIZE; z++) {
            for (int x = 0; x < TerrainManifest.TILE_SIZE; x++) {
                final int wx = tx * TerrainManifest.TILE_SIZE + x;
                final int wz = tz * TerrainManifest.TILE_SIZE + z;
                final int height = 64 + ((wx * 3 + wz * 5) % 23);
                img.setRGB(x, z, 0xFF4C8A3D);
                final int encodedHeight = height < 0 ? height + 0xFFFF : height;
                final int meta = 0xFF000000 | ((encodedHeight >> 8 & 0xFF) << 8) | (encodedHeight & 0xFF);
                img.setRGB(x, TerrainManifest.META_ROW + z, meta);
            }
        }
        final Path file = levelOneDir.resolve(MapRender.path("x", tx)).resolve(MapRender.path("z", tz) + ".png");
        final Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        ImageIO.write(img, "png", file.toFile());
    }
}
