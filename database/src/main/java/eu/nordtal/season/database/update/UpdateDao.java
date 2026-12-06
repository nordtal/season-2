package eu.nordtal.season.database.update;

import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifies;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.config.RegisterRowMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.jspecify.annotations.Nullable;

/** The SQL that a run adds to the run inbox. {@link UpdateDirectory} is its API. */
@RegisterRowMapper(UpdateRequestMapper.class)
@Notifies(Channel.UPDATE)
interface UpdateDao {

    /** Selects a run with the services it stops, which {@link UpdateRequestMapper} reads. */
    String RUN = """
            SELECT id, kind, status, actor_kind, actor_id, requested, scheduled_for, countdown_end, started, finished,
                   stage, array(SELECT s.service FROM run_service s WHERE s.run = r.id AND s.moving ORDER BY s.service)
                              AS moving
            FROM steward_inbox r
            """;

    /** Returns the newest mode switch in any status. */
    @SqlQuery(RUN + """
            WHERE kind = 'SWITCH_MODE'
            ORDER BY id DESC
            LIMIT 1
            """)
    Optional<UpdateRequest> lastSwitch();

    /** Returns the newest mode switch the agent has started, which a pending one behind it leaves standing. */
    @SqlQuery(RUN + """
            WHERE kind = 'SWITCH_MODE' AND started IS NOT NULL
            ORDER BY id DESC
            LIMIT 1
            """)
    Optional<UpdateRequest> lastStartedSwitch();

    /** Returns the newest finished start of {@code service} alone, at or after {@code since} when given. */
    @SqlQuery(RUN + """
            WHERE r.kind = 'START'
              AND r.status = 'DONE'
              AND r.finished IS NOT NULL
              AND (cast(:since AS timestamptz) IS NULL OR r.finished >= cast(:since AS timestamptz))
              AND EXISTS (SELECT 1 FROM run_service s WHERE s.run = r.id AND s.named AND s.service = :service)
              AND NOT EXISTS (SELECT 1 FROM run_service s WHERE s.run = r.id AND s.named AND s.service <> :service)
            ORDER BY r.id DESC
            LIMIT 1
            """)
    Optional<UpdateRequest> lastHandStart(@Bind("service") String service, @Bind("since") @Nullable Instant since);

    /** Returns the oldest pending or running run, which refuses a new one. */
    @SqlQuery(RUN + """
            WHERE status IN ('PENDING', 'RUNNING')
            ORDER BY id
            LIMIT 1
            """)
    Optional<UpdateRequest> open();

    /** Returns the services a run's request names, empty for a whole-network run and for no row. */
    @SqlQuery("SELECT service FROM run_service WHERE run = :id AND named ORDER BY service")
    List<String> scope(@Bind("id") long id);

    /** Returns the named services for every run in {@code runs}. */
    @SqlQuery("SELECT run, service FROM run_service WHERE run = ANY(:runs) AND named ORDER BY run, service")
    @RegisterConstructorMapper(ScopeRow.class)
    List<ScopeRow> scopes(@Bind("runs") Long[] runs);

    record ScopeRow(long run, String service) {}

    /** Names the services a new request is for. Steward may insert them, but not update them. */
    @SqlUpdate("""
            INSERT INTO run_service (run, service, moving, named)
            SELECT :run, service, false, true FROM unnest(cast(:services AS text[])) AS named (service)
            """)
    void named(@Bind("run") long run, @Bind("services") String[] services);

    @SqlQuery(RUN + "WHERE id = :id")
    Optional<UpdateRequest> find(@Bind("id") long id);

    /**
     * Returns every request after the one named, oldest first.
     *
     * @param id the last one already seen. 0 for everything
     */
    @SqlQuery(RUN + "WHERE id > :id ORDER BY id")
    java.util.List<UpdateRequest> since(@Bind("id") long id);

    @SqlQuery(RUN + "ORDER BY id DESC LIMIT :limit")
    java.util.List<UpdateRequest> recent(@Bind("limit") int limit);

    /** Returns matching runs ordered by id, beyond the exclusive cursor. */
    @SqlQuery(RUN + """
            WHERE (cast(:kinds AS text[]) IS NULL OR r.kind = ANY(cast(:kinds AS text[])))
              AND (cast(:cursor AS bigint) IS NULL
                   OR CASE WHEN :ascending THEN r.id > :cursor ELSE r.id < :cursor END)
              AND (cast(:pattern AS text) IS NULL
                   OR ('#' || r.id) ILIKE :pattern ESCAPE '!'
                   OR r.kind ILIKE :pattern ESCAPE '!'
                   OR r.status ILIKE :pattern ESCAPE '!'
                   OR EXISTS (SELECT 1 FROM run_service s
                              WHERE s.run = r.id AND s.named AND s.service ILIKE :pattern ESCAPE '!'))
            ORDER BY CASE WHEN :ascending THEN r.id END ASC, r.id DESC
            LIMIT :limit
            """)
    java.util.List<UpdateRequest> searchRuns(
            @Bind("kinds") String @Nullable [] kinds,
            @Bind("cursor") @Nullable Long cursor,
            @Bind("pattern") @Nullable String pattern,
            @Bind("ascending") boolean ascending,
            @Bind("limit") int limit);

    /** Returns whether any run of {@code kind} was requested at or after {@code since}. */
    @SqlQuery("SELECT EXISTS (SELECT 1 FROM steward_inbox WHERE kind = :kind AND requested >= :since)")
    boolean hasRunSince(@Bind("kind") String kind, @Bind("since") Instant since);

    @SqlQuery("SELECT coalesce(max(id), 0) FROM steward_inbox")
    long latestId();

    /** Returns every request that reached a terminal state in the last {@code seconds}. */
    @SqlQuery(RUN + """
            WHERE finished IS NOT NULL
              AND finished > now() - make_interval(secs => cast(:seconds AS double precision))
            ORDER BY id
            """)
    java.util.List<UpdateRequest> finishedWithin(@Bind("seconds") long seconds);

    /**
     * Returns the newest {@code BACKUP} that reached {@code DONE} in the window and saved an archive.
     *
     * @param seconds how far back to look, by the database's clock
     */
    @SqlQuery(RUN + """
            WHERE kind = 'BACKUP'
              AND status = 'DONE'
              AND finished IS NOT NULL
              AND finished > now() - make_interval(secs => cast(:seconds AS double precision))
              AND EXISTS (SELECT 1 FROM backup_archive a JOIN run_step s ON s.id = a.saved_by WHERE s.run = r.id)
            ORDER BY finished DESC, id DESC
            LIMIT 1
            """)
    Optional<UpdateRequest> lastSavingBackup(@Bind("seconds") long seconds);

    /**
     * Starts and announces the countdown on a claimed {@code RUNNING} request, with its moving services.
     * The services are marked in the same statement, so the proxy reads them once it wakes.
     *
     * @param moving the services the run stops, which the proxy moves players off when the countdown ends
     * @return the id, or empty if it was withdrawn
     */
    @SqlQuery("""
            WITH updated AS (
                UPDATE steward_inbox
                SET countdown_end = now() + make_interval(secs => cast(:seconds AS double precision))
                WHERE id = :id AND status = 'RUNNING'
                RETURNING id
            ),
            marked AS (
                INSERT INTO run_service (run, service, moving)
                SELECT updated.id, stopped.service, true
                FROM updated, unnest(cast(:moving AS text[])) AS stopped (service)
                ON CONFLICT (run, service) DO UPDATE SET moving = true
            )
            SELECT updated.id, pg_notify(:channel, '') AS notified FROM updated
            """)
    Optional<Long> startCountdown(@Bind("id") long id, @Bind("seconds") long seconds, @Bind("moving") String[] moving);

    /** Writes and announces the stage of a running request.
     *
     * @return the id, or empty if it is not running
     */
    @SqlQuery("""
            WITH staged AS (
                UPDATE steward_inbox SET stage = :stage WHERE id = :id AND status = 'RUNNING' RETURNING id
            )
            SELECT staged.id, pg_notify(:channel, '') AS notified FROM staged
            """)
    Optional<Long> progress(@Bind("id") long id, @Bind("stage") String stage);

    /** Settles a running request atomically with its final status and stage. */
    @SqlQuery("""
            WITH settled AS (
                UPDATE steward_inbox
                SET status = :status, stage = :stage, finished = now()
                WHERE id = :id AND status = 'RUNNING'
                RETURNING id
            )
            SELECT settled.id, pg_notify(:channel, '') AS notified FROM settled
            """)
    Optional<Long> finish(@Bind("id") long id, @Bind("status") String status, @Bind("stage") String stage);

    /** Fails every running row except {@code spared}, setting status, stage and finished atomically. */
    @SqlQuery("""
            WITH failed AS (
                UPDATE steward_inbox
                SET status = 'FAILED', stage = 'FAILED', finished = now()
                WHERE status = 'RUNNING' AND id <> ALL(cast(:spared AS bigint[]))
                RETURNING id
            )
            SELECT count(*) FROM (SELECT pg_notify(:channel, '') FROM failed) AS notified
            """)
    int settleOrphans(@Bind("spared") Long[] spared);

    /** Writes and announces the stage of a run that steward-agent records already settled. */
    @SqlQuery("""
            WITH staged AS (UPDATE steward_inbox SET stage = :stage WHERE id = :id RETURNING id)
            SELECT staged.id, pg_notify(:channel, '') AS notified FROM staged
            """)
    Optional<Long> recorded(@Bind("id") long id, @Bind("stage") String stage);

    /**
     * Ends the countdown atomically. The row lock decides a race with a cancel at zero.
     *
     * @return the id if the run may go ahead, empty if it was cancelled
     */
    @SqlQuery("""
            WITH committed AS (
                UPDATE steward_inbox
                SET countdown_end = now()
                WHERE id = :id AND status = 'RUNNING'
                RETURNING id
            )
            SELECT committed.id, pg_notify(:channel, '') AS notified FROM committed
            """)
    Optional<Long> commitCountdown(@Bind("id") long id);

    /**
     * Returns the earliest outage counting down: a pending row to its schedule, a running one to its countdown.
     * An integration test holds the kind list against {@link UpdateKind#stopsServers()}.
     */
    @SqlQuery(RUN + """
            WHERE kind <> 'START'
              AND ((status = 'PENDING' AND scheduled_for > now())
                   OR (status = 'RUNNING' AND countdown_end > now()))
            ORDER BY coalesce(countdown_end, scheduled_for), id
            LIMIT 1
            """)
    Optional<UpdateRequest> countingDown();

    /**
     * Returns the run that is happening now: claimed, not counting down, servers going down.
     * Any kind counts, as a backup stops the same servers as an update.
     */
    @SqlQuery(RUN + """
            WHERE status = 'RUNNING'
              AND (countdown_end IS NULL OR countdown_end <= now())
            ORDER BY id
            LIMIT 1
            """)
    Optional<UpdateRequest> running();

    /**
     * Withdraws the running countdown. {@code SKIP LOCKED} makes a cancel that races the commit answer empty.
     * Its stage becomes {@code CANCELLED}. The journal line says who cancelled.
     */
    @SqlQuery("""
            WITH cancellable AS (
                SELECT id
                FROM steward_inbox
                WHERE (CAST(:id AS bigint) IS NULL OR id = :id)
                  AND ((status = 'PENDING' AND (:id IS NOT NULL OR (kind <> 'START' AND scheduled_for > now())))
                       OR (kind <> 'START' AND status = 'RUNNING' AND countdown_end > now()))
                ORDER BY coalesce(countdown_end, scheduled_for), id
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            ),
            cancelled AS (
                UPDATE steward_inbox
                SET status = 'CANCELLED', finished = now(), stage = 'CANCELLED'
                WHERE id IN (SELECT id FROM cancellable)
                RETURNING id
            )
            SELECT cancelled.id, pg_notify(:channel, '') AS notified FROM cancelled
            """)
    Optional<Long> cancelCountdown(@Bind("id") @Nullable Long id);

    /** Names the container that runs a running request. Zero rows if it is not running. */
    @SqlUpdate("UPDATE steward_inbox SET runner = :runner WHERE id = :id AND status = 'RUNNING'")
    int handOver(@Bind("id") long id, @Bind("runner") String runner);

    @SqlQuery("SELECT runner FROM steward_inbox WHERE id = :id AND status = 'RUNNING' AND runner IS NOT NULL")
    Optional<String> runnerOf(@Bind("id") long id);

    /** Returns the running requests with the name of the container that runs them. */
    @SqlQuery("SELECT id, runner FROM steward_inbox WHERE status = 'RUNNING' AND runner IS NOT NULL")
    @RegisterConstructorMapper(Handed.class)
    List<Handed> handed();

    /** A running request and its container. */
    record Handed(long id, String runner) {}

    @SqlQuery("SELECT * FROM service_hold ORDER BY since DESC, service")
    @RegisterRowMapper(ServiceHoldMapper.class)
    List<ServiceHold> holds();

    /** Writes the hold, or refreshes the existing one so the newest press says who holds it. Announced. */
    @SqlQuery("""
            WITH held AS (
                INSERT INTO service_hold (service, actor_kind, actor_id, request_id)
                VALUES (:service, :actorKind, :actorId, :requestId)
                ON CONFLICT (service) DO UPDATE
                    SET since = now(), actor_kind = EXCLUDED.actor_kind, actor_id = EXCLUDED.actor_id,
                        request_id = EXCLUDED.request_id
                RETURNING service
            )
            SELECT count(*) FROM (SELECT pg_notify(:channel, '') FROM held) AS announced
            """)
    int hold(
            @Bind("service") String service,
            @Bind("actorKind") String actorKind,
            @Bind("actorId") @Nullable String actorId,
            @Bind("requestId") @Nullable Long requestId);

    /** Deletes the hold and returns the rows deleted, zero if there was none. Announced if one went. */
    @SqlQuery("""
            WITH released AS (DELETE FROM service_hold WHERE service = :service RETURNING service)
            SELECT count(*) FROM (SELECT pg_notify(:channel, '') FROM released) AS announced
            """)
    int release(@Bind("service") String service);
}
