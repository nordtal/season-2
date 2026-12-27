package eu.nordtal.season.map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.DiscordId;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.Cookie;
import io.javalin.http.SameSite;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Enforces the pre-launch Discord admin gate against {@code AdminTree} with signed HttpOnly cookies. */
public final class MapAuthGate {

    private static final Logger log = LoggerFactory.getLogger(MapAuthGate.class);

    static final String SESSION_COOKIE = "nordtal_map_session";
    static final String DENIED_COOKIE = "nordtal_map_denied";
    static final String STATE_COOKIE = "nordtal_map_oauth_state";
    static final Duration ADMIN_CACHE_TTL = Duration.ofMinutes(1);
    private static final String DISCORD_AUTHORIZE = "https://discord.com/oauth2/authorize";
    private static final String DISCORD_API_DEFAULT = "https://discord.com/api/v10";
    private static final Duration SESSION_LIFETIME = Duration.ofHours(12);
    private static final Duration DENIED_LIFETIME = Duration.ofMinutes(2);
    private static final Duration STATE_LIFETIME = Duration.ofMinutes(10);

    private final boolean gateActive;
    private final String clientId;
    private final String clientSecret;
    private final String publicUrl;
    private final String discordApi;
    private final byte[] hmacKey;
    private final boolean demoControls;
    private final Predicate<DiscordId> isAdmin;
    private final InstantSource clock;
    private final HttpClient http;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, CachedAdmin> adminCache = new ConcurrentHashMap<>();
    private final Map<String, Instant> revokedTokens = new ConcurrentHashMap<>();
    private volatile Runnable onSessionRevoked = () -> {};

    public MapAuthGate(final MapConfig config, final Predicate<DiscordId> isAdmin, final InstantSource clock) {
        this(config, isAdmin, clock, DISCORD_API_DEFAULT);
    }

    MapAuthGate(
            final MapConfig config,
            final Predicate<DiscordId> isAdmin,
            final InstantSource clock,
            final String discordApi) {
        this.gateActive = config.prelaunchGate();
        this.clientId = config.discordClientId();
        this.clientSecret = config.discordClientSecret();
        this.publicUrl = config.publicUrl();
        this.discordApi = Objects.requireNonNull(discordApi, "discordApi");
        this.hmacKey = config.sessionSecret().getBytes(StandardCharsets.UTF_8);
        this.demoControls = config.demoControls();
        this.isAdmin = Objects.requireNonNull(isAdmin, "isAdmin");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.http =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** Registers the authentication status, login, callback and logout routes. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/map/me", this::status);
        cfg.routes.get("/auth/login", this::login);
        cfg.routes.get("/auth/callback", this::callback);
        cfg.routes.post("/auth/logout", this::logout);
    }

    /** Registers a callback invoked immediately when a visitor signs out. */
    void onSessionRevoked(final Runnable listener) {
        this.onSessionRevoked = Objects.requireNonNull(listener, "listener");
    }

    /** Returns whether this request may read map tiles and live world data. */
    public boolean allowsData(final Context ctx) {
        return allowsSessionToken(ctx.cookie(SESSION_COOKIE));
    }

    /** Returns whether {@code rawToken} still authorizes map data and live SSE updates. */
    public boolean allowsSessionToken(final @Nullable String rawToken) {
        if (!gateActive) {
            return true;
        }
        if (rawToken == null || rawToken.isBlank()) {
            return false;
        }
        final @Nullable Session session = parseSession(rawToken);
        return session != null && checkAdmin(session.discordId());
    }

    /** Returns whether access is granted and whether sign-in is possible without exposing account details. */
    public void status(final Context ctx) {
        ctx.header("Cache-Control", "no-store");
        final boolean canSignIn = authConfigured();
        if (!gateActive) {
            ctx.json(new MapModel.AuthStatus(true, false, canSignIn, demoControls));
            return;
        }
        if (ctx.cookie(DENIED_COOKIE) != null) {
            ctx.removeCookie(DENIED_COOKIE, "/");
            ctx.json(new MapModel.AuthStatus(false, true, canSignIn, demoControls));
            return;
        }
        final @Nullable Session session = readSession(ctx);
        if (session == null) {
            ctx.json(new MapModel.AuthStatus(false, false, canSignIn, demoControls));
            return;
        }
        if (checkAdmin(session.discordId())) {
            ctx.json(new MapModel.AuthStatus(true, false, canSignIn, demoControls));
            return;
        }
        ctx.removeCookie(SESSION_COOKIE, "/");
        ctx.json(new MapModel.AuthStatus(false, true, canSignIn, demoControls));
    }

    /** Starts the Discord OAuth2 sign-in flow. */
    public void login(final Context ctx) {
        if (!authConfigured()) {
            ctx.redirect("/");
            return;
        }
        final String state = randomToken();
        setCookie(ctx, STATE_COOKIE, state, STATE_LIFETIME);
        final String redirectUri = publicUrl + "/auth/callback";
        final String target = DISCORD_AUTHORIZE
                + "?response_type=code"
                + "&client_id=" + encode(clientId)
                + "&redirect_uri=" + encode(redirectUri)
                + "&scope=identify"
                + "&prompt=consent"
                + "&state=" + encode(state);
        ctx.redirect(target);
    }

    /** Completes Discord OAuth2 and redirects admins with a session cookie or non-admins with a one-view denial. */
    public void callback(final Context ctx) {
        final @Nullable String expectedState = ctx.cookie(STATE_COOKIE);
        final @Nullable String providedState = ctx.queryParam("state");
        ctx.removeCookie(STATE_COOKIE, "/");
        if (expectedState == null
                || providedState == null
                || !MessageDigest.isEqual(
                        expectedState.getBytes(StandardCharsets.UTF_8),
                        providedState.getBytes(StandardCharsets.UTF_8))) {
            ctx.redirect("/");
            return;
        }
        final @Nullable String code = ctx.queryParam("code");
        if (code == null || code.isBlank()) {
            ctx.redirect("/");
            return;
        }
        final @Nullable DiscordId discordId = exchangeCode(code);
        if (discordId == null) {
            ctx.redirect("/");
            return;
        }
        final boolean admin = checkAdminFresh(discordId.value());
        if (admin) {
            ctx.removeCookie(DENIED_COOKIE, "/");
            final Session session =
                    new Session(discordId.value(), clock.instant().plus(SESSION_LIFETIME));
            setCookie(ctx, SESSION_COOKIE, signSession(session), SESSION_LIFETIME);
        } else {
            ctx.removeCookie(SESSION_COOKIE, "/");
            setCookie(ctx, DENIED_COOKIE, "1", DENIED_LIFETIME);
        }
        ctx.redirect("/");
    }

    /** Clears session and denial cookies and revokes the current token so open streams close immediately. */
    public void logout(final Context ctx) {
        final @Nullable String rawToken = ctx.cookie(SESSION_COOKIE);
        if (rawToken != null && !rawToken.isBlank()) {
            final @Nullable Session session = parseSession(rawToken);
            if (session != null) {
                pruneRevokedTokens();
                revokedTokens.put(rawToken, session.expiresAt());
            }
        }
        ctx.removeCookie(SESSION_COOKIE, "/");
        ctx.removeCookie(DENIED_COOKIE, "/");
        ctx.header("Cache-Control", "no-store");
        ctx.status(204);
        onSessionRevoked.run();
    }

    private void pruneRevokedTokens() {
        final Instant now = clock.instant();
        revokedTokens.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
    }

    private boolean checkAdmin(final String discordId) {
        final Instant now = clock.instant();
        final @Nullable CachedAdmin cached = adminCache.get(discordId);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.admin();
        }
        return checkAdminFresh(discordId);
    }

    private boolean checkAdminFresh(final String discordId) {
        final boolean admin = isAdmin.test(DiscordId.of(discordId));
        adminCache.put(discordId, new CachedAdmin(admin, clock.instant().plus(ADMIN_CACHE_TTL)));
        return admin;
    }

    private boolean authConfigured() {
        return !clientId.isBlank() && !clientSecret.isBlank();
    }

    private @Nullable DiscordId exchangeCode(final String code) {
        try {
            final @Nullable String token = fetchAccessToken(code);
            if (token == null) {
                return null;
            }
            return fetchDiscordId(token);
        } catch (final IOException | RuntimeException error) {
            log.warn("discord sign-in exchange failed: {}", error.getMessage());
            return null;
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("discord sign-in exchange interrupted: {}", interrupted.getMessage());
            return null;
        }
    }

    private @Nullable String fetchAccessToken(final String code) throws IOException, InterruptedException {
        final String body = "client_id=" + encode(clientId)
                + "&client_secret=" + encode(clientSecret)
                + "&grant_type=authorization_code"
                + "&code=" + encode(code)
                + "&redirect_uri=" + encode(publicUrl + "/auth/callback");
        final HttpRequest request = HttpRequest.newBuilder(URI.create(discordApi + "/oauth2/token"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        final HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.warn("discord token exchange failed: status={}", response.statusCode());
            return null;
        }
        final JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
        final @Nullable JsonElement el = obj.get("access_token");
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private @Nullable DiscordId fetchDiscordId(final String accessToken) throws IOException, InterruptedException {
        final HttpRequest request = HttpRequest.newBuilder(URI.create(discordApi + "/users/@me"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + accessToken)
                .GET()
                .build();
        final HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.warn("discord user lookup failed: status={}", response.statusCode());
            return null;
        }
        final JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
        final @Nullable JsonElement idEl = obj.get("id");
        final String id =
                idEl != null && idEl.isJsonPrimitive() ? idEl.getAsString().strip() : "";
        return id.isEmpty() ? null : DiscordId.of(id);
    }

    @Nullable
    Session readSession(final Context ctx) {
        final @Nullable String raw = ctx.cookie(SESSION_COOKIE);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return parseSession(raw);
    }

    String signSession(final Session session) {
        final String payload = session.discordId() + "\n" + session.expiresAt().getEpochSecond();
        final String encoded =
                Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return encoded + "." + sign(encoded);
    }

    @Nullable
    Session parseSession(final String token) {
        if (revokedTokens.containsKey(token)) {
            return null;
        }
        final int dot = token.indexOf('.');
        if (dot <= 0 || dot >= token.length() - 1) {
            return null;
        }
        final String encoded = token.substring(0, dot);
        final String providedSig = token.substring(dot + 1);
        final String expectedSig = sign(encoded);
        if (!MessageDigest.isEqual(
                providedSig.getBytes(StandardCharsets.UTF_8), expectedSig.getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        try {
            final String payload = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
            final String[] parts = payload.split("\n", -1);
            if (parts.length != 2 || parts[0].isBlank()) {
                return null;
            }
            final Instant expiresAt = Instant.ofEpochSecond(Long.parseLong(parts[1]));
            if (!expiresAt.isAfter(clock.instant())) {
                return null;
            }
            return new Session(parts[0], expiresAt);
        } catch (final IllegalArgumentException ignored) {
            return null;
        }
    }

    private String sign(final String data) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            final byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (final GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void setCookie(final Context ctx, final String name, final String value, final Duration lifetime) {
        final Cookie cookie =
                new Cookie(name, value, "/", (int) lifetime.toSeconds(), publicUrl.startsWith("https://"));
        cookie.setHttpOnly(true);
        cookie.setSameSite(SameSite.LAX);
        ctx.cookie(cookie);
    }

    private String randomToken() {
        final byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String encode(final String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record CachedAdmin(boolean admin, Instant expiresAt) {}

    record Session(String discordId, Instant expiresAt) {}
}
