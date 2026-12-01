-- Plain-text building blocks created by admins under the snippets.* namespace, with version history.
CREATE TABLE admin_block (
    key text PRIMARY KEY,
    name text NOT NULL,
    actor_kind text NOT NULL,
    actor_id text,
    changed timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE admin_block IS 'Owned by steward, where an admin defines plain-text building blocks. Every service reads them to resolve {@snippets.*} references.';

CREATE TABLE admin_block_text (
    block_key text NOT NULL REFERENCES admin_block (key) ON DELETE CASCADE,
    language text NOT NULL,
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
    block_key text NOT NULL,
    name text,
    actor_kind text NOT NULL,
    actor_id text,
    saved timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX admin_block_version_key_idx ON admin_block_version (block_key, id DESC);

COMMENT ON TABLE admin_block_version IS 'Every save and deletion of an admin building block, for undo history.';

CREATE TABLE admin_block_version_text (
    version_id bigint NOT NULL REFERENCES admin_block_version (id) ON DELETE CASCADE,
    language text NOT NULL,
    text text NOT NULL,
    PRIMARY KEY (version_id, language)
);

CREATE TABLE admin_block_version_parameter (
    version_id bigint NOT NULL REFERENCES admin_block_version (id) ON DELETE CASCADE,
    ordinal integer NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    example text NOT NULL,
    PRIMARY KEY (version_id, ordinal)
);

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
