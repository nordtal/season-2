package eu.nordtal.season.database.audit;

import eu.nordtal.season.database.AuditEntryMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.sqlobject.config.RegisterRowMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;

/** The SQL of the journal. {@link AuditDirectory} is its API and {@link Journal} writes the entries. */
interface AuditDao {

    /** Selects every entry with the values of its family, which {@link AuditEntryMapper} reads. */
    String ENTRIES = """
            SELECT e.id, e.occurred, e.action, e.actor_kind, e.actor_id, e.subject, e.mc_uuid, e.service, e.run,
                   e.payment, e.announcement, p.reference, p.days AS ordered, p.matched_cents, p.matched_by,
                   r.kind AS run_kind,
                   ARRAY(SELECT s.service FROM run_service s WHERE s.run = r.id AND s.named ORDER BY s.service)
                       AS run_services,
                   rr.archive AS run_archive, rp.artifact AS run_artifact,
                   g.days AS grant_days, g.until AS grant_until, rv.grants, pt.seconds AS playtime_seconds,
                   ul.self_service, b.days AS booked_days, b.donation_cents, b.operator_note, k.label, k.unlocked, k.hold_seconds AS key_hold_seconds,
                   k.keys_left, f.hold_seconds AS factor_hold_seconds, f.keys, f.authenticator, f.sessions,
                   pu.alert, pu.channel, pu.enabled, co.command, st.setting_group, bu.bundle, pl.artifact,
                   bk.archive, bk.size_bytes, bd.email AS backup_email, bd.folder_name AS backup_folder,
                   bd.series AS backup_series, ob.milestone AS objective_milestone, ob.objective, mi.milestone, au.aura, sp.spins,
                   coalesce(ir.item, rs.item) AS removed_item, coalesce(ir.amount, rs.amount) AS removed_amount,
                   ir.operation_key AS inventory_removal, tr.reason AS reset_reason,
                   sl.from_launch, sl.to_launch, sl.moved_grants AS launch_moved_grants, sl.reason AS launch_reason,
                   mn.maintenance, mn.reason AS maintenance_reason, sm.from_mode, sm.to_mode,
                   sm.reason AS mode_reason,
                   ARRAY(SELECT l.language FROM journal_language l WHERE l.entry = e.id ORDER BY l.position)
                       AS languages,
                   ann.document::text AS announcement_document,
                   sa.channel AS stray_channel, sa.channel_name AS stray_channel_name, sa.message_id AS stray_message_id,
                   ARRAY(SELECT a.discord_id FROM journal_admin_below a WHERE a.entry = e.id ORDER BY a.position)
                       AS below
            FROM journal_entry e
                     LEFT JOIN payment_request p ON p.id = e.payment
                     LEFT JOIN steward_inbox r ON r.id = e.run
                     LEFT JOIN steward_restore rr ON rr.request = r.id
                     LEFT JOIN steward_remove_plugin rp ON rp.request = r.id
                     LEFT JOIN journal_grant g ON g.entry = e.id
                     LEFT JOIN journal_revoke rv ON rv.entry = e.id
                     LEFT JOIN journal_playtime pt ON pt.entry = e.id
                     LEFT JOIN journal_unlink ul ON ul.entry = e.id
                     LEFT JOIN journal_booking b ON b.entry = e.id
                     LEFT JOIN journal_key k ON k.entry = e.id
                     LEFT JOIN journal_factor f ON f.entry = e.id
                     LEFT JOIN journal_push pu ON pu.entry = e.id
                     LEFT JOIN journal_console co ON co.entry = e.id
                     LEFT JOIN journal_setting st ON st.entry = e.id
                     LEFT JOIN journal_bundle bu ON bu.entry = e.id
                     LEFT JOIN journal_plugin pl ON pl.entry = e.id
                     LEFT JOIN journal_backup bk ON bk.entry = e.id
                     LEFT JOIN journal_backup_destination bd ON bd.entry = e.id
                     LEFT JOIN journal_objective ob ON ob.entry = e.id
                     LEFT JOIN journal_milestone mi ON mi.entry = e.id
                     LEFT JOIN journal_aura au ON au.entry = e.id
                     LEFT JOIN journal_spins sp ON sp.entry = e.id
                     LEFT JOIN journal_removed_stack rs ON rs.entry = e.id
                     LEFT JOIN inventory_removal ir ON ir.entry = e.id
                     LEFT JOIN journal_track_reset tr ON tr.entry = e.id
                     LEFT JOIN journal_season_launch sl ON sl.entry = e.id
                     LEFT JOIN journal_maintenance mn ON mn.entry = e.id
                     LEFT JOIN journal_season_mode sm ON sm.entry = e.id
                     LEFT JOIN announcement ann ON ann.id = e.announcement
                     LEFT JOIN journal_stray_announcement sa ON sa.entry = e.id
            """;

    /**
     * Returns the newest entries but alerts.
     * {@code id} breaks ties, as one transaction's entries share {@code occurred}.
     */
    @SqlQuery(ENTRIES + """
            WHERE e.level IS NULL
            ORDER BY e.occurred DESC, e.id DESC
            LIMIT :limit
            """)
    @RegisterRowMapper(AuditEntryMapper.class)
    List<AuditEntry> recent(@Bind("limit") int limit);

    @SqlQuery(ENTRIES + "WHERE e.id = :id")
    @RegisterRowMapper(AuditEntryMapper.class)
    Optional<AuditEntry> entry(@Bind("id") UUID id);

    @SqlQuery(ENTRIES + "WHERE e.id = ANY(:ids) AND e.level IS NULL")
    @RegisterRowMapper(AuditEntryMapper.class)
    List<AuditEntry> entries(@Bind("ids") UUID[] ids);
}
