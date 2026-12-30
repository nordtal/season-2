package eu.nordtal.season.map;

import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Crops 8x8 NPC faces with hat overlays from stored skins and serves only listed NPC skins. */
public final class NpcHeadService {

    private static final Logger log = LoggerFactory.getLogger(NpcHeadService.class);

    private static final String IMMUTABLE_CACHE = "private, immutable, max-age=31536000";
    private static final String NO_STORE = "no-store";
    private static final int HEAD_SIZE = 8;
    private static final int FACE_X = 8;
    private static final int FACE_Y = 8;
    private static final int HAT_X = 40;
    private static final int HAT_Y = 8;
    private static final int MIN_WIDTH = HAT_X + HEAD_SIZE;
    private static final int MIN_HEIGHT = FACE_Y + HEAD_SIZE;

    /** Result of resolving one NPC head PNG request. */
    static final class HeadResult {

        private final int status;
        private final byte @Nullable [] png;

        private HeadResult(final int status, final byte @Nullable [] png) {
            this.status = status;
            this.png = png;
        }

        int status() {
            return status;
        }

        byte @Nullable [] png() {
            return png;
        }
    }

    private final Predicate<Context> allowed;
    private final Supplier<Set<UUID>> allowedSkins;
    private final Function<UUID, Optional<byte[]>> skinLoader;
    private final Map<UUID, byte[]> cache = new ConcurrentHashMap<>();

    public NpcHeadService(
            final Predicate<Context> allowed,
            final Supplier<Set<UUID>> allowedSkins,
            final Function<UUID, Optional<byte[]>> skinLoader) {
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.allowedSkins = Objects.requireNonNull(allowedSkins, "allowedSkins");
        this.skinLoader = Objects.requireNonNull(skinLoader, "skinLoader");
    }

    /** Registers {@code GET /api/map/npc-head/{skin}.png}. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/map/npc-head/{skin}.png", this::serve);
    }

    /** Crops the 8x8 face at (8,8) and composites the hat overlay at (40,8) over it. */
    public static Optional<byte[]> cropHead(final byte @Nullable [] skinPng) {
        if (skinPng == null || skinPng.length == 0) {
            return Optional.empty();
        }
        final @Nullable BufferedImage source;
        try {
            source = ImageIO.read(new ByteArrayInputStream(skinPng));
        } catch (final IOException | RuntimeException broken) {
            return Optional.empty();
        }
        if (source == null || source.getWidth() < MIN_WIDTH || source.getHeight() < MIN_HEIGHT) {
            return Optional.empty();
        }
        final BufferedImage head = new BufferedImage(HEAD_SIZE, HEAD_SIZE, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D g = head.createGraphics();
        try {
            g.setComposite(AlphaComposite.SrcOver);
            g.drawImage(
                    source, 0, 0, HEAD_SIZE, HEAD_SIZE, FACE_X, FACE_Y, FACE_X + HEAD_SIZE, FACE_Y + HEAD_SIZE, null);
            g.drawImage(source, 0, 0, HEAD_SIZE, HEAD_SIZE, HAT_X, HAT_Y, HAT_X + HEAD_SIZE, HAT_Y + HEAD_SIZE, null);
        } finally {
            g.dispose();
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        try {
            ImageIO.write(head, "png", out);
        } catch (final IOException impossible) {
            return Optional.empty();
        }
        return Optional.of(out.toByteArray());
    }

    /** Resolves a cropped NPC head PNG, caching only valid images and never empty or failed loads. */
    HeadResult resolveHead(final UUID skinId) {
        if (!allowedSkins.get().contains(skinId)) {
            return new HeadResult(404, null);
        }
        final byte @Nullable [] cached = cache.get(skinId);
        if (cached != null) {
            return new HeadResult(200, cached);
        }
        final Optional<byte[]> raw;
        try {
            raw = skinLoader.apply(skinId);
        } catch (final RuntimeException error) {
            log.warn("could not read npc_skin {}: {}", skinId, error.getMessage());
            return new HeadResult(503, null);
        }
        final Optional<byte[]> cropped = raw.flatMap(NpcHeadService::cropHead);
        if (cropped.isEmpty()) {
            return new HeadResult(404, null);
        }
        final byte[] png = cropped.get();
        cache.put(skinId, png);
        return new HeadResult(200, png);
    }

    private void serve(final Context ctx) {
        if (!allowed.test(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final UUID skinId;
        try {
            skinId = UUID.fromString(ctx.pathParam("skin"));
        } catch (final IllegalArgumentException ignored) {
            ctx.status(404);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final HeadResult result = resolveHead(skinId);
        if (result.status() != 200 || result.png() == null) {
            ctx.status(result.status());
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        ctx.contentType("image/png");
        ctx.header("Cache-Control", IMMUTABLE_CACHE);
        ctx.result(result.png());
    }
}
