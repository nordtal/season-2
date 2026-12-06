package eu.nordtal.season.database.pack;

import com.google.gson.reflect.TypeToken;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.AttemptState;
import eu.nordtal.season.database.pack.PackBuildStore.LaneLease;
import eu.nordtal.season.database.pack.PackBuildStore.OwnerKind;
import eu.nordtal.season.database.pack.PackBuildStore.PackBuild;
import eu.nordtal.season.database.pack.PackBuildStore.State;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/** SQL fragments and row mappers shared by {@link JdbiPackBuildStore}. */
final class PackBuildRows {

    private static final TypeToken<Map<String, String>> LABEL = new TypeToken<>() {};

    static final String BUILD_COLUMNS = """
            SELECT id, state, started, finished, prizes::text AS prizes, label::text AS label, npcs::text AS npcs,
                   artworks::text AS artworks, sha1, size_bytes, duration_ms, error, attempt_id, builder_image,
                   input_snapshot
            FROM pack_build""";

    static final String ATTEMPT_COLUMNS = """
            SELECT id, state, owner_token, owner_kind, fencing_epoch, input_snapshot, build_id, publication_id,
                   published_sha1, retry_of, started_at, finished_at, error
            FROM pack_build_attempt""";

    static final String LANE_COLUMNS = """
            SELECT owner_token, owner_kind, run_id, fencing_epoch, claimed_at, expires_at,
                   input_error, input_error_at, input_error_snapshot
            FROM pack_build_lane""";

    private PackBuildRows() {}

    static Optional<LaneLease> readLaneForUpdate(final Handle handle) {
        return handle.createQuery(LANE_COLUMNS + " WHERE one = true FOR UPDATE")
                .map((rows, ctx) -> laneOf(rows))
                .findOne();
    }

    static Optional<LaneLease> verifyOwner(final Handle handle, final UUID ownerToken, final long fencingEpoch) {
        return readLaneForUpdate(handle)
                .filter(lease -> lease.ownerToken().equals(ownerToken) && lease.fencingEpoch() == fencingEpoch);
    }

    static Optional<Attempt> readAttempt(final Handle handle, final long id) {
        return handle.createQuery(ATTEMPT_COLUMNS + " WHERE id = :id")
                .bind("id", id)
                .map((rows, ctx) -> attemptOf(rows))
                .findOne();
    }

    static void announce(final Handle handle) {
        handle.createQuery("SELECT pg_notify(:channel, '') IS NULL")
                .bind("channel", Channel.PACK.sqlName())
                .mapTo(Boolean.class)
                .one();
    }

    static void notifyBuild(final Handle handle, final String payload) {
        handle.createQuery("SELECT pg_notify(:channel, :payload) IS NULL")
                .bind("channel", Channel.PACK_BUILD.sqlName())
                .bind("payload", payload)
                .mapTo(Boolean.class)
                .one();
    }

    static boolean markSupersededWithin(final Handle handle, final long attemptId, final Instant finishedAt) {
        return handle.createUpdate("""
                        UPDATE pack_build_attempt
                        SET state = 'SUPERSEDED', finished_at = :finishedAt
                        WHERE id = :id AND state = 'BUILDING'""")
                        .bind("id", attemptId)
                        .bind("finishedAt", at(finishedAt))
                        .execute()
                > 0;
    }

    static long insertBuildingAttempt(
            final Handle handle, final LaneLease lease, final String snapshot, final Instant startedAt) {
        return handle.createUpdate("""
                        INSERT INTO pack_build_attempt
                            (state, owner_token, owner_kind, fencing_epoch, input_snapshot, started_at)
                        VALUES ('BUILDING', :token, :kind, :epoch, :snapshot, :startedAt)""")
                .bind("token", lease.ownerToken())
                .bind("kind", lease.ownerKind().name())
                .bind("epoch", lease.fencingEpoch())
                .bind("snapshot", snapshot)
                .bind("startedAt", at(startedAt))
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one();
    }

    static PackBuild buildOf(final ResultSet rows) throws SQLException {
        final OffsetDateTime finished = rows.getObject("finished", OffsetDateTime.class);
        final long duration = rows.getLong("duration_ms");
        final boolean timed = !rows.wasNull();
        final long size = rows.getLong("size_bytes");
        final boolean sized = !rows.wasNull();
        final long attempt = rows.getLong("attempt_id");
        final Long attemptId = rows.wasNull() ? null : attempt;
        return new PackBuild(
                rows.getLong("id"),
                State.valueOf(rows.getString("state")),
                rows.getObject("started", OffsetDateTime.class).toInstant(),
                finished == null ? null : finished.toInstant(),
                rows.getString("prizes"),
                Json.decode(rows.getString("label"), LABEL),
                rows.getString("npcs"),
                rows.getString("artworks"),
                rows.getString("sha1"),
                sized ? size : null,
                timed ? Duration.ofMillis(duration) : null,
                rows.getString("error"),
                attemptId,
                rows.getString("builder_image"),
                rows.getString("input_snapshot"));
    }

    static LaneLease laneOf(final ResultSet rows) throws SQLException {
        final long run = rows.getLong("run_id");
        final Long runId = rows.wasNull() ? null : run;
        final OffsetDateTime errorAt = rows.getObject("input_error_at", OffsetDateTime.class);
        return new LaneLease(
                rows.getObject("owner_token", UUID.class),
                OwnerKind.valueOf(rows.getString("owner_kind")),
                runId,
                rows.getLong("fencing_epoch"),
                rows.getObject("claimed_at", OffsetDateTime.class).toInstant(),
                rows.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rows.getString("input_error"),
                errorAt == null ? null : errorAt.toInstant(),
                rows.getString("input_error_snapshot"));
    }

    static Attempt attemptOf(final ResultSet rows) throws SQLException {
        final String ownerKind = rows.getString("owner_kind");
        final long epoch = rows.getLong("fencing_epoch");
        final Long fencingEpoch = rows.wasNull() ? null : epoch;
        final long build = rows.getLong("build_id");
        final Long buildId = rows.wasNull() ? null : build;
        final long pub = rows.getLong("publication_id");
        final Long pubId = rows.wasNull() ? null : pub;
        final long retry = rows.getLong("retry_of");
        final Long retryOf = rows.wasNull() ? null : retry;
        final OffsetDateTime finished = rows.getObject("finished_at", OffsetDateTime.class);
        final String sha1 = rows.getString("published_sha1");
        return new Attempt(
                rows.getLong("id"),
                AttemptState.valueOf(rows.getString("state")),
                rows.getObject("owner_token", UUID.class),
                ownerKind == null ? null : OwnerKind.valueOf(ownerKind),
                fencingEpoch,
                rows.getString("input_snapshot"),
                buildId,
                pubId,
                sha1 == null ? null : sha1.trim(),
                retryOf,
                rows.getObject("started_at", OffsetDateTime.class).toInstant(),
                finished == null ? null : finished.toInstant(),
                rows.getString("error"));
    }

    static OffsetDateTime at(final Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    static @Nullable OffsetDateTime atNullable(final @Nullable Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
