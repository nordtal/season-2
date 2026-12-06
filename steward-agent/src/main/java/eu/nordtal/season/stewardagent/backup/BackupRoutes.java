package eu.nordtal.season.stewardagent.backup;

import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The backups on this host as Steward reads them: the archive list and one archive's bytes. */
public final class BackupRoutes {

    private static final Logger log = LoggerFactory.getLogger(BackupRoutes.class);

    private final Path backups;
    private final Supplier<Collection<String>> volumes;
    private final ArchiveFiles.MountCheck mountCheck;

    public BackupRoutes(final Path backups, final Supplier<Collection<String>> volumes) {
        this(backups, volumes, ArchiveFiles.MountCheck.defaultCheck());
    }

    BackupRoutes(
            final Path backups, final Supplier<Collection<String>> volumes, final ArchiveFiles.MountCheck mountCheck) {
        this.backups = Objects.requireNonNull(backups, "backups");
        this.volumes = Objects.requireNonNull(volumes, "volumes");
        this.mountCheck = Objects.requireNonNull(mountCheck, "mountCheck");
    }

    public void register(final JavalinConfig config) {
        config.routes.get(AgentWire.BACKUPS, this::list);
        config.routes.get(AgentWire.BACKUP_SUMMARY, this::summary);
        // The archives have hundreds of megabytes.
        config.routes.get(AgentWire.BACKUP, ctx -> ArchiveFiles.download(ctx, backups, ctx.pathParam("name")));
    }

    private void list(final Context ctx) {
        try {
            ctx.json(ArchiveFiles.list(backups, inBackup(), mountCheck));
        } catch (final BackupStorageUnavailableException unavailable) {
            ctx.status(503).json(new AgentWire.Refusal(unavailable.reason(), AgentWire.SERVICE));
        }
    }

    private void summary(final Context ctx) {
        try {
            ctx.json(ArchiveFiles.summary(backups, inBackup(), mountCheck));
        } catch (final BackupStorageUnavailableException unavailable) {
            ctx.status(503).json(new AgentWire.Refusal(unavailable.reason(), AgentWire.SERVICE));
        }
    }

    /**
     * While compose.yml cannot be read, every volume counts as in the backup set, so none is marked.
     */
    private java.util.function.Predicate<String> inBackup() {
        try {
            final Collection<String> set = volumes.get();
            return set::contains;
        } catch (final RuntimeException unreadable) {
            log.warn("backup set unreadable, exclusion marks not written", unreadable);
            return volume -> true;
        }
    }
}
