BEGIN;
SELECT pg_advisory_xact_lock(hashtext('nordtal-test fixtures'));

DO $seed$
DECLARE
    seed_time timestamptz := date_trunc('minute', now());
    update_run bigint;
    failed_run bigint;
    backup_run bigint;
    paid_id uuid;
BEGIN
    IF shobj_description((SELECT oid FROM pg_database WHERE datname = current_database()), 'pg_database') = 'nordtal-test fixtures' THEN
        RETURN;
    END IF;

    CREATE TEMP TABLE test_players ON COMMIT DROP AS
    SELECT n, (9000000000000000000 + n)::text AS discord_id,
           md5('nordtal-test player ' || n)::uuid AS mc_uuid, given || family AS mc_name,
           given || ' ' || family AS display_name
    FROM unnest(ARRAY['Mara', 'Niko', 'Jo', 'Linn', 'Emil', 'Iris'],
                ARRAY['Birch', 'Kestrel', 'Brook', 'Flint', 'Wren', 'Pine']) WITH ORDINALITY AS names(given, family, n);

    INSERT INTO discord_user (discord_id, locale, member_state, donor, discord_username, discord_display_name,
                              discord_username_updated, discord_display_name_updated)
    SELECT discord_id, CASE WHEN n % 2 = 0 THEN 'de' ELSE 'en' END,
           CASE n WHEN 5 THEN 'LEFT' WHEN 6 THEN 'BANNED' ELSE 'MEMBER' END,
           n = 2, lower(mc_name), display_name, seed_time, seed_time
    FROM test_players;

    INSERT INTO account_link (discord_id, mc_uuid, linked, mc_name, mc_name_updated)
    SELECT discord_id, mc_uuid, seed_time - interval '24 days', mc_name, seed_time - interval '1 day' * n
    FROM test_players WHERE n <> 4;

    INSERT INTO player_name (mc_uuid, mc_name, seen)
    SELECT mc_uuid, mc_name, mc_name_updated FROM account_link JOIN test_players USING (discord_id, mc_uuid, mc_name);

    INSERT INTO player_last_seen (mc_uuid, seen)
    SELECT mc_uuid, seed_time - interval '1 day' * n FROM test_players WHERE n <> 4;

    INSERT INTO player_playtime (discord_id, seconds, updated)
    SELECT discord_id, (7 - n) * 12300, seed_time - interval '1 day' * n
    FROM test_players WHERE n <> 4;

    INSERT INTO payment_request (reference, discord_id, days, amount_cents, donation_cents, status, created,
                                 expires, settled, matched_cents, matched_by)
    SELECT 'TEST-' || lpad(n::text, 4, '0'), discord_id, CASE WHEN n = 2 THEN 90 ELSE 30 END,
           CASE WHEN n = 2 THEN 1200 ELSE 400 END, CASE WHEN n = 2 THEN 200 ELSE 0 END,
           fixtures.status, seed_time - interval '1 day' * fixtures.age,
           seed_time - interval '1 day' * fixtures.age + interval '14 days',
           CASE WHEN n = 2 THEN seed_time - interval '12 days' END,
           CASE WHEN n = 2 THEN 1200 END, CASE WHEN n = 2 THEN 'MANUAL' END
    FROM test_players JOIN (VALUES (1, 'OPEN', 1), (2, 'PAID', 13), (3, 'EXPIRED', 20),
                                   (4, 'CANCELLED', 4), (5, 'SUPERSEDED', 7)) AS fixtures(n, status, age) USING (n);

    SELECT id INTO STRICT paid_id FROM payment_request WHERE reference = 'TEST-0002';
    INSERT INTO access_grant (discord_id, valid_from, valid_until, source, payment_request_id, revoked, created)
    SELECT discord_id, seed_time + interval '1 day' * access.starts, seed_time + interval '1 day' * access.ends,
           CASE WHEN n = 2 THEN 'PURCHASE' ELSE 'ADMIN' END, CASE WHEN n = 2 THEN paid_id END,
           CASE WHEN n = 6 THEN seed_time - interval '3 days' END, seed_time - interval '12 days'
    FROM test_players JOIN (VALUES (1, -8, 22), (2, -12, 78), (3, -34, -4), (5, 5, 35), (6, -7, 23))
         AS access(n, starts, ends) USING (n);

    UPDATE season_state SET launch = seed_time - interval '24 days', mode = 'SMP', updated = seed_time;

    INSERT INTO steward_inbox (kind, status, actor_kind, requested, scheduled_for, started, finished, stage)
    VALUES ('UPDATE', 'DONE', 'HOST', seed_time - interval '6 days', seed_time - interval '6 days',
            seed_time - interval '6 days', seed_time - interval '6 days' + interval '90 seconds', 'DONE')
    RETURNING id INTO update_run;

    INSERT INTO steward_inbox (kind, status, actor_kind, requested, scheduled_for, started, finished, stage)
    VALUES ('UPDATE', 'FAILED', 'HOST', seed_time - interval '4 days', seed_time - interval '4 days',
            seed_time - interval '4 days', seed_time - interval '4 days' + interval '35 seconds', 'FAILED')
    RETURNING id INTO failed_run;

    INSERT INTO steward_inbox (kind, status, actor_kind, requested, scheduled_for, started, finished, stage)
    VALUES ('BACKUP', 'DONE', 'STEWARD', seed_time - interval '1 day', seed_time - interval '1 day',
            seed_time - interval '1 day', seed_time - interval '1 day' + interval '24 seconds', 'DONE')
    RETURNING id INTO backup_run;

    INSERT INTO steward_update (request, replaces_local) VALUES (update_run, false), (failed_run, false);
    INSERT INTO run_service (run, service, moving, named)
    VALUES (update_run, 'smp', true, true), (failed_run, 'smp', true, true), (backup_run, 'smp', false, false);

    INSERT INTO run_step (run, seq, step, service, started, finished, outcome, reason, exit_code)
    SELECT i.id, steps.seq, steps.step, steps.service, i.started + interval '1 second' * steps.begins,
           i.started + interval '1 second' * steps.ends, steps.outcome, steps.reason, steps.exit_code
    FROM (VALUES (update_run, 1, 'RESOLVE', 'smp', 0, 4, 'DONE', NULL, NULL::int),
                 (update_run, 2, 'STOP', 'smp', 4, 20, 'DONE', NULL, NULL),
                 (update_run, 3, 'INSTALL', 'smp', 20, 42, 'DONE', NULL, NULL),
                 (update_run, 4, 'START', 'smp', 42, 84, 'DONE', NULL, NULL),
                 (update_run, 5, 'VERIFY', 'smp', 84, 90, 'DONE', NULL, NULL),
                 (failed_run, 1, 'RESOLVE', 'smp', 0, 35, 'FAILED', 'TOOL_FAILED', 1),
                 (backup_run, 1, 'ROOM_CHECK', NULL, 0, 1, 'DONE', NULL, NULL),
                 (backup_run, 2, 'DUMP_DATABASE', NULL, 1, 24, 'DONE', NULL, NULL))
         AS steps(run, seq, step, service, begins, ends, outcome, reason, exit_code)
    JOIN steward_inbox i ON i.id = steps.run;

    INSERT INTO run_change (step, artefact, version_from, version_to)
    SELECT id, 'smp', '2.0.0-test.1', '2.0.0-test.2' FROM run_step WHERE run = update_run AND step = 'INSTALL';

    INSERT INTO journal_entry (occurred, action, actor_kind, subject, mc_uuid)
    SELECT seed_time - interval '24 days' + interval '10 minutes' * n, 'LINK', 'BOT', discord_id, mc_uuid
    FROM test_players WHERE n <> 4;

    WITH entries AS (
        INSERT INTO journal_entry (occurred, action, actor_kind, subject)
        SELECT created, 'GRANT_ACCESS', 'HOST', discord_id FROM access_grant WHERE source = 'ADMIN'
        RETURNING id, subject)
    INSERT INTO journal_grant (entry, days, until)
    SELECT entries.id, extract(day FROM valid_until - valid_from)::int, valid_until
    FROM entries JOIN access_grant ON discord_id = subject WHERE source = 'ADMIN';

    WITH entry AS (
        INSERT INTO journal_entry (occurred, action, actor_kind, subject, payment)
        SELECT settled, 'SETTLE', 'HOST', discord_id, id FROM payment_request WHERE id = paid_id
        RETURNING id)
    INSERT INTO journal_booking (entry, days, donation_cents, operator_note)
    SELECT entry.id, p.days, p.donation_cents, 'Confirmed the synthetic transfer in the test ledger.'
    FROM entry CROSS JOIN payment_request p WHERE p.id = paid_id;

    INSERT INTO journal_entry (occurred, action, actor_kind, run)
    SELECT requested, 'REQUEST_RUN', actor_kind, id FROM steward_inbox WHERE id IN (update_run, failed_run, backup_run);

    INSERT INTO journal_entry (occurred, action, actor_kind, level, run, service)
    SELECT finished, 'RUN_FAILED', 'STEWARD', 'DOWN', id, 'smp' FROM steward_inbox WHERE id = failed_run;

    INSERT INTO backup_archive (volume, file, bytes, took, saved_by, stop_verified)
    SELECT 'database', 'nordtal-' || to_char(started AT TIME ZONE 'UTC', 'YYYYMMDD"T"HH24MISS"Z"') || '.dump',
           0, finished - started, id, true
    FROM run_step WHERE run = backup_run AND step = 'DUMP_DATABASE';

    EXECUTE format('COMMENT ON DATABASE %I IS %L', current_database(), 'nordtal-test fixtures');
END
$seed$;
COMMIT;
