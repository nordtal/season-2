package eu.nordtal.season.database.setting;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.notify.Channel;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiRestartMarkStore implements RestartMarkStore {

    private static final String COLUMNS =
            "service, source_kind, source_key, container_started_at, marked_at, actor_kind, actor_id";
    private static final String ORDER = "ORDER BY marked_at ASC, source_kind ASC, source_key ASC";

    private final Jdbi jdbi;

    JdbiRestartMarkStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public void mark(
            final String service,
            final SourceKind kind,
            final String key,
            final @Nullable Instant containerStartedAt,
            final Actor actor) {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(actor, "actor");
        final @Nullable OffsetDateTime startedAt = toUtc(RestartMarkStore.toMicros(containerStartedAt));
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            INSERT INTO service_restart_mark
                                (service, source_kind, source_key, container_started_at, marked_at, actor_kind, actor_id)
                            VALUES (:service, :kind, :key, :containerStartedAt, now(), :actorKind, :actorId)
                            ON CONFLICT (service, source_kind, source_key) DO UPDATE
                                SET container_started_at = excluded.container_started_at,
                                    marked_at = now(),
                                    actor_kind = excluded.actor_kind,
                                    actor_id = excluded.actor_id""")
                    .bind("service", service)
                    .bind("kind", kind.name())
                    .bind("key", key)
                    .bind("containerStartedAt", startedAt)
                    .bind("actorKind", actor.kind().name())
                    .bind("actorId", actor.id())
                    .execute();
            signal(handle, service);
        });
    }

    @Override
    public List<RestartMark> listAll() {
        return jdbi.withHandle(handle -> handle.createQuery("SELECT " + COLUMNS + " FROM service_restart_mark " + ORDER)
                .map((rows, context) -> markOf(rows))
                .list());
    }

    @Override
    public List<RestartMark> listFor(final String service) {
        Objects.requireNonNull(service, "service");
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT " + COLUMNS + " FROM service_restart_mark WHERE service = :service " + ORDER)
                .bind("service", service)
                .map((rows, context) -> markOf(rows))
                .list());
    }

    @Override
    public int clearApplied(final String service, final @Nullable Instant currentStartedAt) {
        Objects.requireNonNull(service, "service");
        final @Nullable OffsetDateTime current = toUtc(RestartMarkStore.toMicros(currentStartedAt));
        if (current == null) {
            return 0;
        }
        return jdbi.inTransaction(handle -> handle.createUpdate("""
                        DELETE FROM service_restart_mark
                        WHERE service = :service
                          AND ((container_started_at IS NOT NULL AND container_started_at <> :current)
                               OR (container_started_at IS NULL AND marked_at <= :current))""")
                .bind("service", service)
                .bind("current", current)
                .execute());
    }

    @Override
    public int clearService(final String service) {
        Objects.requireNonNull(service, "service");
        return jdbi.inTransaction(handle -> {
            final int deleted = handle.createUpdate("DELETE FROM service_restart_mark WHERE service = :service")
                    .bind("service", service)
                    .execute();
            if (deleted > 0) {
                signal(handle, service);
            }
            return deleted;
        });
    }

    private static void signal(final Handle handle, final String service) {
        handle.createQuery("SELECT pg_notify(:channel, :service) IS NULL")
                .bind("channel", Channel.SETTINGS.sqlName())
                .bind("service", service)
                .mapTo(Boolean.class)
                .one();
    }

    private static @Nullable OffsetDateTime toUtc(final @Nullable Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static RestartMark markOf(final ResultSet rows) throws SQLException {
        final @Nullable Timestamp containerStarted = rows.getTimestamp("container_started_at");
        final Actor actor = Actor.of(rows.getString("actor_kind"), rows.getString("actor_id"));
        return new RestartMark(
                rows.getString("service"),
                SourceKind.valueOf(rows.getString("source_kind")),
                rows.getString("source_key"),
                containerStarted == null ? null : containerStarted.toInstant(),
                rows.getTimestamp("marked_at").toInstant(),
                actor);
    }
}
