package eu.nordtal.season.map;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Runtime configuration for the map web server, read from environment variables. */
public record MapConfig(
        String host,
        int port,
        String overworld,
        Path tilesDir,
        Path tileCacheDir,
        @Nullable Path frontendDistDir,
        String databaseUrl,
        String databaseUser,
        String databasePassword,
        boolean prelaunchGate,
        String discordClientId,
        String discordClientSecret,
        String publicUrl,
        String sessionSecret,
        boolean demoControls,
        @Nullable Path demoOverlay) {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_OVERWORLD = "nordtal";

    public MapConfig {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(overworld, "overworld");
        Objects.requireNonNull(tilesDir, "tilesDir");
        Objects.requireNonNull(tileCacheDir, "tileCacheDir");
        Objects.requireNonNull(databaseUrl, "databaseUrl");
        Objects.requireNonNull(databaseUser, "databaseUser");
        Objects.requireNonNull(databasePassword, "databasePassword");
        Objects.requireNonNull(discordClientId, "discordClientId");
        Objects.requireNonNull(discordClientSecret, "discordClientSecret");
        Objects.requireNonNull(publicUrl, "publicUrl");
        Objects.requireNonNull(sessionSecret, "sessionSecret");
    }

    /** Reads server configuration from the process environment. */
    public static MapConfig fromEnv(final Map<String, String> env) {
        final String host = stringOr(env, "MAP_HOST", DEFAULT_HOST);
        final int port = intOr(env, "MAP_PORT", DEFAULT_PORT);
        final String overworld = stringOr(env, "MAP_OVERWORLD", DEFAULT_OVERWORLD);
        final Path tilesDir = Path.of(stringOr(env, "MAP_TILES_DIR", "/map-tiles"));
        final @Nullable Path configuredCache = optionalPath(env, "MAP_TILE_CACHE_DIR");
        final Path tileCacheDir = configuredCache != null
                ? configuredCache
                : Path.of(System.getProperty("java.io.tmpdir"), "nordtal-map-tiles");
        final @Nullable Path frontendDistDir = optionalPath(env, "MAP_FRONTEND_DIST");
        final String databaseUrl = stringOr(env, "DATABASE_URL", "");
        final String databaseUser = stringOr(env, "DATABASE_USER", "");
        final String databasePassword = env.getOrDefault("DATABASE_PASSWORD", "");
        final boolean prelaunchGate = boolOr(env, "MAP_PRELAUNCH_GATE", true);
        final String discordClientId = stringOr(env, "MAP_DISCORD_CLIENT_ID", "");
        final String discordClientSecret = env.getOrDefault("MAP_DISCORD_CLIENT_SECRET", "");
        final String publicUrl = stripTrailingSlash(stringOr(env, "MAP_PUBLIC_URL", "http://127.0.0.1:" + port));
        final String configuredSecret =
                env.getOrDefault("MAP_SESSION_SECRET", "").strip();
        final String sessionSecret = configuredSecret.isEmpty() ? randomSecret() : configuredSecret;
        final boolean demoControls = boolOr(env, "MAP_DEMO_CONTROLS", false);
        final @Nullable Path demoOverlay = optionalPath(env, "MAP_DEMO_OVERLAY");
        return new MapConfig(
                host,
                port,
                overworld,
                tilesDir,
                tileCacheDir,
                frontendDistDir,
                databaseUrl,
                databaseUser,
                databasePassword,
                prelaunchGate,
                discordClientId,
                discordClientSecret,
                publicUrl,
                sessionSecret,
                demoControls,
                demoOverlay);
    }

    private static @Nullable Path optionalPath(final Map<String, String> env, final String key) {
        final @Nullable String value = env.get(key);
        return value == null || value.isBlank() ? null : Path.of(value.strip());
    }

    private static String stringOr(final Map<String, String> env, final String key, final String fallback) {
        final @Nullable String value = env.get(key);
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    private static int intOr(final Map<String, String> env, final String key, final int fallback) {
        final @Nullable String value = env.get(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return Integer.parseInt(value.strip());
    }

    private static boolean boolOr(final Map<String, String> env, final String key, final boolean fallback) {
        final @Nullable String value = env.get(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        final String trimmed = value.strip();
        if ("true".equals(trimmed)) {
            return true;
        }
        if ("false".equals(trimmed)) {
            return false;
        }
        throw new IllegalArgumentException(key + " must be 'true' or 'false', got: " + trimmed);
    }

    private static String stripTrailingSlash(final String url) {
        String current = url;
        while (current.endsWith("/")) {
            current = current.substring(0, current.length() - 1);
        }
        return current;
    }

    private static String randomSecret() {
        final byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
