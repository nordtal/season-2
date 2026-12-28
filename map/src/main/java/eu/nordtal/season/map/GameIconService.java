package eu.nordtal.season.map;

import eu.nordtal.season.database.game.GameDataStore;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Serves gated Minecraft item icon sprite sheets stored in {@code game_assets}. */
final class GameIconService {

    private static final Logger log = LoggerFactory.getLogger(GameIconService.class);

    static final String IMMUTABLE_CACHE = "private, max-age=31536000, immutable";
    private static final String NO_STORE = "no-store";

    private final Predicate<Context> allowed;
    private final Function<String, Optional<GameDataStore.Icons>> loader;
    private final Map<String, CachedSheet> cache = new ConcurrentHashMap<>();

    GameIconService(final Predicate<Context> allowed, final Function<String, Optional<GameDataStore.Icons>> loader) {
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    /** Registers {@code GET /api/map/game-icons/{version}/icons.png}. */
    void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/map/game-icons/{version}/icons.png", this::serve);
    }

    /** Builds the cache-busted icon sheet URL for {@code version} and {@code painter}. */
    static String iconsUrl(final String version, final String painter) {
        final String base = "/api/map/game-icons/" + URLEncoder.encode(version, StandardCharsets.UTF_8) + "/icons.png";
        if (painter.isEmpty()) {
            return base;
        }
        return base + "?painter=" + URLEncoder.encode(painter, StandardCharsets.UTF_8);
    }

    private void serve(final Context ctx) {
        if (!allowed.test(ctx)) {
            ctx.status(401);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final String version = ctx.pathParam("version").strip();
        if (version.isEmpty()) {
            ctx.status(404);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final @Nullable String requestedPainter = ctx.queryParam("painter");
        final @Nullable CachedSheet cached = cache.get(version);
        if (cached != null && painterMatches(cached.painter(), requestedPainter)) {
            writePng(ctx, cached.png());
            return;
        }
        final Optional<GameDataStore.Icons> loaded;
        try {
            loaded = loader.apply(version);
        } catch (final RuntimeException error) {
            log.warn("could not read game icons for version {}: {}", version, error.getMessage());
            ctx.status(503);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        if (loaded.isEmpty()) {
            ctx.status(404);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final GameDataStore.Icons icons = loaded.get();
        final String loadedPainter = icons.index().painter();
        if (!painterMatches(loadedPainter, requestedPainter)) {
            ctx.status(404);
            ctx.header("Cache-Control", NO_STORE);
            return;
        }
        final byte[] png = icons.png();
        cache.put(version, new CachedSheet(loadedPainter, png));
        writePng(ctx, png);
    }

    private static boolean painterMatches(final String cachedPainter, final @Nullable String requestedPainter) {
        return requestedPainter == null || requestedPainter.isEmpty() || cachedPainter.equals(requestedPainter);
    }

    private static void writePng(final Context ctx, final byte[] png) {
        ctx.contentType("image/png");
        ctx.header("Cache-Control", IMMUTABLE_CACHE);
        ctx.result(png);
    }

    private static final class CachedSheet {

        private final String painter;
        private final byte[] png;

        CachedSheet(final String painter, final byte[] png) {
            this.painter = painter;
            this.png = png;
        }

        String painter() {
            return painter;
        }

        byte[] png() {
            return png;
        }
    }
}
