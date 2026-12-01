-- Copy existing backup overrides from steward/steward and steward-agent/runs into network/backup.
-- Existing per-service rows stay in place so standing releases keep reading them until upgraded.

INSERT INTO setting_group (service, name, schema, defaults, environment, live, problem, published)
SELECT 'network', 'backup', '{}'::jsonb, '{}'::jsonb, ARRAY[]::text[], true, NULL, now()
WHERE EXISTS (
    SELECT 1
    FROM setting_override
    WHERE ((service = 'steward' AND name = 'steward')
       OR (service = 'steward-agent' AND name = 'runs'))
      AND path LIKE 'backup.%'
)
ON CONFLICT (service, name) DO NOTHING;

WITH winners AS (
    SELECT DISTINCT ON (substring(o.path FROM 8))
           o.service AS source_service,
           o.name AS source_name,
           o.path AS source_path,
           substring(o.path FROM 8) AS target_path,
           o.actor_kind,
           o.actor_id,
           o.changed
    FROM setting_override AS o
    WHERE ((o.service = 'steward' AND o.name = 'steward')
       OR (o.service = 'steward-agent' AND o.name = 'runs'))
      AND o.path LIKE 'backup.%'
      AND NOT EXISTS (
          SELECT 1
          FROM setting_override AS existing
          WHERE existing.service = 'network'
            AND existing.name = 'backup'
            AND existing.path = substring(o.path FROM 8)
      )
    ORDER BY substring(o.path FROM 8),
             CASE o.service
                 WHEN 'steward' THEN 1
                 WHEN 'steward-agent' THEN 2
                 ELSE 3
             END
),
inserted_overrides AS (
    INSERT INTO setting_override (service, name, path, actor_kind, actor_id, changed)
    SELECT 'network', 'backup', target_path, actor_kind, actor_id, changed
    FROM winners
    ON CONFLICT (service, name, path) DO NOTHING
    RETURNING path
)
INSERT INTO setting_override_node (service, name, path, node, parent, field, ordinal, kind, string, number, flag)
SELECT 'network', 'backup', w.target_path, n.node, n.parent, n.field, n.ordinal, n.kind, n.string, n.number, n.flag
FROM winners AS w
JOIN inserted_overrides AS i ON i.path = w.target_path
JOIN setting_override_node AS n
  ON n.service = w.source_service AND n.name = w.source_name AND n.path = w.source_path
ORDER BY w.target_path, n.node
ON CONFLICT (service, name, path, node) DO NOTHING;
