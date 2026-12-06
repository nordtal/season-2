package eu.nordtal.season.database.game;

import java.util.Objects;
import org.jdbi.v3.core.Handle;

/**
 * Shared PostgreSQL transaction advisory lock for the SMP milestone track.
 * Always acquire setting group locks in sorted order before acquiring this lock.
 */
public final class TrackLock {

    private static final String LOCK_KEY = "smp_track";
    private static final int LOCK_SLOT = 1;

    private TrackLock() {}

    /** Acquires the per-track transaction lock on {@code handle} until the current transaction ends. */
    public static void acquire(final Handle handle) {
        Objects.requireNonNull(handle, "handle");
        handle.execute("SELECT pg_advisory_xact_lock(hashtext(?), ?)", LOCK_KEY, LOCK_SLOT);
    }

    /** Acquires the setting-group lock for {@code service}/{@code name} until the current transaction ends. */
    public static void acquireSettingGroup(final Handle handle, final String service, final String name) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(name, "name");
        handle.execute("SELECT pg_advisory_xact_lock(hashtext('setting_override'), hashtext(?))", service + "/" + name);
    }
}
