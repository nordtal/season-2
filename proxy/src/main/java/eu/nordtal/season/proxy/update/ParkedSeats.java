package eu.nordtal.season.proxy.update;

import eu.nordtal.season.proxy.NetworkServers;
import eu.nordtal.season.proxy.ProxyRole;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Holds the server of each player from before a proxy swap.
 * It is filled once before Velocity binds. Only the seat of an admin is used.
 */
public final class ParkedSeats {

    private final Map<UUID, String> seats = new ConcurrentHashMap<>();

    /**
     * Keeps the seats that are younger than {@link SwapStore#SEAT_VALID_FOR}.
     *
     * @param rows the rows of {@link SwapStore#takeAllSeats()}
     */
    public ParkedSeats(final List<SwapStore.Seat> rows, final Instant now) {
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(now, "now");
        final Map<UUID, String> fresh = new HashMap<>();
        for (final SwapStore.Seat seat : rows) {
            if (seat.isFresh(now)) {
                fresh.put(seat.playerUuid(), seat.server());
            }
        }
        seats.putAll(fresh);
    }

    /** Reads the servers of the players before the last proxy swap, skipped on a standby. */
    public static ParkedSeats take(
            final SwapStore swaps, final ProxyRole role, final Clock clock, final Logger logger) {
        if (role.isStandby()) {
            return new ParkedSeats(List.of(), clock.instant());
        }
        try {
            final ParkedSeats parked = new ParkedSeats(swaps.takeAllSeats(), clock.instant());
            if (parked.size() > 0) {
                logger.info("proxy swap records loaded: count={}", parked.size());
            }
            return parked;
        } catch (final RuntimeException failure) {
            logger.warn("proxy swap records unreadable, season routing used", failure);
            return new ParkedSeats(List.of(), clock.instant());
        }
    }

    /** Returns whether the player has a seat. */
    public boolean holds(final UUID player) {
        return seats.containsKey(player);
    }

    /** Returns the number of seats. */
    public int size() {
        return seats.size();
    }

    /**
     * Returns the server for the released player and deletes the seat.
     *
     * @param defaultDestination the server from {@code SeasonRouting#decideRelease}
     * @param available the registered servers
     */
    public String releaseTo(
            final UUID player,
            final boolean admin,
            final String defaultDestination,
            final Set<String> available,
            final NetworkServers servers) {
        final String seat = seats.remove(player);
        return destination(seat, admin, defaultDestination, available, servers);
    }

    /**
     * Returns the seat of an admin.
     * The seat must be a registered server and not a waiting room, otherwise it is the default destination.
     *
     * @param seat the server before the swap, {@code null} without a swap
     */
    static String destination(
            final @Nullable String seat,
            final boolean admin,
            final String defaultDestination,
            final Set<String> available,
            final NetworkServers servers) {
        if (seat == null || !admin) {
            return defaultDestination;
        }
        if (!available.contains(seat) || servers.isWaitingRoom(seat)) {
            return defaultDestination;
        }
        return seat;
    }
}
