-- Rename the condition key of discord/purchase-refused from passes to temporary in stored overrides and versions.
CREATE FUNCTION pg_temp.rename_passes_condition(node jsonb) RETURNS jsonb
    LANGUAGE sql
    IMMUTABLE
AS
$$
SELECT CASE jsonb_typeof(node)
           WHEN 'array' THEN coalesce(
                   (SELECT jsonb_agg(pg_temp.rename_passes_condition(elem))
                    FROM jsonb_array_elements(node) AS elem),
                   '[]'::jsonb)
           WHEN 'object' THEN coalesce(
                   (SELECT jsonb_object_agg(
                                   entry.key,
                                   CASE
                                       WHEN entry.key = 'when' AND jsonb_typeof(entry.value) = 'string' THEN
                                           CASE
                                               WHEN entry.value #>> '{}' = 'passes' THEN to_jsonb('temporary'::text)
                                               WHEN entry.value #>> '{}' = '!passes' THEN to_jsonb('!temporary'::text)
                                               WHEN entry.value #>> '{}' LIKE 'passes=%' THEN
                                                   to_jsonb('temporary=' || substring(entry.value #>> '{}' FROM 8))
                                               ELSE entry.value
                                               END
                                       ELSE pg_temp.rename_passes_condition(entry.value)
                                       END)
                    FROM jsonb_each(node) AS entry(key, value)),
                   '{}'::jsonb)
           ELSE node
           END;
$$;

UPDATE document_override
SET document = pg_temp.rename_passes_condition(document)
WHERE namespace = 'discord'
  AND name = 'purchase-refused';

UPDATE document_version
SET document = pg_temp.rename_passes_condition(document)
WHERE namespace = 'discord'
  AND name = 'purchase-refused'
  AND document IS NOT NULL;
