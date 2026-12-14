package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StripSettleTest {

    @Test
    void fieldSpawnAtRestDefersStretchWhenLandingStartsNextTick() {
        final MutableClock clock = new MutableClock(1_000_000L);
        final EventSink sink = new EventSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display = new WallDisplay(clock, ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        viewer.turn(true, clock.millis() - 5_000L);

        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);
        final Strips.FieldStrip strip = field(1L, 0, 4, 2.0, 0.0, 1.0, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 1.0, 0, Map.of(strip.key(), strip));
        assertTrue(viewer.isStretchPending(1), "newly spawned field strip must be stretch-pending even at left == 0");

        // Landing begins 1 tick later before client renderState settles.
        clock.advance(50L);
        runTick(ticks);
        viewer.turn(false, clock.millis());
        display.syncFieldStrips(
                playerId,
                viewer,
                336.0,
                12f,
                viewer.stretched(clock.millis()),
                viewer.left(clock.millis()),
                Map.of(strip.key(), strip));
        assertEquals(0, sink.stretches, "premature flight stretch must be suppressed during settle window");

        // Advance remaining ticks until T+4 settleStretch fires.
        for (int t = 2; t <= StripSettle.STRETCH_SETTLE_TICKS; t++) {
            clock.advance(50L);
            runTick(ticks);
        }
        assertFalse(viewer.isStretchPending(1), "stretch-pending flag clears at T+4");
        assertEquals(1, sink.stretches, "deferred flight stretch must fire at T+4 once renderState is ready");
    }

    @Test
    void hiddenWidthGlidingFieldRevealsInsideSwapBundleOnly() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        // One 2-column strip on z=0.0 covering [0.0, 1.76]: splits into [0, 1.05] + growing [1.05, 2.05] (startW=0.71).
        final Strips.FieldStrip oldTwo = field(1L, 0, 2, 0.88, 0.0, 0.88, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(oldTwo.key(), oldTwo));
        runTick(ticks);
        runTick(ticks);
        sink.events.clear();

        // Growing merged replacement: starts width-gliding and covered by oldTwo, so it hides at T+0.
        final Strips.FieldStrip keepLeft = field(2L, 0, 1, 0.525, 0.0, 1.05, grounded, sky);
        final Strips.FieldStrip merged = field(2L, 1, 1, 1.55, 0.0, 1.00, grounded, sky);
        display.syncFieldStrips(
                playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(keepLeft.key(), keepLeft, merged.key(), merged));
        final int mergedId = viewer.fieldStrips().get(merged.key()).id();
        assertTrue(sink.events.contains("hide:" + mergedId), "covered width-gliding replacement hides at T+0");
        sink.events.clear();

        // Superseded before T+1 reveal: superseded mergedId must NEVER remodel/reveal.
        final int t0Callbacks = ticks.size();
        final Strips.FieldStrip mergedNext = field(3L, 2, 1, 1.75, 0.0, 1.00, grounded, sky);
        display.syncFieldStrips(
                playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(keepLeft.key(), keepLeft, mergedNext.key(), mergedNext));
        final int nextId = viewer.fieldStrips().get(mergedNext.key()).id();
        sink.events.clear();
        for (int i = 0; i < t0Callbacks; i++) {
            ticks.poll().run();
        }
        assertFalse(
                sink.events.stream().anyMatch(e -> e.startsWith("remodel:" + mergedId)),
                "superseded hidden width-gliding stub must never reveal outside swap bundle");

        // Final T+1 commit reveals nextId INSIDE the atomic bundle before old strips hide.
        runTick(ticks);
        final int bundleStart = sink.events.indexOf("bundle:start");
        final int revealIdx = sink.events.indexOf("remodel:" + nextId);
        final int bundleEnd = sink.events.indexOf("bundle:end");
        assertTrue(
                bundleStart >= 0 && revealIdx > bundleStart && revealIdx < bundleEnd,
                "first width-ramp reveal must occur inside the T+1 swap bundle: " + sink.events);
    }

    @Test
    void multiColumnGrowingEdgeSplitHidesMergedChunkAndGlidesTipStub() {
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);
        final Viewer viewer = new Viewer("nordtal");
        final Strips.FieldStrip oldTwo = field(1L, 0, 2, 0.882, 0.0, 0.882, grounded, sky);
        viewer.addField(oldTwo, 1, 336.0, false, 0);

        final Strips.FieldStrip keepLeft = field(2L, 0, 1, 0.526, 0.0, 1.052, grounded, sky);
        final Strips.FieldStrip merged = field(2L, 1, 1, 1.552, 0.0, 1.000, grounded, sky);
        final Strips.FieldStrip tip = field(2L, 2, 1, 2.1315, 0.0, 0.159, grounded, sky);
        final StripMigration.FieldPrior prior = StripMigration.FieldPrior.capture(
                viewer.fieldStrips(), java.util.Set.of(keepLeft.key(), merged.key(), tip.key()), java.util.Set.of());

        final StripMigration.SpawnGlide mergedGlide = StripMigration.priorFieldSpawn(merged, prior);
        assertNotNull(mergedGlide, "merged growing strip must glide from old outer edge");
        assertFalse(mergedGlide.tip(), "merged strip overlapping old face is not a tip stub");
        assertTrue(
                StripMigration.fieldCoveredByRemoved(merged, mergedGlide, prior),
                "merged strip initial span is covered by removed multi-column strip");

        final StripMigration.SpawnGlide tipGlide = StripMigration.priorFieldSpawn(tip, prior);
        assertNotNull(tipGlide, "new outer tip stub beyond old face must glide from old outer edge");
        assertTrue(tipGlide.tip(), "outer tip stub must be flagged as a tip");
        assertEquals(1.764, tipGlide.x(), 1e-3, "tip stub anchors at old face outer edge");
        assertFalse(
                StripMigration.fieldCoveredByRemoved(tip, tipGlide, prior),
                "uncovered tip stub must spawn visible at T+0");
    }

    @Test
    void disappearingShrinkingFrontStubGlidesAndDefersRemovalWhenNothingSpawns() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        final Strips.FieldStrip kept = field(1L, 0, 1, 0.5, 0.0, 1.0, grounded, sky);
        final Strips.FieldStrip outer = field(1L, 1, 1, 1.09, 0.0, 0.18, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(kept.key(), kept, outer.key(), outer));
        final int outerId = viewer.fieldStrips().get(outer.key()).id();
        for (int i = 0; i < 4; i++) {
            runTick(ticks);
        }
        sink.events.clear();

        // Front moves to z=0.4 and shrinks so outer vanishes while kept migrates in place (zero spawns).
        final Strips.FieldStrip keptNext = field(2L, 0, 1, 0.49, 0.4, 0.98, grounded, sky);
        display.syncFieldStrips(playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(keptNext.key(), keptNext));
        assertFalse(
                sink.events.stream().anyMatch(e -> e.startsWith("remove:")),
                "vanishing shrinking front stub must not be destroyed immediately on T+0: " + sink.events);
        assertTrue(
                sink.events.contains("stretch:" + outerId),
                "vanishing shrinking front stub must shrink over the spread window: " + sink.events);

        for (int i = 0; i < WallPackets.SPREAD_INTERP_TICKS; i++) {
            runTick(ticks);
        }
        assertTrue(
                sink.events.contains("remove:" + outerId),
                "retired shrinking front stub must be removed after the spread window: " + sink.events);
    }

    @Test
    void uncoveredGrowingCornerStubSpawnsVisibleAndAnchorsAtOldOuterEdge() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> ticks = new ArrayDeque<>();
        final WallDisplay display =
                new WallDisplay(Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC), ticks::add, sink);
        final UUID playerId = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        // Existing 0.9-wide stub on [0.0, 0.9] and an unrelated disappearing strip on a distant face.
        final Strips.FieldStrip oldStub = field(1L, 0, 1, 0.45, 0.0, 0.9, grounded, sky);
        final Strips.FieldStrip unrelated = field(9L, 10, 2, 11.0, 20.0, 1.0, grounded, sky);
        display.syncFieldStrips(
                playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(oldStub.key(), oldStub, unrelated.key(), unrelated));
        runTick(ticks);
        runTick(ticks);
        sink.events.clear();

        // Corner grows: slot 0 migrates 0.9 -> 1.0 on [0.0, 1.0] and brand-new 0.35 stub spawns on [1.0, 1.35].
        final Strips.FieldStrip grown = field(2L, 0, 1, 0.50, 0.0, 1.0, grounded, sky);
        final Strips.FieldStrip newCorner = field(2L, 1, 1, 1.175, 0.0, 0.35, grounded, sky);
        final StripMigration.FieldPrior prior = StripMigration.FieldPrior.capture(
                viewer.fieldStrips(),
                Map.of(grown.key(), grown, newCorner.key(), newCorner).keySet(),
                java.util.Set.of(oldStub.key()));
        final StripMigration.SpawnGlide glide = StripMigration.priorFieldSpawn(newCorner, prior);
        assertNotNull(glide, "growing corner stub must glide from prior edge");
        assertEquals(0.9, glide.x(), 1e-4, "growing corner stub must anchor at old outer edge 0.9, not 1.0");
        assertTrue(glide.tip(), "uncovered growing corner stub must be marked as a tip stub");
        assertFalse(
                StripMigration.fieldCoveredByRemoved(newCorner, glide, prior),
                "growing corner stub extends past removed strips");

        display.syncFieldStrips(
                playerId, viewer, 336.0, 12f, 0.0, 0, Map.of(grown.key(), grown, newCorner.key(), newCorner));
        assertFalse(
                sink.events.stream().anyMatch(e -> e.startsWith("hide:")),
                "uncovered growing corner stub must spawn visible on T+0");
    }

    @Test
    void shrinkingSplitGlidesInNormalOnlyWhileOuterStubRetiresAndShapeTicksThreshold() {
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);
        final Viewer viewer = new Viewer("nordtal");
        final Strips.FieldStrip wideOld = field(1L, 0, 4, 2.0, 0.0, 1.0, grounded, sky);
        final Strips.FieldStrip outerOld = field(1L, 4, 1, 4.09, 0.0, 0.18, grounded, sky);
        viewer.addField(wideOld, 1, 336.0, false, 0);
        viewer.addField(outerOld, 2, 336.0, false, 0);
        final Strips.FieldStrip next = field(2L, 3, 1, 3.49, 0.4, 0.98, grounded, sky);
        final StripMigration.FieldPrior prior = StripMigration.FieldPrior.capture(
                viewer.fieldStrips(), java.util.Set.of(next.key()), java.util.Set.of());
        final StripMigration.SpawnGlide glide = StripMigration.priorFieldSpawn(next, prior);
        assertNotNull(glide, "advancing replacement must glide in normal");
        assertEquals(3.49, glide.x(), 1e-4, "shrinking replacement must not shift tangentially");
        assertEquals(0.98, glide.width(), 1e-4, "shrinking replacement must keep target column width");
        assertEquals(4, WallDisplay.shapeTicks(0.0, 0.04, 4), "small slope change glides");
        assertEquals(0, WallDisplay.shapeTicks(0.0, 0.06, 4), "large slope change snaps");
    }

    @Test
    void uncoveredShrinkingFrontStubBesideWideKeptStripRetiresEvenDuringCrossFaceSwap() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> queue = new ArrayDeque<>();
        final MutableClock clock = new MutableClock(10_000L);
        final WallDisplay display = new WallDisplay(clock, queue::add, sink);
        final UUID player = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        final Strips.FieldStrip wideKept = field(1L, 0, 8, 4.0, 10.0, 1.0, grounded, sky);
        final Strips.FieldStrip outerStub = field(1L, 8, 1, 8.138, 10.0, 0.276, grounded, sky);
        final Strips.FieldStrip otherEdgeOld = fieldAtYaw(2L, 90f, 0, 1, 0.0, 10.0, 1.0, grounded, sky);
        display.syncFieldStrips(
                player,
                viewer,
                336.0,
                16f,
                0.0,
                0,
                Map.of(wideKept.key(), wideKept, outerStub.key(), outerStub, otherEdgeOld.key(), otherEdgeOld));
        final int stubId = viewer.fieldStrips().get(outerStub.key()).id();
        for (int t = 0; t < 4; t++) {
            runTick(queue);
        }
        sink.events.clear();

        // Partial 0.076 overlap leaves 0.20 blocks overhanging, so outerStub must retire over 4 ticks during swap.
        final var nextMap = Map.of(
                field(1L, 0, 7, 3.5, 10.4, 1.0, grounded, sky).key(),
                field(1L, 0, 7, 3.5, 10.4, 1.0, grounded, sky),
                field(1L, 7, 1, 7.538, 10.4, 1.076, grounded, sky).key(),
                field(1L, 7, 1, 7.538, 10.4, 1.076, grounded, sky),
                otherEdgeOld.key(),
                otherEdgeOld,
                fieldAtYaw(2L, 90f, 1, 1, 0.0, 11.0, 1.0, grounded, sky).key(),
                fieldAtYaw(2L, 90f, 1, 1, 0.0, 11.0, 1.0, grounded, sky));
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, nextMap);

        assertTrue(sink.events.contains("stretch:" + stubId), "uncovered shrinking stub must shrink on T+0");
        assertTrue(sink.events.contains("teleport:" + stubId), "uncovered shrinking stub must glide on T+0");
        runTick(queue);
        assertFalse(
                sink.events.contains("hide:" + stubId),
                "uncovered shrinking stub must not hide at T+1 during a cross-face swap");
        assertFalse(sink.events.contains("remove:" + stubId), "retiring stub must stay alive past T+1");
        runTick(queue);
        runTick(queue);
        assertFalse(sink.events.contains("remove:" + stubId), "retiring stub must stay alive until T+4");
        runTick(queue);
        assertTrue(sink.events.contains("remove:" + stubId), "retiring stub must be removed at T+4");
    }

    @Test
    void glidingNonWidthGlidingSpawnSettlesAfterGlideEndsInsteadOfMidTeleport() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> queue = new ArrayDeque<>();
        final MutableClock clock = new MutableClock(10_000L);
        final WallDisplay display = new WallDisplay(clock, queue::add, sink);
        final UUID player = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        final Strips.FieldStrip oldWide = field(1L, 0, 3, 1.5, 10.0, 1.0, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(oldWide.key(), oldWide));
        for (int t = 0; t < 4; t++) {
            runTick(queue);
        }
        sink.events.clear();

        // Replace oldWide with a 2-col advancing strip (gliding == true, widthGliding == false).
        final Strips.FieldStrip nextTwo = field(1L, 0, 2, 1.0, 10.4, 1.0, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(nextTwo.key(), nextTwo));
        final int newId = viewer.fieldStrips().get(nextTwo.key()).id();

        runTick(queue);
        final int tpIdx = sink.events.indexOf("teleport:" + newId);
        final int resetIdx = sink.events.indexOf("resetPosInterp:" + newId);
        assertTrue(
                tpIdx >= 0 && resetIdx > tpIdx,
                "position interpolation must reset to 4 ticks immediately after T+1 teleport: " + sink.events);
        runTick(queue);
        assertFalse(
                sink.events.contains("settle:" + newId),
                "gliding strip must not settle at T+2 while its 3-tick teleport is still running");
        runTick(queue);
        runTick(queue);
        assertTrue(sink.events.contains("settle:" + newId), "gliding strip must settle at T+4 after glide ends");
    }

    @Test
    void multiColumnGrowingFieldSpawnDoesNotWidthGlide() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> queue = new ArrayDeque<>();
        final MutableClock clock = new MutableClock(10_000L);
        final WallDisplay display = new WallDisplay(clock, queue::add, sink);
        final UUID player = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        final Strips.FieldStrip oldOne = field(1L, 0, 1, 0.44, 0.0, 0.88, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(oldOne.key(), oldOne));
        for (int t = 0; t < 4; t++) {
            runTick(queue);
        }
        sink.events.clear();

        // Replace 1-col stub with a growing 2-col strip; multi-column field strip must not ramp width on spawn.
        final Strips.FieldStrip nextTwo = field(1L, 0, 2, 0.664, 0.0, 0.664, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(nextTwo.key(), nextTwo));
        final int newId = viewer.fieldStrips().get(nextTwo.key()).id();
        runTick(queue);
        assertFalse(
                sink.events.contains("stretch:" + newId),
                "multi-column field spawn must not width-glide on T+1: " + sink.events);
        assertFalse(
                sink.events.contains("bright:" + newId),
                "multi-column field spawn must not ramp brightness on T+1: " + sink.events);
    }

    @Test
    void glidingFieldSettleSkipsStripAlreadyShrinkingInNextExpansionStep() {
        final EventSink sink = new EventSink();
        final Queue<Runnable> queue = new ArrayDeque<>();
        final MutableClock clock = new MutableClock(10_000L);
        final WallDisplay display = new WallDisplay(clock, queue::add, sink);
        final UUID player = UUID.randomUUID();
        final Viewer viewer = new Viewer("nordtal");
        final Band.Range grounded = new Band.Range(61, 87);
        final Band.Range sky = new Band.Range(61, 320);

        final Strips.FieldStrip wideOld = field(1L, 0, 3, 1.5, 10.0, 1.0, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(wideOld.key(), wideOld));
        for (int t = 0; t < 4; t++) {
            runTick(queue);
        }
        sink.events.clear();

        // Step A spawns a 1.036 corner stub (gliding == true); its settle is queued for T+4.
        final Strips.FieldStrip stepA = field(2L, 2, 1, 2.518, 10.4, 1.036, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(stepA.key(), stepA));
        final int stubId = viewer.fieldStrips().get(stepA.key()).id();
        runTick(queue);
        runTick(queue);
        runTick(queue);
        sink.events.clear();

        // Step B runs at T+4 before Step A's settle callback, migrating stubId and shrinking width 1.036 -> 0.835.
        final Strips.FieldStrip stepB = field(3L, 2, 1, 2.418, 10.8, 0.835, grounded, sky);
        display.syncFieldStrips(player, viewer, 336.0, 16f, 0.0, 0, Map.of(stepB.key(), stepB));
        assertEquals(stubId, viewer.fieldStrips().get(stepB.key()).id(), "stub must migrate across step B");
        runTick(queue);
        assertFalse(
                sink.events.contains("settle:" + stubId),
                "stale T+4 settle must not overwrite brightness of a strip already shrinking in step B: "
                        + sink.events);
    }

    private static Strips.FieldStrip fieldAtYaw(
            final long seed,
            final float yaw,
            final int slot,
            final int width,
            final double x,
            final double z,
            final double colWidth,
            final Band.Range grounded,
            final Band.Range sky) {
        final Strips.FieldKey key = new Strips.FieldKey(seed, yaw, slot, width);
        return new Strips.FieldStrip(
                key,
                x,
                z,
                yaw,
                width,
                colWidth,
                new Strips.FieldAppearance("border/field_strip_" + width, List.of(0)),
                grounded,
                sky);
    }

    private static Strips.FieldStrip field(
            final long seed,
            final int slot,
            final int width,
            final double x,
            final double z,
            final double colWidth,
            final Band.Range grounded,
            final Band.Range sky) {
        final Strips.FieldKey key = new Strips.FieldKey(seed, 0f, slot, width);
        return new Strips.FieldStrip(
                key,
                x,
                z,
                0f,
                width,
                colWidth,
                new Strips.FieldAppearance("border/field_strip_" + width, List.of(0)),
                grounded,
                sky);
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

    private static final class MutableClock extends Clock {
        private long nowMs;

        MutableClock(final long nowMs) {
            this.nowMs = nowMs;
        }

        void advance(final long deltaMs) {
            nowMs += deltaMs;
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
            return Instant.ofEpochMilli(nowMs);
        }
    }

    private static final class EventSink implements WallSink {
        private int nextId = 1;
        private int stretches;
        private final List<String> events = new ArrayList<>();

        @Override
        public int newId() {
            return nextId++;
        }

        @Override
        public void spawnPixel(
                final UUID viewer, final int id, final Panel panel, final double base, final Band.Seen seen) {}

        @Override
        public void move(final UUID viewer, final int id, final Panel panel, final double base) {}

        @Override
        public void remodel(final UUID viewer, final int id, final Band.Seen seen) {}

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
            events.add("spawn:" + id);
        }

        @Override
        public void stretchFieldStrip(
                final UUID viewer,
                final int id,
                final double y,
                final Band.Range range,
                final double columnWidth,
                final int ticks) {
            stretches++;
            events.add("stretch:" + id);
        }

        @Override
        public void updateFieldBrightness(final UUID viewer, final int id, final int brightness) {
            events.add("bright:" + id);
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
                final Strips.FieldAppearance app,
                final int brightness) {
            events.add("settle:" + id);
        }

        @Override
        public void remodelFieldStrip(final UUID viewer, final int id, final Strips.FieldAppearance appearance) {
            events.add("remodel:" + id);
        }

        @Override
        public void spawnFallbackStrip(
                final UUID viewer,
                final int id,
                final Strips.FallbackStrip strip,
                final double y,
                final float viewRange,
                final int brightness,
                final int positionInterpTicks) {}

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
                final int brightness) {}

        @Override
        public void updateFallbackBrightness(final UUID viewer, final int id, final int brightness) {}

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
            events.add("teleport:" + id);
        }

        @Override
        public void resetPositionInterpolation(final UUID viewer, final int id) {
            events.add("resetPosInterp:" + id);
        }

        @Override
        public void remodelFallbackStrip(final UUID viewer, final int id, final String model) {}

        @Override
        public void bundle(final UUID viewer, final Runnable batch) {
            events.add("bundle:start");
            batch.run();
            events.add("bundle:end");
        }

        @Override
        public void hideStrips(final UUID viewer, final int... ids) {
            for (final int id : ids) {
                events.add("hide:" + id);
            }
        }

        @Override
        public void remove(final UUID viewer, final int... ids) {
            for (final int id : ids) {
                events.add("remove:" + id);
            }
        }
    }
}
