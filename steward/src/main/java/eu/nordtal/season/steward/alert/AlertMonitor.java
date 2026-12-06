package eu.nordtal.season.steward.alert;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Measures the stack, keeps the current alerts for the pages and raises an alert when a type changes.
 * The first reading is compared with what the journal holds open, so a restart neither drops a raise nor repeats one.
 * A failed run is raised once.
 */
public final class AlertMonitor {

    /** The age limit of a failed run that {@link #runs} still raises. */
    static final Duration RUN_WINDOW = Duration.ofMinutes(15);

    private static final Logger log = LoggerFactory.getLogger(AlertMonitor.class);

    private final Supplier<StackReading> reading;
    private final Supplier<Thresholds> thresholds;
    private final AlertBook book;
    private final UpdateDirectory runs;
    private final Clock clock;

    private volatile Snapshot snapshot = new Snapshot(null, null, List.of());

    /** Is null until the first reading has been compared with the journal. Only the polling thread uses it. */
    private @Nullable Map<AlertType, Alert> last;

    public AlertMonitor(
            final Supplier<StackReading> reading,
            final Supplier<Thresholds> thresholds,
            final AlertBook book,
            final UpdateDirectory runs,
            final Clock clock) {
        this.reading = Objects.requireNonNull(reading, "reading");
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
        this.book = Objects.requireNonNull(book, "book");
        this.runs = Objects.requireNonNull(runs, "runs");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public record Snapshot(
            @Nullable Instant checkedAt, @Nullable String unreadable, List<Alert> alerts) {

        public Snapshot {
            alerts = List.copyOf(alerts);
        }

        /** Returns DOWN if any alert is DOWN, OK when there are no alerts and the last reading succeeded, else WARN. */
        public Alert.Level level() {
            if (alerts.stream().anyMatch(alert -> alert.level() == Alert.Level.DOWN)) {
                return Alert.Level.DOWN;
            }
            return alerts.isEmpty() && (unreadable == null && checkedAt != null) ? Alert.Level.OK : Alert.Level.WARN;
        }
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    /** Raises every type that changed since the last reading. Never throws. */
    public void poll() {
        final StackReading sample;
        final List<Alert> now;
        try {
            sample = reading.get();
            now = StackAlerts.of(sample, thresholds.get(), clock.instant());
        } catch (final RuntimeException unreadable) {
            final Snapshot before = snapshot;
            snapshot = new Snapshot(before.checkedAt(), String.valueOf(unreadable.getMessage()), before.alerts());
            log.warn("stack unreadable for alerts: cause={}", unreadable.getMessage());
            return;
        }
        final boolean backupsUnavailable = sample.archives() == null;
        final Map<AlertType, Alert> previous = last != null ? last : journaled();
        final List<Alert> effective = new ArrayList<>(now);
        if (backupsUnavailable) {
            final Alert openBackup = previous != null
                    ? previous.get(AlertType.BACKUP)
                    : byType(snapshot.alerts()).get(AlertType.BACKUP);
            if (openBackup != null) {
                effective.add(openBackup);
            }
        }
        snapshot = new Snapshot(clock.instant(), null, List.copyOf(effective));
        if (previous == null) {
            return;
        }
        final Map<AlertType, Alert> current = byType(effective);
        last = current;
        for (final AlertType type : AlertType.values()) {
            if (backupsUnavailable && type == AlertType.BACKUP) {
                continue;
            }
            final Alert before = previous.get(type);
            final Alert after = current.get(type);
            if (!sameFact(before, after)) {
                raise(after != null ? after : cleared(Objects.requireNonNull(before)));
            }
        }
    }

    /** Returns what the journal holds open per measured type, null when it cannot be read this round. */
    private @Nullable Map<AlertType, Alert> journaled() {
        try {
            return book.open();
        } catch (final RuntimeException failure) {
            log.warn("open alerts unreadable, baseline deferred", failure);
            return null;
        }
    }

    /** Raises each failed run of the last {@link #RUN_WINDOW} once. Never throws. */
    public void runs() {
        final List<UpdateRequest> finished;
        try {
            finished = runs.finishedWithin(RUN_WINDOW);
        } catch (final RuntimeException failure) {
            log.warn("finished runs unreadable for alerts", failure);
            return;
        }
        for (final UpdateRequest run : finished) {
            if (run.status() != UpdateStatus.FAILED) {
                continue;
            }
            final Alert alert = runFailed(run);
            try {
                if (book.raiseOnce(alert, Actor.STEWARD)) {
                    log.info("failed run raised as alert: run={}", run.id());
                }
            } catch (final RuntimeException failure) {
                log.warn("failed run not raised as alert: run={}", run.id(), failure);
            }
        }
    }

    /** Returns the alert of a failed run, whose steps the alert book reads from the run. */
    static Alert runFailed(final UpdateRequest run) {
        return new Alert(
                JournalAction.RUN_FAILED,
                Alert.Level.DOWN,
                new JournalDetail.RunFailed(run.id(), run.kind(), List.of()));
    }

    private void raise(final Alert alert) {
        try {
            book.raise(alert, Actor.STEWARD);
            log.info(
                    "alert level changed: type={} level={} subject=\"{}\"",
                    alert.type().key(),
                    alert.level().key(),
                    alert.subject());
        } catch (final RuntimeException failure) {
            log.warn("alert not raised: type={} subject=\"{}\"", alert.type().key(), alert.subject(), failure);
        }
    }

    /** Merges the alerts of a type into the worst one, naming every subject. */
    static Map<AlertType, Alert> byType(final List<Alert> alerts) {
        final Map<AlertType, List<Alert>> grouped = new EnumMap<>(AlertType.class);
        for (final Alert alert : alerts) {
            grouped.computeIfAbsent(alert.type(), ignored -> new ArrayList<>()).add(alert);
        }
        final Map<AlertType, Alert> merged = new EnumMap<>(AlertType.class);
        grouped.forEach((type, all) -> merged.put(type, merge(all)));
        return merged;
    }

    private static Alert merge(final List<Alert> all) {
        final Alert worst = all.stream()
                .filter(alert -> alert.level() == Alert.Level.DOWN)
                .findFirst()
                .orElse(all.getFirst());
        if (all.size() == 1) {
            return worst;
        }
        return new Alert(
                worst.action(),
                worst.level(),
                all.stream().flatMap(alert -> alert.measured().stream()).toList());
    }

    /** Compares level and subject, not the title. */
    private static boolean sameFact(final @Nullable Alert before, final @Nullable Alert after) {
        if (before == null || after == null) {
            return before == null && after == null;
        }
        return before.level() == after.level() && before.subject().equals(after.subject());
    }

    private static Alert cleared(final Alert was) {
        return new Alert(was.action(), Alert.Level.OK, List.of());
    }
}
