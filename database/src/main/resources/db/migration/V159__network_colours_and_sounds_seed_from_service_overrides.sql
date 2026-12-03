-- Copy existing per-service colour and sound overrides into network/colours and network/sounds.
-- Existing per-service rows stay in place so standing releases keep reading them until upgraded.
-- When more than one service customised the same key, smp wins over proxy, hunger-games and limbo.

INSERT INTO setting_group (service, name, schema, defaults, environment, live, problem, published)
SELECT DISTINCT ON (name)
       'network', name, schema, defaults, environment, true, NULL, now()
FROM setting_group
WHERE (name = 'colours' AND service IN ('smp', 'proxy', 'hunger-games', 'limbo'))
   OR (name = 'sounds' AND service IN ('smp', 'hunger-games'))
ORDER BY name,
         CASE service
             WHEN 'smp' THEN 1
             WHEN 'proxy' THEN 2
             WHEN 'hunger-games' THEN 3
             WHEN 'limbo' THEN 4
             ELSE 5
         END
ON CONFLICT (service, name) DO NOTHING;

WITH winners AS (
    SELECT DISTINCT ON (o.name, o.path)
           o.service AS source_service,
           o.name,
           o.path,
           o.actor_kind,
           o.actor_id,
           o.changed
    FROM setting_override AS o
    WHERE ((o.name = 'colours' AND o.service IN ('smp', 'proxy', 'hunger-games', 'limbo'))
       OR (o.name = 'sounds' AND o.service IN ('smp', 'hunger-games')))
      AND NOT EXISTS (
          SELECT 1
          FROM setting_override AS existing
          WHERE existing.service = 'network'
            AND existing.name = o.name
            AND existing.path = o.path
      )
    ORDER BY o.name,
             o.path,
             CASE o.service
                 WHEN 'smp' THEN 1
                 WHEN 'proxy' THEN 2
                 WHEN 'hunger-games' THEN 3
                 WHEN 'limbo' THEN 4
                 ELSE 5
             END
),
inserted_overrides AS (
    INSERT INTO setting_override (service, name, path, actor_kind, actor_id, changed)
    SELECT 'network', name, path, actor_kind, actor_id, changed
    FROM winners
    ON CONFLICT (service, name, path) DO NOTHING
    RETURNING name, path
)
INSERT INTO setting_override_node (service, name, path, node, parent, field, ordinal, kind, string, number, flag)
SELECT 'network', n.name, n.path, n.node, n.parent, n.field, n.ordinal, n.kind, n.string, n.number, n.flag
FROM winners AS w
JOIN inserted_overrides AS i ON i.name = w.name AND i.path = w.path
JOIN setting_override_node AS n
  ON n.service = w.source_service AND n.name = w.name AND n.path = w.path
ORDER BY n.name, n.path, n.node
ON CONFLICT (service, name, path, node) DO NOTHING;
