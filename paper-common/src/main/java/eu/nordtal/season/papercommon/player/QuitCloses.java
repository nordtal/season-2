package eu.nordtal.season.papercommon.player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Counts pending connection closes after normal quits so a delayed close never aborts a rapid reconnect. */
final class QuitCloses {

    private final Map<UUID, Integer> pending = new ConcurrentHashMap<>();

    void record(final UUID player) {
        pending.merge(player, 1, Integer::sum);
    }

    boolean consume(final UUID player) {
        final AtomicBoolean consumed = new AtomicBoolean();
        pending.computeIfPresent(player, (key, count) -> {
            consumed.set(true);
            return count <= 1 ? null : count - 1;
        });
        return consumed.get();
    }
}
