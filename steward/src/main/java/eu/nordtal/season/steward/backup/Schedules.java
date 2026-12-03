package eu.nordtal.season.steward.backup;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.settings.network.BackupSpec;
import eu.nordtal.season.steward.config.StewardSpec;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds the nightly backup clock and the update clock, which {@link #arm()} rebuilds from {@code network/backup}
 * and {@code steward/steward}.
 */
public final class Schedules implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Schedules.class);

    private final UpdateDirectory directory;
    private final Supplier<BackupSpec> backupConfig;
    private final Supplier<StewardSpec> config;
    private final Clock clock;
    private final Supplier<ZoneId> zone;
    private final Scheduler scheduler;
    private @Nullable NightlyClock backup;
    private @Nullable NightlyClock update;

    public Schedules(
            final UpdateDirectory directory,
            final BackupSpec backupConfig,
            final StewardSpec config,
            final Clock wall,
            final Scheduler scheduler) {
        this(directory, () -> backupConfig, () -> config, wall, wall::getZone, scheduler);
    }

    public Schedules(
            final UpdateDirectory directory,
            final Supplier<BackupSpec> backupConfig,
            final Supplier<StewardSpec> config,
            final Clock clock,
            final Supplier<ZoneId> zone,
            final Scheduler scheduler) {
        this.directory = directory;
        this.backupConfig = backupConfig;
        this.config = config;
        this.clock = clock;
        this.zone = zone;
        this.scheduler = scheduler;
        this.backup = null;
        this.update = null;
    }

    /** Starts both clocks when Steward starts, running a night that the restart left without its run. */
    public synchronized void boot() {
        arm(true);
    }

    /** Closes both clocks and starts them from the current config and time zone, as a changed setting asks. */
    public synchronized void arm() {
        arm(false);
    }

    private void arm(final boolean recover) {
        final BackupSpec currentBackup = backupConfig.get();
        final StewardSpec current = config.get();
        final Clock wall = clock.withZone(zone.get());
        backup = rearm(
                backup,
                NightlyClock.from(directory, NightlyClock.Job.BACKUP, currentBackup.at(), currentBackup.days(), wall),
                recover);
        if (backup == null) {
            log.info("backup schedule empty: key=at");
        }
        update = rearm(
                update,
                NightlyClock.from(
                        directory,
                        NightlyClock.Job.UPDATE,
                        current.update().at(),
                        current.update().days(),
                        wall),
                recover);
        if (update == null) {
            log.info("update schedule empty: key=update.at");
        }
    }

    /** Returns whether each clock is running. */
    synchronized boolean[] running() {
        return new boolean[] {backup != null, update != null};
    }

    private @Nullable NightlyClock rearm(
            final @Nullable NightlyClock existing, final Optional<NightlyClock> candidate, final boolean recover) {
        if (candidate.isEmpty()) {
            if (existing != null) {
                existing.close();
            }
            return null;
        }
        final NightlyClock next = candidate.get();
        if (!recover && existing != null && existing.sameSchedule(next)) {
            return existing;
        }
        final boolean carried = !recover && existing != null && next.carryRetry(scheduler, existing);
        if (existing != null) {
            existing.close();
        }
        if (!carried) {
            next.start(scheduler, recover);
        }
        return next;
    }

    @Override
    public synchronized void close() {
        if (backup != null) {
            backup.close();
            backup = null;
        }
        if (update != null) {
            update.close();
            update = null;
        }
    }
}
