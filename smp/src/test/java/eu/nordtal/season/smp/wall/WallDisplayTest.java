package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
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
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ignored -> {}, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Strips.FallbackStrip strip = fallbackStrip(0);

        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, WallPackets.OVERWORLD_DAY_BRIGHT, Map.of(strip.key(), strip));
        assertEquals(0, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 6_000L);
        display.syncLighting(playerId, Look.FIELD, 12_000L);
        assertEquals(0, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 13_000L);
        assertEquals(
                List.of(WallPackets.OVERWORLD_NIGHT_BRIGHT),
                sink.brightnessUpdates.stream().map(BrightnessUpdate::light).toList());

        display.syncLighting(playerId, Look.FIELD, 18_000L);
        assertEquals(1, sink.brightnessUpdates.size());

        display.syncLighting(playerId, Look.FIELD, 23_600L);
        assertEquals(
                List.of(WallPackets.OVERWORLD_NIGHT_BRIGHT, WallPackets.OVERWORLD_DAY_BRIGHT),
                sink.brightnessUpdates.stream().map(BrightnessUpdate::light).toList());
    }

    @Test
    void redrawingAtDuskAndDawnUpdatesExistingFallbackStrips() {
        final RecordingSink sink = new RecordingSink();
        final WallDisplay display = new WallDisplay(Clock.systemUTC(), ignored -> {}, sink);
        final UUID playerId = UUID.randomUUID();
        final AtomicLong time = new AtomicLong(12_499L);
        final World world = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getName" -> "nordtal";
                    case "getEnvironment" -> World.Environment.NORMAL;
                    case "getTime" -> time.get();
                    case "getMinHeight" -> -64;
                    case "getMaxHeight" -> 320;
                    case "hasCeiling", "isChunkLoaded" -> false;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        final Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getEyeHeight" -> 1.62;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        final Wall wall = new Wall(List.of(new Area(
                List.of(new Area.Point(0, 0), new Area.Point(1, 0), new Area.Point(1, 1), new Area.Point(0, 1)))));
        final Map<String, Walls.Drawn> walls = Map.of("nordtal", new Walls.Drawn(wall, Look.FIELD));
        final Location location = new Location(world, 0.5, 64, 0.5);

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
        final long now = 1_000_000L;
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC), ignored -> {}, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FieldStrip initial = fieldStrip(0);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(initial.key(), initial));
        final int oldId = viewer.liveFields().keySet().iterator().next();
        assertNotNull(sink.fieldSpawns.get(oldId).appearance(), "initial spawn with no old strip appears immediately");

        // Overlapping width change (8 -> 4 columns at same position) must stage hidden while old strip stays live.
        final Strips.FieldKey nextKey = new Strips.FieldKey(2L, 0f, 0, 4);
        final Strips.FieldStrip replacement = new Strips.FieldStrip(
                nextKey,
                2.0,
                0.03,
                0f,
                4,
                1.0,
                new Strips.FieldAppearance("border/field_strip_4", List.of(0)),
                new Band.Range(61, 87),
                new Band.Range(61, Band.RISE_TOP));
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(nextKey, replacement));
        assertEquals(Set.of(oldId), viewer.liveFields().keySet(), "live set stays intact while replacement warms up");
        assertNotNull(viewer.stagedFields());
        final int stagedId = viewer.stagedFields().staged().getFirst().id();
        assertNull(sink.fieldSpawns.get(stagedId).appearance(), "replacement spawns hidden with ITEM=EMPTY");
        assertEquals(0, sink.hidden, "old strip stays visible during 2-tick warm-up");
        assertEquals(0, sink.removals);

        // Tick +1: still warming up, no commit yet.
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 50L);
        assertEquals(Set.of(oldId), viewer.liveFields().keySet());
        assertEquals(0, sink.hidden);

        // Tick +2: atomic commit bundle reveals staged and hides old strip together.
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 100L);
        assertEquals(Set.of(stagedId), viewer.liveFields().keySet());
        assertNull(viewer.stagedFields());
        assertEquals(1, sink.hidden);
        final Integer revealBundle = sink.revealBundles.get(stagedId);
        final Integer hideBundle = sink.hideBundles.get(oldId);
        assertNotNull(revealBundle, "staged field must be revealed with a non-empty item");
        assertTrue(revealBundle > 0, "reveal must run inside a packet bundle");
        assertEquals(revealBundle, hideBundle, "replacement reveal and old-strip hide must share one atomic bundle");
        assertEquals(0, sink.removals, "hidden old strip waits RETIRE_TICKS before DestroyEntities");

        // Ticks +3..+5: still waiting.
        for (int i = 1; i < Viewer.RETIRE_TICKS; i++) {
            display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 100L + i * 50L);
            assertEquals(0, sink.removals);
        }

        // Tick +6: DestroyEntities cleans up the hidden old strip.
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 100L + Viewer.RETIRE_TICKS * 50L);
        assertEquals(1, sink.removals);
    }

    @Test
    void consecutiveSwapsKeepOriginalLiveUntilLatestReplacementWarmsUpAndTerrainRetintNeverRevealsStaged() {
        final RecordingSink sink = new RecordingSink();
        final long now = 1_000_000L;
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC), ignored -> {}, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final int bright = WallPackets.OVERWORLD_DAY_BRIGHT;

        final Strips.FallbackStrip initial = fallbackStrip(0);
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(initial.key(), initial));
        final int oldId = viewer.liveFallbacks().keySet().iterator().next();

        // First swap stages s1 hidden.
        final Strips.FallbackStrip s1 = fallbackStrip(2L, 4, 2.0, 0.03);
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(s1.key(), s1));
        final int s1Id = viewer.stagedFallbacks().staged().getFirst().id();
        assertNull(sink.fallbackSpawns.get(s1Id).model());
        assertEquals(Set.of(oldId), viewer.liveFallbacks().keySet());

        // Day/night flip while s1 is staged updates live oldId only, never touching staged s1Id.
        display.syncLighting(playerId, Look.FIELD, 15_000L);
        assertEquals(
                List.of(oldId),
                sink.brightnessUpdates.stream().map(BrightnessUpdate::id).toList());

        // Second swap supersedes s1 before commit: s1 (never shown) is destroyed immediately, oldId stays live.
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 50L);
        final Strips.FallbackStrip s2 = fallbackStrip(3L, 2, 1.0, 0.03);
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(s2.key(), s2));
        final int s2Id = viewer.stagedFallbacks().staged().getFirst().id();
        assertEquals(
                Set.of(oldId), viewer.liveFallbacks().keySet(), "original remains visible without any blank frame");
        assertEquals(1, sink.removals, "superseded never-shown s1 is removed immediately");
        assertEquals(0, sink.hidden);

        // Two ticks after s2 staged: s2 commits atomically and hides oldId.
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 100L);
        assertEquals(Set.of(oldId), viewer.liveFallbacks().keySet());
        display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 150L);
        assertEquals(Set.of(s2Id), viewer.liveFallbacks().keySet());
        assertEquals(1, sink.hidden);
        final Integer fbRevealBundle = sink.revealBundles.get(s2Id);
        assertNotNull(fbRevealBundle, "staged fallback must be revealed with a model");
        assertTrue(fbRevealBundle > 0, "fallback reveal must run inside a packet bundle");
        assertEquals(
                fbRevealBundle,
                sink.hideBundles.get(oldId),
                "fallback reveal and old-strip hide must share one atomic bundle");

        // RETIRE_TICKS later: oldId is destroyed.
        for (int i = 1; i <= Viewer.RETIRE_TICKS; i++) {
            display.tickViewerForTest(playerId, viewer, Look.FIELD, now + 150L + i * 50L);
        }
        assertEquals(2, sink.removals);
    }

    @Test
    void fallbackSlopeChangeTriggersAtomicSwapInsteadOfSlerpingShearRotations() {
        assertFalse(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 1.0, 0.0, 1.0, 0.10));
        assertFalse(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 0.98, 0.02, 1.02, 0.02));
        assertTrue(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 0.50, 0.0, 1.30, 0.0));
        assertTrue(WallPackets.canGlideFallbackTransform(0f, Strips.Layer.GROUND, 1.0, 0.25, 1.0, 0.25));

        final RecordingSink sink = new RecordingSink();
        final long now = 1_000_000L;
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC), ignored -> {}, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FallbackKey key = new Strips.FallbackKey(1L, 0f, 0, 1, Strips.Layer.GROUND, 0);
        final Strips.FallbackStrip flat =
                new Strips.FallbackStrip(key, 0.5, 0.03, 0f, 1.0, 62.0, 0.0, "border/field_fb_ground_d10_t0_1", 0);
        final Strips.FallbackStrip sheared =
                new Strips.FallbackStrip(key, 0.5, 0.03, 0f, 1.0, 62.0, 0.30, "border/field_fb_ground_d10_t0_1", 0);

        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, WallPackets.OVERWORLD_DAY_BRIGHT, Map.of(key, flat));
        final int flatId = viewer.liveFallbacks().keySet().iterator().next();

        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, WallPackets.OVERWORLD_DAY_BRIGHT, Map.of(key, sheared));
        assertNotNull(viewer.stagedFallbacks(), "slope jump must stage a fresh entity instead of SLERPing rotations");
        assertEquals(1, viewer.stagedFallbacks().staged().size());
        assertEquals(Set.of(flatId), viewer.liveFallbacks().keySet());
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

    private static Strips.FieldStrip fieldStrip(final int firstSlot) {
        final Strips.FieldKey key = new Strips.FieldKey(1L, 0f, firstSlot, 8);
        final Strips.FieldAppearance app = new Strips.FieldAppearance("border/field_strip_8", List.of(0));
        return new Strips.FieldStrip(
                key, 4.0, 0.03, 0f, 8, 1.0, app, new Band.Range(61, 87), new Band.Range(61, Band.RISE_TOP));
    }

    private static Strips.FallbackStrip fallbackStrip(final int firstSlot) {
        final Strips.FallbackKey key = new Strips.FallbackKey(1L, 0f, firstSlot, 8, Strips.Layer.GROUND, 0);
        return new Strips.FallbackStrip(
                key, firstSlot + 4.0, 0.03, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_8", 0);
    }

    private static Strips.FallbackStrip fallbackStrip(
            final long seed, final int width, final double x, final double z) {
        final Strips.FallbackKey key = new Strips.FallbackKey(seed, 0f, 0, width, Strips.Layer.GROUND, 0);
        return new Strips.FallbackStrip(key, x, z, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_" + width, 0);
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
