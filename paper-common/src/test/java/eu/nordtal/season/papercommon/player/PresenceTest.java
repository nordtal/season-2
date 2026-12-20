package eu.nordtal.season.papercommon.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.access.AdminOperators;
import eu.nordtal.season.database.access.PlayerIdentity;
import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Proves {@link Presence} evicts identities for aborted logins without disturbing online sessions. */
class PresenceTest {

    private static final UUID ALEX = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final PlayerIdentity ALEX_ROW = new PlayerIdentity(
            PlayerId.of(ALEX), DiscordId.of("1"), "Alex", Locale.GERMAN, null, null, false, false, 0, 0L);

    @Test
    void abortedLoginAfterPreLoginEvictsLoadedIdentity() {
        final Identities identities = identities();
        final Presence presence = presence(identities);

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);
        assertEquals(1, identities.size());

        presence.onConnectionClose(connectionClose(ALEX));

        assertEquals(0, identities.size());
    }

    @Test
    void disallowedPreLoginAfterLoadEvictsLoadedIdentity() {
        final Identities identities = identities();
        final Presence presence = presence(identities);

        presence.onPreLogin(ALEX, true, reason -> {});
        assertEquals(1, identities.size());

        presence.onPreLoginOutcome(ALEX, false);

        assertEquals(0, identities.size());
    }

    @Test
    void duplicateConnectionCloseDoesNotEvictOnlinePlayersIdentity() {
        final Identities identities = identities();
        final Presence presence = presence(identities);
        final Player alex = player(ALEX);

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);
        presence.onJoin(new PlayerJoinEvent(alex, Component.empty()));
        assertEquals(1, identities.size());

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, false);
        presence.onConnectionClose(connectionClose(ALEX));

        assertEquals(1, identities.size());
        assertTrue(identities.held(PlayerId.of(ALEX)).isPresent());
    }

    @Test
    void normalQuitConnectionCloseDoesNotEvictReconnectingPlayersIdentity() {
        final Identities identities = identities();
        final Presence presence = presence(identities);
        final Player alex = player(ALEX);

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);
        presence.onJoin(new PlayerJoinEvent(alex, Component.empty()));
        presence.onQuit(new PlayerQuitEvent(alex, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(0, identities.size());

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);
        assertEquals(1, identities.size());

        // Delayed close from the prior session must not evict the new login's identity.
        presence.onConnectionClose(connectionClose(ALEX));

        assertEquals(1, identities.size());
        assertTrue(identities.held(PlayerId.of(ALEX)).isPresent());
    }

    @Test
    void overlappingPreLoginsKeepIdentityUntilEveryPendingAttemptAborts() {
        final Identities identities = identities();
        final Presence presence = presence(identities);

        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);
        presence.onPreLogin(ALEX, true, reason -> {});
        presence.onPreLoginOutcome(ALEX, true);

        presence.onConnectionClose(connectionClose(ALEX));
        assertEquals(1, identities.size());
        assertTrue(identities.held(PlayerId.of(ALEX)).isPresent());

        presence.onConnectionClose(connectionClose(ALEX));
        assertEquals(0, identities.size());
    }

    private static Identities identities() {
        return new Identities(players -> players.contains(PlayerId.of(ALEX)) ? List.of(ALEX_ROW) : List.of());
    }

    private static Presence presence(final Identities identities) {
        final AdminOperators operators = new AdminOperators(new AdminOperators.Ops() {
            @Override
            public void setOp(final UUID player, final boolean operator) {}

            @Override
            public Set<UUID> operators() {
                return Set.of();
            }
        });
        final Messages messages =
                Messages.load(PresenceTest.class.getClassLoader(), "messages/database", Locales.DEFAULT);
        final MessageRenderer renderer = MessageRenderer.of(messages)
                .reading(new AppliedDocuments(PresenceTest.class.getClassLoader(), Set.of("paper-common")));
        return new Presence(
                Runnable::run,
                identities,
                operators,
                renderer,
                false,
                player -> {},
                LoggerFactory.getLogger(PresenceTest.class));
    }

    private static PlayerConnectionCloseEvent connectionClose(final UUID id) {
        return new PlayerConnectionCloseEvent(
                id, "Alex", new InetSocketAddress(InetAddress.getLoopbackAddress(), 25565), false);
    }

    private static Player player(final UUID id) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "isOnline" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
