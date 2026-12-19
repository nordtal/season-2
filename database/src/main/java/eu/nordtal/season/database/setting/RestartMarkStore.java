package eu.nordtal.season.database.setting;

import eu.nordtal.season.common.id.Actor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/** Stores saved non-live setting groups and plugin files waiting for a container restart. */
public interface RestartMarkStore {

    /** What kind of saved change requires a container restart. */
    enum SourceKind {
        SETTING,
        PLUGIN_FILE
    }

    /**
     * One pending restart mark for a container.
     *
     * @param service container service name
     * @param kind whether a setting group or a plugin file caused the mark
     * @param key {@code service/name} for a setting group or {@code plugin/path} for a plugin file
     * @param containerStartedAt Docker start timestamp when saved, or {@code null} if the container was stopped
     * @param markedAt when the change was marked
     * @param actor who saved the change
     */
    record RestartMark(
            String service,
            SourceKind kind,
            String key,
            @Nullable Instant containerStartedAt,
            Instant markedAt,
            Actor actor) {

        public RestartMark {
            Objects.requireNonNull(service, "service");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(markedAt, "markedAt");
            Objects.requireNonNull(actor, "actor");
        }
    }

    /** Returns a store backed by {@code dataSource}. */
    static RestartMarkStore using(final DataSource dataSource) {
        return new JdbiRestartMarkStore(dataSource);
    }

    /** Returns a no-op store that records nothing and lists no marks. */
    static RestartMarkStore noop() {
        return new RestartMarkStore() {
            @Override
            public void mark(
                    final String service,
                    final SourceKind kind,
                    final String key,
                    final @Nullable Instant containerStartedAt,
                    final Actor actor) {}

            @Override
            public List<RestartMark> listAll() {
                return List.of();
            }

            @Override
            public List<RestartMark> listFor(final String service) {
                return List.of();
            }

            @Override
            public int clearApplied(final String service, final @Nullable Instant currentStartedAt) {
                return 0;
            }

            @Override
            public int clearService(final String service) {
                return 0;
            }
        };
    }

    /** Records or refreshes one restart mark and notifies {@code nordtal_settings}. */
    void mark(String service, SourceKind kind, String key, @Nullable Instant containerStartedAt, Actor actor);

    /** Returns every restart mark ordered by {@code marked_at}, {@code source_kind} and {@code source_key}. */
    List<RestartMark> listAll();

    /** Returns every restart mark of {@code service} ordered by time, kind and key. */
    List<RestartMark> listFor(String service);

    /** Deletes marks of {@code service} applied by {@code currentStartedAt} and returns the count. */
    int clearApplied(String service, @Nullable Instant currentStartedAt);

    /** Deletes every mark of {@code service} and returns how many were removed. */
    int clearService(String service);

    /**
     * Returns whether {@code mark} still awaits a restart for a container started at {@code currentStartedAt}.
     * Truncates instants to microseconds to match PostgreSQL {@code timestamptz} precision.
     */
    static boolean isActive(final RestartMark mark, final @Nullable Instant currentStartedAt) {
        final @Nullable Instant current = toMicros(currentStartedAt);
        if (current == null) {
            return true;
        }
        final @Nullable Instant recorded = toMicros(mark.containerStartedAt());
        if (recorded != null) {
            return current.equals(recorded);
        }
        return current.isBefore(Objects.requireNonNull(toMicros(mark.markedAt())));
    }

    /** Truncates {@code value} to microseconds to match PostgreSQL {@code timestamptz} precision. */
    static @Nullable Instant toMicros(final @Nullable Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }
}
