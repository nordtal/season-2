-- Pending container restarts recorded when Steward saves non-live settings or plugin files.
CREATE TABLE service_restart_mark
(
    service              varchar(64)  NOT NULL
        CONSTRAINT service_restart_mark_service_check CHECK (service ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    source_kind          varchar(16)  NOT NULL
        CONSTRAINT service_restart_mark_kind_check CHECK (source_kind IN ('SETTING', 'PLUGIN_FILE')),
    source_key           varchar(256) NOT NULL
        CONSTRAINT service_restart_mark_key_check CHECK (length(source_key) > 0),
    container_started_at timestamptz,
    marked_at            timestamptz  NOT NULL DEFAULT now(),
    actor_kind           varchar(16)  NOT NULL
        CONSTRAINT service_restart_mark_actor_kind_check CHECK (actor_kind IN ('PERSON', 'STEWARD', 'HOST')),
    actor_id             varchar(32),
    CONSTRAINT service_restart_mark_pkey PRIMARY KEY (service, source_kind, source_key),
    CONSTRAINT service_restart_mark_actor_id_iff_person CHECK ((actor_kind = 'PERSON') = (actor_id IS NOT NULL))
);
COMMENT ON TABLE service_restart_mark IS 'Owned by steward-ui: saved non-live setting groups and plugin files waiting for a container restart.';

GRANT SELECT ON service_restart_mark TO ${role_read};
GRANT INSERT, UPDATE, DELETE ON service_restart_mark TO ${role_steward_ui};
