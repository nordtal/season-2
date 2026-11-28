package eu.nordtal.season.packbuilder.wheel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * The wheel's turn, tick by tick, in degrees clockwise from where the turn starts.
 * Every variant shares the first {@link #SHARED} ticks, then either stops directly on its winner or runs on until a
 * peg meets the pointer's flap, bounces off it and rocks back onto the winner.
 */
public final class WheelTurn {

    public static final int TURNS = 4;
    public static final int FRAMES_PER_TURN = 96;
    public static final int PLACES = 12;

    /** The angle between two disc frames, the finest step the wheel can show. */
    public static final double STEP = 360.0 / FRAMES_PER_TURN;

    /** The speed the turn starts with in degrees a tick: half a frame, so the first ticks show it speeding up. */
    public static final double START_SPEED = STEP / 2;

    /**
     * The speed the turn speeds up to and holds, in degrees a tick.
     * The client shows one frame a tick, so a step past half the 30 degrees between two fields would make the sharp
     * wheel seem to stand or run back.
     */
    public static final double TOP_SPEED = 14.0;

    /** The ticks the wheel speeds up for. */
    public static final int ACCELERATION = 30;

    /** The ticks the wheel holds its top speed for. */
    public static final int CRUISE = 30;

    /** The ticks every variant shares: the acceleration, the top speed and the start of the slowing. */
    public static final int SHARED = ACCELERATION + CRUISE + 30;

    /**
     * The slowing in degrees a tick squared that is left once the wheel is slow: the hub's friction.
     * Every variant and ending shares it, so the last fields pass alike on every turn.
     */
    public static final double FRICTION = 0.075;

    /** How far past the field's middle a peg meets the pointer's flap on the rebound ending. */
    public static final double CONTACT = 13.5;

    /** How far past the field's middle the flap lets the peg go before it throws the wheel back: short of the tip. */
    public static final double PEAK = 14.75;

    /** The speed in degrees a tick with which the peg meets the flap. */
    private static final double CONTACT_SPEED = 1.0;

    /** The ticks the wheel takes to roll back from the flap onto the winning field's middle. */
    private static final double BACK = 24.0;

    /** The ticks between two pops when the dialog opens. */
    public static final int POP_STEP = 2;

    /** How far a popping prize is lifted on its tick and the next. */
    public static final List<Integer> POP_HOP = List.of(2, 1);

    /** The ticks of the prizes' pop-in when the dialog opens. */
    public static final int OPEN_TICKS = (PLACES - 1) * POP_STEP + POP_HOP.size();

    /** How far before the winning field the rebound ending parts from the direct approach. */
    private static final double SPLIT_BEFORE = 60.0;

    /** The ticks over which a variant's drag moves from the shared slowing's to its own. */
    private static final double RAMP = 30.0;

    private static final double DT = 0.02;

    /** The ticks over which the rebound's slowing eases away from the direct ending's after they part. */
    private static final double EASE = 10.0;

    /** How far the acceleration takes the wheel. */
    private static final double SPED_UP =
            START_SPEED * ACCELERATION + (TOP_SPEED - START_SPEED) * ACCELERATION * 2.0 / 3.0;

    /** How far the wheel has turned when it starts to slow. */
    private static final double ACCELERATED = SPED_UP + TOP_SPEED * CRUISE;

    /** The drag of the shared slowing: the farthest variant's, so every other variant only adds drag of its own. */
    private static final double DRAG = drag(TOP_SPEED, distance(PLACES - 1) - ACCELERATED);

    private static final Map<Key, Motion> MOTIONS = new ConcurrentHashMap<>();

    /** The ticks of the longest variant, which every turn's cooldown lasts so the variants can share their start. */
    public static final int COOLDOWN = cooldown();

    private WheelTurn() {}

    /** How a turn ends on its winning field: stopping directly or bouncing off the next peg and rocking back. */
    public enum Ending {
        DIRECT,
        REBOUND
    }

    /** What one tick shows: the disc and its prizes at their angle, and the pointer. */
    public record Tick(double angle, Pointer pointer) {}

    private record Key(int e, Ending ending) {}

    /** The pointer's drawn textures: straight, and bent by a pin under it. */
    public enum Pointer {
        REST("pointer"),
        TICK1("pointer_tick1"),
        TICK2("pointer_tick2");

        private final String texture;

        Pointer(final String texture) {
            this.texture = texture;
        }

        public String texture() {
            return texture;
        }
    }

    public static double distance(final int e) {
        return 360.0 * TURNS + 30.0 * e;
    }

    /** The ticks of variant {@code e} with {@code ending} until it rests, from tick 0. */
    public static List<Tick> ticks(final int e, final Ending ending) {
        final int length = length(e, ending);
        final List<Tick> out = new ArrayList<>(length);
        double previous = angle(e, ending, 0);
        for (int t = 0; t < length; t++) {
            final double raw = angle(e, ending, t);
            final double angle = snapped(raw);
            final Pointer pointer;
            if (raw < previous) {
                pointer = released(e, raw, previous);
            } else {
                pointer = pointerAt(angle, t > 0 && pegPassed(previous, raw));
            }
            out.add(new Tick(angle, pointer));
            previous = raw;
        }
        return out;
    }

    /** The ticks variant {@code e} moves with {@code ending} until it rests on the winning field. */
    public static int length(final int e, final Ending ending) {
        return (int) Math.ceil(motion(e, ending).end());
    }

    private static int cooldown() {
        int max = 0;
        for (int e = 0; e < PLACES; e++) {
            for (final Ending ending : Ending.values()) {
                max = Math.max(max, length(e, ending));
            }
        }
        return max;
    }

    /** The ticks at which a peg passes the pointer. On the rebound ending the peg at the flap never passes. */
    public static List<Integer> clicks(final int e, final Ending ending) {
        final int length = length(e, ending);
        final TreeSet<Integer> out = new TreeSet<>();
        for (int n = 1; n <= length; n++) {
            if (pegPassed(angle(e, ending, n - 1), angle(e, ending, n))) {
                out.add(n);
            }
        }
        return List.copyOf(out);
    }

    /** The disc frame of 16 that shows {@code angle}: the disc's art repeats every 60 degrees. */
    public static int discFrame(final double angle) {
        return Math.floorMod((int) Math.floor(angle / STEP + 0.5), 16);
    }

    private static double snapped(final double angle) {
        return Math.floor(angle / STEP + 0.5) * STEP;
    }

    private static boolean pegPassed(final double previous, final double current) {
        return Math.floor((current - 15.0) / 30.0) > Math.floor((previous - 15.0) / 30.0);
    }

    /**
     * The pointer while the wheel rolls back from the flap: bent while the peg still presses it, half bent on the
     * first tick after the peg let go, then straight.
     */
    private static Pointer released(final int e, final double raw, final double previous) {
        final double contact = distance(e) + CONTACT;
        if (raw >= contact) {
            return Pointer.TICK2;
        }
        return previous >= contact ? Pointer.TICK1 : Pointer.REST;
    }

    /** The pixel artist's rule, plus a deflection whenever a fast step crosses a peg between two ticks. */
    private static Pointer pointerAt(final double angle, final boolean passed) {
        return switch (discFrame(angle) % 8) {
            case 3 -> Pointer.TICK1;
            case 4, 5 -> Pointer.TICK2;
            default -> passed ? Pointer.TICK2 : Pointer.REST;
        };
    }

    /** The angle variant {@code e} with {@code ending} has turned at tick {@code t}. */
    public static double angle(final int e, final Ending ending, final double t) {
        if (t <= SHARED) {
            return shared(t);
        }
        final Motion m = motion(e, ending);
        if (t <= m.end()) {
            return interpolate(m.times(), m.angles(), t);
        }
        return distance(e);
    }

    /** The shared start's angle at tick {@code t}: the acceleration, the top speed, then the shared slowing. */
    private static double shared(final double t) {
        if (t <= ACCELERATION) {
            final double u = t / ACCELERATION;
            return START_SPEED * t + (TOP_SPEED - START_SPEED) * ACCELERATION * (u * u - u * u * u / 3);
        }
        if (t <= ACCELERATION + CRUISE) {
            return SPED_UP + TOP_SPEED * (t - ACCELERATION);
        }
        final double root = Math.sqrt(DRAG * FRICTION);
        final double theta = Math.atan(TOP_SPEED * Math.sqrt(DRAG / FRICTION));
        final double slowing = t - ACCELERATION - CRUISE;
        return ACCELERATED + Math.log(Math.cos(theta - root * slowing) / Math.cos(theta)) / DRAG;
    }

    /** The shared start's speed at tick {@code t} in degrees a tick. */
    private static double sharedSpeed(final double t) {
        if (t <= ACCELERATION) {
            final double u = t / ACCELERATION;
            return START_SPEED + (TOP_SPEED - START_SPEED) * (2 * u - u * u);
        }
        if (t <= ACCELERATION + CRUISE) {
            return TOP_SPEED;
        }
        final double theta = Math.atan(TOP_SPEED * Math.sqrt(DRAG / FRICTION));
        return Math.sqrt(FRICTION / DRAG) * Math.tan(theta - Math.sqrt(DRAG * FRICTION) * (t - ACCELERATION - CRUISE));
    }

    /**
     * The drag with which a wheel at {@code speed} slows to a stop after {@code distance} degrees.
     * The slowing is the friction plus the drag times the speed squared.
     */
    private static double drag(final double speed, final double distance) {
        if (speed * speed / (2 * FRICTION) <= distance) {
            throw new IllegalStateException("the wheel cannot roll " + distance + " degrees from " + speed);
        }
        double lo = 0.0;
        double hi = 1.0;
        for (int i = 0; i < 100; i++) {
            final double mid = (lo + hi) / 2;
            if (Math.log1p(mid * speed * speed / FRICTION) / (2 * mid) > distance) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return (lo + hi) / 2;
    }

    /** The speed in degrees a tick that variant {@code e} with {@code ending} has at tick {@code t}. */
    public static double speed(final int e, final Ending ending, final double t) {
        return angle(e, ending, t + 0.5) - angle(e, ending, t - 0.5);
    }

    /** The tick where variant {@code e}'s direct and rebound endings part, both sharing every tick before it. */
    public static int split(final int e) {
        return motion(e, Ending.REBOUND).splitTick();
    }

    /** Variant e's own part: times and angles from the end of the shared start until it rests. */
    private record Motion(List<Double> times, List<Double> angles, int splitTick) {

        double end() {
            return times.getLast();
        }
    }

    private static Motion motion(final int e, final Ending ending) {
        if (ending == Ending.REBOUND) {
            motion(e, Ending.DIRECT);
        }
        return MOTIONS.computeIfAbsent(new Key(e, ending), WheelTurn::compute);
    }

    /**
     * From the end of the shared start, the wheel slows onto its target.
     * Direct moves its drag from the shared slowing's to the one that stops it on the winning field's middle.
     * Rebound shares that approach until {@link #SPLIT_BEFORE} degrees before the winning field. With a little less
     * friction it then reaches the next peg, which meets the flap at {@link #CONTACT}, bends it up to {@link #PEAK}
     * and is thrown back, and the wheel rolls back onto the winning field's middle.
     */
    private static Motion compute(final Key key) {
        final double winner = distance(key.e());
        if (key.ending() == Ending.DIRECT) {
            return direct(winner);
        }
        final Motion direct = Objects.requireNonNull(MOTIONS.get(new Key(key.e(), Ending.DIRECT)));
        int splitTick = SHARED;
        while (splitTick + 1 < (int) Math.floor(direct.end())
                && interpolate(direct.times(), direct.angles(), splitTick) < winner - SPLIT_BEFORE) {
            splitTick++;
        }
        final double from = interpolate(direct.times(), direct.angles(), splitTick);
        final double speed = (interpolate(direct.times(), direct.angles(), splitTick + 0.5)
                - interpolate(direct.times(), direct.angles(), splitTick - 0.5));
        final List<Double> times = new ArrayList<>();
        final List<Double> angles = new ArrayList<>();
        for (int i = 0; i < direct.times().size() && direct.times().get(i) < splitTick; i++) {
            times.add(direct.times().get(i));
            angles.add(direct.angles().get(i));
        }
        final double contact = winner + CONTACT;
        final double slowing = speed
                - (interpolate(direct.times(), direct.angles(), splitTick + 1.5)
                        - interpolate(direct.times(), direct.angles(), splitTick + 0.5));
        double lo = -1.0;
        double hi = 1.0;
        for (int i = 0; i < 80; i++) {
            final double mid = (lo + hi) / 2;
            if (approach(from, speed, slowing, mid, contact, null, null, splitTick) > CONTACT_SPEED) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        final double t = approach(from, speed, slowing, (lo + hi) / 2, contact, times, angles, splitTick);
        final double omega = CONTACT_SPEED / (PEAK - CONTACT);
        final int bounce = (int) Math.ceil(Math.PI / omega / DT);
        for (int i = 0; i < bounce; i++) {
            final double s = Math.PI / omega * i / bounce;
            times.add(t + s);
            angles.add(contact + (PEAK - CONTACT) * Math.sin(omega * s));
        }
        final double backFrom = t + Math.PI / omega;
        final int back = (int) Math.ceil(BACK / DT);
        for (int i = 0; i <= back; i++) {
            final double u = 1.0 - (double) i / back;
            times.add(backFrom + BACK * i / back);
            angles.add(winner + CONTACT * u * u);
        }
        return new Motion(List.copyOf(times), List.copyOf(angles), splitTick);
    }

    /**
     * The rebound's approach from {@code from} at {@code speed} until the peg meets the flap at {@code contact}.
     * Its slowing eases from the direct ending's {@code slowing} to {@code friction} over {@link #EASE} ticks.
     * It writes each step into {@code times} and {@code angles} when they are given and returns the speed at the
     * contact, or with the lists given, the time of the contact.
     */
    private static double approach(
            final double from,
            final double speed,
            final double slowing,
            final double friction,
            final double contact,
            final @Nullable List<Double> times,
            final @Nullable List<Double> angles,
            final double start) {
        double t = 0.0;
        double x = from;
        double v = speed;
        while (x < contact) {
            if (times != null && angles != null) {
                times.add(start + t);
                angles.add(x);
            }
            final double u = Math.min((t + DT / 2) / EASE, 1.0);
            final double d = slowing + (friction - slowing) * u * u * (3 - 2 * u);
            final double next = x + (v - d * DT / 2) * DT;
            if (v - d * DT <= 0) {
                return times == null ? 0.0 : start + t;
            }
            if (next >= contact) {
                final double part = DT * (contact - x) / (next - x);
                t += part;
                v -= d * part;
                break;
            }
            x = next;
            v -= d * DT;
            t += DT;
        }
        return times == null ? v : start + t;
    }

    /** The direct ending: from the shared start, the drag moves over {@link #RAMP} ticks to the one that stops it. */
    private static Motion direct(final double winner) {
        final double rest = winner - shared(SHARED);
        double lo = 0.0;
        double hi = 1.0;
        for (int i = 0; i < 80; i++) {
            final double mid = (lo + hi) / 2;
            if (roll(mid, null, null) > rest) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        final List<Double> times = new ArrayList<>();
        final List<Double> xs = new ArrayList<>();
        final double rolled = roll((lo + hi) / 2, times, xs);
        final List<Double> angles = new ArrayList<>(xs.size());
        for (final double x : xs) {
            angles.add(shared(SHARED) + x * rest / rolled);
        }
        return new Motion(List.copyOf(times), List.copyOf(angles), SHARED);
    }

    /**
     * How far the wheel rolls from the shared start until it stops, with its drag moving to {@code drag}.
     * It writes each step's time and distance into {@code times} and {@code xs} when they are given.
     */
    private static double roll(final double drag, final @Nullable List<Double> times, final @Nullable List<Double> xs) {
        double t = 0.0;
        double x = 0.0;
        double v = sharedSpeed(SHARED);
        while (true) {
            if (times != null && xs != null) {
                times.add(SHARED + t);
                xs.add(x);
            }
            if (v <= 0) {
                return x;
            }
            final double u = Math.min((t + DT / 2) / RAMP, 1.0);
            final double k = DRAG + (drag - DRAG) * u * u * (3 - 2 * u);
            final double d = FRICTION + k * v * v;
            if (v <= d * DT) {
                t += v / d;
                x += v * v / (2 * d);
                v = 0.0;
            } else {
                t += DT;
                x += (v - d * DT / 2) * DT;
                v -= d * DT;
            }
        }
    }

    private static double interpolate(final List<Double> xs, final List<Double> ys, final double x) {
        if (x <= xs.getFirst()) {
            return ys.getFirst();
        }
        if (x >= xs.getLast()) {
            return ys.getLast();
        }
        int lo = 0;
        int hi = xs.size() - 1;
        while (hi - lo > 1) {
            final int mid = (lo + hi) >>> 1;
            if (xs.get(mid) <= x) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        final double t = (x - xs.get(lo)) / (xs.get(hi) - xs.get(lo));
        return ys.get(lo) + t * (ys.get(hi) - ys.get(lo));
    }
}
