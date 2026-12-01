package eu.nordtal.season.steward.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.settings.network.BackupSpec;
import eu.nordtal.season.steward.config.StewardSpec;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests that {@link Schedules#arm()} applies a changed schedule without a restart. */
class SchedulesTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    /** Half an hour after the default 04:45 backup. */
    private static final Clock HALF_AN_HOUR_LATE =
            Clock.fixed(ZonedDateTime.of(2026, 9, 13, 5, 15, 0, 0, BERLIN).toInstant(), BERLIN);

    /** The values of the two sections, which the test changes between arms. */
    private String backupAt = "04:45";

    private String updateAt = "";

    @Test
    void armingAgainPicksUpAScheduleThatChangedSinceTheLastArm() {
        try (Schedules schedules = new Schedules(
                noDirectory(),
                backupConfig(),
                config(),
                Clock.system(ZoneId.of("Europe/Berlin")),
                new ManualScheduler())) {
            schedules.arm();
            assertArrayEquals(
                    new boolean[] {true, false}, schedules.running(), "by default only the backup runs on a clock");

            updateAt = "03:30";
            backupAt = "";
            schedules.arm();
            assertArrayEquals(
                    new boolean[] {false, true},
                    schedules.running(),
                    "the saved schedule has to be the one that is armed now");
        }
    }

    @Test
    void armingAgainForAChangedSettingNeverRunsTheMissedNight() {
        final ManualScheduler scheduler = new ManualScheduler();
        try (Schedules schedules = new Schedules(noRunYet(), backupConfig(), config(), HALF_AN_HOUR_LATE, scheduler)) {
            schedules.arm();
            assertTrue(
                    scheduler.pending().getFirst().delay().compareTo(Duration.ofHours(23)) > 0,
                    "a saved setting is no restart: the next backup is tomorrow's");
        }
    }

    @Test
    void startingStewardRunsTheNightARestartLeftWithoutItsRun() {
        final ManualScheduler scheduler = new ManualScheduler();
        try (Schedules schedules = new Schedules(noRunYet(), backupConfig(), config(), HALF_AN_HOUR_LATE, scheduler)) {
            schedules.boot();
            assertEquals(Duration.ofSeconds(1), scheduler.pending().getFirst().delay());
        }
    }

    @Test
    void reloadingUnrelatedSettingsPreservesAnInFlightRecoveryTimer() {
        final ManualScheduler scheduler = new ManualScheduler();
        try (Schedules schedules = new Schedules(noRunYet(), backupConfig(), config(), HALF_AN_HOUR_LATE, scheduler)) {
            schedules.boot();
            assertEquals(Duration.ofSeconds(1), scheduler.pending().getFirst().delay());

            updateAt = "03:30";
            schedules.arm();
            assertTrue(
                    scheduler.pending().stream().anyMatch(task -> task.delay().equals(Duration.ofSeconds(1))),
                    "saving an unrelated setting must not drop an in-flight backup recovery timer");
        }
    }

    @Test
    void changingOrDisablingTheScheduleCancelsAnInFlightRecoveryTimer() {
        final ManualScheduler scheduler = new ManualScheduler();
        try (Schedules schedules = new Schedules(noRunYet(), backupConfig(), config(), HALF_AN_HOUR_LATE, scheduler)) {
            schedules.boot();
            assertEquals(Duration.ofSeconds(1), scheduler.pending().getFirst().delay());

            backupAt = "05:00";
            schedules.arm();
            assertTrue(
                    scheduler.pending().stream().noneMatch(task -> task.delay().equals(Duration.ofSeconds(1))),
                    "changing the schedule time cancels the old retry timer");
        }
    }

    private BackupSpec backupConfig() {
        return section(
                BackupSpec.class,
                (proxy, method, args) -> method.getName().equals("at")
                        ? backupAt
                        : InvocationHandler.invokeDefault(proxy, method, args));
    }

    /** Returns a StewardSpec whose schedule section reads the field above. */
    private StewardSpec config() {
        final StewardSpec.UpdateSpec update = section(
                StewardSpec.UpdateSpec.class,
                (proxy, method, args) -> method.getName().equals("at")
                        ? updateAt
                        : method.getName().equals("days")
                                ? List.of("SUNDAY")
                                : InvocationHandler.invokeDefault(proxy, method, args));
        return section(StewardSpec.class, (proxy, method, args) -> switch (method.getName()) {
            case "update" -> update;
            default -> InvocationHandler.invokeDefault(proxy, method, args);
        });
    }

    private static <T> T section(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    /** Returns a directory that has seen no run since the last scheduled night. */
    private static UpdateDirectory noRunYet() {
        return section(UpdateDirectory.class, (proxy, method, args) -> switch (method.getName()) {
            case "hasRunSince" -> false;
            default -> throw new AssertionError("the clock asked the database: " + method.getName());
        });
    }

    /** Tests that arming writes no row. */
    private static UpdateDirectory noDirectory() {
        return section(UpdateDirectory.class, (proxy, method, args) -> {
            throw new AssertionError("the clock asked the database: " + method.getName());
        });
    }
}
