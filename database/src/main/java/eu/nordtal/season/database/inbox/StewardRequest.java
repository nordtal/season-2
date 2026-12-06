package eu.nordtal.season.database.inbox;

import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.database.notify.Channel;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A run that steward is asked for. Each record is one kind; the services it is for are rows of {@code run_service}.
 */
public sealed interface StewardRequest {

    /** The run inbox table. The proxy and the bot's feed follow its rows on the same channel. */
    InboxTable<StewardRequest> TABLE = InboxTable.of("steward_inbox", Channel.UPDATE, StewardRequest.class)
            .withRows(
                    Update.class, Restore.class, RemovePlugin.class, SwitchMode.class, LiveSwap.class, Rollback.class);

    /**
     * Installs what is new and restarts what needs it.
     *
     * @param replacesLocal whether the asker confirmed that builds made on the host and in no release are replaced
     */
    record Update(boolean replacesLocal) implements StewardRequest {

        /** Creates an update that stops before it replaces a local build. */
        public Update() {
            this(false);
        }
    }

    /** Restarts everything and installs nothing. */
    record Restart() implements StewardRequest {}

    /** Backs up the volumes. */
    record Backup() implements StewardRequest {}

    /** Stops the services and keeps them down. */
    record Down() implements StewardRequest {}

    /** Releases the holds on the services, or on every service. */
    record Start() implements StewardRequest {}

    /**
     * Restores one archive: a volume archive into its volume, or a database dump into the database.
     * It names no services, as the archive says which services it stops.
     *
     * @param archive the file name of the archive in the backup directory, which the asker types back to confirm
     */
    record Restore(String archive, @Nullable Boolean backupFirst) implements StewardRequest {

        public Restore(final String archive) {
            this(archive, null);
        }

        public boolean savesFirst() {
            return !Boolean.FALSE.equals(backupFirst);
        }

        public Restore {
            if (archive == null || archive.isBlank() || archive.contains("/")) {
                throw new IllegalArgumentException("a restore names one archive file, not " + archive);
            }
        }
    }

    /** Recreates the containers of the services from the images on this host. */
    record Recreate() implements StewardRequest {}

    /** Pulls the images of the services and recreates their containers. */
    record Deploy() implements StewardRequest {}

    /**
     * Removes an added plugin, its jar and its data folder, from one stopped server, the one service it names.
     *
     * @param artifact the artefact id of the plugin, as the list of added plugins names it
     */
    record RemovePlugin(String artifact) implements StewardRequest {

        public RemovePlugin {
            if (artifact == null || artifact.isBlank() || artifact.contains("/") || artifact.length() > 100) {
                throw new IllegalArgumentException("a plugin is named by its artefact id, not " + artifact);
            }
        }
    }

    /**
     * Switches the active game mode, with everyone in the waiting room until the other server runs.
     * It names no services, as the two modes' servers are the scope.
     *
     * @param target the mode to switch to
     * @param reason why, as the asker gave it, or null
     */
    record SwitchMode(SeasonMode target, @Nullable String reason) implements StewardRequest {

        public SwitchMode {
            if (target == null) {
                throw new IllegalArgumentException("a mode switch names the mode it switches to");
            }
            if (reason != null && reason.isBlank()) {
                reason = null;
            }
        }
    }

    /**
     * Sends an exact main resource pack publication to eligible players on the SMP, with no service stopped.
     *
     * @param source whether an admin, a post-update rollout, or a legacy row asked for the swap
     * @param targetPublicationId the approved main pack publication id, or null for legacy runs
     * @param targetSha1 the approved main pack SHA-1, or null for legacy runs
     * @param sourceRunId the update run that triggered a post-update swap, or null
     */
    record LiveSwap(
            Source source,
            @Nullable Long targetPublicationId,
            @Nullable String targetSha1,
            @Nullable Long sourceRunId) implements StewardRequest {

        /** Who requested a live resource pack swap. */
        public enum Source {
            MANUAL,
            POST_UPDATE,
            LEGACY
        }

        public LiveSwap {
            Objects.requireNonNull(source, "source");
            if (targetSha1 != null && !targetSha1.matches("[0-9a-f]{40}")) {
                throw new IllegalArgumentException("a pack's SHA-1 is 40 lower-case hex characters, not " + targetSha1);
            }
        }

        /** Creates an unbound legacy live swap request. */
        public LiveSwap() {
            this(Source.LEGACY, null, null, null);
        }

        /** Creates a manual live swap bound to one exact main publication and SHA-1. */
        public static LiveSwap manual(final long publicationId, final String sha1) {
            return new LiveSwap(Source.MANUAL, publicationId, Objects.requireNonNull(sha1, "sha1"), null);
        }

        /** Creates a post-update live swap bound to the triggering update run and optional target publication. */
        public static LiveSwap postUpdate(
                final @Nullable Long publicationId, final @Nullable String sha1, final long sourceRunId) {
            return new LiveSwap(Source.POST_UPDATE, publicationId, sha1, sourceRunId);
        }
    }

    /** Restores the published jars replaced by a failed update on the named service. */
    record Rollback(long sourceRun) implements StewardRequest {}

    /** Records what steward-agent installed on its start because nothing of it existed. It is written when done. */
    record Install() implements StewardRequest {}
}
