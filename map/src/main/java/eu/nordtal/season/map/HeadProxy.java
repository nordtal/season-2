package eu.nordtal.season.map;

import eu.nordtal.season.messages.Tone;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.jspecify.annotations.Nullable;

/** Proxies and caches 8x8 Minecraft player heads for live players currently shown on the map. */
public final class HeadProxy {

    private static final Duration SUCCESS_TTL = Duration.ofMinutes(30);
    private static final Duration FAILURE_TTL = Duration.ofMinutes(1);
    private static final int MAX_ENTRIES = 256;
    private static final byte[] FALLBACK_PNG = renderFallbackHead();

    private final HttpClient http;
    private final InstantSource clock;
    private final Predicate<Context> allowed;
    private final Supplier<Set<UUID>> allowedPlayers;
    private final Map<UUID, CachedHead> cache = new ConcurrentHashMap<>();

    public HeadProxy(
            final InstantSource clock, final Predicate<Context> allowed, final Supplier<Set<UUID>> allowedPlayers) {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.allowedPlayers = Objects.requireNonNull(allowedPlayers, "allowedPlayers");
    }

    /** Registers {@code GET /api/map/heads/{uuid}.png}. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/map/heads/{uuid}.png", this::serve);
    }

    private void serve(final Context ctx) {
        if (!allowed.test(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", "no-store");
            return;
        }
        final UUID uuid;
        try {
            uuid = UUID.fromString(ctx.pathParam("uuid"));
        } catch (final IllegalArgumentException ignored) {
            ctx.status(404);
            ctx.header("Cache-Control", "no-store");
            return;
        }
        if (!allowedPlayers.get().contains(uuid)) {
            ctx.status(404);
            ctx.header("Cache-Control", "no-store");
            return;
        }
        final CachedHead head = loadHead(uuid);
        ctx.contentType("image/png");
        ctx.header("Cache-Control", head.ok() ? "private, max-age=1800" : "private, max-age=60");
        ctx.result(head.bytes());
    }

    private CachedHead loadHead(final UUID uuid) {
        final Instant now = clock.instant();
        final @Nullable CachedHead existing = cache.get(uuid);
        if (existing != null && existing.expiresAt().isAfter(now)) {
            return existing;
        }
        final byte @Nullable [] fetched = fetchHead(uuid);
        final CachedHead entry = fetched != null
                ? new CachedHead(fetched, now.plus(SUCCESS_TTL), true)
                : new CachedHead(FALLBACK_PNG, now.plus(FAILURE_TTL), false);
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
        cache.put(uuid, entry);
        return entry;
    }

    private byte @Nullable [] fetchHead(final UUID uuid) {
        final String plain = uuid.toString().replace("-", "");
        final URI uri = URI.create("https://mc-heads.net/avatar/" + plain + "/8");
        try {
            final HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(4))
                    .header("User-Agent", "nordtal-map/1.0")
                    .GET()
                    .build();
            final HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 200 && response.body().length > 32) {
                return response.body();
            }
        } catch (final IOException ignored) {
            return null;
        } catch (final InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return null;
        }
        return null;
    }

    private static byte[] renderFallbackHead() {
        final Color brand = Color.decode(Tone.BRAND.hex());
        final Color tint =
                new Color((brand.getRed() + 255) / 2, (brand.getGreen() + 255) / 2, (brand.getBlue() + 255) / 2);
        final BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D g = img.createGraphics();
        try {
            g.setColor(brand);
            g.fillRect(0, 0, 8, 8);
            g.setColor(tint);
            g.fillRect(1, 1, 6, 6);
            g.setColor(new Color(0x101010));
            g.fillRect(2, 3, 1, 1);
            g.fillRect(5, 3, 1, 1);
            g.fillRect(3, 5, 2, 1);
        } finally {
            g.dispose();
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(128);
        try {
            ImageIO.write(img, "png", out);
        } catch (final IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return out.toByteArray();
    }

    private static final class CachedHead {
        private final byte[] bytes;
        private final Instant expiresAt;
        private final boolean ok;

        CachedHead(final byte[] bytes, final Instant expiresAt, final boolean ok) {
            this.bytes = bytes;
            this.expiresAt = expiresAt;
            this.ok = ok;
        }

        byte[] bytes() {
            return bytes;
        }

        Instant expiresAt() {
            return expiresAt;
        }

        boolean ok() {
            return ok;
        }
    }
}
