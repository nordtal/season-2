package eu.nordtal.season.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.function.Supplier;

/** The clock of a process. */
public final class NetworkTime {

    private NetworkTime() {}

    public static Clock clock() {
        return Clock.systemUTC();
    }

    public static Clock clock(final ZoneId zone) {
        return Clock.system(zone);
    }

    /** Returns a system clock whose zone follows {@code zone} on every read. */
    public static Clock dynamicClock(final Supplier<ZoneId> zone) {
        return new DynamicZoneClock(Clock.systemUTC(), Objects.requireNonNull(zone, "zone"));
    }

    private static final class DynamicZoneClock extends Clock {

        private final Clock base;
        private final Supplier<ZoneId> zone;

        private DynamicZoneClock(final Clock base, final Supplier<ZoneId> zone) {
            this.base = base;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return Objects.requireNonNull(zone.get(), "zone");
        }

        @Override
        public Clock withZone(final ZoneId fixed) {
            return base.withZone(fixed);
        }

        @Override
        public Instant instant() {
            return base.instant();
        }
    }
}
