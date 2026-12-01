package eu.nordtal.season.database.update;

import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifies;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.jdbi.v3.sqlobject.statement.UseRowMapper;
import org.jspecify.annotations.Nullable;

/** The SQL of the steps and facts of a run. {@link UpdateDirectory} is its API. */
@Notifies(Channel.UPDATE)
interface RunStepDao {

    /** Returns the steps of the run in the order they began. */
    @SqlQuery("SELECT step, service, outcome FROM run_step WHERE run = :run ORDER BY seq")
    @UseRowMapper(StepMapper.class)
    List<RunProgress.Step> steps(@Bind("run") long run);

    /** Reads a row of {@link #steps}. */
    final class StepMapper implements RowMapper<RunProgress.Step> {

        @Override
        public RunProgress.Step map(final ResultSet row, final StatementContext context) throws SQLException {
            final String outcome = row.getString("outcome");
            return new RunProgress.Step(
                    RunStep.Kind.valueOf(row.getString("step")),
                    row.getString("service"),
                    outcome == null ? null : RunStep.Outcome.valueOf(outcome));
        }
    }

    /** Writes a step that begins now, numbered after the last step of the run, and announces the change. */
    @SqlQuery("""
            WITH inserted AS (
                INSERT INTO run_step (run, seq, step, service)
                SELECT :run, coalesce(max(seq), 0) + 1, :step, :service FROM run_step WHERE run = :run
                RETURNING id
            ), announced AS (
                SELECT pg_notify(:channel, '') FROM inserted
            )
            -- announced runs only because it is referenced here
            SELECT (SELECT id FROM inserted) + 0 * (SELECT count(*) FROM announced)
            """)
    long begin(@Bind("run") long run, @Bind("step") String step, @Bind("service") @Nullable String service);

    /**
     * Ends a step of that run that is open and announces the transition. A step that already ended gives zero.
     */
    @SqlQuery("""
            WITH ended AS (
                UPDATE run_step SET finished = now(), outcome = :outcome, reason = :reason, exit_code = :exitCode
                WHERE id = :step AND run = :run AND finished IS NULL
                RETURNING step
            ), announced AS (
                SELECT pg_notify(:channel, '') FROM ended
            )
            -- announced runs only because it is referenced here
            SELECT (SELECT count(*) FROM ended)::int + 0 * (SELECT count(*) FROM announced)::int
            """)
    int end(
            @Bind("run") long run,
            @Bind("step") long step,
            @Bind("outcome") String outcome,
            @Bind("reason") @Nullable String reason,
            @Bind("exitCode") @Nullable Integer exitCode);

    /** Keeps the answer of a step that ended refused. */
    @SqlUpdate("UPDATE run_step SET refusal = :answer WHERE id = :step AND reason = 'REFUSED'")
    void refusal(@Bind("step") long step, @Bind("answer") String answer);

    @SqlQuery("""
            WITH ended AS (
                UPDATE run_step SET finished = now(), outcome = :outcome, reason = :reason
                WHERE run = :run AND finished IS NULL
                RETURNING id
            ), announced AS (
                SELECT pg_notify(:channel, '') FROM ended
            )
            SELECT (SELECT count(*) FROM ended)::int + 0 * (SELECT count(*) FROM announced)::int
            """)
    int endOpen(@Bind("run") long run, @Bind("outcome") String outcome, @Bind("reason") @Nullable String reason);

    @SqlUpdate("""
            INSERT INTO run_change (step, artefact, version_from, version_to, image)
            VALUES (:step, :artefact, :from, :to, :image)
            ON CONFLICT (step, artefact) DO UPDATE
                SET version_from = EXCLUDED.version_from, version_to = EXCLUDED.version_to, image = EXCLUDED.image
            """)
    void change(
            @Bind("step") long step,
            @Bind("artefact") String artefact,
            @Bind("from") @Nullable String from,
            @Bind("to") @Nullable String to,
            @Bind("image") @Nullable String image);

    @SqlUpdate("""
            INSERT INTO run_image_removed (step, image, bytes) VALUES (:step, :image, :bytes)
            ON CONFLICT (step, image) DO NOTHING
            """)
    void imageRemoved(@Bind("step") long step, @Bind("image") String image, @Bind("bytes") long bytes);

    @SqlUpdate("INSERT INTO run_room (step, bytes_needed, bytes_free) VALUES (:step, :needed, :free)")
    void room(@Bind("step") long step, @Bind("needed") long needed, @Bind("free") long free);

    @SqlUpdate("INSERT INTO run_offsite (step, snapshot, bytes_added) VALUES (:step, :snapshot, :added)")
    void offsite(@Bind("step") long step, @Bind("snapshot") String snapshot, @Bind("added") long added);

    @SqlUpdate("INSERT INTO run_cache_freed (step, bytes) VALUES (:step, :bytes)")
    void cacheFreed(@Bind("step") long step, @Bind("bytes") long bytes);

    @SqlUpdate("""
            INSERT INTO backup_archive (volume, file, bytes, took, saved_by, stop_verified)
            VALUES (:volume, :file, :bytes, make_interval(secs => :millis / 1000.0), :step, :stopVerified)
            """)
    void archive(
            @Bind("step") long step,
            @Bind("volume") String volume,
            @Bind("file") String file,
            @Bind("bytes") long bytes,
            @Bind("millis") long millis,
            @Bind("stopVerified") boolean stopVerified);

    @SqlUpdate("""
            UPDATE backup_archive SET pruned_by = :step, prune_rule = :rule
            WHERE file = :file AND pruned_by IS NULL
            """)
    void pruned(@Bind("step") long step, @Bind("file") String file, @Bind("rule") String rule);

    /** Returns the stage of the run, none before a statement wrote one. */
    @SqlQuery("SELECT stage FROM steward_inbox WHERE id = :run")
    Optional<String> stage(@Bind("run") long run);

    @SqlQuery("""
            SELECT id, seq, step, service, started, finished, outcome, reason, exit_code, refusal
            FROM run_step WHERE run = :run ORDER BY seq
            """)
    @RegisterConstructorMapper(StepRow.class)
    List<StepRow> rows(@Bind("run") long run);

    /** A row of {@code run_step} before its facts are joined to it. */
    record StepRow(
            long id,
            int seq,
            RunStep.Kind step,
            @Nullable String service,
            Instant started,
            @Nullable Instant finished,
            RunStep.@Nullable Outcome outcome,
            RunStep.@Nullable Reason reason,
            @Nullable Integer exitCode,
            @Nullable String refusal) {}

    @SqlQuery("""
            SELECT c.step, c.artefact, c.version_from, c.version_to, c.image
            FROM run_change c JOIN run_step s ON s.id = c.step WHERE s.run = :run ORDER BY c.step, c.artefact
            """)
    @RegisterConstructorMapper(ChangeRow.class)
    List<ChangeRow> changes(@Bind("run") long run);

    record ChangeRow(
            long step,
            String artefact,
            @Nullable String versionFrom,
            @Nullable String versionTo,
            RunStep.@Nullable Image image) {}

    @SqlQuery("""
            SELECT p.step, p.from_service, p.to_service, p.moved, p.returned
            FROM run_players p JOIN run_step s ON s.id = p.step WHERE s.run = :run ORDER BY p.step, p.from_service
            """)
    @RegisterConstructorMapper(MoveRow.class)
    List<MoveRow> moves(@Bind("run") long run);

    record MoveRow(long step, String fromService, String toService, int moved, int returned) {}

    @SqlQuery("""
            SELECT r.step, r.image, r.bytes
            FROM run_image_removed r JOIN run_step s ON s.id = r.step WHERE s.run = :run ORDER BY r.step, r.image
            """)
    @RegisterConstructorMapper(RemovedRow.class)
    List<RemovedRow> imagesRemoved(@Bind("run") long run);

    record RemovedRow(long step, String image, long bytes) {}

    /** The single numbers of a step: the build cache freed, the room check and the offsite copy. */
    @SqlQuery("""
            SELECT s.id AS step, f.bytes AS cache_freed, r.bytes_needed, r.bytes_free, o.snapshot, o.bytes_added
            FROM run_step s
            LEFT JOIN run_cache_freed f ON f.step = s.id
            LEFT JOIN run_room r ON r.step = s.id
            LEFT JOIN run_offsite o ON o.step = s.id
            WHERE s.run = :run AND (f.step IS NOT NULL OR r.step IS NOT NULL OR o.step IS NOT NULL)
            """)
    @RegisterConstructorMapper(NumbersRow.class)
    List<NumbersRow> numbers(@Bind("run") long run);

    record NumbersRow(
            long step,
            @Nullable Long cacheFreed,
            @Nullable Long bytesNeeded,
            @Nullable Long bytesFree,
            @Nullable String snapshot,
            @Nullable Long bytesAdded) {}

    /** The archives the run saved or pruned, each with the step that did so. */
    @SqlQuery("""
            SELECT a.saved_by, a.pruned_by, a.volume, a.file, a.bytes,
                   cast(extract(epoch FROM a.took) * 1000 AS bigint) AS took_millis, a.stop_verified, a.prune_rule
            FROM backup_archive a
            WHERE a.saved_by IN (SELECT id FROM run_step WHERE run = :run)
               OR a.pruned_by IN (SELECT id FROM run_step WHERE run = :run)
            ORDER BY a.id
            """)
    @RegisterConstructorMapper(ArchiveRow.class)
    List<ArchiveRow> archives(@Bind("run") long run);

    record ArchiveRow(
            long savedBy,
            @Nullable Long prunedBy,
            String volume,
            String file,
            long bytes,
            long tookMillis,
            boolean stopVerified,
            RunStep.@Nullable PruneRule pruneRule) {}

    @SqlQuery("""
            SELECT run, id, seq, step, service, started, finished, outcome, reason, exit_code, refusal
            FROM run_step WHERE run = ANY(:runs) ORDER BY run, seq
            """)
    @RegisterConstructorMapper(BatchStepRow.class)
    List<BatchStepRow> rowsByRuns(@Bind("runs") Long[] runs);

    /** A row of {@code run_step} with its owning run id for batched reads. */
    record BatchStepRow(
            long run,
            long id,
            int seq,
            RunStep.Kind step,
            @Nullable String service,
            Instant started,
            @Nullable Instant finished,
            RunStep.@Nullable Outcome outcome,
            RunStep.@Nullable Reason reason,
            @Nullable Integer exitCode,
            @Nullable String refusal) {}

    @SqlQuery("""
            SELECT c.step, c.artefact, c.version_from, c.version_to, c.image
            FROM run_change c JOIN run_step s ON s.id = c.step WHERE s.run = ANY(:runs) ORDER BY c.step, c.artefact
            """)
    @RegisterConstructorMapper(ChangeRow.class)
    List<ChangeRow> changesByRuns(@Bind("runs") Long[] runs);

    @SqlQuery("""
            SELECT p.step, p.from_service, p.to_service, p.moved, p.returned
            FROM run_players p JOIN run_step s ON s.id = p.step WHERE s.run = ANY(:runs) ORDER BY p.step, p.from_service
            """)
    @RegisterConstructorMapper(MoveRow.class)
    List<MoveRow> movesByRuns(@Bind("runs") Long[] runs);

    @SqlQuery("""
            SELECT r.step, r.image, r.bytes
            FROM run_image_removed r JOIN run_step s ON s.id = r.step WHERE s.run = ANY(:runs) ORDER BY r.step, r.image
            """)
    @RegisterConstructorMapper(RemovedRow.class)
    List<RemovedRow> imagesRemovedByRuns(@Bind("runs") Long[] runs);

    @SqlQuery("""
            SELECT s.id AS step, f.bytes AS cache_freed, r.bytes_needed, r.bytes_free, o.snapshot, o.bytes_added
            FROM run_step s
            LEFT JOIN run_cache_freed f ON f.step = s.id
            LEFT JOIN run_room r ON r.step = s.id
            LEFT JOIN run_offsite o ON o.step = s.id
            WHERE s.run = ANY(:runs) AND (f.step IS NOT NULL OR r.step IS NOT NULL OR o.step IS NOT NULL)
            """)
    @RegisterConstructorMapper(NumbersRow.class)
    List<NumbersRow> numbersByRuns(@Bind("runs") Long[] runs);

    @SqlQuery("""
            SELECT a.saved_by, a.pruned_by, a.volume, a.file, a.bytes,
                   cast(extract(epoch FROM a.took) * 1000 AS bigint) AS took_millis, a.stop_verified, a.prune_rule
            FROM backup_archive a
            WHERE a.saved_by IN (SELECT id FROM run_step WHERE run = ANY(:runs))
               OR a.pruned_by IN (SELECT id FROM run_step WHERE run = ANY(:runs))
            ORDER BY a.id
            """)
    @RegisterConstructorMapper(ArchiveRow.class)
    List<ArchiveRow> archivesByRuns(@Bind("runs") Long[] runs);

    /** Returns the catalogue metadata for the named archive files, joined with their saving run. */
    @SqlQuery("""
            SELECT s.run AS run_id, a.volume, a.file, a.bytes,
                   cast(extract(epoch FROM a.took) * 1000 AS bigint) AS took_millis, a.stop_verified
            FROM backup_archive a
            JOIN run_step s ON s.id = a.saved_by
            WHERE a.file = ANY(:files)
            """)
    @RegisterConstructorMapper(CataloguedRow.class)
    List<CataloguedRow> cataloguedArchives(@Bind("files") String[] files);

    record CataloguedRow(long runId, String volume, String file, long bytes, long tookMillis, boolean stopVerified) {}

    /** Sets the stage of every failed run to {@code FAILED}, where no statement wrote it. */
    @SqlUpdate("UPDATE steward_inbox SET stage = 'FAILED' WHERE status = 'FAILED' AND stage IS DISTINCT FROM 'FAILED'")
    void failedStages();

    /** Ends every open step of a failed run as interrupted, since nothing ends it any more. */
    @SqlUpdate("""
            UPDATE run_step SET finished = now(), outcome = 'FAILED', reason = 'INTERRUPTED'
            WHERE finished IS NULL AND run IN (SELECT id FROM steward_inbox WHERE status = 'FAILED')
            """)
    void interrupted();

    /** Returns the services of a run as JSON, so they can outlive a table that a restore replaces. */
    @SqlQuery("""
            SELECT cast(coalesce(jsonb_agg(to_jsonb(s)), '[]'::jsonb) AS text) FROM run_service s WHERE s.run = :run
            """)
    String services(@Bind("run") long run);

    /** Writes back the services that {@link #services} returned. */
    @SqlUpdate("""
            INSERT INTO run_service
            SELECT * FROM jsonb_populate_recordset(null::run_service, cast(:services AS jsonb))
            ON CONFLICT (run, service) DO NOTHING
            """)
    void services(@Bind("services") String services);

    /** Adds players moved off a service to the latest move of the run, which steward-agent began before it. */
    @SqlUpdate("""
            INSERT INTO run_players (step, from_service, to_service, moved)
            SELECT id, :from, :to, :players FROM run_step
            WHERE run = :run AND step = 'PLAYERS_MOVED'
            ORDER BY seq DESC
            LIMIT 1
            ON CONFLICT (step, from_service, to_service) DO UPDATE SET moved = run_players.moved + EXCLUDED.moved
            """)
    int moved(@Bind("run") long run, @Bind("from") String from, @Bind("to") String to, @Bind("players") int players);

    /** Counts players back on the latest move between those two services, at most the players moved. */
    @SqlUpdate("""
            UPDATE run_players SET returned = least(moved, returned + :players)
            WHERE step = (SELECT max(step) FROM run_players WHERE from_service = :from AND to_service = :to)
              AND from_service = :from AND to_service = :to
            """)
    int returned(@Bind("from") String from, @Bind("to") String to, @Bind("players") int players);

    @SqlUpdate("""
            INSERT INTO run_player_move (step, player, from_service, to_service, switching)
            SELECT id, :player, :from, :room, :switching FROM run_step
            WHERE run = :run AND step = 'PLAYERS_MOVED'
            ORDER BY seq DESC LIMIT 1
            ON CONFLICT (step, player) DO NOTHING
            """)
    void rememberMove(
            @Bind("run") long run,
            @Bind("player") java.util.UUID player,
            @Bind("from") String from,
            @Bind("room") String room,
            @Bind("switching") boolean switching);

    @SqlQuery("""
            WITH claimed AS (
                UPDATE run_player_move SET arrived = true
                WHERE player = :player AND NOT arrived
                  AND step = (SELECT max(step) FROM run_player_move WHERE player = :player)
                RETURNING step, from_service, to_service, switching
            ), counted AS (
                UPDATE run_players p SET returned = least(p.moved, p.returned + 1)
                FROM claimed c
                WHERE p.step = c.step AND p.from_service = c.from_service AND p.to_service = c.to_service
                RETURNING p.step
            )
            SELECT from_service AS "from", to_service AS room, switching FROM claimed
            """)
    @RegisterConstructorMapper(RunRecorder.PlayerMove.class)
    RunRecorder.@Nullable PlayerMove takeReturn(@Bind("player") java.util.UUID player);
}
