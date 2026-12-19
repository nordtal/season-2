package eu.nordtal.season.database;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.network.SnapshotDirectory;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Holds what V1 grants each role: a needed statement goes through and an unneeded one is refused. */
class DatabaseRoleIntegrationTest {

    /** The SQLSTATE for "permission denied". */
    private static final String DENIED = "42501";

    private static final List<DatabaseRole> LOGINS = List.of(
            DatabaseRole.DISCORD_BOT,
            DatabaseRole.PROXY,
            DatabaseRole.LIMBO,
            DatabaseRole.HUNGER_GAMES,
            DatabaseRole.SMP,
            DatabaseRole.STEWARD);

    /** Only steward writes a setting. */
    private static final String WRITE_SETTING = "INSERT INTO setting_override_node (service, name, path, node, kind,"
            + " number) SELECT 'x', 'y', 'z', 0, 'NUMBER', 1 WHERE false";

    private static TestDatabase database;

    @BeforeAll
    static void freshDatabase() {
        database = TestDatabase.fresh();
    }

    private record Case(DatabaseRole role, String sql, boolean allowed) {}

    private static Case may(final DatabaseRole role, final String sql) {
        return new Case(role, sql, true);
    }

    /** Steward and the bot append to the journal and read it. Nobody changes or removes an entry. */
    private static List<Case> journal() {
        final List<Case> cases = new ArrayList<>();
        for (final DatabaseRole role : LOGINS) {
            final boolean journals = role == DatabaseRole.STEWARD || role == DatabaseRole.DISCORD_BOT;
            cases.add(new Case(
                    role, "INSERT INTO journal_entry (action, actor_kind) VALUES ('LINK', 'STEWARD')", journals));
            // The bot draws the card of an entry that steward wrote.
            cases.add(new Case(
                    role,
                    "SELECT e.id, b.days, r.kind, s.service, rr.archive, rp.artifact, p.reference FROM journal_entry e"
                            + " LEFT JOIN journal_booking b ON b.entry = e.id LEFT JOIN steward_inbox r ON r.id = e.run"
                            + " LEFT JOIN run_service s ON s.run = r.id LEFT JOIN steward_restore rr ON rr.request = r.id"
                            + " LEFT JOIN steward_remove_plugin rp ON rp.request = r.id"
                            + " LEFT JOIN payment_request p ON p.id = e.payment WHERE false",
                    journals));
            cases.add(mayNot(role, "UPDATE journal_entry SET subject = subject WHERE false"));
            cases.add(mayNot(role, "DELETE FROM journal_entry WHERE false"));
        }
        return cases;
    }

    private static Case mayNot(final DatabaseRole role, final String sql) {
        return new Case(role, sql, false);
    }

    @Test
    void everyRoleReachesWhatItOwnsAndReadsAndNothingElse() {
        final List<Case> cases = new ArrayList<>(List.of(
                may(DatabaseRole.PROXY, "UPDATE account_link SET mc_name = 'x' WHERE mc_uuid = gen_random_uuid()"),
                mayNot(DatabaseRole.PROXY, "UPDATE account_link SET discord_id = 'x' WHERE false"),
                // The proxy keeps the name of every login, and the bot reads it for the journal.
                may(
                        DatabaseRole.PROXY,
                        "INSERT INTO player_name (mc_uuid, mc_name, seen) SELECT gen_random_uuid(), 'x', now() WHERE false"),
                may(DatabaseRole.PROXY, "UPDATE player_name SET mc_name = 'x' WHERE false"),
                may(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM player_name"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE player_name SET mc_name = 'x' WHERE false"),
                mayNot(
                        DatabaseRole.PROXY,
                        "INSERT INTO steward_session (id, csrf, created_at, expires_at) VALUES ('x', 'y', now(), now())"),
                may(DatabaseRole.LIMBO, "SELECT count(*) FROM discord_user"),
                // Every server reads a player's aura with the rest of who they are.
                may(DatabaseRole.LIMBO, "SELECT count(*) FROM smp_player"),
                may(DatabaseRole.HUNGER_GAMES, "SELECT count(*) FROM smp_player"),
                mayNot(DatabaseRole.LIMBO, "INSERT INTO discord_user (discord_id) VALUES ('1')"),
                may(DatabaseRole.SMP, "UPDATE smp_player SET aura = 0 WHERE false"),
                mayNot(DatabaseRole.SMP, "INSERT INTO hg_event (game_id, type) VALUES (gen_random_uuid(), 'x')"),
                mayNot(DatabaseRole.SMP, "SELECT count(*) FROM hg_game"),
                may(DatabaseRole.HUNGER_GAMES, "INSERT INTO hg_event (game_id, type) VALUES (gen_random_uuid(), 'x')"),
                mayNot(DatabaseRole.HUNGER_GAMES, "UPDATE smp_player SET aura = 0 WHERE false"),
                may(DatabaseRole.STEWARD, "INSERT INTO steward_inbox (kind, actor_kind) VALUES ('UPDATE', 'HOST')"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM steward_inbox WHERE false"),
                mayNot(
                        DatabaseRole.STEWARD,
                        "INSERT INTO service_plugin (service, artifact, project_id, file_prefix, title)"
                                + " VALUES ('a', 'b', 'c', 'd', 'e')"),
                may(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM flyway_schema_history"),
                may(DatabaseRole.DISCORD_BOT, "UPDATE bot_inbox SET status = 'DONE' WHERE false"),
                mayNot(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO bot_inbox (kind, payload, actor_kind) VALUES ('REVOKE', '{}', 'HOST')"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO bot_inbox (kind, actor_kind) VALUES ('POST_ANNOUNCEMENT', 'STEWARD')"),
                mayNot(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM steward_session")));
        cases.addAll(stewardsOwnLoops());
        cases.addAll(perLoginRoles());
        cases.addAll(journal());
        cases.addAll(botPreviewPayload());
        cases.addAll(announcementPosts());
        cases.addAll(announcementEdits());
        cases.addAll(serverInboxes());
        cases.addAll(npcs());
        cases.addAll(bankInbox());
        cases.addAll(registration());
        cases.addAll(discordRoles());
        cases.addAll(commandTrees());
        cases.addAll(prism());
        cases.addAll(packBuildsAndOffers());
        cases.addAll(milestoneTrackState());
        assertAll(cases.stream().map(DatabaseRoleIntegrationTest::check));
    }

    /** Every login reads restart marks and cannot read plugin caches, and only Steward writes settings or marks. */
    private static List<Case> perLoginRoles() {
        final List<Case> cases = new ArrayList<>();
        for (final DatabaseRole role : LOGINS) {
            cases.add(mayNot(role, "SELECT count(*) FROM service_plugin"));
            cases.add(mayNot(role, "SELECT count(*) FROM plugin_file"));
            cases.add(new Case(role, WRITE_SETTING, role == DatabaseRole.STEWARD));
            cases.add(may(role, "SELECT count(*) FROM service_restart_mark"));
            cases.add(new Case(
                    role,
                    "INSERT INTO service_restart_mark (service, source_kind, source_key, actor_kind)"
                            + " SELECT 'smp', 'SETTING', 'smp/worlds', 'STEWARD' WHERE false",
                    role == DatabaseRole.STEWARD));
            cases.add(new Case(
                    role,
                    "UPDATE service_restart_mark SET marked_at = now() WHERE false",
                    role == DatabaseRole.STEWARD));
            cases.add(new Case(role, "DELETE FROM service_restart_mark WHERE false", role == DatabaseRole.STEWARD));
        }
        return cases;
    }

    /** Pack publications, attempts, reservations, process generations, and exact offers enforce least privilege. */
    private static List<Case> packBuildsAndOffers() {
        final String sha = "0123456789abcdef0123456789abcdef01234567";
        return List.of(
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_publication"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_build_attempt"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_build_lane"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_artifact_reservation"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM steward_live_swap"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_process_generation"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_offer"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM pack_offer_recipient"),
                may(DatabaseRole.STEWARD, "INSERT INTO pack_build_attempt (state) SELECT 'QUEUED' WHERE false"),
                may(DatabaseRole.STEWARD, "INSERT INTO steward_live_swap (request, source) VALUES (0, 'MANUAL')"),
                may(DatabaseRole.STEWARD, "UPDATE pack_offer SET resolved_at = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE pack_build_attempt SET state = 'FAILED' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE pack_build_lane SET input_error = 'x' WHERE false"),
                mayNot(
                        DatabaseRole.STEWARD,
                        "INSERT INTO pack_publication (kind, url, sha1) SELECT 'MAIN', 'https://x', '"
                                + sha
                                + "' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE pack_offer SET state = 'SENT' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM pack_offer WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO smp_process_generation (generation, effect_version)"
                                + " SELECT gen_random_uuid(), 1 WHERE false"),
                may(DatabaseRole.SMP, "UPDATE smp_process_generation SET active = false, ended_at = now() WHERE false"),
                mayNot(DatabaseRole.SMP, "DELETE FROM smp_process_generation WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "UPDATE pack_offer SET state = 'CLAIMED', refusal_reason = NULL, zero_offer_proved = false,"
                                + " audience_unknown = false, claimed_at = now(), completed_at = now() WHERE false"),
                mayNot(DatabaseRole.SMP, "UPDATE pack_offer SET main_sha1 = '" + sha + "' WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO pack_offer_recipient (offer_id, player_uuid, session_id, state)"
                                + " SELECT gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'POSSIBLE' WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "UPDATE pack_offer_recipient SET state = 'LOADED', main_status = 'LOADED', map_status = NULL,"
                                + " updated_at = now() WHERE false"),
                may(DatabaseRole.SMP, "UPDATE pack_artifact_reservation SET released_at = now() WHERE false"),
                mayNot(DatabaseRole.SMP, "DELETE FROM pack_artifact_reservation WHERE false"),
                mayNot(DatabaseRole.SMP, "INSERT INTO pack_build_attempt (state) SELECT 'QUEUED' WHERE false"),
                mayNot(DatabaseRole.PROXY, "INSERT INTO pack_build_attempt (state) SELECT 'QUEUED' WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE pack_offer SET resolved_at = now() WHERE false"));
    }

    /** Only smp writes its applied track snapshot and bootable pair; Steward reads only the applied projection. */
    private static List<Case> milestoneTrackState() {
        final List<Case> cases = new ArrayList<>(List.of(
                may(DatabaseRole.SMP, "INSERT INTO smp_track_state (id, reset_generation) SELECT true, 1 WHERE false"),
                may(DatabaseRole.SMP, "UPDATE smp_track_state SET reconcile_pending = true WHERE false"),
                may(DatabaseRole.SMP, "DELETE FROM smp_applied_milestone WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO smp_applied_milestone (key, ordinal, unlocks) SELECT 'a', 0, 'NOTHING' WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO smp_applied_milestone_region (milestone_key, ordinal, region)"
                                + " SELECT 'a', 0, 'r1' WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO smp_applied_objective (milestone_key, key, ordinal, type, target)"
                                + " SELECT 'a', 'o', 0, 'HAND_IN', 1 WHERE false"),
                may(
                        DatabaseRole.SMP,
                        "INSERT INTO smp_applied_setting_node (group_name, path, node, kind, string)"
                                + " SELECT 'milestones', 'milestones', 0, 'STRING', 'x' WHERE false"),
                may(DatabaseRole.SMP, "DELETE FROM smp_applied_setting_node WHERE false"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_track_state"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_applied_milestone"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_applied_milestone_region"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_applied_objective"),
                mayNot(DatabaseRole.STEWARD, "UPDATE smp_track_state SET reconcile_pending = false WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM smp_applied_milestone WHERE false"),
                mayNot(DatabaseRole.STEWARD, "SELECT count(*) FROM smp_applied_setting_node"),
                mayNot(
                        DatabaseRole.STEWARD,
                        "INSERT INTO smp_applied_setting_node (group_name, path, node, kind, string)"
                                + " SELECT 'milestones', 'milestones', 0, 'STRING', 'x' WHERE false"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO smp_complete_objective (request, key, milestone_key, reset_generation)"
                                + " VALUES (0, 'iron', 'm1', 1)"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO smp_unlock_milestone (request, key, reset_generation) VALUES (0, 'm1', 1)"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO journal_objective (entry, milestone, objective)"
                                + " SELECT gen_random_uuid(), 'm1', 'iron' WHERE false")));
        for (final DatabaseRole role :
                List.of(DatabaseRole.DISCORD_BOT, DatabaseRole.PROXY, DatabaseRole.LIMBO, DatabaseRole.HUNGER_GAMES)) {
            cases.add(mayNot(role, "SELECT count(*) FROM smp_track_state"));
            cases.add(mayNot(role, "SELECT count(*) FROM smp_applied_milestone"));
            cases.add(mayNot(role, "SELECT count(*) FROM smp_applied_milestone_region"));
            cases.add(mayNot(role, "SELECT count(*) FROM smp_applied_objective"));
            cases.add(mayNot(role, "SELECT count(*) FROM smp_applied_setting_node"));
        }
        return cases;
    }

    /** Steward writes private test payloads; the bot and Steward only read them, and nobody edits or deletes them. */
    private static List<Case> botPreviewPayload() {
        final String insert =
                "INSERT INTO bot_preview_payload (request, person, language, payload) VALUES (0, '1', 'en', '{}')";
        return List.of(
                may(DatabaseRole.STEWARD, insert),
                may(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM bot_preview_payload"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM bot_preview_payload"),
                mayNot(DatabaseRole.DISCORD_BOT, insert),
                mayNot(DatabaseRole.SMP, insert),
                mayNot(DatabaseRole.STEWARD, "UPDATE bot_preview_payload SET payload = '{}' WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE bot_preview_payload SET payload = '{}' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM bot_preview_payload WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM bot_preview_payload WHERE false"));
    }

    /** Steward queues announcement posts; the bot records attempts and outcomes. Nobody deletes posts. */
    private static List<Case> announcementPosts() {
        final String insertPost = "INSERT INTO announcement_post (announcement, language, channel, state, legacy)"
                + " SELECT 0, 'en', '1', 'PENDING', true WHERE false";
        final String insertAttempt = "INSERT INTO announcement_post_attempt (post, holder, history_floor)"
                + " SELECT 0, gen_random_uuid(), '1' WHERE false";
        final String insertLangRequest = "INSERT INTO bot_post_announcement_language (request, post) VALUES (0, 0)";
        return List.of(
                may(DatabaseRole.STEWARD, insertPost),
                may(DatabaseRole.DISCORD_BOT, insertPost),
                mayNot(DatabaseRole.SMP, insertPost),
                may(DatabaseRole.STEWARD, "UPDATE announcement_post SET state = 'ABSENT', settled = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE announcement_post SET message_id = '1' WHERE false"),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "UPDATE announcement_post SET state = 'POSTED', message_id = '1', settled = now() WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE announcement_post SET request = NULL WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM announcement_post WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM announcement_post WHERE false"),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO announcement_channel (announcement, language, channel)"
                                + " SELECT 0, 'en', '1' WHERE false"
                                + " ON CONFLICT (announcement, language) DO UPDATE SET channel = EXCLUDED.channel"),
                may(DatabaseRole.DISCORD_BOT, insertAttempt),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "UPDATE announcement_post_attempt SET finished = now(), result = 'POSTED' WHERE false"),
                mayNot(DatabaseRole.STEWARD, insertAttempt),
                mayNot(DatabaseRole.STEWARD, "UPDATE announcement_post_attempt SET finished = now() WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM announcement_post_attempt WHERE false"),
                may(DatabaseRole.STEWARD, insertLangRequest),
                mayNot(DatabaseRole.DISCORD_BOT, insertLangRequest),
                may(DatabaseRole.STEWARD, "UPDATE bot_inbox SET status = 'CANCELLED', finished = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE bot_inbox SET started = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE bot_inbox SET kind = 'REVOKE' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE bot_inbox SET outcome = '{}' WHERE false"),
                may(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM bot_post_announcement_language"),
                may(DatabaseRole.DISCORD_BOT, "UPDATE announcement SET sent = coalesce(sent, now()) WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE announcement SET document = '{}' WHERE false"),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO journal_stray_announcement (entry, channel, channel_name, message_id)"
                                + " SELECT gen_random_uuid(), '1', 'announcements', '2' WHERE false"),
                mayNot(DatabaseRole.SMP, "SELECT count(*) FROM journal_stray_announcement"));
    }

    /** Steward queues announcement edits; the bot records execution and observed Discord state. */
    private static List<Case> announcementEdits() {
        final String insertEdit = "INSERT INTO announcement_edit (announcement, language, channel, message_id,"
                + " revision, actor_kind, state) SELECT 0, 'en', '1', '2', 0, 'STEWARD', 'PENDING' WHERE false";
        final String insertEditRequest = "INSERT INTO bot_edit_announcement (request, announcement, revision)"
                + " SELECT 0, 0, NULL WHERE false";
        return List.of(
                may(DatabaseRole.STEWARD, insertEdit),
                mayNot(DatabaseRole.DISCORD_BOT, insertEdit),
                mayNot(DatabaseRole.SMP, insertEdit),
                may(
                        DatabaseRole.STEWARD,
                        "UPDATE announcement_edit SET state = 'SUPERSEDED', settled = now(), next_check = NULL"
                                + " WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE announcement_edit SET holder = gen_random_uuid() WHERE false"),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "UPDATE announcement_edit SET state = 'APPLIED', holder = gen_random_uuid(),"
                                + " discord_edited_at = now(), claimed = now(), settled = now() WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE announcement_edit SET revision = 1 WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM announcement_edit WHERE false"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM announcement_edit WHERE false"),
                may(DatabaseRole.STEWARD, insertEditRequest),
                mayNot(DatabaseRole.DISCORD_BOT, insertEditRequest),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "UPDATE announcement_channel SET observed_state = 'PRESENT', observed_revision = NULL,"
                                + " observed_at = now(), observed_discord_edited_at = now(),"
                                + " observed_started_at = now(), readback_requested_at = NULL WHERE false"),
                mayNot(
                        DatabaseRole.DISCORD_BOT,
                        "UPDATE announcement_channel SET approved_edit_revision = NULL WHERE false"),
                may(
                        DatabaseRole.STEWARD,
                        "UPDATE announcement_channel SET approved_edit_revision = NULL,"
                                + " readback_requested_at = now() WHERE false"));
    }

    /** Prism runs inside smp and makes its own tables and functions in its schema, and nowhere else. */
    private static List<Case> prism() {
        final List<Case> cases = new ArrayList<>(List.of(
                may(DatabaseRole.SMP, "CREATE TABLE prism.prism_probe (id int)"),
                may(DatabaseRole.SMP, "CREATE FUNCTION prism.prism_probe() RETURNS int LANGUAGE sql AS 'SELECT 1'"),
                mayNot(DatabaseRole.SMP, "CREATE TABLE public.prism_probe (id int)")));
        for (final DatabaseRole role : LOGINS) {
            if (role != DatabaseRole.SMP) {
                cases.add(mayNot(role, "CREATE TABLE prism.prism_probe (id int)"));
            }
        }
        return cases;
    }

    /** What steward writes on its own clock: the curves, the payment poll and bookings. It deletes from no inbox. */
    private static List<Case> stewardsOwnLoops() {
        return List.of(
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO metric_sample (subject, metric, resolution, at, value)"
                                + " SELECT 'host', 'x', 'RAW', now(), 1 WHERE false"),
                may(DatabaseRole.STEWARD, "DELETE FROM metric_sample WHERE false"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO payment_gateway (state) SELECT 'ON' WHERE false"
                                + " ON CONFLICT (id) DO UPDATE SET state = excluded.state"),
                may(DatabaseRole.STEWARD, "UPDATE payment_request SET status = 'EXPIRED' WHERE false"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO access_grant (discord_id, valid_from, valid_until, source)"
                                + " SELECT 'x', now(), now(), 'PURCHASE' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM access_grant WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM smp_inbox WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM bank_inbox WHERE false"));
    }

    /** The bot raises an alert and reads it back for its card. Only steward routes them. */
    @Test
    void theBotRaisesAlertsAndOnlyStewardRoutesThem() {
        final String measure = "INSERT INTO alert_measure (entry, position, gauge, subject)"
                + " SELECT id, 0, 'DISK_PERCENT', 'disk' FROM journal_entry WHERE false";
        final String route = "UPDATE journal_entry SET routed = now() WHERE false";
        assertAll(Stream.of(
                        may(DatabaseRole.DISCORD_BOT, measure),
                        may(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM alert_measure"),
                        mayNot(DatabaseRole.SMP, measure),
                        may(DatabaseRole.STEWARD, route),
                        mayNot(DatabaseRole.DISCORD_BOT, route),
                        mayNot(DatabaseRole.STEWARD, "UPDATE journal_entry SET level = 'OK' WHERE false"),
                        may(DatabaseRole.STEWARD, "DELETE FROM steward_alert_preference WHERE false"),
                        mayNot(DatabaseRole.DISCORD_BOT, "SELECT count(*) FROM steward_alert_preference"))
                .map(DatabaseRoleIntegrationTest::check));
    }

    /** The Discord roles the bot found belong to the bot. */
    private static List<Case> discordRoles() {
        return List.of(
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO discord_role (role_key, role_id) SELECT 'x', '1' WHERE false"),
                may(DatabaseRole.DISCORD_BOT, "DELETE FROM discord_role WHERE false"),
                mayNot(DatabaseRole.STEWARD, "SELECT count(*) FROM discord_role"),
                mayNot(DatabaseRole.SMP, "SELECT count(*) FROM discord_role"));
    }

    /** The bot writes the guild channels. Steward only reads them. */
    @Test
    void theBotPublishesTheGuildsChannelsAndOnlyStewardReadsThem() {
        assertAll(guildChannels().stream().map(DatabaseRoleIntegrationTest::check));
    }

    @Test
    void theBotPublishesTheGuildsRolesAndOnlyStewardReadsThem() {
        assertAll(guildRoles().stream().map(DatabaseRoleIntegrationTest::check));
    }

    private static List<Case> guildChannels() {
        return List.of(
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO guild_channels (guild_id, channels, published) SELECT '1', '[]', now() WHERE false"
                                + " ON CONFLICT (guild_id) DO UPDATE SET channels = '[]', published = now()"),
                mayNot(DatabaseRole.DISCORD_BOT, "SELECT channels FROM guild_channels"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM guild_channels WHERE false"),
                may(DatabaseRole.STEWARD, "SELECT channels FROM guild_channels"),
                mayNot(DatabaseRole.STEWARD, "UPDATE guild_channels SET channels = '[]' WHERE false"),
                mayNot(DatabaseRole.SMP, "SELECT channels FROM guild_channels"));
    }

    private static List<Case> guildRoles() {
        return List.of(
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO guild_roles (guild_id, roles, published) SELECT '1', '[]', now() WHERE false"
                                + " ON CONFLICT (guild_id) DO UPDATE SET roles = '[]', published = now()"),
                mayNot(DatabaseRole.DISCORD_BOT, "SELECT roles FROM guild_roles"),
                mayNot(DatabaseRole.DISCORD_BOT, "DELETE FROM guild_roles WHERE false"),
                may(DatabaseRole.STEWARD, "SELECT roles FROM guild_roles"),
                mayNot(DatabaseRole.STEWARD, "UPDATE guild_roles SET roles = '[]' WHERE false"),
                mayNot(DatabaseRole.SMP, "SELECT roles FROM guild_roles"));
    }

    /** Each server writes its command tree and reads none. Steward only reads. */
    private static List<Case> commandTrees() {
        final String upsert = "INSERT INTO command_tree (server, tree, published) SELECT 'x', '{}', now() WHERE false"
                + " ON CONFLICT (server) DO UPDATE SET tree = '{}', published = now()";
        final List<Case> cases = new ArrayList<>();
        for (final DatabaseRole server :
                List.of(DatabaseRole.PROXY, DatabaseRole.LIMBO, DatabaseRole.HUNGER_GAMES, DatabaseRole.SMP)) {
            cases.add(may(server, upsert));
            cases.add(mayNot(server, "SELECT tree FROM command_tree"));
            cases.add(mayNot(server, "DELETE FROM command_tree WHERE false"));
        }
        cases.add(may(DatabaseRole.STEWARD, "SELECT server, tree, published FROM command_tree"));
        cases.add(mayNot(DatabaseRole.STEWARD, upsert));
        cases.add(mayNot(DatabaseRole.DISCORD_BOT, upsert));
        cases.add(mayNot(DatabaseRole.DISCORD_BOT, "SELECT tree FROM command_tree"));
        return cases;
    }

    /** The bot writes the registration and the game moves only its state. */
    private static List<Case> registration() {
        return List.of(
                may(DatabaseRole.DISCORD_BOT, "INSERT INTO registration (game) SELECT 'hunger-games' WHERE false"),
                may(DatabaseRole.DISCORD_BOT, "UPDATE team_member SET state = 'ACCEPTED' WHERE false"),
                mayNot(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO hg_game (registration_id) SELECT gen_random_uuid() WHERE false"),
                mayNot(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO hg_ready (member_id) SELECT gen_random_uuid() WHERE false"),
                may(DatabaseRole.HUNGER_GAMES, "UPDATE registration SET state = 'CLOSED' WHERE false"),
                mayNot(DatabaseRole.HUNGER_GAMES, "UPDATE registration SET game = 'x' WHERE false"),
                mayNot(
                        DatabaseRole.HUNGER_GAMES,
                        "INSERT INTO team (registration_id, name) SELECT gen_random_uuid(), 'x' WHERE false"),
                mayNot(DatabaseRole.HUNGER_GAMES, "UPDATE team_member SET state = 'ACCEPTED' WHERE false"),
                may(
                        DatabaseRole.HUNGER_GAMES,
                        "INSERT INTO hg_game (registration_id) SELECT gen_random_uuid() WHERE false"),
                may(DatabaseRole.HUNGER_GAMES, "INSERT INTO hg_ready (member_id) SELECT gen_random_uuid() WHERE false"),
                may(DatabaseRole.HUNGER_GAMES, "UPDATE hg_team_colour SET colour_rgb = 0 WHERE false"),
                may(DatabaseRole.PROXY, "SELECT count(*) FROM team_member"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM hg_ready"),
                mayNot(DatabaseRole.SMP, "SELECT count(*) FROM registration"));
    }

    /** The bot and steward ask the inbox of the bank. Only steward claims. */
    private static List<Case> bankInbox() {
        return List.of(
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO bank_inbox (kind, actor_kind) VALUES ('CANCEL_TAB', 'HOST')"),
                mayNot(DatabaseRole.DISCORD_BOT, "UPDATE bank_inbox SET status = 'DONE' WHERE false"),
                may(DatabaseRole.STEWARD, "INSERT INTO bank_inbox (kind, actor_kind) VALUES ('CANCEL_TAB', 'HOST')"),
                may(DatabaseRole.STEWARD, "UPDATE bank_inbox SET status = 'DONE' WHERE false"),
                may(
                        DatabaseRole.DISCORD_BOT,
                        "INSERT INTO bank_open_tab (request, payment) VALUES (0, gen_random_uuid())"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO bank_cancel_tab (request, payment) VALUES (0, gen_random_uuid())"),
                mayNot(DatabaseRole.SMP, "INSERT INTO bank_open_tab (request, payment) VALUES (0, gen_random_uuid())"));
    }

    /** Steward places NPCs and smp spawns them. smp alone remembers who skips a dialogue. */
    private static List<Case> npcs() {
        return List.of(
                may(DatabaseRole.STEWARD, "UPDATE npc SET pitch = 1 WHERE false"),
                may(DatabaseRole.STEWARD, "DELETE FROM npc_equipment WHERE false"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM npc_dialogue_version"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO npc_skin (id, model, png, actor_kind, created) "
                                + "VALUES ('00000000-0000-0000-0000-000000000001', 'CLASSIC', '\\x00', 'STEWARD', now())"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO npc_artwork (id, png, actor_kind, created) "
                                + "VALUES ('00000000-0000-0000-0000-000000000001', '\\x00', 'STEWARD', now())"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM npc_artwork WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE npc_artwork SET png = png WHERE false"),
                may(DatabaseRole.STEWARD, "SELECT count(*) FROM npc_menu"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM npc_menu WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE npc_dialogue_version SET saved = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "DELETE FROM npc_skip WHERE false"),
                may(DatabaseRole.SMP, "SELECT count(*) FROM npc"),
                may(DatabaseRole.SMP, "SELECT count(*) FROM npc_skin"),
                may(DatabaseRole.SMP, "SELECT npcs, artworks FROM pack_build WHERE false"),
                may(DatabaseRole.SMP, "SELECT count(*) FROM npc_menu"),
                may(DatabaseRole.SMP, "DELETE FROM npc_menu WHERE false"),
                may(DatabaseRole.SMP, "DELETE FROM npc_skip WHERE false"),
                mayNot(DatabaseRole.SMP, "UPDATE npc SET pitch = 1 WHERE false"),
                may(DatabaseRole.SMP, "SELECT count(*) FROM npc_artwork"),
                mayNot(DatabaseRole.SMP, "SELECT count(*) FROM npc_dialogue_version"));
    }

    /** Every server with an inbox claims its own. Steward writes into each. */
    private static List<Case> serverInboxes() {
        return List.of(
                mayNot(
                        DatabaseRole.SMP,
                        "INSERT INTO hunger_games_inbox (kind, actor_kind) VALUES ('START_GAME', 'HOST')"),
                may(DatabaseRole.SMP, "UPDATE smp_inbox SET status = 'DONE' WHERE false"),
                mayNot(DatabaseRole.SMP, "UPDATE hunger_games_inbox SET status = 'DONE' WHERE false"),
                may(DatabaseRole.HUNGER_GAMES, "UPDATE hunger_games_inbox SET status = 'DONE' WHERE false"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO hunger_games_inbox (kind, actor_kind) VALUES ('START_GAME', 'HOST')"),
                may(
                        DatabaseRole.STEWARD,
                        "INSERT INTO smp_inbox (kind, actor_kind) VALUES ('UNLOCK_MILESTONE', 'HOST')"),
                may(DatabaseRole.STEWARD, "INSERT INTO smp_unlock_milestone (request, key) VALUES (0, 'a')"),
                may(DatabaseRole.STEWARD, "INSERT INTO smp_complete_objective (request, key) VALUES (0, 'a')"),
                may(DatabaseRole.STEWARD, "INSERT INTO hunger_games_start_game (request, confirmed) VALUES (0, true)"),
                may(DatabaseRole.SMP, "SELECT count(*) FROM smp_unlock_milestone"),
                mayNot(DatabaseRole.SMP, "INSERT INTO smp_unlock_milestone (request, key) VALUES (0, 'a')"),
                may(DatabaseRole.HUNGER_GAMES, "SELECT count(*) FROM hunger_games_start_game"),
                // Steward withdraws its own take-in, so it moves an smp row's status and nothing else.
                may(DatabaseRole.STEWARD, "UPDATE smp_inbox SET status = 'CANCELLED', finished = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE smp_inbox SET kind = 'SET_AURA' WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE smp_inbox SET outcome = '{}' WHERE false"),
                // It withdraws a question it asked hunger-games the same way, such as a timed-out settings trial.
                may(
                        DatabaseRole.STEWARD,
                        "UPDATE hunger_games_inbox SET status = 'CANCELLED', finished = now() WHERE false"),
                mayNot(DatabaseRole.STEWARD, "UPDATE hunger_games_inbox SET kind = 'START_GAME' WHERE false"),
                mayNot(
                        DatabaseRole.PROXY,
                        "INSERT INTO smp_inbox (kind, actor_kind) VALUES ('UNLOCK_MILESTONE', 'HOST')"),
                mayNot(
                        DatabaseRole.LIMBO,
                        "INSERT INTO hunger_games_inbox (kind, actor_kind) VALUES ('START_GAME', 'HOST')"));
    }

    private static Executable check(final Case c) {
        return () -> assertEquals(
                c.allowed(),
                allowed(c.role(), c.sql()),
                c.role().roleName() + (c.allowed() ? " may: " : " may not: ") + c.sql());
    }

    /** Runs the statement, rolls it back and counts any failure but a refused permission as allowed. */
    private static boolean allowed(final DatabaseRole role, final String sql) throws SQLException {
        try (Connection connection = database.dataSourceAs(role).getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
                return true;
            } catch (final SQLException refused) {
                return !DENIED.equals(refused.getSQLState());
            } finally {
                connection.rollback();
            }
        }
    }

    /** The bot names its status channels and the proxy its MOTD from one query. */
    @Test
    void everyProcessThatNamesTheNetworkReadsTheSnapshotUnderItsOwnRole() {
        assertAll(List.of(DatabaseRole.DISCORD_BOT, DatabaseRole.PROXY).stream()
                .map(role -> (Executable) () -> assertDoesNotThrow(
                        () -> SnapshotDirectory.using(database.dataSourceAs(role))
                                .snapshot(),
                        role.name())));
    }

    /** The service each login publishes its setting groups under. */
    private static final Map<DatabaseRole, String> SETTING_OWNERS = Map.of(
            DatabaseRole.DISCORD_BOT, "discord-bot",
            DatabaseRole.PROXY, "proxy",
            DatabaseRole.LIMBO, "limbo",
            DatabaseRole.HUNGER_GAMES, "hunger-games",
            DatabaseRole.SMP, "smp",
            DatabaseRole.STEWARD, "steward");

    /** A leaked password changes no other service's setting groups, while steward alone writes the network's. */
    @Test
    void aServiceWritesOnlyItsOwnSettingGroupsWhileStewardAlsoWritesTheNetworks() throws SQLException {
        final List<String> services = new ArrayList<>(SETTING_OWNERS.values());
        services.add("network");
        services.add("steward-agent");
        try (Connection owner = database.dataSource().getConnection();
                Statement statement = owner.createStatement()) {
            for (final String service : services) {
                statement.execute(publish(service, "probe-held"));
                statement.execute(publishEnv(service, "probe-held", "held-path"));
            }
        }
        final List<Executable> checks = new ArrayList<>();
        for (final Map.Entry<DatabaseRole, String> login : SETTING_OWNERS.entrySet()) {
            for (final String service : services) {
                final DatabaseRole role = login.getKey();
                final boolean own =
                        service.equals(login.getValue()) || (role == DatabaseRole.STEWARD && service.equals("network"));
                checks.add(() -> assertEquals(
                        own, allowed(role, publish(service, "probe")), role.roleName() + " publishes " + service));
                checks.add(() -> assertEquals(
                        own ? 1 : 0,
                        updated(
                                role,
                                "UPDATE setting_group SET problem = 'x' WHERE service = '" + service + "'"
                                        + " AND name = 'probe-held'"),
                        role.roleName() + " marks a problem of " + service));
                checks.add(() -> assertEquals(
                        own,
                        allowed(role, publishEnv(service, "probe-held", "probe-path")),
                        role.roleName() + " publishes env of " + service));
                checks.add(() -> assertEquals(
                        own ? 1 : 0,
                        updated(
                                role,
                                "UPDATE setting_group_env SET variable = 'X' WHERE service = '" + service + "'"
                                        + " AND name = 'probe-held' AND path = 'held-path'"),
                        role.roleName() + " updates env of " + service));
                checks.add(() -> assertEquals(
                        own ? 1 : 0,
                        updated(
                                role,
                                "DELETE FROM setting_group_env WHERE service = '" + service + "'"
                                        + " AND name = 'probe-held' AND path = 'held-path'"),
                        role.roleName() + " deletes env of " + service));
            }
        }
        assertAll(checks);
    }

    private static String publish(final String service, final String name) {
        return "INSERT INTO setting_group (service, name, schema, defaults, environment, live, published)"
                + " VALUES ('" + service + "', '" + name + "', '{}', '{}', '{}', false, now())"
                + " ON CONFLICT (service, name) DO UPDATE SET published = excluded.published";
    }

    private static String publishEnv(final String service, final String name, final String path) {
        return "INSERT INTO setting_group_env (service, name, path, variable, value)"
                + " VALUES ('" + service + "', '" + name + "', '" + path + "', 'VAR', '\"val\"')"
                + " ON CONFLICT (service, name, path) DO UPDATE SET variable = excluded.variable";
    }

    /** Runs the statement, rolls it back and returns how many rows it changed. */
    private static int updated(final DatabaseRole role, final String sql) throws SQLException {
        try (Connection connection = database.dataSourceAs(role).getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                return statement.executeUpdate(sql);
            } finally {
                connection.rollback();
            }
        }
    }

    /** pg_dump reads every table with row security off, which fails for a role that a policy would filter. */
    @Test
    void theBackupRoleReadsPastEveryRowPolicy() {
        assertEquals(
                "",
                database.socketAs(DatabaseRole.BACKUP, "SET row_security = off; SELECT count(*) FROM setting_group"));
    }

    /** A cluster restored from a dump holds no role attribute, so provisioning alone lets pg_dump pass the policies. */
    @Test
    void provisioningLetsTheBackupRoleAloneBypassRowSecurity() throws SQLException {
        final String prefix = "provisioned_" + UUID.randomUUID().toString().substring(0, 8) + "_";
        final Map<DatabaseRole, String> passwords = new EnumMap<>(DatabaseRole.class);
        for (final DatabaseRole role : DatabaseRole.values()) {
            if (role.hasPassword()) {
                passwords.put(role, role.key());
            }
        }
        try (Connection owner = database.dataSource().getConnection();
                Statement statement = owner.createStatement()) {
            try {
                DatabaseRole.provision(database.dataSource(), prefix, passwords);
                final List<String> bypassing = new ArrayList<>();
                try (ResultSet row = statement.executeQuery(
                        "SELECT rolname FROM pg_roles WHERE rolbypassrls AND rolname LIKE '" + prefix + "%'")) {
                    while (row.next()) {
                        bypassing.add(row.getString(1));
                    }
                }
                assertEquals(List.of(DatabaseRole.BACKUP.roleName(prefix)), bypassing);
            } finally {
                for (final DatabaseRole role : DatabaseRole.values()) {
                    statement.execute("DROP ROLE IF EXISTS " + role.roleName(prefix));
                }
            }
        }
    }

    @Test
    void theBackupRoleReadsEverythingThroughTheSocketAndWritesNothing() {
        assertEquals("", database.socketAs(DatabaseRole.BACKUP, "SELECT count(*) FROM steward_session"));
        assertTrue(database.socketAs(DatabaseRole.BACKUP, "DELETE FROM steward_session WHERE false")
                .contains("permission denied"));
    }

    @Test
    void thePlaceholdersNameEveryRoleOnceUnderTheGivenPrefix() {
        final Map<String, String> named = DatabaseRole.placeholders("scratch_");
        assertEquals(DatabaseRole.values().length, named.size());
        assertEquals("scratch_hunger_games", named.get("role_hunger_games"));
    }
}
