package eu.nordtal.season.proxy.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.proxy.MutableClock;
import eu.nordtal.season.proxy.gate.LoginRoster;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The play-time counter's arithmetic, in memory, against a recording store. */
class PlaytimeWriterTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaytimeWriterTest.class);
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String DISCORD_ID = "300000000000000001";
    private static final String OTHER_DISCORD_ID = "300000000000000002";

    private MutableClock clock;
    private RecordingStore store;
    private LoginRoster roster;
    private PlaytimeWriter writer;

    @BeforeEach
    void freshWriter() {
        clock = new MutableClock(Instant.parse("2026-08-31T12:00:00Z"));
        store = new RecordingStore();
        roster = new LoginRoster();
        writer = new PlaytimeWriter(store, roster, LOGGER, clock);
    }

    // the two write paths

    @Test
    void disconnectingWritesTheWholeSession() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofMinutes(45));

        writer.flush(PLAYER);

        assertEquals(List.of(DISCORD_ID + "+" + Duration.ofMinutes(45).toSeconds()), store.writes);
    }

    @Test
    void aPeriodicFlushWritesOnlyWhatHasHappenedSinceTheLastOne() {
        // The write is an addition, so each flush must carry the slice and not the running total.
        join(PLAYER, DiscordId.of(DISCORD_ID));

        clock.advance(Duration.ofSeconds(60));
        writer.flushAll();
        clock.advance(Duration.ofSeconds(60));
        writer.flushAll();
        clock.advance(Duration.ofSeconds(15));
        writer.flushAll();

        assertEquals(
                List.of(DISCORD_ID + "+60", DISCORD_ID + "+60", DISCORD_ID + "+15"),
                store.writes,
                "three slices adding up to 135 seconds, never 60 + 120 + 135");
    }

    @Test
    void everyConnectedPlayerIsFlushedByOnePass() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        join(OTHER, DiscordId.of(OTHER_DISCORD_ID));
        clock.advance(Duration.ofSeconds(30));

        assertEquals(2, writer.flushAll());
        assertEquals(2, store.writes.size());
    }

    // not losing time

    @Test
    void subSecondRemaindersSurviveAFlushInsteadOfBeingThrownAway() {
        // Flushing every 60s at 60.4s intervals would otherwise lose 0.4s each time.
        join(PLAYER, DiscordId.of(DISCORD_ID));

        clock.advance(Duration.ofMillis(60_400));
        writer.flushAll();
        clock.advance(Duration.ofMillis(60_400));
        writer.flushAll();
        clock.advance(Duration.ofMillis(60_400));
        writer.flushAll();

        assertEquals(
                List.of(DISCORD_ID + "+60", DISCORD_ID + "+60", DISCORD_ID + "+61"),
                store.writes,
                "the third flush picks up the 1.2s the first two carried forward");
    }

    @Test
    void nothingIsWrittenForASessionShorterThanASecond() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofMillis(400));

        assertFalse(writer.flush(PLAYER));
        assertTrue(store.writes.isEmpty(), "an INSERT of zero seconds is pure noise");
    }

    @Test
    void aFailedFlushKeepsTheTimeOwedRatherThanDroppingIt() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(60));

        store.failing = true;
        assertEquals(0, writer.flushAll(), "a flush that threw wrote nothing");
        store.failing = false;

        clock.advance(Duration.ofSeconds(30));
        writer.flushAll();

        assertEquals(
                List.of(DISCORD_ID + "+90"),
                store.writes,
                "the 60 seconds the failed flush could not write are still owed, so the next one " + "carries all 90");
    }

    @Test
    void aFailedDisconnectFlushRetainsOnlyTheOnlineSecondsForTheNextFlush() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(90));

        store.failing = true;
        final com.velocitypowered.api.proxy.Player player =
                (com.velocitypowered.api.proxy.Player) java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {com.velocitypowered.api.proxy.Player.class},
                        (self, method, arguments) -> {
                            if ("getUniqueId".equals(method.getName())) {
                                return PLAYER;
                            }
                            throw new UnsupportedOperationException(method.getName());
                        });
        writer.onDisconnect(new com.velocitypowered.api.event.connection.DisconnectEvent(
                player, com.velocitypowered.api.event.connection.DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));
        store.failing = false;

        clock.advance(Duration.ofHours(2));
        assertEquals(1, writer.flushAll());
        assertEquals(
                List.of(DISCORD_ID + "+90"),
                store.writes,
                "the 90 online seconds survive the failed disconnect flush without counting the two offline hours");
    }

    @Test
    void aStalePeriodicFlushDoesNotDoubleCountAfterAFailedDisconnect() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(90));

        final PlaytimeWriter.Session stale = writer.sessionOf(PLAYER);
        store.failing = true;
        writer.end(PLAYER);
        store.failing = false;

        assertFalse(
                writer.flushSession(PLAYER, stale, false),
                "a periodic flush holding a pre-disconnect reference must not write after end transferred the slice");
        assertEquals(1, writer.flushAll());
        assertEquals(
                List.of(DISCORD_ID + "+90"),
                store.writes,
                "the 90 online seconds must be written once through pending retry, never twice");
    }

    // session lifecycle

    @Test
    void aDisconnectedPlayerIsNoLongerCounted() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(30));
        writer.flush(PLAYER);
        forget(PLAYER);

        clock.advance(Duration.ofHours(4));
        assertEquals(0, writer.flushAll(), "an offline player must not keep accruing time");
        assertEquals(1, store.writes.size());
    }

    @Test
    void aPlayerTheLoginPathNeverIdentifiedIsNotCountedAtAll() {
        // The fallback cache admitted this login while the database was down, so there is no Discord id.
        writer.begin(PLAYER, "unknown-player");
        clock.advance(Duration.ofHours(1));

        assertEquals(0, writer.tracked());
        assertEquals(0, writer.flushAll());
        assertTrue(store.writes.isEmpty(), "a guessed key would corrupt somebody else's total");
    }

    @Test
    void aReconnectStartsAFreshSessionAndTheTwoAddUpInTheDatabase() {
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(90));
        forget(PLAYER);

        clock.advance(Duration.ofHours(2));
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofSeconds(10));
        writer.flushAll();

        assertEquals(
                List.of(DISCORD_ID + "+90", DISCORD_ID + "+10"),
                store.writes,
                "the two hours offline are not counted, and both slices are additions so the row "
                        + "ends up with 100 without this class ever holding a total");
    }

    // helpers

    private void join(final UUID mcUuid, final DiscordId discordId) {
        roster.remember(
                mcUuid,
                new AccessState(
                        mcUuid,
                        discordId,
                        MemberState.MEMBER,
                        true,
                        clock.instant().plus(Duration.ofDays(1)),
                        false,
                        false,
                        false,
                        0L,
                        Locale.ENGLISH,
                        null,
                        new SeasonState(Instant.EPOCH, false, SeasonMode.SMP)));
        writer.begin(mcUuid, "player-" + discordId);
    }

    private void forget(final UUID mcUuid) {
        // Stands in for the DisconnectEvent handler.
        writer.end(mcUuid);
    }

    // the two paths racing

    @Test
    void oneSessionIsNeverCountedTwice() throws Exception {
        // flushAll runs on the scheduler and disconnect on the event thread; unsynchronised, both could count twice.
        join(PLAYER, DiscordId.of(DISCORD_ID));
        clock.advance(Duration.ofMinutes(10));

        final long expected = Duration.ofMinutes(10).toSeconds();
        store.slowBy = Duration.ofMillis(80);

        final java.util.concurrent.CountDownLatch both = new java.util.concurrent.CountDownLatch(1);
        final Runnable flush = () -> {
            try {
                both.await();
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            writer.flush(PLAYER);
        };
        final Thread periodic = new Thread(flush, "periodic");
        final Thread disconnect = new Thread(flush, "disconnect");
        periodic.start();
        disconnect.start();
        both.countDown();
        periodic.join();
        disconnect.join();

        final long booked = store.writes.stream()
                .mapToLong(write -> Long.parseLong(write.substring(write.indexOf('+') + 1)))
                .sum();
        assertEquals(
                expected,
                booked,
                "the same ten minutes were booked more than once: " + store.writes
                        + ". flush() has to hold the session across reading the marker, writing the"
                        + " seconds and advancing it - volatile makes each access atomic and says"
                        + " nothing about two threads doing all three.");
    }

    /** Records what it was asked to add, or refuses to. */
    private static final class RecordingStore implements PlaytimeStore {

        private final List<String> writes = java.util.Collections.synchronizedList(new ArrayList<>());
        private boolean failing;

        /** Widens the window the race needs, so the test does not depend on scheduler luck. */
        private Duration slowBy = Duration.ZERO;

        @Override
        public void add(final DiscordId discordId, final long seconds) {
            if (failing) {
                throw new IllegalStateException("the database is unreachable");
            }
            if (!slowBy.isZero()) {
                try {
                    Thread.sleep(slowBy.toMillis());
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            writes.add(discordId + "+" + seconds);
        }
    }
}
