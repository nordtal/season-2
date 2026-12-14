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

        assertEquals(14 << 4 | 10 << 20, WallPackets.OVERWORLD_DAY_BRIGHT);
        assertEquals(8 << 4 | 10 << 20, WallPackets.OVERWORLD_NIGHT_BRIGHT);
        assertEquals(WallPackets.OVERWORLD_DAY_BRIGHT, WallPackets.fallbackBright(Look.FIELD, false));
        assertEquals(WallPackets.OVERWORLD_NIGHT_BRIGHT, WallPackets.fallbackBright(Look.FIELD, true));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.NETHER, false));
        assertEquals(WallPackets.FULL_BRIGHT, WallPackets.fallbackBright(Look.NETHER, true));
        assertEquals(10 << 4 | 15 << 20, WallPackets.fallbackBright(Look.END, false));
        assertEquals(10 << 4 | 15 << 20, WallPackets.fallbackBright(Look.END, true));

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
    void fieldSettleSkipsRenderStateResendWhileSkyStretchIsInFlight() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 990_000L);
        final Strips.FieldStrip field = fieldStrip(0);

        // Spawn while flying (left == 0), then immediately start descending before T+2 settle runs.
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, 0, Map.of(field.key(), field));
        viewer.turn(false, 1_000_000L);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, Band.STRETCH_TICKS, Map.of(field.key(), field));
        runTick(ticks);
        runTick(ticks);
        assertEquals(0, sink.settledFields.size(), "must not resend render-state settle while a stretch is in flight");
    }

    @Test
    void spawnedFieldStretchWaitsTwoTicksAndSurvivesKeyMigration() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 990_000L);
        viewer.turn(false, 1_000_000L);

        final Strips.FieldStrip initial = fieldStrip(0);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, Band.STRETCH_TICKS, Map.of(initial.key(), initial));

        // Migrate the newly spawned strip to a new key (simulating border expansion) on tick +1.
        final Strips.FieldStrip migrated = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 0, 8),
                initial.x(),
                initial.z() + 0.5,
                initial.yaw(),
                initial.width(),
                initial.columnWidth(),
                initial.appearance(),
                initial.grounded(),
                initial.sky());
        display.syncFieldStrips(
                playerId, viewer, 336.0, 12f, 0.95, Band.STRETCH_TICKS - 1, Map.of(migrated.key(), migrated));

        runTick(ticks);
        runTick(ticks);
        runTick(ticks);
        assertEquals(0, sink.stretchedFields.size(), "stretch must wait 4 ticks so client renderState initializes");

        runTick(ticks);
        assertEquals(1, sink.stretchedFields.size(), "migrated strip must still receive its delayed stretch");
        assertEquals(initial.grounded(), sink.stretchedFields.getFirst().range());
        assertEquals(Band.STRETCH_TICKS, sink.stretchedFields.getFirst().ticks());
    }

    @Test
    void remodelingFieldDuringSkyStretchReanchorsInterpolationStartTick() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, 990_000L);

        final Strips.FieldStrip initial = fieldStrip(0);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, 0, Map.of(initial.key(), initial));
        for (int t = 0; t < StripSettle.STRETCH_SETTLE_TICKS; t++) {
            runTick(ticks);
        }

        // Start descending, then migrate the strip with updated ground tints while left > 0.
        viewer.turn(false, 1_000_000L);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, Band.STRETCH_TICKS, Map.of(initial.key(), initial));
        sink.stretchedFields.clear();

        final Strips.FieldStrip retinted = new Strips.FieldStrip(
                new Strips.FieldKey(2L, 0f, 0, 8),
                initial.x(),
                initial.z() + 0.5,
                initial.yaw(),
                initial.width(),
                initial.columnWidth(),
                new Strips.FieldAppearance("border/field_strip_8", List.of(1)),
                initial.grounded(),
                initial.sky());
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.8, 32, Map.of(retinted.key(), retinted));
        assertEquals(1, sink.stretchedFields.size(), "item remodel during descent must pair with stretch re-anchor");
        assertEquals(32, sink.stretchedFields.getFirst().ticks());

        // Moving onto higher ground with the same appearance during descent must also update the stretch target.
        sink.stretchedFields.clear();
        final Band.Range higherGround = new Band.Range(66, 92);
        final Strips.FieldStrip lifted = new Strips.FieldStrip(
                new Strips.FieldKey(3L, 0f, 0, 8),
                retinted.x(),
                retinted.z() + 0.5,
                retinted.yaw(),
                retinted.width(),
                retinted.columnWidth(),
                retinted.appearance(),
                higherGround,
                retinted.sky());
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.7, 28, Map.of(lifted.key(), lifted));
        assertEquals(1, sink.stretchedFields.size(), "target range change during descent must send stretch update");
        assertEquals(higherGround, sink.stretchedFields.getFirst().range());
        assertEquals(28, sink.stretchedFields.getFirst().ticks());
    }

    @Test
    void takeOffAndLandingStretchNeverDropsSkyRevealWhileSkyLayerIsActive() {
        final Viewer landing = new Viewer("nordtal");
        landing.turn(true, 0L);
        landing.markSkyReveal(2);
        // After full stretch (1.0), turning down for 32 ticks hits IEEE-754 0.19999999999999996 (< 0.20).
        landing.turn(false, 2_000L);
        for (int tick = 0; tick <= Band.STRETCH_TICKS; tick++) {
            final double stretched = landing.stretched(2_000L + tick * 50L);
            final int reveal = WallDisplay.skyReveal(landing, 78.0, stretched, -64, 320, true);
            if (stretched > 1e-9) {
                assertTrue(reveal > 0, "skyReveal dropped to 0 while stretch still active at stretched=" + stretched);
            }
        }
        // Full flight via a movement redraw (advance=false) before tick() must still reveal at least one sky segment.
        final Viewer takingOff = new Viewer("nordtal");
        takingOff.turn(true, 0L);
        assertEquals(0, WallDisplay.skyReveal(takingOff, 78.0, 0.5, -64, 320, false));
        assertTrue(WallDisplay.skyReveal(takingOff, 78.0, 1.0, -64, 320, false) >= 1);
    }

    @Test
    void postSpawnSettleMetadataIncludesViewRangeShadowHeightAndItem() {
        final Strips.FieldAppearance appearance = new Strips.FieldAppearance("border/field_strip_8", List.of(0));
        final int bright = WallPackets.fieldBright(false, 1.0);
        final Map<Integer, Object> fieldByIndex = new HashMap<>();
        for (final WallPackets.MetadataField entry : WallPackets.fieldSettleFields(
                336.0, 26.565f, 12f, new Band.Range(61, 87), 1.0, 5, appearance, bright)) {
            fieldByIndex.put(entry.index(), entry.value());
        }
        assertEquals(Set.of(8, 9, 10, 11, 12, 13, 16, 17, 18, 21, 23), fieldByIndex.keySet());
        final var expectedRot = WallPackets.yawRotation(26.565f);
        final var fieldRot = (com.github.retrooper.packetevents.util.Quaternion4f) fieldByIndex.get(13);
        assertEquals(expectedRot.getY(), fieldRot.getY(), 1e-6f);
        assertEquals(expectedRot.getW(), fieldRot.getW(), 1e-6f);
        assertEquals(bright, fieldByIndex.get(16));
        assertEquals(12f, fieldByIndex.get(17));
        assertEquals(0f, fieldByIndex.get(18));
        assertEquals(0f, fieldByIndex.get(21));
        assertEquals(appearance, fieldByIndex.get(23));

        final Map<Integer, Object> fallbackByIndex = new HashMap<>();
        for (final WallPackets.MetadataField entry : WallPackets.fallbackSettleFields(
                Strips.Layer.GROUND,
                336.0,
                26.565f,
                62,
                0.0,
                1.0,
                12f,
                WallPackets.OVERWORLD_NIGHT_BRIGHT,
                "border/field_fb_ground_d10_t0_8")) {
            fallbackByIndex.put(entry.index(), entry.value());
        }
        assertEquals(Set.of(10, 11, 12, 13, 14, 16, 17, 18, 21, 23), fallbackByIndex.keySet());
        final var fbRot = (com.github.retrooper.packetevents.util.Quaternion4f) fallbackByIndex.get(13);
        assertEquals(expectedRot.getY(), fbRot.getY(), 1e-6f);
        assertEquals(expectedRot.getW(), fbRot.getW(), 1e-6f);
        assertEquals(WallPackets.OVERWORLD_NIGHT_BRIGHT, fallbackByIndex.get(16));
        assertEquals(12f, fallbackByIndex.get(17));
        assertEquals(0f, fallbackByIndex.get(18));
        assertEquals(0f, fallbackByIndex.get(21));
        assertEquals("border/field_fb_ground_d10_t0_8", fallbackByIndex.get(23));
    }

    @Test
    void fieldBrightnessEncodesModeAndColumnWidthExactlyForShader() {
        for (final boolean underground : new boolean[] {false, true}) {
            for (final double w : new double[] {0.15, 0.413, 0.50, 0.738, 0.97, 1.0, 1.03, 1.127, 1.19}) {
                final int packed = WallPackets.fieldBright(underground, w);
                final int blockLight = (packed >> 4) & 15;
                final int skyLight = (packed >> 20) & 15;
                assertTrue(blockLight >= 1 && blockLight <= 15);
                final int code = (blockLight - 1) * 16 + skyLight;
                final int mode = code / 80;
                final int idx = code - mode * 80;
                final int sub = WallPackets.fieldWidthSubStep(w);
                final double decodedW = Math.max(0.01, 0.01 + idx * 0.015 + (sub - 4) * 0.001875);
                assertEquals(underground ? 1 : 0, mode);
                assertTrue(
                        Math.abs(decodedW - w) <= 0.001,
                        "encoded width " + decodedW + " must match " + w + " within 0.001 blocks");
            }
        }
        // Standard miter stubs (0.97, 1.03) and full panels (1.00) use zero sub-step offset (sub == 4).
        for (final double exact : new double[] {0.97, 1.00, 1.03}) {
            final int packed = WallPackets.fieldBright(false, exact);
            final int idx = (((packed >> 4) & 15) - 1) * 16 + ((packed >> 20) & 15);
            assertEquals(exact, 0.01 + idx * 0.015, 1e-9);
            assertEquals(4, WallPackets.fieldWidthSubStep(exact));
            assertEquals("border/field_strip_1", Look.FIELD.stripModel(1, exact));
        }
        assertTrue(Look.FIELD.stripModel(1, 0.413).startsWith("border/field_strip_1_s"));
    }

    @Test
    void migratingExpandingFrontStripsReuseEntityIdsAndInterpolateViaTeleport() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FieldStrip before = fieldStrip(0);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(before.key(), before));
        final int entityId = viewer.fieldStrips().get(before.key()).id();

        // Simulate the front advancing 0.3 blocks outward (new edgeSeed, shifted Z).
        final Strips.FieldKey nextKey = new Strips.FieldKey(2L, 0f, 0, 8);
        final Strips.FieldStrip after = new Strips.FieldStrip(
                nextKey, 4.0, 0.33, 0f, 8, 1.0, before.appearance(), before.grounded(), before.sky());
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(after.key(), after));

        assertEquals(entityId, viewer.fieldStrips().get(nextKey).id(), "entity ID must be reused on front advance");
        assertEquals(1, sink.teleports.size(), "front advance must smoothly teleport instead of destroy+respawn");
        assertEquals(0, sink.removals, "no entity destruction during smooth front migration");
    }

    @Test
    void growingCornerStubUpdatesCenterPositionAndMigratesWithoutBlankFrame() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FieldKey stubKey = new Strips.FieldKey(1L, 0f, 10, 1);
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);
        final Strips.FieldAppearance app1 = new Strips.FieldAppearance("border/field_strip_1", List.of(0));
        final Strips.FieldStrip narrow = new Strips.FieldStrip(stubKey, 10.15, 0.03, 0f, 1, 0.30, app1, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(stubKey, narrow));
        final int entityId = viewer.fieldStrips().get(stubKey).id();

        // Stationary edge grows its corner stub from 0.30 to 0.70 (same key, shifted center): must teleport + stretch.
        final Strips.FieldStrip wider = new Strips.FieldStrip(stubKey, 10.35, 0.03, 0f, 1, 0.70, app1, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(stubKey, wider));
        assertEquals(entityId, viewer.fieldStrips().get(stubKey).id());
        assertEquals(1, sink.teleports.size(), "growing stationary corner stub must teleport its center");
        assertEquals(0, sink.removals);

        // Moving edge changes edgeSeed and stub width from 0.70 to 1.05: must migrate in place, not respawn.
        final Strips.FieldKey movedKey = new Strips.FieldKey(2L, 0f, 10, 1);
        final Strips.FieldStrip moved = new Strips.FieldStrip(movedKey, 10.525, 0.33, 0f, 1, 1.05, app1, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(movedKey, moved));
        assertEquals(entityId, viewer.fieldStrips().get(movedKey).id(), "moving corner stub must reuse entity ID");
        assertEquals(2, sink.teleports.size());
        assertEquals(0, sink.removals);

        // Extending from 1.05 to 2.0 blocks spawns visible on T+0 (not covered by old); old hides at T+1, destroys T+2.
        final Strips.FieldKey splitKey = new Strips.FieldKey(3L, 0f, 10, 2);
        final Strips.FieldAppearance app2 = new Strips.FieldAppearance("border/field_strip_2", List.of(0, 0));
        final Strips.FieldStrip split = new Strips.FieldStrip(splitKey, 11.0, 0.63, 0f, 2, 1.0, app2, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(splitKey, split));
        assertEquals(0, sink.hidden, "extending replacement spawns visible on T+0 to avoid corner crack");
        assertEquals(0, sink.removals, "old strip must not be destroyed before T+2");
        assertEquals(WallPackets.SPREAD_INTERP_TICKS - 1, sink.lastFieldSpawnInterpTicks);
        assertEquals(3, sink.teleports.size(), "deferred old strip must glide along advancing front on T+0");
        runTick(ticks);
        assertEquals(1, sink.hidden, "old strip hides atomically on T+1");
        assertEquals(4, sink.teleports.size(), "gliding replacement must teleport on tick +1");
        assertEquals(0, sink.removals, "old strip destruction waits until T+2");
        runTick(ticks);
        assertEquals(1, sink.removals, "old strip must be destroyed on T+2");
    }

    @Test
    void shrinkingCornerStubStepsShaderWidthBrightnessAcrossGlideTicks() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FieldKey stubKey = new Strips.FieldKey(1L, 0f, 8, 1);
        final Strips.FieldStrip wide = new Strips.FieldStrip(
                stubKey,
                8.50,
                0.03,
                0f,
                1,
                1.00,
                new Strips.FieldAppearance("border/field_strip_1", List.of(0)),
                new Band.Range(61, 87),
                new Band.Range(61, 320));
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(stubKey, wide));
        runTick(ticks);
        runTick(ticks);
        sink.fieldBrightnessUpdates.clear();

        final Strips.FieldStrip shrunk =
                new Strips.FieldStrip(stubKey, 8.30, 0.03, 0f, 1, 0.60, wide.appearance(), wide.grounded(), wide.sky());
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(stubKey, shrunk));

        // On tick 0 the stub keeps its old width while its center begins gliding inward.
        assertEquals(0, sink.fieldBrightnessUpdates.size());

        for (int t = 1; t <= WallPackets.SPREAD_INTERP_TICKS; t++) {
            runTick(ticks);
        }
        assertEquals(WallPackets.SPREAD_INTERP_TICKS, sink.fieldBrightnessUpdates.size());
        assertEquals(
                WallPackets.fieldBright(false, 0.60),
                sink.fieldBrightnessUpdates.getLast().light());

        // A newly spawned corner stub with an active width glide defers its settle packet past the 3-tick glide.
        sink.settledFields.clear();
        final Strips.FieldKey bornKey = new Strips.FieldKey(2L, 0f, 7, 1);
        final Strips.FieldStrip bornStub =
                new Strips.FieldStrip(bornKey, 7.73, 0.33, 0f, 1, 0.54, wide.appearance(), wide.grounded(), wide.sky());
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(bornKey, bornStub));
        runTick(ticks);
        runTick(ticks);
        assertEquals(0, sink.settledFields.size(), "width-gliding stub must not settle at T+2 mid-glide");
        runTick(ticks);
        runTick(ticks);
        assertEquals(1, sink.settledFields.size(), "width-gliding stub settles at T+4 after glide completes");
    }

    @Test
    void stripSwapsBundleSpawnsWithHides() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");

        final Strips.FieldStrip initial = fieldStrip(0);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(initial.key(), initial));
        assertEquals(0, sink.bundles, "initial spawn with no removals needs no bundle");

        final Strips.FieldKey nextKey = new Strips.FieldKey(2L, 0f, 0, 4);
        final Strips.FieldStrip replacement = new Strips.FieldStrip(
                nextKey,
                2.0,
                0.33,
                0f,
                4,
                1.0,
                new Strips.FieldAppearance("border/field_strip_4", List.of(0)),
                new Band.Range(61, 87),
                new Band.Range(61, 320));
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(nextKey, replacement));
        assertEquals(1, sink.bundles, "field strip swap must wrap spawns in one T+0 bundle");
        assertEquals(1, sink.hidden, "replacement hides on T+0 while old strip stays visible");
        runTick(ticks);
        assertEquals(2, sink.bundles, "T+1 reveal and old-strip hide must share one atomic bundle");
        assertEquals(2, sink.hidden, "old field strip hides atomically on T+1");

        final int bright = WallPackets.OVERWORLD_DAY_BRIGHT;
        final Strips.FallbackStrip fbInitial = fallbackStrip(0);
        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(fbInitial.key(), fbInitial));
        final Strips.FallbackStrip fbReplacement = fallbackStrip(2L, 4, 2.0, 0.33);
        display.syncFallbackStrips(
                playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(fbReplacement.key(), fbReplacement));
        assertEquals(3, sink.bundles, "fallback strip swap must wrap spawns in one T+0 bundle");
        assertEquals(3, sink.hidden, "replacement fallback hides on T+0");
        runTick(ticks);
        assertEquals(4, sink.bundles, "fallback T+1 reveal and old-strip hide must share one atomic bundle");
        assertEquals(4, sink.hidden, "old fallback strip hides atomically on T+1");
    }

    @Test
    void consecutiveSwapsKeepOldStripVisibleUntilFinalReveal() {
        final RecordingSink sink = new RecordingSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final int bright = WallPackets.OVERWORLD_DAY_BRIGHT;

        final Strips.FallbackStrip initial = fallbackStrip(0);
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(initial.key(), initial));

        final Strips.FallbackStrip s1 = fallbackStrip(2L, 4, 2.0, 0.33);
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(s1.key(), s1));
        assertEquals(1, sink.hidden, "first replacement spawns hidden on T+0");

        // Second swap supersedes s1 before T+0's nextTick reveal runs.
        final Strips.FallbackStrip s2 = fallbackStrip(3L, 2, 1.0, 0.66);
        final int t0Callbacks = ticks.size();
        display.syncFallbackStrips(playerId, viewer, Look.FIELD, 336.0, 12f, bright, Map.of(s2.key(), s2));
        assertEquals(2, sink.hidden, "second replacement spawns hidden while original remains visible");

        for (int i = 0; i < t0Callbacks; i++) {
            ticks.poll().run();
        }
        assertEquals(2, sink.hidden, "superseded T+0 callback must not hide original strip");
        runTick(ticks);
        assertEquals(4, sink.hidden, "original and superseded strip hide together when final replacement reveals");
        runTick(ticks);
        assertEquals(2, sink.removals, "original and superseded strip both destroy one tick after reveal");
    }

    private static Strips.FallbackStrip fallbackStrip(
            final long seed, final int width, final double x, final double z) {
        final Strips.FallbackKey key = new Strips.FallbackKey(seed, 0f, 0, width, Strips.Layer.GROUND, 0);
        return new Strips.FallbackStrip(key, x, z, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_" + width, 0);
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
        final Strips.FieldAppearance app = new Strips.FieldAppearance("border/field_strip_8", List.of(0));
        return new Strips.FieldStrip(key, 4.0, 0.03, 0f, 8, 1.0, app, new Band.Range(61, 87), new Band.Range(61, 320));
    }

    private static Strips.FallbackStrip fallbackStrip(final int firstSlot) {
        final Strips.FallbackKey key = new Strips.FallbackKey(1L, 0f, firstSlot, 8, Strips.Layer.GROUND, 0);
        return new Strips.FallbackStrip(
                key, firstSlot + 4.0, 0.03, 0f, 1.0, 62, 0.0, "border/field_fb_ground_d10_t0_8", 0);
    }

    private record BrightnessUpdate(int id, int light) {}

    private record StretchedField(int id, Band.Range range, int ticks) {}

    private record SettledField(int id, float viewRange, Strips.FieldAppearance appearance) {}

    private record SettledFallback(int id, float viewRange, String model) {}

    private static final class RecordingSink implements WallSink {

        private int nextEntityId = 1;
        private int bundles;
        private int hidden;
        private int removals;
        private int lastFieldSpawnInterpTicks;
        private final List<Integer> teleports = new ArrayList<>();
        private final List<BrightnessUpdate> brightnessUpdates = new ArrayList<>();
        private final List<BrightnessUpdate> fieldBrightnessUpdates = new ArrayList<>();
        private final Map<Integer, Integer> fallbackSpawns = new HashMap<>();
        private final List<SettledField> settledFields = new ArrayList<>();
        private final List<StretchedField> stretchedFields = new ArrayList<>();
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
                final Band.Range range,
                final int brightness,
                final int positionInterpTicks) {
            lastFieldSpawnInterpTicks = positionInterpTicks;
        }

        @Override
        public void stretchFieldStrip(
                final UUID viewer,
                final int id,
                final double y,
                final Band.Range range,
                final double columnWidth,
                final int ticks) {
            stretchedFields.add(new StretchedField(id, range, ticks));
        }

        @Override
        public void updateFieldBrightness(final UUID viewer, final int id, final int brightness) {
            fieldBrightnessUpdates.add(new BrightnessUpdate(id, brightness));
        }

        @Override
        public void settleFieldStrip(
                final UUID viewer,
                final int id,
                final double y,
                final float yaw,
                final float viewRange,
                final Band.Range range,
                final double columnWidth,
                final int ticks,
                final Strips.FieldAppearance appearance,
                final int brightness) {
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
                final int brightness,
                final int positionInterpTicks) {
            fallbackSpawns.put(id, brightness);
        }

        @Override
        public void settleFallbackStrip(
                final UUID viewer,
                final int id,
                final Strips.Layer layer,
                final double y,
                final float yaw,
                final double anchorY,
                final double slope,
                final double columnWidth,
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
                final UUID viewer,
                final int id,
                final Strips.Layer layer,
                final double y,
                final float yaw,
                final double anchorY,
                final double slope,
                final double columnWidth,
                final int ticks) {}

        @Override
        public void teleportStrip(final UUID viewer, final int id, final double x, final double y, final double z) {
            teleports.add(id);
        }

        @Override
        public void remodelFallbackStrip(final UUID viewer, final int id, final String model) {}

        @Override
        public void move(final UUID viewer, final int id, final Panel panel, final double base) {}

        @Override
        public void remodel(final UUID viewer, final int id, final Band.Seen seen) {}

        @Override
        public void bundle(final UUID viewer, final Runnable batch) {
            bundles++;
            batch.run();
        }

        @Override
        public void hideStrips(final UUID viewer, final int... ids) {
            hidden += ids.length;
        }

        @Override
        public void remove(final UUID viewer, final int... ids) {
            removals += ids.length;
        }
    }
}
