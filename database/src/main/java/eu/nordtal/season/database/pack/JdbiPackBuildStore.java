package eu.nordtal.season.database.pack;

import static eu.nordtal.season.database.pack.PackBuildRows.ATTEMPT_COLUMNS;
import static eu.nordtal.season.database.pack.PackBuildRows.BUILD_COLUMNS;
import static eu.nordtal.season.database.pack.PackBuildRows.LANE_COLUMNS;
import static eu.nordtal.season.database.pack.PackBuildRows.announce;
import static eu.nordtal.season.database.pack.PackBuildRows.at;
import static eu.nordtal.season.database.pack.PackBuildRows.attemptOf;
import static eu.nordtal.season.database.pack.PackBuildRows.buildOf;
import static eu.nordtal.season.database.pack.PackBuildRows.insertBuildingAttempt;
import static eu.nordtal.season.database.pack.PackBuildRows.laneOf;
import static eu.nordtal.season.database.pack.PackBuildRows.markSupersededWithin;
import static eu.nordtal.season.database.pack.PackBuildRows.notifyBuild;
import static eu.nordtal.season.database.pack.PackBuildRows.readAttempt;
import static eu.nordtal.season.database.pack.PackBuildRows.readLaneForUpdate;
import static eu.nordtal.season.database.pack.PackBuildRows.verifyOwner;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.Jdbis;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** Implements {@link PackBuildStore} with JDBI. */
final class JdbiPackBuildStore implements PackBuildStore {

    private final Jdbi jdbi;

    JdbiPackBuildStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public long start(
            final Instant started,
            final String prizes,
            final Map<String, String> label,
            final String npcs,
            final String artworks) {
        return jdbi.inTransaction(handle -> {
            final long id = handle.createUpdate("""
                            INSERT INTO pack_build (state, started, prizes, label, npcs, artworks)
                            VALUES ('BUILDING', :started, CAST(:prizes AS jsonb), CAST(:label AS jsonb),
                                CAST(:npcs AS jsonb), CAST(:artworks AS jsonb))""")
                    .bind("started", at(started))
                    .bind("prizes", prizes)
                    .bind("label", Json.encode(label))
                    .bind("npcs", npcs)
                    .bind("artworks", artworks)
                    .executeAndReturnGeneratedKeys("id")
                    .mapTo(Long.class)
                    .one();
            announce(handle);
            return id;
        });
    }

    @Override
    public void succeed(final long id, final Instant finished, final String sha1, final long sizeBytes) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("UPDATE pack_build SET state = 'SUPERSEDED' WHERE state = 'ACTIVE' AND id <> :id")
                    .bind("id", id)
                    .execute();
            handle.createUpdate("""
                            UPDATE pack_build SET state = 'ACTIVE', finished = :finished, sha1 = :sha1,
                                size_bytes = :size, error = NULL,
                                duration_ms = GREATEST(0, (EXTRACT(EPOCH FROM (CAST(:finished AS timestamptz) - started)) * 1000)::bigint)
                            WHERE id = :id""")
                    .bind("id", id)
                    .bind("finished", at(finished))
                    .bind("sha1", sha1)
                    .bind("size", sizeBytes)
                    .execute();
            announce(handle);
        });
    }

    @Override
    public void fail(final long id, final Instant finished, final String error) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            UPDATE pack_build SET state = 'FAILED', finished = :finished, error = :error,
                                duration_ms = GREATEST(0, (EXTRACT(EPOCH FROM (CAST(:finished AS timestamptz) - started)) * 1000)::bigint)
                            WHERE id = :id AND state = 'BUILDING'""")
                    .bind("id", id)
                    .bind("finished", at(finished))
                    .bind("error", error)
                    .execute();
            announce(handle);
        });
    }

    @Override
    public void abandon(final Instant finished, final String error) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            UPDATE pack_build SET state = 'FAILED', finished = :finished, error = :error,
                                duration_ms = GREATEST(0, (EXTRACT(EPOCH FROM (CAST(:finished AS timestamptz) - started)) * 1000)::bigint)
                            WHERE state = 'BUILDING'""")
                    .bind("finished", at(finished))
                    .bind("error", error)
                    .execute();
            announce(handle);
        });
    }

    @Override
    public void askAgain() {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            INSERT INTO pack_build_ask (asked) VALUES (clock_timestamp())
                            ON CONFLICT (one) DO UPDATE SET asked = clock_timestamp()""").execute();
            notifyBuild(handle, "");
        });
    }

    @Override
    public Optional<Instant> asked() {
        return jdbi.withHandle(handle -> handle.createQuery("SELECT asked FROM pack_build_ask")
                .mapTo(OffsetDateTime.class)
                .findOne()
                .map(OffsetDateTime::toInstant));
    }

    @Override
    public Optional<PackBuild> active() {
        return jdbi.withHandle(handle -> handle.createQuery(BUILD_COLUMNS + " WHERE state = 'ACTIVE'")
                .map((rows, context) -> buildOf(rows))
                .findOne());
    }

    @Override
    public List<PackBuild> recent(final int limit) {
        return jdbi.withHandle(
                handle -> handle.createQuery(BUILD_COLUMNS + " ORDER BY started DESC, id DESC LIMIT :limit")
                        .bind("limit", limit)
                        .map((rows, context) -> buildOf(rows))
                        .list());
    }

    @Override
    public Optional<LaneLease> claimLane(
            final UUID ownerToken,
            final OwnerKind kind,
            final @Nullable Long runId,
            final Duration ttl,
            final Instant now) {
        return claimLaneInternal(ownerToken, kind, runId, ttl, now, null, false);
    }

    @Override
    public Optional<LaneLease> reconcileAndClaimLane(
            final UUID ownerToken,
            final OwnerKind kind,
            final @Nullable Long runId,
            final Duration ttl,
            final Instant now,
            final String strandedReason) {
        return claimLaneInternal(
                ownerToken, kind, runId, ttl, now, Objects.requireNonNull(strandedReason, "strandedReason"), true);
    }

    private Optional<LaneLease> claimLaneInternal(
            final UUID ownerToken,
            final OwnerKind kind,
            final @Nullable Long runId,
            final Duration ttl,
            final Instant now,
            final @Nullable String strandedReason,
            final boolean allowResidentTakeover) {
        Objects.requireNonNull(ownerToken, "ownerToken");
        Objects.requireNonNull(kind, "kind");
        final Instant expiresAt = now.plus(Objects.requireNonNull(ttl, "ttl"));
        return jdbi.inTransaction(handle -> {
            final Optional<LaneLease> current = readLaneForUpdate(handle);
            if (current.isEmpty()) {
                insertInitialLane(handle, ownerToken, kind, runId, now, expiresAt);
                if (strandedReason != null) {
                    reconcileStranded(handle, ownerToken, 1L, now, strandedReason);
                }
                return readLaneForUpdate(handle);
            }
            return updateExistingLane(
                    handle,
                    current.get(),
                    ownerToken,
                    kind,
                    runId,
                    now,
                    expiresAt,
                    strandedReason,
                    allowResidentTakeover);
        });
    }

    private static void insertInitialLane(
            final Handle handle,
            final UUID ownerToken,
            final OwnerKind kind,
            final @Nullable Long runId,
            final Instant now,
            final Instant expiresAt) {
        handle.createUpdate("""
                        INSERT INTO pack_build_lane
                            (one, owner_token, owner_kind, run_id, claimed_at, expires_at, fencing_epoch)
                        VALUES (true, :token, :kind, :runId, :now, :expires, 1)""")
                .bind("token", ownerToken)
                .bind("kind", kind.name())
                .bind("runId", runId)
                .bind("now", at(now))
                .bind("expires", at(expiresAt))
                .execute();
    }

    private static Optional<LaneLease> updateExistingLane(
            final Handle handle,
            final LaneLease held,
            final UUID ownerToken,
            final OwnerKind kind,
            final @Nullable Long runId,
            final Instant now,
            final Instant expiresAt,
            final @Nullable String strandedReason,
            final boolean allowResidentTakeover) {
        final boolean sameOwner = held.ownerToken().equals(ownerToken);
        final boolean expired = !held.expiresAt().isAfter(now);
        final boolean oneShotPreempts = kind == OwnerKind.ONE_SHOT && held.ownerKind() == OwnerKind.RESIDENT;
        final boolean residentReplacesResident =
                allowResidentTakeover && kind == OwnerKind.RESIDENT && held.ownerKind() == OwnerKind.RESIDENT;
        if (!sameOwner && !expired && !oneShotPreempts && !residentReplacesResident) {
            return Optional.empty();
        }
        final long nextEpoch = sameOwner ? held.fencingEpoch() : held.fencingEpoch() + 1L;
        handle.createUpdate("""
                        UPDATE pack_build_lane
                        SET owner_token = :token, owner_kind = :kind, run_id = :runId,
                            claimed_at = CASE WHEN owner_token = :token THEN claimed_at ELSE :now END,
                            expires_at = :expires, fencing_epoch = :epoch
                        WHERE one = true""")
                .bind("token", ownerToken)
                .bind("kind", kind.name())
                .bind("runId", runId)
                .bind("now", at(now))
                .bind("expires", at(expiresAt))
                .bind("epoch", nextEpoch)
                .execute();
        if (strandedReason != null && !sameOwner) {
            reconcileStranded(handle, ownerToken, nextEpoch, now, strandedReason);
        }
        return readLaneForUpdate(handle);
    }

    private static void reconcileStranded(
            final Handle handle, final UUID newToken, final long newEpoch, final Instant now, final String reason) {
        final int strandedAttempts = handle.createUpdate("""
                        UPDATE pack_build_attempt
                        SET state = 'FAILED', finished_at = :now, error = :reason
                        WHERE state = 'BUILDING'
                          AND (owner_token IS DISTINCT FROM :token OR fencing_epoch IS DISTINCT FROM :epoch)""")
                .bind("now", at(now))
                .bind("reason", reason)
                .bind("token", newToken)
                .bind("epoch", newEpoch)
                .execute();
        final int strandedBuilds = handle.createUpdate("""
                        UPDATE pack_build
                        SET state = 'FAILED', finished = :now, error = :reason,
                            duration_ms = GREATEST(0, (EXTRACT(EPOCH FROM (CAST(:now AS timestamptz) - started)) * 1000)::bigint)
                        WHERE state = 'BUILDING'""")
                .bind("now", at(now))
                .bind("reason", reason)
                .execute();
        if (strandedAttempts > 0 || strandedBuilds > 0) {
            announce(handle);
        }
    }

    @Override
    public boolean refreshLane(final UUID ownerToken, final long fencingEpoch, final Duration ttl, final Instant now) {
        return jdbi.withHandle(handle -> handle.createUpdate("""
                        UPDATE pack_build_lane SET expires_at = :expires
                        WHERE one = true AND owner_token = :token AND fencing_epoch = :epoch""")
                        .bind("expires", at(now.plus(ttl)))
                        .bind("token", ownerToken)
                        .bind("epoch", fencingEpoch)
                        .execute()
                > 0);
    }

    @Override
    public void releaseLane(final UUID ownerToken, final long fencingEpoch, final Instant now) {
        jdbi.useHandle(handle -> handle.createUpdate("""
                        UPDATE pack_build_lane SET expires_at = :expired
                        WHERE one = true AND owner_token = :token AND fencing_epoch = :epoch""")
                .bind("expired", at(Objects.requireNonNull(now, "now").minusSeconds(1)))
                .bind("token", ownerToken)
                .bind("epoch", fencingEpoch)
                .execute());
    }

    @Override
    public Optional<LaneLease> lane() {
        return jdbi.withHandle(handle -> handle.createQuery(LANE_COLUMNS)
                .map((rows, ctx) -> laneOf(rows))
                .findOne());
    }

    @Override
    public boolean recordInputError(
            final UUID ownerToken,
            final long fencingEpoch,
            final Instant at,
            final String error,
            final @Nullable String snapshot) {
        return jdbi.inTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE pack_build_lane
                            SET input_error = :error, input_error_at = :at, input_error_snapshot = :snapshot
                            WHERE one = true AND owner_token = :token AND fencing_epoch = :epoch""")
                    .bind("error", Objects.requireNonNull(error, "error"))
                    .bind("at", at(at))
                    .bind("snapshot", snapshot)
                    .bind("token", ownerToken)
                    .bind("epoch", fencingEpoch)
                    .execute();
            if (updated > 0) {
                announce(handle);
            }
            return updated > 0;
        });
    }

    @Override
    public boolean clearInputError(final UUID ownerToken, final long fencingEpoch) {
        return jdbi.inTransaction(handle -> {
            final int updated = handle.createUpdate("""
                            UPDATE pack_build_lane
                            SET input_error = NULL, input_error_at = NULL, input_error_snapshot = NULL
                            WHERE one = true AND owner_token = :token AND fencing_epoch = :epoch
                              AND input_error IS NOT NULL""")
                    .bind("token", ownerToken)
                    .bind("epoch", fencingEpoch)
                    .execute();
            if (updated > 0) {
                announce(handle);
            }
            return updated > 0;
        });
    }

    @Override
    public Optional<Attempt> startAttempt(
            final UUID ownerToken,
            final long fencingEpoch,
            final String inputSnapshot,
            final Instant startedAt,
            final @Nullable Long queuedAttemptId) {
        Objects.requireNonNull(ownerToken, "ownerToken");
        Objects.requireNonNull(inputSnapshot, "inputSnapshot");
        Objects.requireNonNull(startedAt, "startedAt");
        return jdbi.inTransaction(handle -> {
            final Optional<LaneLease> lease = verifyOwner(handle, ownerToken, fencingEpoch);
            if (lease.isEmpty()) {
                return Optional.empty();
            }
            handle.createUpdate("""
                            UPDATE pack_build_lane
                            SET input_error = NULL, input_error_at = NULL, input_error_snapshot = NULL
                            WHERE one = true""").execute();
            final long attemptId =
                    promoteOrInsertAttempt(handle, lease.get(), inputSnapshot, startedAt, queuedAttemptId);
            announce(handle);
            return readAttempt(handle, attemptId);
        });
    }

    private static long promoteOrInsertAttempt(
            final Handle handle,
            final LaneLease lease,
            final String inputSnapshot,
            final Instant startedAt,
            final @Nullable Long queuedAttemptId) {
        if (queuedAttemptId == null) {
            return insertBuildingAttempt(handle, lease, inputSnapshot, startedAt);
        }
        final int promoted = handle.createUpdate("""
                        UPDATE pack_build_attempt
                        SET state = 'BUILDING', owner_token = :token, owner_kind = :kind,
                            fencing_epoch = :epoch, input_snapshot = :snapshot, started_at = :startedAt
                        WHERE id = :id AND state = 'QUEUED'""")
                .bind("id", queuedAttemptId)
                .bind("token", lease.ownerToken())
                .bind("kind", lease.ownerKind().name())
                .bind("epoch", lease.fencingEpoch())
                .bind("snapshot", inputSnapshot)
                .bind("startedAt", at(startedAt))
                .execute();
        return promoted > 0 ? queuedAttemptId : insertBuildingAttempt(handle, lease, inputSnapshot, startedAt);
    }

    @Override
    public Optional<Attempt> openQueuedRetry() {
        return jdbi.withHandle(
                handle -> handle.createQuery(ATTEMPT_COLUMNS + " WHERE state = 'QUEUED' ORDER BY id ASC LIMIT 1")
                        .map((rows, ctx) -> attemptOf(rows))
                        .findOne());
    }

    @Override
    public boolean completeAttemptUnchanged(
            final long attemptId,
            final UUID ownerToken,
            final long fencingEpoch,
            final @Nullable Long activePublicationId,
            final @Nullable String activeSha1,
            final Instant finishedAt) {
        return jdbi.inTransaction(handle -> {
            if (verifyOwner(handle, ownerToken, fencingEpoch).isEmpty()) {
                markSupersededWithin(handle, attemptId, finishedAt);
                announce(handle);
                return false;
            }
            final int updated = handle.createUpdate("""
                            UPDATE pack_build_attempt
                            SET state = 'UNCHANGED', publication_id = :pubId, published_sha1 = :sha1,
                                finished_at = :finishedAt, error = NULL
                            WHERE id = :id AND state = 'BUILDING'""")
                    .bind("id", attemptId)
                    .bind("pubId", activePublicationId)
                    .bind("sha1", activeSha1)
                    .bind("finishedAt", at(finishedAt))
                    .execute();
            announce(handle);
            return updated > 0;
        });
    }

    @Override
    public PublishOutcome commitPublishedAttempt(
            final long attemptId,
            final UUID ownerToken,
            final long fencingEpoch,
            final Instant startedAt,
            final Instant finishedAt,
            final String prizes,
            final String npcs,
            final String artworks,
            final String url,
            final String sha1,
            final long sizeBytes,
            final @Nullable String builderImage,
            final @Nullable Long runId) {
        return jdbi.inTransaction(handle -> {
            if (verifyOwner(handle, ownerToken, fencingEpoch).isEmpty()) {
                markSupersededWithin(handle, attemptId, finishedAt);
                announce(handle);
                return new PublishOutcome(false, null, null, null);
            }
            final Optional<Attempt> building = handle.createQuery(
                            ATTEMPT_COLUMNS + " WHERE id = :id AND state = 'BUILDING' FOR UPDATE")
                    .bind("id", attemptId)
                    .map((rows, ctx) -> attemptOf(rows))
                    .findOne();
            if (building.isEmpty()) {
                return new PublishOutcome(false, null, null, null);
            }
            final String snapshot = building.get().inputSnapshot();
            final long buildId = insertActiveBuild(
                    handle,
                    attemptId,
                    ownerToken,
                    startedAt,
                    finishedAt,
                    prizes,
                    npcs,
                    artworks,
                    sha1,
                    sizeBytes,
                    builderImage,
                    snapshot);
            return publishMainAndCompleteAttempt(
                    handle, attemptId, buildId, finishedAt, url, sha1, sizeBytes, builderImage, runId);
        });
    }

    private static PublishOutcome publishMainAndCompleteAttempt(
            final Handle handle,
            final long attemptId,
            final long buildId,
            final Instant finishedAt,
            final String url,
            final String sha1,
            final long sizeBytes,
            final @Nullable String builderImage,
            final @Nullable Long runId) {
        final Long previousPubId = handle.createQuery(
                        "SELECT publication_id FROM published_pack WHERE kind = 'MAIN' FOR UPDATE")
                .mapTo(Long.class)
                .findOne()
                .orElse(null);
        final long pubId = handle.createUpdate("""
                        INSERT INTO pack_publication
                            (kind, url, sha1, size_bytes, built_at, attempt_id, builder_image, run_id, previous_id)
                        VALUES ('MAIN', :url, :sha1, :sizeBytes, :builtAt, :attemptId, :image, :runId, :prevId)""")
                .bind("url", url)
                .bind("sha1", sha1)
                .bind("sizeBytes", sizeBytes)
                .bind("builtAt", at(finishedAt))
                .bind("attemptId", attemptId)
                .bind("image", builderImage)
                .bind("runId", runId)
                .bind("prevId", previousPubId)
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one();
        handle.createUpdate("""
                        INSERT INTO published_pack
                            (kind, publication_id, url, sha1, updated, size_bytes, built_at, builder_image, legacy)
                        VALUES ('MAIN', :pubId, :url, :sha1, :builtAt, :sizeBytes, :builtAt, :image, false)
                        ON CONFLICT (kind) DO UPDATE
                            SET publication_id = excluded.publication_id, url = excluded.url, sha1 = excluded.sha1,
                                updated = excluded.updated, size_bytes = excluded.size_bytes,
                                built_at = excluded.built_at, builder_image = excluded.builder_image, legacy = false""")
                .bind("pubId", pubId)
                .bind("url", url)
                .bind("sha1", sha1)
                .bind("sizeBytes", sizeBytes)
                .bind("builtAt", at(finishedAt))
                .bind("image", builderImage)
                .execute();
        final int updated = handle.createUpdate("""
                        UPDATE pack_build_attempt
                        SET state = 'PUBLISHED', build_id = :buildId, publication_id = :pubId,
                            published_sha1 = :sha1, finished_at = :finishedAt, error = NULL
                        WHERE id = :id AND state = 'BUILDING'""")
                .bind("id", attemptId)
                .bind("buildId", buildId)
                .bind("pubId", pubId)
                .bind("sha1", sha1)
                .bind("finishedAt", at(finishedAt))
                .execute();
        if (updated != 1) {
            throw new IllegalStateException("attempt " + attemptId + " left BUILDING before publication commit");
        }
        handle.createUpdate("""
                        UPDATE pack_build_lane
                        SET input_error = NULL, input_error_at = NULL, input_error_snapshot = NULL
                        WHERE one = true""").execute();
        announce(handle);
        notifyBuild(handle, "MAIN");
        return new PublishOutcome(true, pubId, previousPubId, buildId);
    }

    private static long insertActiveBuild(
            final Handle handle,
            final long attemptId,
            final UUID ownerToken,
            final Instant startedAt,
            final Instant finishedAt,
            final String prizes,
            final String npcs,
            final String artworks,
            final String sha1,
            final long sizeBytes,
            final @Nullable String builderImage,
            final @Nullable String snapshot) {
        handle.createUpdate("UPDATE pack_build SET state = 'SUPERSEDED' WHERE state = 'ACTIVE'")
                .execute();
        final long durationMs =
                Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
        return handle.createUpdate("""
                        INSERT INTO pack_build
                            (state, started, finished, prizes, label, npcs, artworks, sha1, size_bytes, duration_ms,
                             attempt_id, builder_image, input_snapshot, owner_token)
                        VALUES ('ACTIVE', :started, :finished, CAST(:prizes AS jsonb), '{}'::jsonb,
                            CAST(:npcs AS jsonb), CAST(:artworks AS jsonb), :sha1, :sizeBytes, :durationMs,
                            :attemptId, :image, :snapshot, :token)""")
                .bind("started", at(startedAt))
                .bind("finished", at(finishedAt))
                .bind("prizes", prizes)
                .bind("npcs", npcs)
                .bind("artworks", artworks)
                .bind("sha1", sha1)
                .bind("sizeBytes", sizeBytes)
                .bind("durationMs", durationMs)
                .bind("attemptId", attemptId)
                .bind("image", builderImage)
                .bind("snapshot", snapshot)
                .bind("token", ownerToken)
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one();
    }

    @Override
    public boolean failAttempt(
            final long attemptId,
            final UUID ownerToken,
            final long fencingEpoch,
            final Instant startedAt,
            final Instant finishedAt,
            final String prizes,
            final String npcs,
            final String artworks,
            final @Nullable String builderImage,
            final String error) {
        return jdbi.inTransaction(handle -> {
            if (verifyOwner(handle, ownerToken, fencingEpoch).isEmpty()) {
                markSupersededWithin(handle, attemptId, finishedAt);
                announce(handle);
                return false;
            }
            final Optional<Attempt> building = handle.createQuery(
                            ATTEMPT_COLUMNS + " WHERE id = :id AND state = 'BUILDING' FOR UPDATE")
                    .bind("id", attemptId)
                    .map((rows, ctx) -> attemptOf(rows))
                    .findOne();
            if (building.isEmpty()) {
                return false;
            }
            final String snapshot = building.get().inputSnapshot();
            final long durationMs =
                    Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
            final long buildId = handle.createUpdate("""
                            INSERT INTO pack_build
                                (state, started, finished, prizes, label, npcs, artworks, duration_ms, error,
                                 attempt_id, builder_image, input_snapshot, owner_token)
                            VALUES ('FAILED', :started, :finished, CAST(:prizes AS jsonb), '{}'::jsonb,
                                CAST(:npcs AS jsonb), CAST(:artworks AS jsonb), :durationMs, :error,
                                :attemptId, :image, :snapshot, :token)""")
                    .bind("started", at(startedAt))
                    .bind("finished", at(finishedAt))
                    .bind("prizes", prizes)
                    .bind("npcs", npcs)
                    .bind("artworks", artworks)
                    .bind("durationMs", durationMs)
                    .bind("error", error)
                    .bind("attemptId", attemptId)
                    .bind("image", builderImage)
                    .bind("snapshot", snapshot)
                    .bind("token", ownerToken)
                    .executeAndReturnGeneratedKeys("id")
                    .mapTo(Long.class)
                    .one();
            handle.createUpdate("""
                            UPDATE pack_build_attempt
                            SET state = 'FAILED', build_id = :buildId, finished_at = :finishedAt, error = :error
                            WHERE id = :id AND state = 'BUILDING'""")
                    .bind("id", attemptId)
                    .bind("buildId", buildId)
                    .bind("finishedAt", at(finishedAt))
                    .bind("error", error)
                    .execute();
            announce(handle);
            return true;
        });
    }

    @Override
    public boolean markAttemptSuperseded(final long attemptId, final Instant finishedAt) {
        return jdbi.inTransaction(handle -> {
            final boolean changed = markSupersededWithin(handle, attemptId, finishedAt);
            if (changed) {
                announce(handle);
            }
            return changed;
        });
    }

    @Override
    public Optional<Long> requestRetry(final long failedAttemptId) {
        return jdbi.inTransaction(handle -> {
            final Optional<Long> existingRetry = handle.createQuery("""
                            SELECT id FROM pack_build_attempt
                            WHERE retry_of = :failedId AND state IN ('QUEUED', 'BUILDING')
                            ORDER BY id DESC LIMIT 1""")
                    .bind("failedId", failedAttemptId)
                    .mapTo(Long.class)
                    .findOne();
            if (existingRetry.isPresent()) {
                return existingRetry;
            }
            final Optional<Attempt> latest = handle.createQuery(
                            ATTEMPT_COLUMNS + " WHERE state <> 'QUEUED' ORDER BY id DESC LIMIT 1")
                    .map((rows, ctx) -> attemptOf(rows))
                    .findOne();
            if (latest.isEmpty()
                    || latest.get().id() != failedAttemptId
                    || latest.get().state() != AttemptState.FAILED) {
                return Optional.empty();
            }
            final Optional<Long> id = insertRetryRow(handle, failedAttemptId);
            if (id.isPresent()) {
                notifyBuild(handle, "");
                announce(handle);
            }
            return id;
        });
    }

    private static Optional<Long> insertRetryRow(final Handle handle, final long failedAttemptId) {
        final Optional<Long> inserted = handle.createQuery("""
                        INSERT INTO pack_build_attempt (state, retry_of)
                        VALUES ('QUEUED', :failedId)
                        ON CONFLICT (retry_of) WHERE retry_of IS NOT NULL AND state IN ('QUEUED', 'BUILDING')
                        DO NOTHING
                        RETURNING id""")
                .bind("failedId", failedAttemptId)
                .mapTo(Long.class)
                .findOne();
        return inserted.or(() -> handle.createQuery("""
                        SELECT id FROM pack_build_attempt
                        WHERE retry_of = :failedId AND state IN ('QUEUED', 'BUILDING')
                        ORDER BY id DESC LIMIT 1""")
                .bind("failedId", failedAttemptId)
                .mapTo(Long.class)
                .findOne());
    }

    @Override
    public Optional<Attempt> currentAttempt() {
        return jdbi.withHandle(handle -> handle.createQuery(ATTEMPT_COLUMNS + " ORDER BY id DESC LIMIT 1")
                .map((rows, ctx) -> attemptOf(rows))
                .findOne());
    }

    @Override
    public Optional<Attempt> latestNonQueuedAttempt() {
        return jdbi.withHandle(
                handle -> handle.createQuery(ATTEMPT_COLUMNS + " WHERE state <> 'QUEUED' ORDER BY id DESC LIMIT 1")
                        .map((rows, ctx) -> attemptOf(rows))
                        .findOne());
    }

    @Override
    public Optional<Attempt> coveringAttempt(final String saveXid) {
        Objects.requireNonNull(saveXid, "saveXid");
        if (!saveXid.matches("[0-9]+")) {
            return Optional.empty();
        }
        return jdbi.withHandle(handle -> handle.createQuery(ATTEMPT_COLUMNS + "\n" + """
                         WHERE input_snapshot IS NOT NULL
                           AND state <> 'SUPERSEDED'
                           AND pg_visible_in_snapshot(CAST(:xid AS xid8), CAST(input_snapshot AS pg_snapshot))
                         ORDER BY id ASC
                         LIMIT 1""")
                .bind("xid", saveXid)
                .map((rows, ctx) -> attemptOf(rows))
                .findOne());
    }
}
