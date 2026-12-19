package eu.nordtal.season.papercommon.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.access.PlayerCard;
import eu.nordtal.season.database.access.PlayerIdentity;
import eu.nordtal.season.database.access.Prestige;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifications;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.messagerendering.NameCards;
import eu.nordtal.season.messages.value.DisplayName;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class IdentitiesTest {

    private static final PlayerId ALEX = PlayerId.of(UUID.fromString("00000000-0000-0000-0000-00000000000a"));
    private static final PlayerId SAM = PlayerId.of(UUID.fromString("00000000-0000-0000-0000-00000000000b"));

    /** What the database holds now; a test writes here and the cache reads it on load and reread. */
    private final Map<PlayerId, PlayerIdentity> rows = new ConcurrentHashMap<>();

    private final Identities identities = new Identities(
            players -> players.stream().filter(rows::containsKey).map(rows::get).toList());
    private final List<PlayerIdentity> told = new ArrayList<>();

    {
        identities.whenChanged(told::add);
    }

    private static PlayerIdentity row(final PlayerId player, final int aura) {
        return new PlayerIdentity(player, DiscordId.of("1"), "Alex", Locale.GERMAN, null, null, false, false, aura, 0L);
    }

    @Test
    void aRereadTellsTheWatchersOfWhatChangedAndOfNothingElse() {
        rows.put(ALEX, row(ALEX, 10));
        rows.put(SAM, row(SAM, 5));
        identities.load(ALEX);
        identities.load(SAM);

        rows.put(ALEX, row(ALEX, 11));
        identities.reread();
        identities.reread();

        assertEquals(List.of(row(ALEX, 11)), told);
        assertEquals(11, identities.of(ALEX).aura());
    }

    @Test
    void aChangedCountryTellsTheWatchersSoTheFlagIsDrawnAgain() {
        final PlayerIdentity german = new PlayerIdentity(
                ALEX, DiscordId.of("1"), "Alex", Locale.GERMAN, "flag-germany", null, false, false, 0, 0L);
        final PlayerIdentity austrian = new PlayerIdentity(
                ALEX, DiscordId.of("1"), "Alex", Locale.GERMAN, "flag-austria", null, false, false, 0, 0L);
        rows.put(ALEX, german);
        identities.load(ALEX);

        rows.put(ALEX, austrian);
        identities.reread();

        assertEquals(List.of(austrian), told);
        assertEquals("flag-austria", identities.of(ALEX).flag());
    }

    @Test
    void aHeldPlayerHasTheCardOfWhatIsHeldAndNobodyElseHasOne() {
        final Prestige prestige = Prestige.defaults();
        final NameCards cards = identities.cards(() -> prestige);
        rows.put(ALEX, row(ALEX, 10));
        identities.load(ALEX);
        identities.holdUnknown(SAM);
        final DisplayName alex = new DisplayName(ALEX, "Alex");

        assertNotNull(cards.card(alex));
        assertEquals(PlayerCard.of(alex, row(ALEX, 10), prestige), cards.card(alex));
        assertNull(cards.card(new DisplayName(SAM, "Sam")), "held as unknown");
        assertNull(cards.card(new DisplayName(PlayerId.of(UUID.randomUUID()), "Kim")), "not held");
    }

    @Test
    void aPlayerWhoLeftIsNotPutBackByAReread() {
        rows.put(ALEX, row(ALEX, 10));
        identities.load(ALEX);
        identities.forget(ALEX);

        rows.put(ALEX, row(ALEX, 11));
        identities.reread();

        assertEquals(0, identities.size());
        assertEquals(List.of(), told);
    }

    @Test
    void anAccountNobodyLinkedIsHeldAsUnknownAndReadsTheNetworksLanguage() {
        assertEquals(PlayerIdentity.unknown(ALEX), identities.load(ALEX));
        assertEquals(Locale.ENGLISH, identities.languageOf(ALEX.value()));
    }

    @Test
    void aSignalOnTheIdentityChannelRereadsHeldIdentities() throws Exception {
        final PlayerIdentity english = new PlayerIdentity(
                ALEX, DiscordId.of("1"), "Alex", Locale.ENGLISH, "flag-germany", null, false, false, 0, 0L);
        final PlayerIdentity german = new PlayerIdentity(
                ALEX, DiscordId.of("1"), "Alex", Locale.GERMAN, "flag-austria", null, false, false, 0, 0L);
        rows.put(ALEX, english);
        identities.load(ALEX);

        final BlockingQueue<Set<Channel>> signals = new LinkedBlockingQueue<>();
        final CountDownLatch waiting = new CountDownLatch(1);
        final CountDownLatch changed = new CountDownLatch(1);
        identities.whenChanged(identity -> {
            if (identity.equals(german)) {
                changed.countDown();
            }
        });

        final SignalHub hub = new SignalHub(
                channels -> new Notifications() {
                    @Override
                    public Set<Channel> awaitNotification(final Duration timeout) throws SQLException {
                        waiting.countDown();
                        try {
                            final Set<Channel> next = signals.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
                            return next == null ? Set.of() : next;
                        } catch (final InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new SQLException("closed", interrupted);
                        }
                    }

                    @Override
                    public void close() {}
                },
                "identities-test",
                LoggerFactory.getLogger(IdentitiesTest.class));
        identities.follow(hub);
        hub.start();
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            rows.put(ALEX, german);
            signals.add(Set.of(Channel.IDENTITY));

            assertTrue(changed.await(2, TimeUnit.SECONDS), "Channel.IDENTITY must trigger Identities.reread()");
            assertEquals(Locale.GERMAN, identities.of(ALEX).language());
            assertEquals("flag-austria", identities.of(ALEX).flag());
        } finally {
            hub.close();
        }
    }
}
