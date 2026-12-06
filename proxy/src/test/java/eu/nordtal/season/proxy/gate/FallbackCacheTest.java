package eu.nordtal.season.proxy.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.proxy.MutableClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Exercises {@link FallbackCache} in memory, with {@link MutableClock} standing in for elapsed time. */
class FallbackCacheTest {

    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID STRANGER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String DISCORD_ID = "300000000000000001";

    private MutableClock clock;
    private FallbackCache cache;

    @BeforeEach
    void freshCache() {
        clock = new MutableClock(Instant.parse("2026-08-30T12:00:00Z"));
        cache = new FallbackCache(Duration.ofMinutes(15), clock);
    }

    @Test
    void anUnknownAccountIsRefused() {
        assertFalse(cache.mayJoin(STRANGER));
    }

    @Test
    void aRecentlySeenAccountWithActiveAccessIsLetIn() {
        cache.remember(PLAYER, activeState());

        assertTrue(cache.mayJoin(PLAYER));
    }

    @Test
    void theCachedLocaleIsRememberedAlongsideTheDecision() {
        cache.remember(PLAYER, activeState(Locale.GERMAN));

        assertEquals(Locale.GERMAN, cache.localeOf(PLAYER));
    }

    @Test
    void anUnknownAccountsLocaleFallsBackToEnglish() {
        assertEquals(Locale.ENGLISH, cache.localeOf(STRANGER));
    }

    @Test
    void aStateWithoutActiveAccessIsNeverStoredAtAll() {
        cache.remember(PLAYER, inactiveState());

        assertFalse(cache.mayJoin(PLAYER));
        assertEquals(0, cache.size(), "a state that could never let anyone in is not worth keeping");
    }

    @Test
    void refusesEverybodyOnceTheWindowHasPassed() {
        cache.remember(PLAYER, activeState());
        assertTrue(cache.mayJoin(PLAYER), "precondition");

        clock.advance(Duration.ofMinutes(15).plusSeconds(1));

        assertFalse(cache.mayJoin(PLAYER));
    }

    @Test
    void anEntryRightAtTheEdgeOfTheWindowIsStillUsable() {
        cache.remember(PLAYER, activeState());

        clock.advance(Duration.ofMinutes(14).plusSeconds(59));

        assertTrue(cache.mayJoin(PLAYER));
    }

    @Test
    void aLaterUnsuccessfulStateEvictsAnEarlierPositiveOne() {
        // No stale "yes" once the database has more recently said "no".
        cache.remember(PLAYER, activeState());
        assertTrue(cache.mayJoin(PLAYER), "precondition");

        cache.remember(PLAYER, inactiveState());

        assertFalse(cache.mayJoin(PLAYER));
    }

    @Test
    void reMemberingRefreshesTheWindow() {
        cache.remember(PLAYER, activeState());
        clock.advance(Duration.ofMinutes(10));
        cache.remember(PLAYER, activeState());
        clock.advance(Duration.ofMinutes(10));

        // 20 minutes since the first remember(), only 10 since the second: still inside the window.
        assertTrue(cache.mayJoin(PLAYER));
    }

    @Test
    void aMemberWithNoAccessAtAllIsCachedWhileHungerGamesAsksForNone() {
        // Else a database outage during Hunger Games would refuse every player the gate had been letting in.
        cache.remember(PLAYER, memberInHungerGames());

        assertTrue(cache.mayJoin(PLAYER));
        assertEquals(1, cache.size());
    }

    @Test
    void scopePrunesExpiredEntriesAndReportsActiveWindowBounds() {
        final Instant firstAt = clock.instant();
        cache.remember(PLAYER, activeState());
        clock.advance(Duration.ofMinutes(10));
        final Instant secondAt = clock.instant();
        cache.remember(STRANGER, activeState());

        final FallbackCache.Scope both = cache.scope();
        assertEquals(2, both.activeEntries());
        assertEquals(900L, both.windowSeconds());
        assertEquals(firstAt, both.oldestEntryAt());
        assertEquals(secondAt, both.newestEntryAt());

        // Advance 6 minutes: PLAYER (16m old) expires while STRANGER (6m old) stays active.
        clock.advance(Duration.ofMinutes(6));
        final FallbackCache.Scope pruned = cache.scope();
        assertEquals(1, pruned.activeEntries());
        assertEquals(secondAt, pruned.oldestEntryAt());
        assertEquals(secondAt, pruned.newestEntryAt());
    }

    @Test
    void aNonPositiveWindowIsRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new FallbackCache(Duration.ZERO, Clock.systemUTC()));
        assertThrows(
                IllegalArgumentException.class, () -> new FallbackCache(Duration.ofMinutes(-1), Clock.systemUTC()));
    }

    // helpers

    private AccessState activeState() {
        return activeState(Locale.ENGLISH);
    }

    private AccessState activeState(final Locale locale) {
        return new AccessState(
                PLAYER,
                DiscordId.of(DISCORD_ID),
                MemberState.MEMBER,
                true,
                clock.instant().plus(Duration.ofDays(1)),
                false,
                false,
                false,
                0L,
                locale,
                null,
                new SeasonState(Instant.EPOCH, false, SeasonMode.SMP));
    }

    private AccessState inactiveState() {
        return new AccessState(
                PLAYER,
                DiscordId.of(DISCORD_ID),
                MemberState.MEMBER,
                false,
                null,
                false,
                false,
                false,
                0L,
                Locale.ENGLISH,
                null,
                new SeasonState(Instant.EPOCH, false, SeasonMode.SMP));
    }

    /** The same account while Hunger Games is active, which asks for no access and caches as a positive entry. */
    private AccessState memberInHungerGames() {
        return new AccessState(
                PLAYER,
                DiscordId.of(DISCORD_ID),
                MemberState.MEMBER,
                false,
                null,
                false,
                false,
                false,
                0L,
                Locale.ENGLISH,
                null,
                new SeasonState(Instant.EPOCH, false, SeasonMode.HUNGER_GAMES));
    }
}
