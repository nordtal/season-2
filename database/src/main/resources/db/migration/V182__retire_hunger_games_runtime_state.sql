-- Normalize season_state to SMP, remove retired Hunger Games runtime rows, and disable login on the retired role.
-- Schema drops wait for the contraction release so standing standbys keep every privilege they read.

UPDATE season_state
SET mode = 'SMP', updated = now()
WHERE id AND mode <> 'SMP';

DELETE FROM service_hold WHERE service = 'hunger-games';
DELETE FROM service_restart_mark WHERE service = 'hunger-games';
DELETE FROM service_plugin WHERE service = 'hunger-games';
DELETE FROM plugin_file WHERE service = 'hunger-games';
DELETE FROM command_tree WHERE server = 'hunger-games';
DELETE FROM game_catalogue WHERE server = 'hunger-games';

-- Delete retired Hunger Games setting overrides. setting_override_node rows cascade.
DELETE FROM setting_override
WHERE service = 'hunger-games'
   OR (service = 'proxy' AND name = 'gate' AND path = 'server-hunger-games')
   OR (service = 'discord-bot' AND name = 'access' AND path LIKE 'languages.%.hunger-games-channel');

-- Delete retired environment lock rows and consumer states for Hunger Games.
DELETE FROM setting_group_consumer_env
WHERE service = 'hunger-games'
   OR consumer = 'hunger-games'
   OR (service = 'discord-bot' AND name = 'access' AND path LIKE 'languages.%.hunger-games-channel');

DELETE FROM setting_group_consumer
WHERE service = 'hunger-games'
   OR consumer = 'hunger-games';

DELETE FROM setting_group_env
WHERE service = 'hunger-games'
   OR (service = 'discord-bot' AND name = 'access' AND path LIKE 'languages.%.hunger-games-channel');

DELETE FROM setting_group
WHERE service = 'hunger-games';

DELETE FROM managed_message
WHERE kind LIKE 'HG_REGISTER_%';

ALTER ROLE ${role_hunger_games} NOLOGIN;
