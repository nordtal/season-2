package eu.nordtal.season.proxy.gate;

import com.velocitypowered.api.event.ResultedEvent.ComponentResult;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.proxy.InboundConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import eu.nordtal.season.database.access.AccessDirectory;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.LinkCode;
import eu.nordtal.season.proxy.config.GateSpec;
import eu.nordtal.season.settings.network.PlayersSpec;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Decides each login from {@code AccessDirectory#accessState}. {@code query-timeout-seconds} limits the wait. */
public final class LoginGate {

    /** Observed login-gate health distinguishing database-backed unknown logins from cached known logins. */
    public record Observation(
            boolean dbEverRead,
            @Nullable Instant dbObservedAt,
            boolean dbReadFailed,
            @Nullable Instant lastKnownFallbackAt,
            @Nullable Instant lastUnknownLoginAt,
            boolean unknownLoginBlocked,
            int fallbackCacheEntries,
            long fallbackCacheWindowSeconds,
            @Nullable Instant fallbackCacheOldestAt,
            int pendingHandshakes) {}

    private final Logger logger;
    private final ProxyServer proxy;
    private final AccessDirectory access;
    private final FallbackCache fallback;
    private final LoginRoster roster;
    private final GateMessages messages;
    private final GateSpec config;
    private final PlayersSpec players;
    private final Clock clock;

    private final Set<InboundConnection> acceptedHandshakes = ConcurrentHashMap.newKeySet();
    private final AtomicInteger inFlightLogins = new AtomicInteger();
    private volatile boolean dbEverRead;
    private volatile @Nullable Instant dbObservedAt;
    private volatile boolean dbReadFailed;
    private volatile @Nullable Instant lastKnownFallbackAt;
    private volatile @Nullable Instant lastUnknownLoginAt;
    private volatile boolean unknownLoginBlocked;

    public LoginGate(
            final Logger logger,
            final ProxyServer proxy,
            final AccessDirectory access,
            final FallbackCache fallback,
            final LoginRoster roster,
            final GateMessages messages,
            final GateSpec config,
            final PlayersSpec players,
            final Clock clock) {
        this.logger = logger;
        this.proxy = proxy;
        this.access = access;
        this.fallback = fallback;
        this.roster = roster;
        this.messages = messages;
        this.config = config;
        this.players = players;
        this.clock = clock;
    }

    /** Records an accepted pre-login connection until it finishes login or closes. */
    @Subscribe
    public void onPreLogin(final PreLoginEvent event) {
        if (event.getResult().isAllowed()) {
            acceptedHandshakes.add(event.getConnection());
        }
    }

    /** Removes closed connections from pending pre-login accounting on disconnect. */
    @Subscribe
    public void onDisconnect(final DisconnectEvent event) {
        removeHandshake(event.getPlayer().getRemoteAddress());
    }

    /** Returns login-class reachability, fallback cache scope and active pre-login handshake count. */
    public Observation observation() {
        acceptedHandshakes.removeIf(connection -> !connection.isActive());
        final FallbackCache.Scope scope = fallback.scope();
        return new Observation(
                dbEverRead,
                dbObservedAt,
                dbReadFailed,
                lastKnownFallbackAt,
                lastUnknownLoginAt,
                unknownLoginBlocked,
                scope.activeEntries(),
                scope.windowSeconds(),
                scope.oldestEntryAt(),
                acceptedHandshakes.size() + inFlightLogins.get());
    }

    @Subscribe
    public void onLogin(final LoginEvent event) {
        final Player player = event.getPlayer();
        removeHandshake(player.getRemoteAddress());
        inFlightLogins.incrementAndGet();
        try {
            decideLogin(event, player);
        } finally {
            inFlightLogins.decrementAndGet();
        }
    }

    private void decideLogin(final LoginEvent event, final Player player) {
        final UUID uuid = player.getUniqueId();
        final boolean knownInCache = fallback.mayJoin(uuid);

        final AccessState state;
        try {
            state = access.accessState(uuid);
        } catch (final RuntimeException exception) {
            logger.error(
                    "access database unreachable, cache used: uuid={} player={}",
                    uuid,
                    player.getUsername(),
                    exception);
            dbReadFailed = true;
            unknownLoginBlocked = true;
            fallBackToCache(event, uuid, knownInCache);
            return;
        }

        final Instant readAt = clock.instant();
        dbEverRead = true;
        dbObservedAt = readAt;
        dbReadFailed = false;
        unknownLoginBlocked = false;
        if (!knownInCache) {
            lastUnknownLoginAt = readAt;
        }

        fallback.remember(uuid, state);
        roster.remember(uuid, state);
        mirrorMinecraftName(uuid, player.getUsername());

        final int online = proxy.getPlayerCount();
        final int maximum = players.maxPlayers();
        final GateOutcome outcome = GateOutcome.of(state, readAt, online, maximum);
        applyOutcome(event, player, uuid, state, outcome, readAt, online, maximum);
    }

    private void applyOutcome(
            final LoginEvent event,
            final Player player,
            final UUID uuid,
            final AccessState state,
            final GateOutcome outcome,
            final Instant now,
            final int online,
            final int maximum) {
        switch (outcome) {
            case ALLOW -> {}
            case FULL -> {
                logger.info(
                        "login refused, network full: uuid={} online={} max_players={}",
                        state.minecraftAccount(),
                        online,
                        maximum);
                event.setResult(ComponentResult.denied(messages.full(state.locale(), online, maximum)));
            }
            case NOT_LINKED ->
                issueCodeAndDeny(
                        event,
                        player,
                        uuid,
                        state.season().launch(),
                        state.season().launched(now) ? null : now);
            case NOT_MEMBER -> event.setResult(ComponentResult.denied(messages.notMember(state.locale())));
            case NO_ACCESS -> event.setResult(ComponentResult.denied(messages.noAccess(state.locale())));
            case CLOSED, COUNTDOWN_BUY, COUNTDOWN_READY ->
                event.setResult(ComponentResult.denied(messages.beforeLaunch(outcome, state, now)));
            case TROUBLE -> event.setResult(ComponentResult.denied(messages.trouble(state.locale())));
        }
    }

    private void removeHandshake(final @Nullable InetSocketAddress address) {
        acceptedHandshakes.removeIf(connection ->
                !connection.isActive() || (address != null && address.equals(connection.getRemoteAddress())));
    }

    /** Stores the Minecraft name of every login, refused ones too. A failure is ignored. */
    private void mirrorMinecraftName(final UUID uuid, final String username) {
        try {
            access.setMinecraftName(uuid, username);
        } catch (final RuntimeException exception) {
            logger.warn("minecraft name not cached: uuid={} player={}", uuid, username, exception);
        }
    }

    /** Issues a link code and refuses the login. When the code cannot be issued, it refuses with the trouble screen. */
    private void issueCodeAndDeny(
            final LoginEvent event,
            final Player player,
            final UUID uuid,
            final @Nullable Instant launch,
            final @Nullable Instant now) {
        try {
            final LinkCode code = access.issueLinkCode(uuid, Duration.ofMinutes(config.linkCodeTtlMinutes()));
            event.setResult(ComponentResult.denied(messages.notLinked(code.code(), launch, now)));
        } catch (final RuntimeException exception) {
            logger.error("link code not issued: uuid={} player={}", uuid, player.getUsername(), exception);
            event.setResult(ComponentResult.denied(messages.trouble(Locale.ENGLISH)));
        }
    }

    /** Decides with {@link GateOutcome#withoutDatabase} without letting known fallback hide unknown-player failure. */
    private void fallBackToCache(final LoginEvent event, final UUID uuid, final boolean knownInCache) {
        final int online = proxy.getPlayerCount();
        final int maximum = players.maxPlayers();
        final Locale locale = fallback.localeOf(uuid);
        final boolean allowed = fallback.mayJoin(uuid);
        if (knownInCache && allowed) {
            lastKnownFallbackAt = clock.instant();
        }
        final GateOutcome outcome = GateOutcome.withoutDatabase(allowed, online, maximum);
        if (outcome == GateOutcome.FULL) {
            event.setResult(ComponentResult.denied(messages.full(locale, online, maximum)));
        } else if (outcome == GateOutcome.TROUBLE) {
            event.setResult(ComponentResult.denied(messages.trouble(locale)));
        }
    }
}
