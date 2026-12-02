CREATE TABLE announcement_delivery_revision
(
    id           bigserial PRIMARY KEY,
    announcement bigint NOT NULL REFERENCES announcement (id) ON DELETE CASCADE,
    source       text NOT NULL
);
COMMENT ON TABLE announcement_delivery_revision IS 'Owned by Steward: one approval of an announcement and its rendering dependencies.';

CREATE TABLE announcement_delivery_target
(
    revision bigint NOT NULL REFERENCES announcement_delivery_revision (id) ON DELETE CASCADE,
    language varchar(16) NOT NULL,
    channel  varchar(32) NOT NULL,
    payload  jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    PRIMARY KEY (revision, language)
);
COMMENT ON TABLE announcement_delivery_target IS 'Owned by Steward: an approved Discord message payload and its target channel.';

ALTER TABLE announcement ADD COLUMN delivery_revision bigint REFERENCES announcement_delivery_revision (id) ON DELETE SET NULL;

GRANT SELECT ON announcement_delivery_revision, announcement_delivery_target TO ${role_read};
GRANT INSERT ON announcement_delivery_revision, announcement_delivery_target TO ${role_steward_ui};
GRANT USAGE ON SEQUENCE announcement_delivery_revision_id_seq TO ${role_steward_ui};

-- Keep the source identity even after a saved template is deleted.
ALTER TABLE announcement ADD COLUMN source_template bigint;
