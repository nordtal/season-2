package eu.nordtal.season.database.network;

import org.jdbi.v3.sqlobject.config.RegisterRowMapper;
import org.jdbi.v3.sqlobject.statement.SqlQuery;

/** The query behind every MOTD placeholder and every status channel name. */
interface SnapshotDao {

    @SqlQuery("""
            SELECT (SELECT milestone.key FROM smp_milestone milestone
                    WHERE milestone.state = 'ACTIVE' LIMIT 1)                                AS smp_milestone,

                   -- The active milestone's progress: collected against asked-for, across its
                   -- objectives, capped per objective so one overshooting hand-in cannot carry the
                   -- others. NULL when nothing is active, which the mapper reads as 0.
                   (SELECT floor(100 * sum(least(objective.amount, objective.target))
                                     / nullif(sum(objective.target), 0))
                    FROM smp_objective objective
                    WHERE objective.milestone_key = (SELECT milestone.key FROM smp_milestone milestone
                                                     WHERE milestone.state = 'ACTIVE' LIMIT 1))
                                                                                             AS smp_progress,

                   (SELECT count(*) FROM smp_milestone milestone
                    WHERE milestone.state = 'UNLOCKED')                                      AS smp_milestones_done,
                   (SELECT count(*) FROM smp_milestone)                                      AS smp_milestones,
                   (SELECT coalesce(sum(player.aura), 0) FROM smp_player player)             AS smp_aura_total,
                   (SELECT count(*) FROM smp_player)                                         AS smp_players
            FROM (VALUES (1)) AS anchor (one)
            """)
    @RegisterRowMapper(SnapshotMapper.class)
    NetworkSnapshot snapshot();
}
