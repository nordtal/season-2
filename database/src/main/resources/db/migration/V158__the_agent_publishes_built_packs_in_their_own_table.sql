-- Built resource packs (main and map) live in their own table instead of proxy/pack setting overrides.
-- Existing proxy/pack setting_override rows stay intact until standing proxy releases upgrade.
CREATE TABLE published_pack (
    kind varchar(16) PRIMARY KEY CONSTRAINT published_pack_kind_check CHECK (kind IN ('MAIN', 'MAP')),
    url text NOT NULL,
    sha1 char(40) NOT NULL CONSTRAINT published_pack_sha1_check CHECK (sha1 ~ '^[0-9a-fA-F]{40}$'),
    updated timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE published_pack IS 'Active resource pack and map pack URLs and hashes published by steward-agent.';

GRANT SELECT ON published_pack TO ${role_read};

INSERT INTO published_pack (kind, url, sha1, updated)
SELECT 'MAIN',
       btrim(setting_override_value('proxy', 'pack', 'url') #>> '{}'),
       btrim(setting_override_value('proxy', 'pack', 'sha1') #>> '{}'),
       now()
WHERE EXISTS (SELECT 1 FROM setting_override WHERE service = 'proxy' AND name = 'pack' AND path = 'url')
  AND EXISTS (SELECT 1 FROM setting_override WHERE service = 'proxy' AND name = 'pack' AND path = 'sha1')
  AND btrim(setting_override_value('proxy', 'pack', 'url') #>> '{}') <> ''
  AND btrim(setting_override_value('proxy', 'pack', 'sha1') #>> '{}') ~ '^[0-9a-fA-F]{40}$'
ON CONFLICT (kind) DO NOTHING;

INSERT INTO published_pack (kind, url, sha1, updated)
SELECT 'MAP',
       btrim(setting_override_value('proxy', 'pack', 'map-url') #>> '{}'),
       btrim(setting_override_value('proxy', 'pack', 'map-sha1') #>> '{}'),
       now()
WHERE EXISTS (SELECT 1 FROM setting_override WHERE service = 'proxy' AND name = 'pack' AND path = 'map-url')
  AND EXISTS (SELECT 1 FROM setting_override WHERE service = 'proxy' AND name = 'pack' AND path = 'map-sha1')
  AND btrim(setting_override_value('proxy', 'pack', 'map-url') #>> '{}') <> ''
  AND btrim(setting_override_value('proxy', 'pack', 'map-sha1') #>> '{}') ~ '^[0-9a-fA-F]{40}$'
ON CONFLICT (kind) DO NOTHING;
