-- Every save of a message override is kept as a version, so Steward can inspect and restore earlier texts.
CREATE TABLE message_version
(
    id         bigserial    CONSTRAINT message_version_pkey PRIMARY KEY,
    bundle     varchar(32)  NOT NULL CONSTRAINT message_version_bundle_check CHECK (bundle ~ '^[a-z][a-z0-9-]*$'),
    key        varchar(128) NOT NULL CONSTRAINT message_version_key_check CHECK (key ~ '^[A-Za-z0-9][A-Za-z0-9_.-]*$'),
    language   varchar(16)  NOT NULL CONSTRAINT message_version_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    actor_kind varchar(16)  NOT NULL
        CONSTRAINT message_version_actor_kind_check CHECK (actor_kind IN ('PERSON', 'STEWARD', 'HOST')),
    actor_id   varchar(32),
    saved      timestamptz  NOT NULL,
    CONSTRAINT message_version_actor_id_iff_person CHECK ((actor_kind = 'PERSON') = (actor_id IS NOT NULL))
);
CREATE INDEX message_version_key_idx ON message_version (bundle, key, language, id DESC);
COMMENT ON TABLE message_version IS 'Owned by steward, where an admin saves or resets a message override: one row per save, never changed. Only steward reads it.';

CREATE TABLE message_version_text
(
    version_id bigint   NOT NULL REFERENCES message_version (id) ON DELETE CASCADE,
    variant    smallint NOT NULL CONSTRAINT message_version_text_variant_check CHECK (variant >= 0),
    text       text     NOT NULL,
    CONSTRAINT message_version_text_pkey PRIMARY KEY (version_id, variant)
);
COMMENT ON TABLE message_version_text IS 'Owned by steward, holding the ordered variants of a saved message_version. A reset to packaged holds no rows.';

WITH seeded AS (
    INSERT INTO message_version (bundle, key, language, actor_kind, actor_id, saved)
    SELECT DISTINCT ON (bundle, key, language) bundle, key, language, actor_kind, actor_id, changed
    FROM message_override
    ORDER BY bundle, key, language, variant
    RETURNING id, bundle, key, language
)
INSERT INTO message_version_text (version_id, variant, text)
SELECT s.id, o.variant, o.text
FROM seeded s
JOIN message_override o ON o.bundle = s.bundle AND o.key = s.key AND o.language = s.language;

GRANT SELECT, INSERT ON message_version, message_version_text TO ${role_steward_ui};
GRANT USAGE, SELECT ON SEQUENCE message_version_id_seq TO ${role_steward_ui};
