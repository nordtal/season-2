package eu.nordtal.season.packbuilder.wheel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packbuilder.wheel.WheelTurn.Ending;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class WheelTurnTest {

    private final List<Integer> variants = WheelSpin.offsets(WheelLayout.PLACES);

    @Test
    void everyVariantAndEndingSharesTheStartAndRestsOnItsWinner() {
        final List<WheelTurn.Tick> first =
                WheelTurn.ticks(variants.getFirst(), Ending.DIRECT).subList(0, WheelTurn.SHARED);
        for (final int e : variants) {
            for (final Ending ending : Ending.values()) {
                final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, ending);
                assertEquals(first, ticks.subList(0, WheelTurn.SHARED), "variant " + e + " " + ending);
                assertEquals(WheelTurn.length(e, ending), ticks.size());
                assertTrue(ticks.size() <= WheelTurn.COOLDOWN);
                assertEquals(
                        WheelTurn.discFrame(WheelTurn.distance(e)),
                        WheelTurn.discFrame(ticks.getLast().angle()),
                        "variant " + e + " " + ending);
                assertEquals(WheelTurn.Pointer.REST, ticks.getLast().pointer());
            }
        }
    }

    @Test
    void theWheelSpeedsUpHoldsItsTopSpeedThenOnlySlowsAndComesToRestWithinFiveToThirteenSeconds() {
        final int slows = WheelTurn.ACCELERATION + WheelTurn.CRUISE;
        for (final int e : variants) {
            for (final Ending ending : Ending.values()) {
                for (int t = 1; t < WheelTurn.ACCELERATION; t++) {
                    assertTrue(
                            WheelTurn.speed(e, ending, t) > WheelTurn.speed(e, ending, t - 1),
                            "variant " + e + " " + ending + " lags at tick " + t);
                }
                for (int t = WheelTurn.ACCELERATION; t < slows; t++) {
                    assertEquals(
                            WheelTurn.TOP_SPEED,
                            WheelTurn.speed(e, ending, t),
                            1e-3,
                            "variant " + e + " " + ending + " cruises at tick " + t);
                }
                final double until = WheelTurn.distance(e) + (ending == Ending.REBOUND ? WheelTurn.CONTACT : 0.0);
                double previous = WheelTurn.TOP_SPEED;
                for (int t = slows; WheelTurn.angle(e, ending, t + 0.5) < until - 1e-6; t++) {
                    final double speed = WheelTurn.speed(e, ending, t);
                    assertTrue(speed <= previous + 1e-9, "variant " + e + " " + ending + " speeds up at tick " + t);
                    previous = speed;
                }
                final int length = WheelTurn.length(e, ending);
                assertTrue(
                        length >= 5 * 20 && length <= 13 * 20,
                        "variant " + e + " " + ending + " turns for " + length + " ticks");
            }
        }
    }

    @Test
    void theTurnStartsFromAlmostStandingSoItsFirstTicksShowTheSpinUp() {
        final List<WheelTurn.Tick> ticks = WheelTurn.ticks(variants.getFirst(), Ending.DIRECT);
        for (int t = 1; t <= 3; t++) {
            assertTrue(
                    ticks.get(t).angle() - ticks.get(t - 1).angle() <= WheelTurn.STEP + 1e-9,
                    "the wheel jumps at tick " + t);
        }
        assertTrue(ticks.get(5).angle() < 30.0, "the first five ticks pass a whole field");
    }

    @Test
    void theLastFieldPassesEverSlowerOnEveryVariant() {
        for (final int e : variants) {
            final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, Ending.DIRECT);
            final double target = WheelTurn.distance(e);
            int t = 0;
            while (ticks.get(t).angle() < target - 30.0) {
                t++;
            }
            final List<Integer> holds = new ArrayList<>();
            int hold = 1;
            for (t++; t < ticks.size(); t++) {
                if (ticks.get(t).angle() == ticks.get(t - 1).angle()) {
                    hold++;
                } else {
                    holds.add(hold);
                    hold = 1;
                }
            }
            for (int i = 1; i < holds.size(); i++) {
                assertTrue(holds.get(i) >= holds.get(i - 1) - 1, "variant " + e + " hitches: " + holds);
            }
            assertTrue(holds.getLast() >= 2 * holds.getFirst(), "variant " + e + " ends as fast as it came: " + holds);
            assertTrue(
                    ticks.size() - 1 - indexOf(ticks, target - 30.0) >= 25,
                    "variant " + e + " passes its last field in under 1.25 s");
        }
    }

    private static int indexOf(final List<WheelTurn.Tick> ticks, final double angle) {
        int t = 0;
        while (ticks.get(t).angle() < angle) {
            t++;
        }
        return t;
    }

    @Test
    void theSharpWheelStepsAtMostHalfAFieldATickSoItNeverSeemsToRunBack() {
        for (final int e : variants) {
            for (final Ending ending : Ending.values()) {
                final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, ending);
                for (int t = 0; t < ticks.size(); t++) {
                    assertTrue(
                            WheelTurn.speed(e, ending, t) <= WheelTurn.TOP_SPEED + 1e-9,
                            "variant " + e + " " + ending + " tick " + t);
                    if (t > 0) {
                        final double step =
                                ticks.get(t).angle() - ticks.get(t - 1).angle();
                        assertTrue(
                                Math.abs(step) <= 15.0 + 1e-9,
                                "variant " + e + " " + ending + " steps " + step + " at tick " + t);
                    }
                }
            }
        }
    }

    @Test
    void theSlowingNeverJumpsWhereTheVariantsPart() {
        for (final int e : variants) {
            for (final Ending ending : Ending.values()) {
                final List<Double> slowing = new ArrayList<>();
                for (int t = WheelTurn.SHARED - 5; t < WheelTurn.SHARED + 40; t++) {
                    slowing.add(WheelTurn.speed(e, ending, t - 0.5) - WheelTurn.speed(e, ending, t + 0.5));
                }
                double around = 0.0;
                for (int i = 1; i < 5; i++) {
                    around = Math.max(around, Math.abs(slowing.get(i) - slowing.get(i - 1)));
                }
                for (int i = 1; i < slowing.size(); i++) {
                    assertTrue(
                            Math.abs(slowing.get(i) - slowing.get(i - 1)) <= 2 * around + 0.002,
                            "variant " + e + " " + ending + " slowing jumps at tick " + (WheelTurn.SHARED - 5 + i));
                }
            }
        }
    }

    @Test
    void theDirectEndingHasNoBackwardMotionAndStopsDirectlyOnTheWinner() {
        for (final int e : variants) {
            final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, Ending.DIRECT);
            final double target = WheelTurn.distance(e);
            for (int i = 0; i < ticks.size(); i++) {
                assertTrue(ticks.get(i).angle() <= target + 1e-9, "variant " + e + " overshoots at tick " + i);
                if (i > 0) {
                    assertTrue(
                            ticks.get(i).angle() >= ticks.get(i - 1).angle() - 1e-9,
                            "variant " + e + " moves backward at tick " + i);
                }
            }
            assertEquals(target, ticks.getLast().angle(), 1e-9, "variant " + e + " ends on winner");
            assertTrue(
                    WheelTurn.length(e, Ending.DIRECT) < WheelTurn.length(e, Ending.REBOUND),
                    "direct ending is shorter than rebound for variant " + e);
        }
    }

    @Test
    void theReboundEndingBouncesOffTheFlapAndRocksBackWithoutPassingThePeg() {
        for (final int e : variants) {
            final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, Ending.REBOUND);
            final double winner = WheelTurn.distance(e);
            for (int t = 0; t <= ticks.size(); t++) {
                assertTrue(
                        WheelTurn.angle(e, Ending.REBOUND, t) < winner + 15.0,
                        "variant " + e + " passes the peg at tick " + t);
            }
            int top = 0;
            for (int t = 1; t < ticks.size(); t++) {
                if (ticks.get(t).angle() > ticks.get(top).angle()) {
                    top = t;
                }
            }
            assertEquals(winner + 4 * WheelTurn.STEP, ticks.get(top).angle(), 1e-9, "variant " + e + " peg at flap");
            assertEquals(WheelTurn.Pointer.TICK2, ticks.get(top).pointer(), "variant " + e + " bends on the peg");
            for (int i = top + 1; i < ticks.size(); i++) {
                assertTrue(ticks.get(i).angle() <= ticks.get(i - 1).angle() + 1e-9, "variant " + e + " rocks forward");
            }
            final long bent = ticks.stream()
                    .filter(t -> t.angle() > winner && t.pointer() != WheelTurn.Pointer.REST)
                    .count();
            assertTrue(bent <= 10, "variant " + e + " holds the pointer bent for " + bent + " ticks");
            assertEquals(WheelTurn.Pointer.REST, ticks.getLast().pointer());
        }
    }

    @Test
    void ordinaryPegPassesClickAndTheFlapContactOnReboundIsSilent() {
        for (final int e : variants) {
            final int expectedPegs = WheelTurn.TURNS * WheelLayout.PLACES + e;
            final List<Integer> directClicks = WheelTurn.clicks(e, Ending.DIRECT);
            final List<Integer> reboundClicks = WheelTurn.clicks(e, Ending.REBOUND);
            assertEquals(List.copyOf(new TreeSet<>(directClicks)), directClicks);
            assertEquals(List.copyOf(new TreeSet<>(reboundClicks)), reboundClicks);
            assertEquals(expectedPegs, directClicks.size(), "direct peg clicks for variant " + e);
            assertEquals(expectedPegs, reboundClicks.size(), "rebound peg clicks for variant " + e);
            int contact = 0;
            while (WheelTurn.angle(e, Ending.REBOUND, contact) < WheelTurn.distance(e) + WheelTurn.CONTACT) {
                contact++;
            }
            assertTrue(
                    reboundClicks.getLast() < contact,
                    "variant " + e + " clicks at or after the flap contact: last="
                            + reboundClicks.getLast()
                            + ", contact="
                            + contact);
        }
    }

    @Test
    void bothEndingsDecelerateSmoothlyWithoutAnAbruptBrakeNearTheStop() {
        for (final int e : variants) {
            final int split = WheelTurn.split(e);
            final double directAfter = WheelTurn.speed(e, Ending.DIRECT, split + 1);
            final double reboundAfter = WheelTurn.speed(e, Ending.REBOUND, split + 1);
            assertTrue(
                    Math.abs(reboundAfter - directAfter) <= 0.05,
                    "variant " + e + " speed jumps at split: direct=" + directAfter + ", rebound=" + reboundAfter);
            for (final Ending ending : Ending.values()) {
                final double target = WheelTurn.distance(e) + (ending == Ending.REBOUND ? WheelTurn.CONTACT : 0.0);
                double maxFinalDrop = 0.0;
                for (int t = split; WheelTurn.angle(e, ending, t + 1.5) < target - 1e-6; t++) {
                    if (WheelTurn.angle(e, ending, t) > target - 10.0) {
                        final double drop = WheelTurn.speed(e, ending, t) - WheelTurn.speed(e, ending, t + 1);
                        maxFinalDrop = Math.max(maxFinalDrop, drop);
                    }
                }
                assertTrue(
                        maxFinalDrop <= 0.1,
                        "variant " + e + " " + ending + " brakes too sharply near stop: maxFinalDrop=" + maxFinalDrop);
            }
        }
    }

    @Test
    void everyPegPassDeflectsThePointerAndCruiseNeverStalls() {
        for (final int e : variants) {
            for (final Ending ending : Ending.values()) {
                final List<WheelTurn.Tick> ticks = WheelTurn.ticks(e, ending);
                for (final int clickTick : WheelTurn.clicks(e, ending)) {
                    assertFalse(
                            ticks.get(clickTick).pointer() == WheelTurn.Pointer.REST,
                            "variant " + e + " " + ending + " missed pointer deflection at click tick " + clickTick);
                }
            }
        }
        final List<WheelTurn.Tick> ticks = WheelTurn.ticks(0, Ending.DIRECT);
        int restStreak = 0;
        for (int t = WheelTurn.ACCELERATION; t < WheelTurn.ACCELERATION + WheelTurn.CRUISE; t++) {
            if (ticks.get(t).pointer() == WheelTurn.Pointer.REST) {
                restStreak++;
                assertTrue(restStreak <= 2, "pointer stalled at REST during cruise at tick " + t);
            } else {
                restStreak = 0;
            }
        }
    }

    @Test
    void thePrizesPopInQuickly() {
        assertTrue(WheelTurn.OPEN_TICKS <= 25);
        assertEquals(Optional.empty(), WheelSpin.popIn(11, 0));
        assertEquals(Optional.of(WheelSpin.waiting(11)), WheelSpin.popIn(11, WheelTurn.OPEN_TICKS));
    }

    @Test
    void aTurnedWheelPlacesItsPrizesAsTheSameWheelAtRest() {
        for (int e = 0; e < WheelLayout.PLACES; e++) {
            for (final Ending ending : Ending.values()) {
                for (int b = 0; b < WheelLayout.PLACES; b++) {
                    assertEquals(
                            WheelSpin.waiting((b + e) % WheelLayout.PLACES),
                            new WheelSpin(e, ending).prizeRest(b),
                            "variant " + e + " " + ending + " body " + b);
                }
            }
        }
    }

    @Test
    void variantsSpreadOverThePlaces() {
        assertEquals(List.of(0, 3, 6, 9), WheelSpin.offsets(4));
        assertEquals(List.of(0, 1, 2, 4, 5, 6, 7, 8, 10, 11), WheelSpin.offsets(10));
    }

    @Test
    void aRunShowsFromHalfwayIntoItsLastTickAndTheRestIsTheFallback() {
        final List<WheelSpin.Run<String>> runs = WheelSpin.runs(List.of("a", "a", "b", "r", "r"), "r", 5);
        assertEquals(List.of(new WheelSpin.Run<>(6, "a"), new WheelSpin.Run<>(7, "b")), runs);
        assertEquals((200 - 1.5) / 200, WheelSpin.threshold(1, 200).doubleValue(), 1e-4);
    }
}
