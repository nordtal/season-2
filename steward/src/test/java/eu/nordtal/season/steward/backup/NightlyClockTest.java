package eu.nordtal.season.steward.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.database.update.UpdateDirectory;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Tests the time arithmetic of the nightly clock without a database. */
class NightlyClockTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private NightlyClock at(final String time) {
        final Optional<NightlyClock> clock = NightlyClock.from(noDirectory(), time, Clock.system(BERLIN));
        assertTrue(clock.isPresent(), time + " should have been accepted");
        return clock.get();
    }

    @Test
    void aMomentBeforeTheHourWaitsTheFractionAndNeverZero() {
        // The wait rounds up to one second, never down to zero.
        final Duration until = at("04:45").untilNext(ZonedDateTime.of(2026, 9, 13, 4, 44, 59, 600_000_000, BERLIN));

        assertTrue(until.toMillis() > 0 && until.toMillis() < 1000, until.toString());
    }

    @Test
    void firingExactlyOnTheSecondArmsForTomorrowNotForRightNow() {
        final Duration until = at("04:45").untilNext(ZonedDateTime.of(2026, 9, 13, 4, 45, 0, 0, BERLIN));

        assertEquals(Duration.ofHours(24), until, "a wait of zero is the loop this class exists not to have");
    }

    @Test
    void laterInTheDayMeansTomorrowAtTheSameLocalTime() {
        final ZonedDateTime now = ZonedDateTime.of(2026, 9, 13, 5, 0, 0, 0, BERLIN);
        final Duration until = at("04:45").untilNext(now);

        assertEquals(4, now.plus(until).getHour());
        assertEquals(45, now.plus(until).getMinute());
        assertEquals(14, now.plus(until).getDayOfMonth());
    }

    @Test
    void theHourTheClocksGoForwardIsStill0445AndItIs23HoursAway() {
        // Europe/Berlin loses an hour in late March.
        final ZonedDateTime beforeTheChange = ZonedDateTime.of(2027, 3, 27, 5, 45, 0, 0, BERLIN);
        final Duration until = at("04:45").untilNext(beforeTheChange);

        assertEquals(4, beforeTheChange.plus(until).getHour());
        assertEquals(45, beforeTheChange.plus(until).getMinute());
        // 22 hours, because 02:00-03:00 does not exist that night.
        assertEquals(
                Duration.ofHours(22),
                until,
                "the wait is the real time to the next 04:45, not the hours on the face of a clock");
    }

    @Test
    void anUnreadableTimeIsRefusedAndDoesNotQuietlyBecomeMidnight() {
        assertTrue(NightlyClock.from(noDirectory(), "quarter to five", Clock.system(BERLIN))
                .isEmpty());
        assertTrue(
                NightlyClock.from(noDirectory(), "25:00", Clock.system(BERLIN)).isEmpty());
        assertTrue(NightlyClock.from(noDirectory(), "", Clock.system(BERLIN)).isEmpty(), "empty means off");
        assertTrue(NightlyClock.from(noDirectory(), null, Clock.system(BERLIN)).isEmpty());
    }

    @Test
    void theNextBackupIsAMomentOnThisHostWhoeverIsAskingAndFromWhere() {
        // "Tonight" is worked out in the time zone of the host.
        final ZonedDateTime beforeIt = ZonedDateTime.of(2026, 9, 13, 3, 0, 0, 0, BERLIN);
        final ZonedDateTime afterIt = ZonedDateTime.of(2026, 9, 13, 5, 0, 0, 0, BERLIN);

        assertEquals(
                ZonedDateTime.of(2026, 9, 13, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", BERLIN, beforeIt).orElseThrow());
        assertEquals(
                ZonedDateTime.of(2026, 9, 14, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", BERLIN, afterIt).orElseThrow(),
                "past today's, so it is tomorrow's - never a moment already gone");

        // A request from another zone gives the same instant.
        assertEquals(
                ZonedDateTime.of(2026, 9, 13, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", BERLIN, beforeIt.withZoneSameInstant(ZoneId.of("Pacific/Auckland")))
                        .orElseThrow());

        assertTrue(NightlyClock.next("", BERLIN, beforeIt).isEmpty(), "empty means no backup");
        assertTrue(NightlyClock.next("quarter to five", BERLIN, beforeIt).isEmpty());
    }

    @Test
    void aNightThatIsNotOneOfTheChosenWeekdaysIsSkippedNotShortened() {
        // 09-13 is a Sunday, so the next firing of a Monday and Thursday schedule is tomorrow morning.
        final List<String> monAndThu = List.of("MONDAY", "THURSDAY");
        final ZonedDateTime sundayNight = ZonedDateTime.of(2026, 9, 13, 3, 0, 0, 0, BERLIN);

        assertEquals(
                ZonedDateTime.of(2026, 9, 14, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", monAndThu, BERLIN, sundayNight).orElseThrow(),
                "Sunday is not one of the two, so the next firing is Monday's");

        // Monday, and today's time has passed, so the next firing is Thursday.
        assertEquals(
                ZonedDateTime.of(2026, 9, 17, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", monAndThu, BERLIN, ZonedDateTime.of(2026, 9, 14, 5, 0, 0, 0, BERLIN))
                        .orElseThrow(),
                "three days are skipped whole - a day-of-week schedule that only ever adds one day"
                        + " is a daily backup wearing a different config key");

        // On a scheduled day before the time, the next firing is today.
        assertEquals(
                ZonedDateTime.of(2026, 9, 14, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", monAndThu, BERLIN, ZonedDateTime.of(2026, 9, 14, 3, 0, 0, 0, BERLIN))
                        .orElseThrow());
    }

    @Test
    void noWeekdayAtAllIsNoNightlyBackupExactlyAsAnEmptyTimeIs() {
        final ZonedDateTime sundayNight = ZonedDateTime.of(2026, 9, 13, 3, 0, 0, 0, BERLIN);
        assertTrue(
                NightlyClock.next("04:45", List.of(), BERLIN, sundayNight).isEmpty(),
                "a schedule with no day in it cannot fire, and saying so is better than quietly"
                        + " running every night because the list looked unset");
        assertTrue(NightlyClock.from(noDirectory(), "04:45", List.of(), Clock.system(BERLIN))
                .isEmpty());
    }

    @Test
    void aWeekdayNobodyCanReadIsDroppedAndTheReadableOnesStillSchedule() {
        final ZonedDateTime sundayNight = ZonedDateTime.of(2026, 9, 13, 3, 0, 0, 0, BERLIN);
        assertEquals(
                ZonedDateTime.of(2026, 9, 17, 4, 45, 0, 0, BERLIN),
                NightlyClock.next("04:45", List.of("thursday", " Thu ", "whenever"), BERLIN, sundayNight)
                        .orElseThrow(),
                "case and spacing are not the operator's problem; a word that is not a weekday is"
                        + " logged and ignored rather than taking the whole schedule with it");
    }

    @Test
    void noListAtAllIsEveryNightTheShapeEveryDeploymentBeforeThisHad() {
        final ZonedDateTime sundayNight = ZonedDateTime.of(2026, 9, 13, 3, 0, 0, 0, BERLIN);
        assertEquals(
                NightlyClock.next("04:45", BERLIN, sundayNight),
                NightlyClock.next("04:45", null, BERLIN, sundayNight),
                "a config file written before backup.days existed has to keep running nightly");
    }

    @Test
    void aBackupRefusedBecauseAnotherRunIsOpenIsAskedForAgainNotLost() {
        final ZonedDateTime due = ZonedDateTime.of(2026, 9, 13, 4, 45, 0, 0, BERLIN);
        final NightlyClock clock =
                NightlyClock.from(busy(), "04:45", Clock.system(BERLIN)).orElseThrow();

        assertEquals(NightlyClock.RETRY, clock.fire(due, due), "another run is open: ask again soon");
        assertEquals(NightlyClock.RETRY, clock.fire(due, due.plusMinutes(90)));

        final ZonedDateTime tooLate = due.plus(NightlyClock.PATIENCE);
        assertEquals(
                clock.untilNext(tooLate),
                clock.fire(due, tooLate),
                "past its patience it waits for tomorrow rather than running into the morning");
    }

    /** Refuses every submit like a directory with an open run. */
    private static UpdateDirectory busy() {
        final eu.nordtal.season.database.update.UpdateRequest open =
                new eu.nordtal.season.database.update.UpdateRequest(
                        9L,
                        eu.nordtal.season.database.update.UpdateKind.UPDATE,
                        eu.nordtal.season.database.update.UpdateStatus.RUNNING,
                        eu.nordtal.season.common.id.Actor.HOST,
                        java.time.Instant.now(),
                        java.time.Instant.now(),
                        null,
                        List.of(),
                        null,
                        null,
                        null);
        return (UpdateDirectory) java.lang.reflect.Proxy.newProxyInstance(
                UpdateDirectory.class.getClassLoader(),
                new Class<?>[] {UpdateDirectory.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("submit")) {
                        throw new eu.nordtal.season.messages.Refused(
                                eu.nordtal.season.database.update.UpdateRefusal.RUN_OPEN,
                                eu.nordtal.season.database.DatabaseMessages.MESSAGES
                                        .update()
                                        .runOpen(open.id(), open.kind(), open.status()));
                    }
                    if (method.getName().equals("hasRunSince")) {
                        return false;
                    }
                    throw new AssertionError("the clock asked the database: " + method.getName());
                });
    }

    /** A directory that refuses every call. */
    private static UpdateDirectory noDirectory() {
        return (UpdateDirectory) java.lang.reflect.Proxy.newProxyInstance(
                UpdateDirectory.class.getClassLoader(),
                new Class<?>[] {UpdateDirectory.class},
                (proxy, method, args) -> {
                    throw new AssertionError("the clock asked the database: " + method.getName());
                });
    }

    @Test
    void theUpdateClockAsksForAnUpdateAsTheClockRatherThanAsAPerson() {
        final List<Object[]> submitted = new java.util.ArrayList<>();
        final UpdateDirectory recording = recording(submitted);
        final NightlyClock clock = NightlyClock.from(
                        recording, NightlyClock.Job.UPDATE, "03:30", List.of("SUN"), Clock.system(BERLIN))
                .orElseThrow();
        final ZonedDateTime sunday = ZonedDateTime.of(2026, 9, 27, 3, 30, 0, 0, BERLIN);

        final Duration next = clock.fire(sunday, sunday);

        assertEquals(1, submitted.size());
        assertEquals(
                eu.nordtal.season.database.update.UpdateKind.UPDATE, submitted.get(0)[0]);
        assertEquals(eu.nordtal.season.common.id.Actor.STEWARD, submitted.get(0)[1], "the clock, not a person");
        assertEquals(Duration.ofDays(7), next, "Sunday only: the next one is a week away");
    }

    @Test
    void anEmptyUpdateAtIsNoUpdateClockAtAllWhichIsTheDefault() {
        assertTrue(
                NightlyClock.from(noDirectory(), NightlyClock.Job.UPDATE, "", List.of("MONDAY"), Clock.system(BERLIN))
                        .isEmpty());
    }

    @Test
    void aStartedClockAsksForTheBackupWhenItsTimeComesAndArmsForTheNextNight() {
        final List<Object[]> submitted = new java.util.ArrayList<>();
        final ManualScheduler scheduler = new ManualScheduler();
        final NightlyClock clock = NightlyClock.from(recording(submitted), "04:45", Clock.system(BERLIN))
                .orElseThrow();

        clock.start(scheduler);
        final Duration first = scheduler.pending().getFirst().delay();
        assertTrue(
                first.isPositive() && first.compareTo(Duration.ofDays(1).plusSeconds(1)) <= 0,
                "the first backup is at most a night away: " + first);

        scheduler.runPending();
        assertEquals(1, submitted.size(), "the backup is asked for once its time comes");
        assertEquals(
                eu.nordtal.season.database.update.UpdateKind.BACKUP, submitted.get(0)[0]);
        assertEquals(1, scheduler.pending().size(), "and the clock is armed again for the next night");

        clock.close();
        assertTrue(scheduler.pending().isEmpty(), "a closed clock asks for nothing more");
    }

    /** A directory that records every submit and answers with request 12. */
    private static UpdateDirectory recording(final List<Object[]> submitted) {
        return (UpdateDirectory) java.lang.reflect.Proxy.newProxyInstance(
                UpdateDirectory.class.getClassLoader(),
                new Class<?>[] {UpdateDirectory.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("submit")) {
                        submitted.add(args);
                        return new eu.nordtal.season.database.update.UpdateRequest(
                                12L,
                                (eu.nordtal.season.database.update.UpdateKind) args[0],
                                eu.nordtal.season.database.update.UpdateStatus.PENDING,
                                (eu.nordtal.season.common.id.Actor) args[1],
                                java.time.Instant.now(),
                                java.time.Instant.now(),
                                null,
                                List.of(),
                                null,
                                null,
                                null);
                    }
                    if (method.getName().equals("hasRunSince")) {
                        return true;
                    }
                    throw new AssertionError("the clock asked the database: " + method.getName());
                });
    }

    @Test
    void restartingWithinPatienceWithoutARunRecoversTheDeferredJob() {
        final List<Object[]> submitted = new java.util.ArrayList<>();
        final ManualScheduler scheduler = new ManualScheduler();
        final ZonedDateTime now = ZonedDateTime.of(2026, 9, 13, 5, 15, 0, 0, BERLIN);
        final Clock fixed = Clock.fixed(now.toInstant(), BERLIN);
        final UpdateDirectory dir = directoryWithHistory(submitted, false);
        final NightlyClock clock = NightlyClock.from(dir, "04:45", fixed).orElseThrow();

        clock.start(scheduler);
        assertEquals(Duration.ofSeconds(1), scheduler.pending().getFirst().delay());

        scheduler.runPending();
        assertEquals(1, submitted.size(), "missed backup within patience is recovered immediately");
        assertEquals(
                eu.nordtal.season.database.update.UpdateKind.BACKUP, submitted.get(0)[0]);
        clock.close();
    }

    @Test
    void restartingWithinPatienceAfterARunAlreadyStartedDoesNotDuplicateIt() {
        final List<Object[]> submitted = new java.util.ArrayList<>();
        final ManualScheduler scheduler = new ManualScheduler();
        final ZonedDateTime now = ZonedDateTime.of(2026, 9, 13, 5, 15, 0, 0, BERLIN);
        final Clock fixed = Clock.fixed(now.toInstant(), BERLIN);
        final UpdateDirectory dir = directoryWithHistory(submitted, true);
        final NightlyClock clock = NightlyClock.from(dir, "04:45", fixed).orElseThrow();

        clock.start(scheduler);
        assertTrue(
                scheduler.pending().getFirst().delay().compareTo(Duration.ofHours(23)) > 0,
                "already ran today: wait for tomorrow");
        clock.close();
    }

    @Test
    void restartingAfterPatienceExpiredWaitsForTheNextScheduledDay() {
        final List<Object[]> submitted = new java.util.ArrayList<>();
        final ManualScheduler scheduler = new ManualScheduler();
        final ZonedDateTime now = ZonedDateTime.of(2026, 9, 13, 7, 0, 0, 0, BERLIN);
        final Clock fixed = Clock.fixed(now.toInstant(), BERLIN);
        final UpdateDirectory dir = directoryWithHistory(submitted, false);
        final NightlyClock clock = NightlyClock.from(dir, "04:45", fixed).orElseThrow();

        clock.start(scheduler);
        assertTrue(
                scheduler.pending().getFirst().delay().compareTo(Duration.ofHours(21)) > 0,
                "outside patience window: wait for tomorrow");
        clock.close();
    }

    private static UpdateDirectory directoryWithHistory(final List<Object[]> submitted, final boolean alreadyRan) {
        return (UpdateDirectory) java.lang.reflect.Proxy.newProxyInstance(
                UpdateDirectory.class.getClassLoader(),
                new Class<?>[] {UpdateDirectory.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("hasRunSince")) {
                        return alreadyRan;
                    }
                    if (method.getName().equals("submit")) {
                        submitted.add(args);
                        return new eu.nordtal.season.database.update.UpdateRequest(
                                12L,
                                (eu.nordtal.season.database.update.UpdateKind) args[0],
                                eu.nordtal.season.database.update.UpdateStatus.PENDING,
                                (eu.nordtal.season.common.id.Actor) args[1],
                                java.time.Instant.now(),
                                java.time.Instant.now(),
                                null,
                                List.of(),
                                null,
                                null,
                                null);
                    }
                    throw new AssertionError("the clock asked the database: " + method.getName());
                });
    }
}
