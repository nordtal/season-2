package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.internalapi.agent.Retention;
import eu.nordtal.season.internalapi.agent.SnapshotResult;
import eu.nordtal.season.settings.network.BackupSpec;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.run.Snapshots;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.function.Supplier;

/**
 * Saves the volumes as tar archives from their mounts and dumps the database inside its own container.
 *
 * It reads the database service and the patience from the {@code network/backup} group at every call.
 */
public final class LocalSnapshots implements Snapshots {

    /** A tar of a world cannot finish in less, so a shorter patience is refused. */
    private static final Duration LEAST_PATIENCE = Duration.ofMinutes(1);

    private final TarSnapshots tars;
    private final DatabaseDump dump;
    private final Supplier<BackupSpec> config;
    private final Runnable afterDatabaseRestore;
    private final OffsiteCopy offsite;
    private final boolean offsiteEnabled;

    /**
     * Saves into {@code backups}, which the database's container mounts at the same path.
     *
     * @param sourcesRoot the mounted volumes, one directory per volume name
     * @param afterDatabaseRestore what a replaced database needs before use: fresh connections and the schema
     * @param offsite where the newest archives are copied off this host, asked at every copy
     */
    public LocalSnapshots(
            final Docker docker,
            final String project,
            final Path sourcesRoot,
            final Path backups,
            final Clock clock,
            final Supplier<BackupSpec> config,
            final Runnable afterDatabaseRestore,
            final OffsiteCopy.Destination offsite) {
        this.tars = new TarSnapshots(sourcesRoot, backups, clock);
        this.offsite = new OffsiteCopy(backups, offsite, clock);
        this.offsiteEnabled = !OffsiteCopy.Destination.NONE.equals(offsite);
        OffsiteCopy.cleanStaleStaging(backups);
        this.dump = new DatabaseDump(docker, project, backups.toString(), clock);
        this.config = config;
        this.afterDatabaseRestore = afterDatabaseRestore;
    }

    @Override
    public SnapshotResult saveDatabase() {
        final String service = config.get().databaseService();
        if (service.isBlank()) {
            return SnapshotResult.failed(
                    DATABASE,
                    Duration.ZERO,
                    "database-service is empty, so no database dump was taken. Nothing is wrong with the"
                            + " database; nothing was saved of it either.");
        }
        return dump.save(service, DatabaseRole.BACKUP.roleName(), patience());
    }

    @Override
    public SnapshotResult save(final String volume) {
        return tars.save(volume, patience());
    }

    @Override
    public boolean markUnverified(final String archive, final Unverified mark) {
        return tars.markUnverified(archive, mark);
    }

    @Override
    public Pruned prune(final Retention policy, final Collection<String> inBackup) {
        return tars.prune(policy, inBackup, config.get().budgetPercent());
    }

    @Override
    public Room room(final Collection<String> volumes) {
        return tars.room(volumes, config.get().keepFreePercent(), offsiteEnabled);
    }

    @Override
    public java.util.Optional<String> seriesOf(final String archive) {
        return tars.seriesOf(archive);
    }

    @Override
    public java.util.Optional<SnapshotResult> copyOffsite(final Retention policy) {
        return offsite.copy(policy);
    }

    @Override
    public Restored restore(final String archive) {
        return tars.restore(archive, patience());
    }

    @Override
    public SnapshotResult restoreDatabase(final String dump) {
        final SnapshotResult restored = this.dump.restore(config.get().databaseService(), dump, patience());
        if (!restored.ok()) {
            return restored;
        }
        try {
            afterDatabaseRestore.run();
            return restored;
        } catch (final RuntimeException failure) {
            return SnapshotResult.failed(
                    DATABASE,
                    restored.took(),
                    "the dump was restored, and bringing its schema up to this release failed: "
                            + failure.getMessage());
        }
    }

    private Duration patience() {
        final Duration patience = Duration.ofMinutes(config.get().patienceMinutes());
        return patience.compareTo(LEAST_PATIENCE) < 0 ? LEAST_PATIENCE : patience;
    }
}
