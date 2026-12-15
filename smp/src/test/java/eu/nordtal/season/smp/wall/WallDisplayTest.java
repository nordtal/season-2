package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class WallDisplayTest {

    @Test
    void overworldDayNightTransitionsUpdateFallbackBrightnessOnlyOnFlip() {
        assertFalse(WallPackets.isNight(0L));
        assertFalse(WallPackets.isNight(12_499L));
        assertTrue(WallPackets.isNight(12_500L));
        assertTrue(WallPackets.isNight(18_000L));
        assertTrue(WallPackets.isNight(23_499L));
        assertFalse(WallPackets.isNight(23_500L));
        assertTrue(WallPackets.isNight(24_000L + 15_000L));

        assertEquals(14 << 4 | 10 << 20, WallPackets.OVERWORLD_DAY_BRIGHT);
        assertEquals(8 << 4 | 10 << 20, WallPackets.OVERWORLD_NIGHT_BRIGHT);
        assertEquals(WallPackets.OVERWORLD_DAY_BRIGHT, WallPackets.fallbackBright(Look.FIELD, false));
        assertEquals(WallPackets.OVERWORLD_NIGHT_BRIGHT, WallPackets.fallbackBright(Look.FIELD, true));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.NETHER, false));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.NETHER, true));
        assertEquals(10 << 4 | 15 << 20, WallPackets.fallbackBright(Look.END, false));
        assertEquals(10 << 4 | 15 << 20, WallPackets.fallbackBright(Look.END, true));

        final RecordingSink sink = new RecordingSink();
        final WallDisplay display = new WallDisplay(fixedClock(new AtomicLong(1_000_000L)), sink);
        final UUID playerId = UUID.randomUUID();
        final World world = fakeWorld(new AtomicLong(6_000L));
        final Location location = new Location(world, 0.5, 64, 0.5);
        final Player player = fakePlayer(playerId, world, location, false);
        final Map<String, Walls.Drawn> walls = squareWalls(1);

        display.show(walls, player, location);
        final int count = sink.fallbackSpawns.size();
        assertTrue(count > 0);
        assertEquals(0, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 6_000L);
        display.syncLighting(playerId, Look.FIELD, 12_000L);
        assertEquals(0, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 13_000L);
        assertEquals(count, sink.brightnessUpdates.size());
        assertTrue(sink.brightnessUpdates.stream()
                .allMatch(update -> update.light() == WallPackets.OVERWORLD_NIGHT_BRIGHT));

        display.syncLighting(playerId, Look.FIELD, 18_000L);
        assertEquals(count, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 23_600L);
        assertEquals(count * 2, sink.brightnessUpdates.size());
        assertTrue(sink.brightnessUpdates.subList(count, count * 2).stream()
                .allMatch(update -> update.light() == WallPackets.OVERWORLD_DAY_BRIGHT));
    }

    @Test
    void redrawingAtDuskAndDawnUpdatesExistingFallbackStrips() {
        final RecordingSink sink = new RecordingSink();
        final WallDisplay display = new WallDisplay(Clock.systemUTC(), sink);
        final UUID playerId = UUID.randomUUID();
        final AtomicLong time = new AtomicLong(12_499L);
        final World world = fakeWorld(time);
        final Location location = new Location(world, 0.5, 64, 0.5);
        final Player player = fakePlayer(playerId, world, location, false);
        final Map<String, Walls.Drawn> walls = squareWalls(1);

        display.show(walls, player, location);
        final Set<Integer> originalIds = Set.copyOf(sink.fallbackSpawns.keySet());
        assertFalse(originalIds.isEmpty());
        assertTrue(sink.fallbackSpawns.values().stream()
                .allMatch(s -> s.brightness() == WallPackets.OVERWORLD_DAY_BRIGHT));
        assertTrue(sink.brightnessUpdates.isEmpty());

        time.set(12_500L);
        display.show(walls, player, location);
        display.show(walls, player, location);
        assertEquals(originalIds, sink.fallbackSpawns.keySet());
        assertEquals(
                originalIds,
                sink.brightnessUpdates.stream().map(BrightnessUpdate::id).collect(Collectors.toSet()));
        assertEquals(originalIds.size(), sink.brightnessUpdates.size());
        assertTrue(sink.brightnessUpdates.stream()
                .allMatch(update -> update.light() == WallPackets.OVERWORLD_NIGHT_BRIGHT));

        sink.brightnessUpdates.clear();
        time.set(23_500L);
        display.show(walls, player, location);
        assertEquals(originalIds, sink.fallbackSpawns.keySet());
        assertEquals(
                originalIds,
                sink.brightnessUpdates.stream().map(BrightnessUpdate::id).collect(Collectors.toSet()));
        assertEquals(originalIds.size(), sink.brightnessUpdates.size());
        assertTrue(
                sink.brightnessUpdates.stream().allMatch(update -> update.light() == WallPackets.OVERWORLD_DAY_BRIGHT));
    }

    @Test
    void fieldBrightnessAndVisualRangeEncodeDynamicStubWidthAndRealBottomForShader() {
        for (final boolean underground : new boolean[] {false, true}) {
            final int staticPacked = WallPackets.fieldBright(underground, false, 60.0);
            final int staticCode = decodeCode(staticPacked);
            assertEquals(underground ? 1 : 0, staticCode);

            for (final double bottom : new double[] {-96.0, -74.0, 0.0, 56.0, 128.0, 320.0}) {
                final int dynPacked = WallPackets.fieldBright(underground, true, bottom);
                final int code = decodeCode(dynPacked);
                final boolean decodedUnderground = code > 120;
                final int idx = decodedUnderground ? code - 121 : code - 2;
                final double decodedBottom = -96.0 + idx * 4.0;
                assertEquals(underground, decodedUnderground);
                assertTrue(code >= 2 && code <= 239);
                assertTrue(decodedBottom <= bottom && bottom - decodedBottom < 4.0);
            }
        }
        final Band.Range grounded = new Band.Range(56.0, 82.0);
        final Band.Range sky = new Band.Range(56.0, Band.RISE_TOP);
        for (final double w : new double[] {0.01, 0.413, 1.0, 1.85, 3.96}) {
            final Band.Range visGrounded = WallPackets.fieldVisualRange(true, grounded, sky, 0.0, w);
            final double decodedW = (-visGrounded.bottom() - 256.0) / 128.0;
            assertEquals(w, decodedW, 1e-9);
            assertEquals(82.0 + 32.0, visGrounded.top(), 1e-9);

            final Band.Range visSky = WallPackets.fieldVisualRange(true, grounded, sky, 1.0, w);
            assertEquals(w, (-visSky.bottom() - 256.0) / 128.0, 1e-9);
            assertEquals(Band.RISE_TOP, visSky.top(), 1e-9);
        }
    }

    private static int decodeCode(final int packed) {
        final int blockLight = (packed >> 4) & 15;
        final int skyLight = (packed >> 20) & 15;
        assertTrue(blockLight >= 1 && blockLight <= 15);
        return (blockLight - 1) * 16 + skyLight;
    }

    @Test
    void takeOffAndLandingStretchNeverDropsSkyRevealWhileSkyLayerIsActive() {
        final Viewer landing = new Viewer("nordtal");
        landing.turn(true, 0L);
        landing.markSkyReveal(2);
        landing.turn(false, 2_000L);
        for (int tick = 0; tick <= Band.STRETCH_TICKS; tick++) {
            final double stretched = landing.stretched(2_000L + tick * 50L);
            final int reveal = WallDisplay.skyReveal(landing, 78.0, stretched, -64, 320, true);
            if (stretched > 1e-9) {
                assertTrue(reveal > 0, "skyReveal dropped to 0 while stretch still active at stretched=" + stretched);
            }
        }
        final Viewer takingOff = new Viewer("nordtal");
        takingOff.turn(true, 0L);
        assertEquals(0, WallDisplay.skyReveal(takingOff, 78.0, 0.5, -64, 320, false));
        assertTrue(WallDisplay.skyReveal(takingOff, 78.0, 1.0, -64, 320, false) >= 1);
    }

    @Test
    void doubleBufferedSwapSpawnsHiddenWarmsUpTwoTicksCommitsAtomicallyAndDestroysFourTicksLater() {
        final RecordingSink sink = new RecordingSink();
        final AtomicLong now = new AtomicLong(1_000_000L);
        final WallDisplay display = new WallDisplay(fixedClock(now), sink);
        final UUID playerId = UUID.randomUUID();
        final World world = fakeWorld(new AtomicLong(6_000L));
        final Location location = new Location(world, 2.0, 64, 2.0);
        final Player player = fakePlayer(playerId, world, location, false);

        final Map<String, Walls.Drawn> initial = squareWalls(8);
        display.show(initial, player, location);
        final Set<Integer> oldFieldIds = Set.copyOf(sink.fieldSpawns.keySet());
        assertFalse(oldFieldIds.isEmpty());
        assertTrue(sink.fieldSpawns.values().stream().allMatch(s -> s.appearance() != null));

        // Overlapping width change (8 to 4 columns) stages replacements hidden while old strips stay live.
        final Map<String, Walls.Drawn> smaller = squareWalls(4);
        display.show(smaller, player, location);
        final List<Integer> stagedFieldIds = sink.fieldSpawns.entrySet().stream()
                .filter(e -> !oldFieldIds.contains(e.getKey()))
                .map(Map.Entry::getKey)
                .toList();
        assertFalse(stagedFieldIds.isEmpty());
        assertTrue(
                stagedFieldIds.stream().allMatch(id -> sink.fieldSpawns.get(id).appearance() == null));
        assertEquals(0, sink.hidden, "old strips stay visible during 2-tick warm-up");
        assertEquals(0, sink.removals);

        now.addAndGet(50L);
        display.tick(smaller, player);
        assertEquals(0, sink.hidden, "tick 1 stays in warm-up");

        now.addAndGet(50L);
        display.tick(smaller, player);
        assertTrue(sink.hidden > 0, "tick 2 commits staged replacements and hides old strips");
        for (final int id : stagedFieldIds) {
            final Integer revealBundle = sink.revealBundles.get(id);
            assertNotNull(revealBundle, "staged field must be revealed with a non-empty item");
            assertTrue(revealBundle > 0, "reveal must run inside a packet bundle");
            assertTrue(
                    sink.hideBundles.values().contains(revealBundle),
                    "replacement reveal and old-strip hide must share one atomic bundle");
        }
        assertEquals(0, sink.removals, "hidden old strips wait RETIRE_TICKS before DestroyEntities");

        for (int i = 1; i < Viewer.RETIRE_TICKS; i++) {
            now.addAndGet(50L);
            display.tick(smaller, player);
            assertEquals(0, sink.removals);
        }
        now.addAndGet(50L);
        display.tick(smaller, player);
        assertTrue(sink.removals > 0, "DestroyEntities cleans up hidden old strips after RETIRE_TICKS");
    }

    @Test
    void consecutiveSwapsKeepOriginalLiveUntilLatestReplacementWarmsUpAndTerrainRetintNeverRevealsStaged() {
        final RecordingSink sink = new RecordingSink();
        final AtomicLong now = new AtomicLong(1_000_000L);
        final AtomicLong worldTime = new AtomicLong(6_000L);
        final WallDisplay display = new WallDisplay(fixedClock(now), sink);
        final UUID playerId = UUID.randomUUID();
        final World world = fakeWorld(worldTime);
        final Location location = new Location(world, 2.0, 64, 2.0);
        final Player player = fakePlayer(playerId, world, location, false);

        final Map<String, Walls.Drawn> w8 = squareWalls(8);
        display.show(w8, player, location);
        final Set<Integer> oldFbIds = Set.copyOf(sink.fallbackSpawns.keySet());

        // First swap stages s1 hidden.
        final Map<String, Walls.Drawn> w6 = squareWalls(6);
        display.show(w6, player, location);
        final Set<Integer> s1Ids = sink.fallbackSpawns.keySet().stream()
                .filter(id -> !oldFbIds.contains(id))
                .collect(Collectors.toSet());
        assertFalse(s1Ids.isEmpty());
        assertTrue(s1Ids.stream().allMatch(id -> sink.fallbackSpawns.get(id).model() == null));

        // Day-to-night flip while s1 is staged updates live oldFbIds only, never touching staged s1Ids.
        worldTime.set(15_000L);
        display.syncLighting(playerId, Look.FIELD, 15_000L);
        assertEquals(
                oldFbIds,
                sink.brightnessUpdates.stream().map(BrightnessUpdate::id).collect(Collectors.toSet()));

        // Second swap supersedes s1 before commit: never-shown s1 is destroyed immediately, oldFbIds stay live.
        advanceTicks(display, w6, player, now, 1);
        final Map<String, Walls.Drawn> w4 = squareWalls(4);
        display.show(w4, player, location);
        final Set<Integer> s2Ids = sink.fallbackSpawns.keySet().stream()
                .filter(id -> !oldFbIds.contains(id) && !s1Ids.contains(id))
                .collect(Collectors.toSet());
        assertFalse(s2Ids.isEmpty());
        assertTrue(sink.removals > 0, "superseded never-shown s1 is removed immediately");
        assertEquals(0, sink.hidden);

        // Two ticks after s2 staged: s2 commits atomically and hides oldFbIds.
        advanceTicks(display, w4, player, now, 1);
        assertEquals(0, sink.hidden);
        advanceTicks(display, w4, player, now, 1);
        assertTrue(sink.hidden > 0);
        for (final int id : s2Ids) {
            final Integer fbRevealBundle = sink.revealBundles.get(id);
            assertNotNull(fbRevealBundle, "staged fallback must be revealed with a model");
            assertTrue(fbRevealBundle > 0 && sink.hideBundles.values().contains(fbRevealBundle));
        }
        final int removalsBeforeRetire = sink.removals;
        advanceTicks(display, w4, player, now, Viewer.RETIRE_TICKS);
        assertTrue(sink.removals > removalsBeforeRetire);
    }

    private static void advanceTicks(
            final WallDisplay display,
            final Map<String, Walls.Drawn> walls,
            final Player player,
            final AtomicLong now,
            final int count) {
        for (int i = 0; i < count; i++) {
            now.addAndGet(50L);
            display.tick(walls, player);
        }
    }

    @Test
    void fallbackSlopeChangeTriggersAtomicSwapInsteadOfSlerpingShearRotations() {
        assertFalse(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 1.0, 0.0, 1.0, 0.10));
        assertFalse(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 0.98, 0.02, 1.02, 0.02));
        assertTrue(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 0.50, 0.0, 1.30, 0.0));
        assertTrue(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 1.0, 0.25, 1.0, 0.25));

        final RecordingSink sink = new RecordingSink();
        final AtomicLong now = new AtomicLong(1_000_000L);
        final AtomicBoolean sloped = new AtomicBoolean(false);
        final Grounds grounds = new Grounds((w, bx, bz, fromY) -> sloped.get() ? 64 + Math.max(0, bx) : 64);
        final WallDisplay display = new WallDisplay(fixedClock(now), sink, grounds);
        final UUID playerId = UUID.randomUUID();
        final World world = fakeWorld(new AtomicLong(6_000L));
        final Location location = new Location(world, 4.0, 64, 4.0);
        final Player player = fakePlayer(playerId, world, location, false);
        final Map<String, Walls.Drawn> walls = squareWalls(8);

        display.show(walls, player, location);
        final Set<Integer> flatIds = Set.copyOf(sink.fallbackSpawns.keySet());
        assertFalse(flatIds.isEmpty());

        sloped.set(true);
        display.clearGrounds();
        display.show(walls, player, location);
        final List<Integer> stagedSlopeIds = sink.fallbackSpawns.entrySet().stream()
                .filter(e -> !flatIds.contains(e.getKey()))
                .map(Map.Entry::getKey)
                .toList();
        assertFalse(stagedSlopeIds.isEmpty(), "slope jump must stage fresh entities instead of SLERPing rotations");
        assertTrue(stagedSlopeIds.stream()
                .allMatch(id -> sink.fallbackSpawns.get(id).model() == null));
        assertEquals(0, sink.hidden);

        now.addAndGet(50L);
        display.tick(walls, player);
        now.addAndGet(50L);
        display.tick(walls, player);
        assertTrue(sink.hidden > 0, "staged sheared fallbacks commit atomically after warm-up");
    }

    @Test
    void snapIfFlyingInitializesFullFlightAndSkySnowImmediately() {
        final RecordingSink sink = new RecordingSink();
        final AtomicLong now = new AtomicLong(1_000_000L);
        final WallDisplay display = new WallDisplay(fixedClock(now), sink);
        final UUID playerId = UUID.randomUUID();
        final World world = fakeWorld(new AtomicLong(6_000L));
        final Location location = new Location(world, 4.0, 80, 4.0);
        final Player player = fakePlayer(playerId, world, location, true);
        final Map<String, Walls.Drawn> walls = squareWalls(8);

        display.snapIfFlying(walls, player, location);
        display.show(walls, player, location);
        assertTrue(
                sink.fallbackSpawns.values().stream()
                        .anyMatch(s -> s.model() != null && s.model().contains("_sky_snow")),
                "flying destination spawn must include SKY_SNOW from frame 0");
    }

    @Test
    void bundleLimiterSplitsLargeBatchesAtPacketCap() {
        final WallPackets.BundleLimiter limiter = new WallPackets.BundleLimiter(WallPackets.MAX_BUNDLE_PACKETS);
        final int[] delimiters = {0};
        limiter.run(
                () -> {
                    for (int i = 0; i < WallPackets.MAX_BUNDLE_PACKETS + 1; i++) {
                        limiter.beforePacket(() -> delimiters[0]++);
                    }
                },
                () -> delimiters[0]++);
        assertEquals(4, delimiters[0], "exceeding MAX_BUNDLE_PACKETS splits into two valid delimiter pairs");
    }

    private static Map<String, Walls.Drawn> squareWalls(final int size) {
        final Wall wall = new Wall(List.of(new Area(List.of(
                new Area.Point(0, 0), new Area.Point(size, 0), new Area.Point(size, size), new Area.Point(0, size)))));
        return Map.of("nordtal", new Walls.Drawn(wall, Look.FIELD));
    }

    private static Clock fixedClock(final AtomicLong now) {
        return new Clock() {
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
                return Instant.ofEpochMilli(now.get());
            }
        };
    }

    private static World fakeWorld(final AtomicLong time) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getName" -> "nordtal";
                    case "getEnvironment" -> World.Environment.NORMAL;
                    case "getTime" -> time.get();
                    case "getMinHeight" -> -64;
                    case "getMaxHeight" -> 320;
                    case "hasCeiling", "isChunkLoaded" -> false;
                    case "hasCollisionsIn" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player fakePlayer(
            final UUID playerId, final World world, final Location location, final boolean flying) {
        final BoundingBox box = new BoundingBox(
                location.getX() - 0.3,
                location.getY(),
                location.getZ() - 0.3,
                location.getX() + 0.3,
                location.getY() + 1.8,
                location.getZ() + 0.3);
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getWorld" -> world;
                    case "getLocation" -> location;
                    case "getEyeHeight" -> 1.62;
                    case "isOnline" -> true;
                    case "isFlying" -> flying;
                    case "isGliding", "isInWater", "isInLava", "isClimbing" -> false;
                    case "getVehicle" -> null;
                    case "getBoundingBox" -> box;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private record BrightnessUpdate(int id, int light) {}

    private record FieldSpawn(Strips.@Nullable FieldAppearance appearance, int brightness) {}

    private record FallbackSpawn(@Nullable String model, int brightness) {}

    private static final class RecordingSink implements WallSink {

        private int nextEntityId = 1;
        private int nextBundleId = 1;
        private int activeBundle;
        private int hidden;
        private int removals;
        private final List<BrightnessUpdate> brightnessUpdates = new ArrayList<>();
        private final Map<Integer, FieldSpawn> fieldSpawns = new HashMap<>();
        private final Map<Integer, FallbackSpawn> fallbackSpawns = new HashMap<>();
        private final Map<Integer, Integer> revealBundles = new HashMap<>();
        private final Map<Integer, Integer> hideBundles = new HashMap<>();

        @Override
        public int newId() {
            return nextEntityId++;
        }

        @Override
        public void spawnPixel(
                final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {}

        @Override
        public void spawnFieldStrip(
                final UUID viewer,
                final int id,
                final double anchorX,
                final double anchorY,
                final double anchorZ,
                final double x,
                final double z,
                final float yaw,
                final int width,
                final double columnWidth,
                final float viewRange,
                final Band.Range range,
                final int brightness,
                final Strips.@Nullable FieldAppearance appearance) {
            fieldSpawns.put(id, new FieldSpawn(appearance, brightness));
        }

        @Override
        public void updateFieldStrip(
                final UUID viewer,
                final int id,
                final double anchorX,
                final double anchorY,
                final double anchorZ,
                final double x,
                final double z,
                final int width,
                final double columnWidth,
                final Band.Range range,
                final int ticks,
                final @Nullable Integer brightness,
                final Strips.@Nullable FieldAppearance appearance) {
            if (appearance != null) {
                revealBundles.put(id, activeBundle);
            }
        }

        @Override
        public void spawnFallbackStrip(
                final UUID viewer,
                final int id,
                final double anchorX,
                final double anchorY,
                final double anchorZ,
                final double x,
                final double z,
                final Strips.Layer layer,
                final float yaw,
                final double stripAnchorY,
                final double slope,
                final double columnWidth,
                final float viewRange,
                final int brightness,
                final @Nullable String model) {
            fallbackSpawns.put(id, new FallbackSpawn(model, brightness));
        }

        @Override
        public void updateFallbackStrip(
                final UUID viewer,
                final int id,
                final double anchorX,
                final double anchorY,
                final double anchorZ,
                final double x,
                final double z,
                final Strips.Layer layer,
                final float yaw,
                final double stripAnchorY,
                final double slope,
                final double columnWidth,
                final int ticks,
                final @Nullable Integer brightness,
                final @Nullable String model) {
            if (model != null) {
                revealBundles.put(id, activeBundle);
            }
        }

        @Override
        public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {
            brightnessUpdates.add(new BrightnessUpdate(id, brightness));
        }

        @Override
        public void move(final UUID viewer, final int id, final Panel panel, final double base) {}

        @Override
        public void remodel(final UUID viewer, final int id, final Band.Seen seen) {}

        @Override
        public void bundle(final UUID viewer, final Runnable batch) {
            final int prev = activeBundle;
            if (prev == 0) {
                activeBundle = nextBundleId++;
            }
            try {
                batch.run();
            } finally {
                activeBundle = prev;
            }
        }

        @Override
        public void hideStrips(final UUID viewer, final int... ids) {
            hidden += ids.length;
            for (final int id : ids) {
                hideBundles.put(id, activeBundle);
            }
        }

        @Override
        public void remove(final UUID viewer, final int... ids) {
            removals += ids.length;
        }
    }
}
