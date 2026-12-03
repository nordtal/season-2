package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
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

        assertEquals(0 << 4 | 15 << 20, WallPackets.OVERWORLD_DAY_BRIGHT);
        assertEquals(11 << 4 | 15 << 20, WallPackets.OVERWORLD_NIGHT_BRIGHT);
        assertEquals(WallPackets.OVERWORLD_DAY_BRIGHT, WallPackets.fallbackBright(Look.FIELD, false));
        assertEquals(WallPackets.OVERWORLD_NIGHT_BRIGHT, WallPackets.fallbackBright(Look.FIELD, true));
        assertEquals(14 << 4, WallPackets.fallbackBright(Look.NETHER, false));
        assertEquals(14 << 4, WallPackets.fallbackBright(Look.NETHER, true));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.END, false));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.END, true));

        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Strips.FallbackStrip strip = fallbackStrip(0);

        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, WallPackets.OVERWORLD_DAY_BRIGHT, Map.of(strip.key(), strip));
        assertEquals(0, sink.brightnessUpdates.size());

        // Steady daytime sends zero brightness updates.
        display.syncLighting(playerId, Look.FIELD, 6_000L);
        display.syncLighting(playerId, Look.FIELD, 12_000L);
        assertEquals(0, sink.brightnessUpdates.size());

        // Transitioning into night sends one brightness update with night light.
        display.syncLighting(playerId, Look.FIELD, 13_000L);
        assertEquals(
                List.of(WallPackets.OVERWORLD_NIGHT_BRIGHT),
                sink.brightnessUpdates.stream().map(BrightnessUpdate::light).toList());

        // Steady night sends zero additional updates.
        display.syncLighting(playerId, Look.FIELD, 18_000L);
        assertEquals(1, sink.brightnessUpdates.size());

        // Transitioning back to day sends one update with day light.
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
        assertTrue(sink.fallbackSpawns.values().stream().allMatch(light -> light == WallPackets.OVERWORLD_DAY_BRIGHT));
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
    void newlySpawnedFieldAndFallbackStripsSelfHealTwoTicksAfterSpawn() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Strips.FieldStrip field = fieldStrip(0);
        final Strips.FallbackStrip kept = fallbackStrip(0);
        final Strips.FallbackStrip removedBeforeSettle = fallbackStrip(8);

        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(field.key(), field));
        display.syncFallbackStrips(
                playerId,
                viewer,
                Look.FIELD,
                336.0,
                12f,
                WallPackets.OVERWORLD_DAY_BRIGHT,
                Map.of(kept.key(), kept, removedBeforeSettle.key(), removedBeforeSettle));

        // Remove one fallback strip before the 2-tick settle fires.
        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, WallPackets.OVERWORLD_DAY_BRIGHT, Map.of(kept.key(), kept));

        // Tick +1 schedules the tick +2 settle without firing yet.
        runTick(ticks);
        assertEquals(0, sink.settledFields.size());
        assertEquals(0, sink.settledFallbacks.size());

        // Tick +2 fires the one-time full-metadata re-send for live strips only.
        runTick(ticks);
        assertEquals(1, sink.settledFields.size());
        assertEquals(12f, sink.settledFields.getFirst().viewRange());
        assertEquals(field.appearance(), sink.settledFields.getFirst().appearance());
        assertEquals(1, sink.settledFallbacks.size());
        assertEquals(kept.model(), sink.settledFallbacks.getFirst().model());
        assertEquals(12f, sink.settledFallbacks.getFirst().viewRange());

        // No further settles are queued.
        runTick(ticks);
        assertEquals(1, sink.settledFields.size());
        assertEquals(1, sink.settledFallbacks.size());
    }

    @Test
    void postSpawnSettleMetadataIncludesViewRangeShadowHeightAndItem() {
        final Strips.FieldAppearance appearance = new Strips.FieldAppearance("border/field_strip_8", List.of(0));
        final Map<Integer, Object> fieldByIndex = new HashMap<>();
        for (final WallPackets.MetadataField entry :
                WallPackets.fieldSettleFields(336.0, 12f, new Band.Range(61, 87), 5, appearance)) {
            fieldByIndex.put(entry.index(), entry.value());
        }
        assertEquals(Set.of(8, 9, 11, 12, 16, 17, 18, 21, 23), fieldByIndex.keySet());
        assertEquals(WallPackets.FULL_BRIGHT, fieldByIndex.get(16));
        assertEquals(12f, fieldByIndex.get(17));
        assertEquals(0f, fieldByIndex.get(18));
        assertEquals(0f, fieldByIndex.get(21));
        assertEquals(appearance, fieldByIndex.get(23));

        final Map<Integer, Object> fallbackByIndex = new HashMap<>();
        for (final WallPackets.MetadataField entry : WallPackets.fallbackSettleFields(
                Strips.Layer.GROUND,
                336.0,
                62,
                12f,
                WallPackets.OVERWORLD_NIGHT_BRIGHT,
                "border/field_fb_ground_d6_t0_8")) {
            fallbackByIndex.put(entry.index(), entry.value());
        }
        assertEquals(Set.of(11, 12, 16, 17, 18, 21, 23), fallbackByIndex.keySet());
        assertEquals(WallPackets.OVERWORLD_NIGHT_BRIGHT, fallbackByIndex.get(16));
        assertEquals(12f, fallbackByIndex.get(17));
        assertEquals(0f, fallbackByIndex.get(18));
        assertEquals(0f, fallbackByIndex.get(21));
        assertEquals("border/field_fb_ground_d6_t0_8", fallbackByIndex.get(23));
    }

    private static void runTick(final Queue<Runnable> queue) {
        final int count = queue.size();
        for (int i = 0; i < count; i++) {
            final Runnable next = queue.poll();
            if (next != null) {
                next.run();
            }
        }
    }

    private static Strips.FieldStrip fieldStrip(final int firstSlot) {
        final Strips.FieldKey key = new Strips.FieldKey(1L, 0f, firstSlot, 8);
        return new Strips.FieldStrip(
                key,
                4.0,
                0.03,
                0f,
                8,
                new Strips.FieldAppearance("border/field_strip_8", List.of(0)),
                new Band.Range(61, 87),
                new Band.Range(61, 320));
    }

    private static Strips.FallbackStrip fallbackStrip(final int firstSlot) {
        final Strips.FallbackKey key = new Strips.FallbackKey(1L, 0f, firstSlot, 8, Strips.Layer.GROUND, 0);
        return new Strips.FallbackStrip(key, firstSlot + 4.0, 0.03, 0f, 62, "border/field_fb_ground_d6_t0_8", 0);
    }

    private record BrightnessUpdate(int id, int light) {}

    private record SettledField(int id, float viewRange, Strips.FieldAppearance appearance) {}

    private record SettledFallback(int id, float viewRange, String model) {}

    private static final class RecordingSink implements WallDisplay.Sink {

        private int nextEntityId = 1;
        private final List<BrightnessUpdate> brightnessUpdates = new ArrayList<>();
        private final Map<Integer, Integer> fallbackSpawns = new HashMap<>();
        private final List<SettledField> settledFields = new ArrayList<>();
        private final List<SettledFallback> settledFallbacks = new ArrayList<>();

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
                final Strips.FieldStrip strip,
                final double y,
                final float viewRange,
                final Band.Range range) {}

        @Override
        public void stretchFieldStrip(
                final UUID viewer, final int id, final double y, final Band.Range range, final int ticks) {}

        @Override
        public void settleFieldStrip(
                final UUID viewer,
                final int id,
                final double y,
                final float viewRange,
                final Band.Range range,
                final int ticks,
                final Strips.FieldAppearance appearance) {
            settledFields.add(new SettledField(id, viewRange, appearance));
        }

        @Override
        public void remodelFieldStrip(final UUID viewer, final int id, final Strips.FieldAppearance appearance) {}

        @Override
        public void spawnFallbackStrip(
                final UUID viewer,
                final int id,
                final Strips.FallbackStrip strip,
                final double y,
                final float viewRange,
                final int brightness) {
            fallbackSpawns.put(id, brightness);
        }

        @Override
        public void settleFallbackStrip(
                final UUID viewer,
                final int id,
                final Strips.Layer layer,
                final double y,
                final int anchorY,
                final float viewRange,
                final String model,
                final int brightness) {
            settledFallbacks.add(new SettledFallback(id, viewRange, model));
        }

        @Override
        public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {
            brightnessUpdates.add(new BrightnessUpdate(id, brightness));
        }

        @Override
        public void moveFallbackStrip(
                final UUID viewer, final int id, final double y, final int anchorY, final int ticks) {}

        @Override
        public void remodelFallbackStrip(final UUID viewer, final int id, final String model) {}

        @Override
        public void move(final UUID viewer, final int id, final Panel panel, final double base) {}

        @Override
        public void remodel(final UUID viewer, final int id, final Band.Seen seen) {}

        @Override
        public void remove(final UUID viewer, final int... ids) {}
    }
}
