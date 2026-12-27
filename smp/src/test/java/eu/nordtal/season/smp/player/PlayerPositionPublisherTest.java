package eu.nordtal.season.smp.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.game.PlayerPositionStore.PlayerPosition;
import eu.nordtal.season.smp.player.PlayerPositionPublisher.Sample;
import eu.nordtal.season.smp.player.PlayerPositionPublisher.Sink;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;

/** Verifies batching, movement threshold, heartbeat refresh, quit deletion and shutdown cleanup. */
class PlayerPositionPublisherTest {

    private static final UUID ADA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID BEN = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void startClearsStaleRowsAndSchedulesTwoSecondSampling() {
        final Harness harness = new Harness();

        harness.publisher.start();

        assertEquals(Duration.ofSeconds(2), harness.scheduler.delay);
        assertEquals(Duration.ofSeconds(2), harness.scheduler.period);
        assertEquals(0, harness.sink.deleteAllCalls, "start cleanup runs asynchronously");
        harness.drainAsync();
        assertEquals(1, harness.sink.deleteAllCalls);
    }

    @Test
    void movementBatchingWritesMovedPlayersAndSkipsSmallMovements() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0), new Sample(BEN, "world", 100.0, 200.0)));
        harness.tick();
        harness.drainAsync();

        assertEquals(1, harness.sink.batches.size());
        assertEquals(
                List.of(
                        new PlayerPosition(ADA, "world", 10.0, 20.0, harness.clock.instant()),
                        new PlayerPosition(BEN, "world", 100.0, 200.0, harness.clock.instant())),
                harness.sink.batches.getFirst());

        // Move Ada less than 0.5 blocks and Ben by 0.5 blocks exactly.
        harness.clock.advance(Duration.ofSeconds(2));
        harness.online.set(List.of(new Sample(ADA, "world", 10.3, 20.2), new Sample(BEN, "world", 100.5, 200.0)));
        harness.tick();
        harness.drainAsync();

        assertEquals(2, harness.sink.batches.size());
        assertEquals(
                List.of(new PlayerPosition(BEN, "world", 100.5, 200.0, harness.clock.instant())),
                harness.sink.batches.get(1));

        // Neither player moves >= 0.5 blocks and heartbeat is not due yet.
        harness.clock.advance(Duration.ofSeconds(2));
        harness.online.set(List.of(new Sample(ADA, "world", 10.4, 20.2), new Sample(BEN, "world", 100.7, 200.2)));
        harness.tick();
        harness.drainAsync();

        assertEquals(2, harness.sink.batches.size());
    }

    @Test
    void worldChangeTriggersWriteEvenAtSameCoordinates() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();

        harness.clock.advance(Duration.ofSeconds(2));
        harness.online.set(List.of(new Sample(ADA, "world_nether", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();

        assertEquals(2, harness.sink.batches.size());
        assertEquals(
                List.of(new PlayerPosition(ADA, "world_nether", 10.0, 20.0, harness.clock.instant())),
                harness.sink.batches.get(1));
    }

    @Test
    void stationaryPlayerRefreshesOnSixSecondHeartbeat() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.sink.batches.size());

        harness.clock.advance(Duration.ofSeconds(2));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.sink.batches.size());

        harness.clock.advance(Duration.ofSeconds(2));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.sink.batches.size());

        harness.clock.advance(Duration.ofSeconds(2));
        harness.tick();
        harness.drainAsync();
        assertEquals(2, harness.sink.batches.size());
        assertEquals(
                List.of(new PlayerPosition(ADA, "world", 10.0, 20.0, harness.clock.instant())),
                harness.sink.batches.get(1));
    }

    @Test
    void quitRemovesCachedStateAndDeletesRowAsynchronously() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.publisher.cachedCount());

        harness.publisher.onQuit(
                new PlayerQuitEvent(fakePlayer(ADA), Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));

        assertEquals(0, harness.publisher.cachedCount());
        assertTrue(harness.sink.deleted.isEmpty(), "quit deletion runs asynchronously");
        harness.drainAsync();
        assertEquals(List.of(ADA), harness.sink.deleted);
    }

    @Test
    void queuedBatchSkipsPlayerWhoQuitBeforeAsyncWriteRuns() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0), new Sample(BEN, "world", 1.0, 2.0)));
        harness.tick();
        // Ada quits before the queued batch executes asynchronously.
        harness.publisher.handleQuit(ADA);

        harness.drainAsync();

        assertEquals(1, harness.sink.batches.size());
        assertEquals(
                List.of(new PlayerPosition(BEN, "world", 1.0, 2.0, harness.clock.instant())),
                harness.sink.batches.getFirst());
        assertEquals(List.of(ADA), harness.sink.deleted);
    }

    @Test
    void stopCancelsSamplingClearsStateAndDeletesAllRows() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.publisher.cachedCount());
        assertFalse(harness.scheduler.cancelled);

        harness.publisher.stop();

        assertTrue(harness.scheduler.cancelled);
        assertEquals(0, harness.publisher.cachedCount());
        assertEquals(2, harness.sink.deleteAllCalls, "stop clears rows synchronously before the pool closes");

        // Sampling after stop produces no writes.
        harness.clock.advance(Duration.ofSeconds(10));
        harness.publisher.sample();
        harness.drainAsync();
        assertEquals(1, harness.sink.batches.size());
    }

    @Test
    void failedBatchWriteClearsCachedStateSoNextSampleRetries() {
        final Harness harness = new Harness();
        harness.publisher.start();
        harness.drainAsync();

        harness.sink.failNextUpsert = true;
        harness.online.set(List.of(new Sample(ADA, "world", 10.0, 20.0)));
        harness.tick();
        harness.drainAsync();
        assertEquals(0, harness.publisher.cachedCount());
        assertTrue(harness.sink.batches.isEmpty());

        harness.clock.advance(Duration.ofSeconds(2));
        harness.tick();
        harness.drainAsync();
        assertEquals(1, harness.publisher.cachedCount());
        assertEquals(1, harness.sink.batches.size());
    }

    private static Player fakePlayer(final UUID id) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    default -> throw new UnsupportedOperationException("Player." + method.getName());
                });
    }

    private static final class Harness {

        final FakeScheduler scheduler = new FakeScheduler();
        final Deque<Runnable> asyncQueue = new ArrayDeque<>();
        final AtomicReference<List<Sample>> online = new AtomicReference<>(List.of());
        final RecordingSink sink = new RecordingSink();
        final MutableClock clock = new MutableClock(Instant.parse("2026-10-01T12:00:00Z"));
        final PlayerPositionPublisher publisher = new PlayerPositionPublisher(
                scheduler, asyncQueue::addLast, online::get, sink, clock, Logger.getLogger("test"));

        void tick() {
            if (scheduler.work != null && !scheduler.cancelled) {
                scheduler.work.run();
            }
        }

        void drainAsync() {
            while (!asyncQueue.isEmpty()) {
                asyncQueue.removeFirst().run();
            }
        }
    }

    private static final class FakeScheduler implements Scheduler {

        Duration delay;
        Duration period;
        Runnable work;
        boolean cancelled;

        @Override
        public void execute(final Runnable work) {
            work.run();
        }

        @Override
        public Task after(final Duration delay, final Runnable work) {
            return () -> {};
        }

        @Override
        public Task every(final Duration delay, final Duration period, final Runnable work) {
            this.delay = delay;
            this.period = period;
            this.work = work;
            this.cancelled = false;
            return () -> cancelled = true;
        }
    }

    private static final class RecordingSink implements Sink {

        final List<List<PlayerPosition>> batches = new ArrayList<>();
        final List<UUID> deleted = new ArrayList<>();
        int deleteAllCalls;
        boolean failNextUpsert;

        @Override
        public void upsertBatch(final List<PlayerPosition> positions) {
            if (failNextUpsert) {
                failNextUpsert = false;
                throw new IllegalStateException("database unavailable");
            }
            batches.add(List.copyOf(positions));
        }

        @Override
        public void delete(final UUID mcUuid) {
            deleted.add(mcUuid);
        }

        @Override
        public void deleteAll() {
            deleteAllCalls++;
        }
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        MutableClock(final Instant start) {
            this.current = start;
        }

        void advance(final Duration delta) {
            current = current.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
