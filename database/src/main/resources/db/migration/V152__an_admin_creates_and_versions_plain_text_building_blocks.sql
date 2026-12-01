-- Plain-text building blocks created by admins under the snippets.* namespace, with version history.
CREATE TABLE admin_block (
    key text PRIMARY KEY CONSTRAINT admin_block_key_check CHECK (key ~ '^snippets\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*(?:\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*)*$'),
    name text NOT NULL,
    actor_kind text NOT NULL CONSTRAINT admin_block_actor_kind_check CHECK (actor_kind IN ('PERSON', 'STEWARD', 'HOST')),
    actor_id text,
    changed timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT admin_block_actor_id_iff_person CHECK ((actor_kind = 'PERSON') = (actor_id IS NOT NULL))
);

COMMENT ON TABLE admin_block IS 'Owned by steward, where an admin defines plain-text building blocks. Every service reads them to resolve {@snippets.*} references.';

CREATE TABLE admin_block_text (
    block_key text NOT NULL REFERENCES admin_block (key) ON DELETE CASCADE,
    language text NOT NULL CONSTRAINT admin_block_text_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    text text NOT NULL,
    PRIMARY KEY (block_key, language)
);

COMMENT ON TABLE admin_block_text IS 'Localized plain-text template per language for an admin building block.';

CREATE TABLE admin_block_parameter (
    block_key text NOT NULL REFERENCES admin_block (key) ON DELETE CASCADE,
    ordinal integer NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    example text NOT NULL,
    PRIMARY KEY (block_key, ordinal),
    UNIQUE (block_key, name)
);

COMMENT ON TABLE admin_block_parameter IS 'Optional declared placeholders for an admin building block.';

CREATE TABLE admin_block_version (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    block_key text NOT NULL CONSTRAINT admin_block_version_key_check CHECK (block_key ~ '^snippets\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*(?:\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*)*$'),
    name text,
    actor_kind text NOT NULL CONSTRAINT admin_block_version_actor_kind_check CHECK (actor_kind IN ('PERSON', 'STEWARD', 'HOST')),
    actor_id text,
    saved timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT admin_block_version_actor_id_iff_person CHECK ((actor_kind = 'PERSON') = (actor_id IS NOT NULL))
);

CREATE INDEX admin_block_version_key_idx ON admin_block_version (block_key, id DESC);

COMMENT ON TABLE admin_block_version IS 'Every save and deletion of an admin building block, for undo history.';

CREATE TABLE admin_block_version_text (
    version_id bigint NOT NULL REFERENCES admin_block_version (id) ON DELETE CASCADE,
    language text NOT NULL CONSTRAINT admin_block_version_text_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    text text NOT NULL,
    PRIMARY KEY (version_id, language)
);

COMMENT ON TABLE admin_block_version_text IS 'Localized plain-text template per language for a saved version of an admin building block.';

CREATE TABLE admin_block_version_parameter (
    version_id bigint NOT NULL REFERENCES admin_block_version (id) ON DELETE CASCADE,
    ordinal integer NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    example text NOT NULL,
    PRIMARY KEY (version_id, ordinal)
);

COMMENT ON TABLE admin_block_version_parameter IS 'Declared placeholders for a saved version of an admin building block.';

GRANT SELECT ON admin_block, admin_block_text, admin_block_parameter TO ${role_read};
GRANT SELECT, INSERT, UPDATE, DELETE ON
    admin_block,
    admin_block_text,
    admin_block_parameter,
    admin_block_version,
    admin_block_version_text,
    admin_block_version_parameter
    TO ${role_steward_ui};
GRANT USAGE, SELECT ON SEQUENCE admin_block_version_id_seq TO ${role_steward_ui};
