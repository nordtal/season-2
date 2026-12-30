package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifications;
import eu.nordtal.season.database.notify.SignalHub;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** Verifies targeted PostgreSQL signal routing and timer-based player expiry without database polling. */
final class MapServerSignalTest {

    private static final Instant NOW = Instant.parse("2026-12-26T02:00:00Z");

    @Test
    void playerPositionSignalRefreshesOnlyPlayersWithoutCallingReadWorld(@TempDir final Path temp) throws Exception {
        final CountingSource source = new CountingSource(MapServerTest.sampleWorld("Finn"), List.of());
        final SignalFeed feed = new SignalFeed();

        try (MapServer server = new MapServer(
                        MapServerTest.config(temp, false, null), source, id -> true, InstantSource.fixed(NOW));
                MapServerTest.SseRecorder sse = MapServerTest.SseRecorder.open(server.start());
                SignalHub hub =
                        new SignalHub(feed, "test-map-signals", LoggerFactory.getLogger(MapServerSignalTest.class))) {
            sse.awaitEvent("world");
            sse.awaitEvent("players");
            server.bindSignals(hub);
            assertTrue(hub.channels().contains(Channel.PLAYER_POSITION));
            assertTrue(hub.channels().contains(Channel.GAME_DATA));
            assertFalse(MapServer.WORLD_CHANNELS.contains(Channel.PLAYER_POSITION));
            source.world.set(MapServerTest.sampleWorld("Connected"));
            source.players.set(List.of(MapServerTest.timedPlayer(
                    "00000000-0000-4000-8000-000000000099", "Initial", 3979, 2188, "germany", "Deutschland", NOW)));
            hub.start();
            assertTrue(feed.awaitReady());
            assertTrue(sse.awaitEvent("world").data().contains("Connected"));
            assertTrue(sse.awaitEvent("players").data().contains("Initial"));

            final int worldBefore = source.readWorldCalls.get();
            final int gameDataBefore = source.gameDataCalls.get();
            final int playersBefore = source.readPlayersCalls.get();

            source.players.set(List.of(MapServerTest.timedPlayer(
                    "069a79f4-44e9-4726-a5be-fca90e38aaf5", "Ada", 3980, 2190, "germany", "Deutschland", NOW)));
            feed.emit(Channel.PLAYER_POSITION);

            assertTrue(sse.awaitEvent("players").data().contains("Ada"));
            assertTrue(source.readPlayersCalls.get() > playersBefore);
            assertEquals(worldBefore, source.readWorldCalls.get(), "PLAYER_POSITION must never call readWorld");
            assertEquals(gameDataBefore, source.gameDataCalls.get(), "PLAYER_POSITION must never refresh game data");

            source.world.set(MapServerTest.sampleWorld("AfterSmp"));
            feed.emit(Channel.SMP);
            assertTrue(sse.awaitEvent("world").data().contains("AfterSmp"));
            assertEquals(worldBefore + 1, source.readWorldCalls.get());
            assertEquals(gameDataBefore, source.gameDataCalls.get());

            source.world.set(MapServerTest.sampleWorld("AfterGameData"));
            feed.emit(Channel.GAME_DATA);
            assertTrue(sse.awaitEvent("world").data().contains("AfterGameData"));
            assertEquals(gameDataBefore + 1, source.gameDataCalls.get());
            assertEquals(worldBefore + 2, source.readWorldCalls.get());
        }
    }

    @Test
    void cachedPlayersExpireAtOldestUpdatedPlusTenSecondsWithoutDatabaseReads(@TempDir final Path temp)
            throws Exception {
        final AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-27T12:00:00Z"));
        final InstantSource clock = clockRef::get;
        final CountingSource source = new CountingSource(MapServerTest.sampleWorld("Finn"), List.of());

        try (MapServer server = new MapServer(MapServerTest.config(temp, false, null), source, id -> true, clock);
                MapServerTest.SseRecorder sse = MapServerTest.SseRecorder.open(server.start())) {
            sse.awaitEvent("world");
            sse.awaitEvent("players");

            final Instant base = clock.instant();
            source.players.set(List.of(
                    MapServerTest.timedPlayer(
                            "00000000-0000-4000-8000-000000000001",
                            "Alice",
                            3979,
                            2188,
                            "germany",
                            "Deutschland",
                            base),
                    MapServerTest.timedPlayer(
                            "00000000-0000-4000-8000-000000000002",
                            "Bob",
                            3985,
                            2192,
                            "austria",
                            "Österreich",
                            base.plusSeconds(10))));
            server.refreshPlayersNow();

            final MapServerTest.SseEvent initial = sse.awaitEvent("players");
            assertTrue(initial.data().contains("Alice"));
            assertTrue(initial.data().contains("Bob"));
            assertTrue(server.hasPlayerExpiryCheckScheduled(), "timer must be scheduled for Alice");

            final int worldAfterStart = source.readWorldCalls.get();
            final int playersAfterStart = source.readPlayersCalls.get();

            clockRef.set(base.plus(MapStateReader.LIVE_PLAYER_MAX_AGE).plusMillis(1));
            server.expireStalePlayersNow();

            final MapServerTest.SseEvent afterExpiry = sse.awaitEvent("players");
            assertFalse(afterExpiry.data().contains("Alice"), "Alice must expire after oldest updated + 10 s");
            assertTrue(afterExpiry.data().contains("Bob"), "Bob must stay until his own expiry");
            assertEquals(worldAfterStart, source.readWorldCalls.get(), "expiry must not call readWorld");
            assertEquals(playersAfterStart, source.readPlayersCalls.get(), "expiry must not poll readPlayers");
            assertTrue(server.hasPlayerExpiryCheckScheduled(), "timer must reschedule for remaining player Bob");
        }
    }

    private static final class CountingSource implements WorldStateSource {

        final AtomicReference<MapModel.WorldDocument> world;
        final AtomicReference<List<TimedPlayer>> players;
        final AtomicInteger readWorldCalls = new AtomicInteger();
        final AtomicInteger readPlayersCalls = new AtomicInteger();
        final AtomicInteger gameDataCalls = new AtomicInteger();

        CountingSource(final MapModel.WorldDocument initialWorld, final List<TimedPlayer> initialPlayers) {
            this.world = new AtomicReference<>(initialWorld);
            this.players = new AtomicReference<>(initialPlayers);
        }

        @Override
        public void refreshGameData() {
            gameDataCalls.incrementAndGet();
        }

        @Override
        public MapModel.WorldDocument readWorld(final TerrainService terrainService) {
            readWorldCalls.incrementAndGet();
            return world.get();
        }

        @Override
        public List<TimedPlayer> readPlayers() {
            readPlayersCalls.incrementAndGet();
            return players.get();
        }

        @Override
        public Optional<byte[]> readNpcSkinPng(final UUID skinId) {
            return Optional.empty();
        }
    }

    private static final class SignalFeed implements Notifications.Connector {

        private final BlockingQueue<Set<Channel>> signals = new LinkedBlockingQueue<>();
        private final CountDownLatch ready = new CountDownLatch(1);

        @Override
        public Notifications listen(final Set<Channel> channels) {
            return new Notifications() {
                @Override
                public Set<Channel> awaitNotification(final Duration timeout) {
                    ready.countDown();
                    try {
                        final @Nullable Set<Channel> next = signals.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
                        return next == null ? Set.of() : next;
                    } catch (final InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return Set.of();
                    }
                }

                @Override
                public void close() {}
            };
        }

        boolean awaitReady() throws InterruptedException {
            return ready.await(5, TimeUnit.SECONDS);
        }

        void emit(final Channel channel) {
            signals.offer(Set.of(channel));
        }
    }
}
