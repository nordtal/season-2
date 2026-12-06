package eu.nordtal.season.smp.pack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.jspecify.annotations.Nullable;

/**
 * Tracks movement holds per player, session, offer, and offer-specific protocol UUIDs.
 * Delayed callbacks from an earlier offer cannot clear a newer offer's hold even for identical pack bytes.
 * {@link PackSwap} mutates holds on the main thread; {@link #holds} reads are safe from the inbox thread.
 */
final class SwapHolds {

    private static final int MAX_SLOT_HISTORY = 512;

    /** Result of a final pack status callback matched to either the active hold or a late earlier offer. */
    record Answered(
            long request,
            @Nullable UUID offerId,
            UUID player,
            @Nullable String mainStatus,
            @Nullable String mapStatus,
            boolean mainDone,
            boolean allDone,
            long millis,
            boolean lastOfRequest,
            boolean activeHold) {}

    /** A player released when their hold expired or they disconnected. */
    record Released(long request, @Nullable UUID offerId, UUID player, boolean lastOfRequest) {}

    /** An earlier offer whose last held player moved to a newer offer. */
    record Completed(long request, @Nullable UUID offerId) {}

    /** Protocol slot identity recorded for late callback attribution after a hold moved on. */
    private record SlotRef(Held entry, boolean isMain) {}

    private static final class Held {
        final long request;
        final @Nullable UUID offerId;
        final UUID player;
        final UUID sessionId;
        final @Nullable UUID mainProtocolId;
        final @Nullable UUID mapProtocolId;
        final Set<UUID> pending;
        final long sentNanos;

        @Nullable
        String mainStatus;

        @Nullable
        String mapStatus;

        Held(
                final long request,
                final @Nullable UUID offerId,
                final UUID player,
                final UUID sessionId,
                final @Nullable UUID mainProtocolId,
                final @Nullable UUID mapProtocolId,
                final Set<UUID> pending,
                final long sentNanos) {
            this.request = request;
            this.offerId = offerId;
            this.player = player;
            this.sessionId = sessionId;
            this.mainProtocolId = mainProtocolId;
            this.mapProtocolId = mapProtocolId;
            this.pending = pending;
            this.sentNanos = sentNanos;
        }
    }

    private final Map<UUID, Held> held = new ConcurrentHashMap<>();
    private final Map<UUID, SlotRef> protocolSlots = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<UUID, SlotRef> eldest) {
            return size() > MAX_SLOT_HISTORY;
        }
    };

    /**
     * Holds {@code player} in {@code sessionId} for the offer's distinct protocol UUIDs.
     *
     * @return the older request and offer when replacing this player's hold left zero players on the older request
     */
    Optional<Completed> hold(
            final UUID player,
            final UUID sessionId,
            final long request,
            final @Nullable UUID offerId,
            final UUID mainProtocolId,
            final @Nullable UUID mapProtocolId,
            final long nanos) {
        final Set<UUID> packs = new HashSet<>();
        packs.add(mainProtocolId);
        if (mapProtocolId != null) {
            packs.add(mapProtocolId);
        }
        final Held next = new Held(request, offerId, player, sessionId, mainProtocolId, mapProtocolId, packs, nanos);
        protocolSlots.put(mainProtocolId, new SlotRef(next, true));
        if (mapProtocolId != null) {
            protocolSlots.put(mapProtocolId, new SlotRef(next, false));
        }
        final Held before = held.put(player, next);
        if (before == null || before.request == request) {
            return Optional.empty();
        }
        return doneIfNoneLeft(before.request).map(doneReq -> new Completed(doneReq, before.offerId));
    }

    /** Returns whether {@code player} is currently held in {@code sessionId}. */
    boolean holds(final UUID player, final @Nullable UUID sessionId) {
        final Held current = held.get(player);
        return current != null && current.sessionId.equals(sessionId);
    }

    /** Returns whether {@code player} currently has any active hold. */
    boolean holds(final UUID player) {
        return held.containsKey(player);
    }

    /** Returns all active offer ids that still hold at least one player. */
    Set<UUID> activeOffers() {
        final Set<UUID> ids = new HashSet<>();
        for (final Held entry : held.values()) {
            if (entry.offerId != null) {
                ids.add(entry.offerId);
            }
        }
        return ids;
    }

    /**
     * Processes a client resource pack status event for {@code player} in {@code currentSessionId}.
     * Only a final status matching the active hold's exact session and protocol UUID can clear the hold.
     */
    Optional<Answered> answer(
            final UUID player,
            final @Nullable UUID currentSessionId,
            final UUID packProtocolId,
            final Status status,
            final long nanos) {
        if (!isFinal(status) || currentSessionId == null) {
            return Optional.empty();
        }
        final Held mine = held.get(player);
        if (mine != null && mine.sessionId.equals(currentSessionId) && mine.pending.remove(packProtocolId)) {
            final boolean isMain = packProtocolId.equals(mine.mainProtocolId);
            if (isMain) {
                mine.mainStatus = status.name();
            } else if (packProtocolId.equals(mine.mapProtocolId)) {
                mine.mapStatus = status.name();
            }
            final boolean allDone = mine.pending.isEmpty();
            boolean last = false;
            if (allDone) {
                held.remove(player);
                last = doneIfNoneLeft(mine.request).isPresent();
            }
            return Optional.of(new Answered(
                    mine.request,
                    mine.offerId,
                    player,
                    mine.mainStatus,
                    mine.mapStatus,
                    isMain,
                    allDone,
                    (nanos - mine.sentNanos) / 1_000_000,
                    last,
                    true));
        }
        final SlotRef late = protocolSlots.get(packProtocolId);
        if (late != null
                && late.entry.player.equals(player)
                && late.entry.sessionId.equals(currentSessionId)
                && late.entry.pending.remove(packProtocolId)) {
            if (late.isMain) {
                late.entry.mainStatus = status.name();
            } else {
                late.entry.mapStatus = status.name();
            }
            return Optional.of(new Answered(
                    late.entry.request,
                    late.entry.offerId,
                    player,
                    late.entry.mainStatus,
                    late.entry.mapStatus,
                    late.isMain,
                    late.entry.pending.isEmpty(),
                    0L,
                    false,
                    false));
        }
        return Optional.empty();
    }

    /** Ends the hold of a player who disconnected. */
    Optional<Released> leave(final UUID player) {
        final Held mine = held.remove(player);
        if (mine == null) {
            return Optional.empty();
        }
        return Optional.of(new Released(
                mine.request, mine.offerId, player, doneIfNoneLeft(mine.request).isPresent()));
    }

    /** Releases every player still held for {@code request} when its hold deadline elapses. */
    List<Released> release(final long request) {
        final List<Released> out = new ArrayList<>();
        final var iterator = held.entrySet().iterator();
        while (iterator.hasNext()) {
            final Map.Entry<UUID, Held> entry = iterator.next();
            if (entry.getValue().request == request) {
                final Held mine = entry.getValue();
                iterator.remove();
                out.add(new Released(mine.request, mine.offerId, entry.getKey(), false));
            }
        }
        if (!out.isEmpty()) {
            final Released last = out.getLast();
            out.set(out.size() - 1, new Released(last.request(), last.offerId(), last.player(), true));
        }
        return out;
    }

    static boolean isFinal(final Status status) {
        return switch (status) {
            case SUCCESSFULLY_LOADED, DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> true;
            case ACCEPTED, DOWNLOADED -> false;
        };
    }

    private Optional<Long> doneIfNoneLeft(final long request) {
        return held.values().stream().anyMatch(mine -> mine.request == request)
                ? Optional.empty()
                : Optional.of(request);
    }
}
