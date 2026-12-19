-- Drop unused tables, narrow setting_group and setting_group_env write policies to each service's own rows
-- (keeping network write access for steward), and remove retired setting groups and overrides.

DROP TABLE shared_part;
DROP TABLE bot_announce_line;
DROP TABLE bot_announce;

ALTER POLICY setting_group_discord_bot ON setting_group
    USING (service = 'discord-bot') WITH CHECK (service = 'discord-bot');
ALTER POLICY setting_group_proxy ON setting_group
    USING (service = 'proxy') WITH CHECK (service = 'proxy');
ALTER POLICY setting_group_limbo ON setting_group
    USING (service = 'limbo') WITH CHECK (service = 'limbo');
ALTER POLICY setting_group_hunger_games ON setting_group
    USING (service = 'hunger-games') WITH CHECK (service = 'hunger-games');
ALTER POLICY setting_group_smp ON setting_group
    USING (service = 'smp') WITH CHECK (service = 'smp');

ALTER POLICY setting_group_env_discord_bot ON setting_group_env
    USING (service = 'discord-bot') WITH CHECK (service = 'discord-bot');
ALTER POLICY setting_group_env_proxy ON setting_group_env
    USING (service = 'proxy') WITH CHECK (service = 'proxy');
ALTER POLICY setting_group_env_limbo ON setting_group_env
    USING (service = 'limbo') WITH CHECK (service = 'limbo');
ALTER POLICY setting_group_env_hunger_games ON setting_group_env
    USING (service = 'hunger-games') WITH CHECK (service = 'hunger-games');
ALTER POLICY setting_group_env_smp ON setting_group_env
    USING (service = 'smp') WITH CHECK (service = 'smp');

-- Preserve a custom proxy/gate#discord-invite-url value in network/season#discord-invite when absent there.
WITH copied AS (
    INSERT INTO setting_override (service, name, path, actor_kind, actor_id, changed)
    SELECT 'network', 'season', 'discord-invite', actor_kind, actor_id, changed
    FROM setting_override
    WHERE service = 'proxy'
      AND name = 'gate'
      AND path = 'discord-invite-url'
    ON CONFLICT (service, name, path) DO NOTHING
    RETURNING service, name, path
)
INSERT INTO setting_override_node (service, name, path, node, parent, field, ordinal, kind, string, number, flag)
SELECT 'network', 'season', 'discord-invite', n.node, n.parent, n.field, n.ordinal, n.kind, n.string, n.number, n.flag
FROM copied
JOIN setting_override_node AS n
  ON n.service = 'proxy'
 AND n.name = 'gate'
 AND n.path = 'discord-invite-url'
ORDER BY n.node
ON CONFLICT (service, name, path, node) DO NOTHING;

-- Delete retired setting overrides. setting_override_node rows cascade.
DELETE FROM setting_override
WHERE (service = 'proxy' AND name = 'pack' AND path IN ('url', 'sha1', 'map-url', 'map-sha1'))
   OR (service IN ('smp', 'proxy', 'hunger-games', 'limbo') AND name = 'colours')
   OR (service IN ('smp', 'hunger-games') AND name = 'sounds')
   OR (((service = 'steward' AND name = 'steward') OR (service = 'steward-agent' AND name = 'runs'))
       AND path LIKE 'backup.%')
   OR (service = 'discord-bot' AND name = 'access' AND path = 'guild-id')
   OR (service = 'discord-bot' AND name = 'bot' AND path = 'token')
   OR (service = 'proxy' AND name = 'gate'
       AND path IN ('server-limbo', 'server-hunger-games', 'server-smp', 'server-limbo-standby', 'discord-invite-url'))
   OR (service = 'steward-agent' AND name = 'runs'
       AND path IN ('packetevents-project', 'voicechat-project', 'prism-project', 'nbtapi-project', 'volumes-root',
                    'github-token'))
   OR (service = 'steward' AND name = 'steward' AND path IN ('bunq.token', 'bunq.watermark', 'agent.token'))
   OR (service = 'steward' AND name = 'web'
       AND path IN ('port', 'totp-key', 'backup-key', 'plane-backup-token', 'google-drive.client-secret',
                    'web-push.private-key', 'discord.client-secret'));

-- Delete retired environment lock rows for paths removed from kept groups.
DELETE FROM setting_group_env
WHERE (service = 'proxy' AND name = 'pack' AND path IN ('url', 'sha1', 'map-url', 'map-sha1'))
   OR (((service = 'steward' AND name = 'steward') OR (service = 'steward-agent' AND name = 'runs'))
       AND path LIKE 'backup.%')
   OR (service = 'discord-bot' AND name = 'access' AND path = 'guild-id')
   OR (service = 'discord-bot' AND name = 'bot' AND path = 'token')
   OR (service = 'proxy' AND name = 'gate'
       AND path IN ('server-limbo', 'server-hunger-games', 'server-smp', 'server-limbo-standby', 'discord-invite-url'))
   OR (service = 'steward-agent' AND name = 'runs'
       AND path IN ('packetevents-project', 'voicechat-project', 'prism-project', 'nbtapi-project', 'volumes-root',
                    'github-token'))
   OR (service = 'steward' AND name = 'steward' AND path IN ('bunq.token', 'bunq.watermark', 'agent.token'))
   OR (service = 'steward' AND name = 'web'
       AND path IN ('port', 'totp-key', 'backup-key', 'plane-backup-token', 'google-drive.client-secret',
                    'web-push.private-key', 'discord.client-secret'));

-- Delete retired per-service colour and sound groups. setting_group_env and setting_group_consumer_env cascade.
DELETE FROM setting_group_consumer
WHERE (service IN ('smp', 'proxy', 'hunger-games', 'limbo') AND name = 'colours')
   OR (service IN ('smp', 'hunger-games') AND name = 'sounds');

DELETE FROM setting_group
WHERE (service IN ('smp', 'proxy', 'hunger-games', 'limbo') AND name = 'colours')
   OR (service IN ('smp', 'hunger-games') AND name = 'sounds');
