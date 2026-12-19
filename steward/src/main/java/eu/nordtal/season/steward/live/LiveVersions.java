package eu.nordtal.season.steward.live;

import java.time.Instant;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/** Lightweight version queries for {@link LiveFeed} topics, reading row counts and {@code xmin} watermarks. */
public final class LiveVersions {

    private final Jdbi jdbi;

    public LiveVersions(final DataSource dataSource) {
        this.jdbi = Jdbi.create(dataSource);
    }

    /** Returns a version token that changes when any run, run step or service hold changes. */
    public String runs() {
        return query("""
                SELECT (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM steward_inbox)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM run_step)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM service_hold)
                """);
    }

    /** Returns a version token that changes when any member, link, playtime, SMP, access or payment row changes. */
    public String people() {
        return query("""
                SELECT (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM discord_user)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM access_grant)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM payment_request)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM account_link)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM player_playtime)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM smp_player)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM smp_spin)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM online_player)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM player_last_seen)
                """);
    }

    /** Returns the next access start or expiry that can change the roster. */
    public @Nullable Instant nextAccessBoundary() {
        return jdbi.withHandle(
                handle -> handle.createQuery("""
                        SELECT min(boundary) FROM access_grant
                        CROSS JOIN LATERAL (VALUES (valid_from), (valid_until)) dates(boundary)
                        WHERE revoked IS NULL AND boundary > now()
                        """).mapTo(Instant.class).findOne().orElse(null));
    }

    /** Returns a version token that changes when any NPC row changes. */
    public String npcs() {
        return query("SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM npc");
    }

    /** Returns a version token that changes when any announcement, target, post, edit or template changes. */
    public String announcements() {
        return query("""
                SELECT (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM announcement)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM announcement_channel)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM announcement_post)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM announcement_edit)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM announcement_template)
                """);
    }

    /** Returns the revision of content overrides and their rendering settings. */
    public String content() {
        return query("""
                SELECT (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM message_override)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM document_override)
                    || '|' || (SELECT coalesce(max(id), 0) FROM admin_block_version)
                    || '|' || (SELECT coalesce(max(xmin::text::bigint), 0) || ':' || count(*) FROM setting_override_node)
                """);
    }

    /** Returns a version token that changes when a new raw metric sample is recorded. */
    public String metrics() {
        return query("SELECT coalesce(max(at)::text, '') FROM metric_sample WHERE resolution = 'RAW'");
    }

    private String query(final String sql) {
        return jdbi.withHandle(
                handle -> handle.createQuery(sql).mapTo(String.class).one());
    }
}
