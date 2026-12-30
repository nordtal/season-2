package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Verifies 8x8 NPC head cropping with and without hat overlays and rejection of broken skins. */
final class NpcHeadServiceTest {

    @Test
    void cropsFaceWithoutHatOverlay() throws Exception {
        final BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                skin.setRGB(8 + x, 8 + y, 0xFF336699);
            }
        }
        final Optional<byte[]> cropped = NpcHeadService.cropHead(toPng(skin));
        assertTrue(cropped.isPresent());
        final BufferedImage head = ImageIO.read(new ByteArrayInputStream(cropped.get()));
        assertNotNull(head);
        assertEquals(8, head.getWidth());
        assertEquals(8, head.getHeight());
        assertEquals(0xFF336699, head.getRGB(0, 0));
        assertEquals(0xFF336699, head.getRGB(7, 7));
    }

    @Test
    void compositesHatOverlayOverFace() throws Exception {
        final BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                skin.setRGB(8 + x, 8 + y, 0xFF336699);
            }
        }
        skin.setRGB(40, 8, 0xFFA83232);
        final Optional<byte[]> cropped = NpcHeadService.cropHead(toPng(skin));
        assertTrue(cropped.isPresent());
        final BufferedImage head = ImageIO.read(new ByteArrayInputStream(cropped.get()));
        assertNotNull(head);
        assertEquals(0xFFA83232, head.getRGB(0, 0));
        assertEquals(0xFF336699, head.getRGB(1, 0));
    }

    @Test
    void rejectsBrokenAndTooSmallSkinImages() throws Exception {
        assertTrue(NpcHeadService.cropHead(null).isEmpty());
        assertTrue(NpcHeadService.cropHead(new byte[0]).isEmpty());
        assertTrue(NpcHeadService.cropHead("not-a-png".getBytes(StandardCharsets.UTF_8))
                .isEmpty());

        final BufferedImage tiny = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        assertTrue(NpcHeadService.cropHead(toPng(tiny)).isEmpty());
    }

    @Test
    void cachesOnlyValidHeadsAndRetriesAfterErrorOrMissingSkin() throws Exception {
        final UUID skinId = UUID.randomUUID();
        final BufferedImage skin = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        skin.setRGB(8, 8, 0xFF336699);
        final byte[] validPng = toPng(skin);
        final AtomicInteger calls = new AtomicInteger();

        final NpcHeadService service = new NpcHeadService(ctx -> true, () -> Set.of(skinId), id -> {
            final int attempt = calls.incrementAndGet();
            if (attempt == 1) {
                throw new IllegalStateException("database error");
            }
            if (attempt == 2) {
                return Optional.empty();
            }
            return Optional.of(validPng);
        });

        assertEquals(503, service.resolveHead(skinId).status());
        assertEquals(404, service.resolveHead(skinId).status());
        final NpcHeadService.HeadResult loaded = service.resolveHead(skinId);
        assertEquals(200, loaded.status());
        assertNotNull(loaded.png());
        assertEquals(200, service.resolveHead(skinId).status());
        assertEquals(3, calls.get());
    }

    private static byte[] toPng(final BufferedImage image) throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
