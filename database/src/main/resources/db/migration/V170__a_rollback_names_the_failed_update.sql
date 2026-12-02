ALTER TABLE steward_inbox DROP CONSTRAINT steward_inbox_kind_check;
ALTER TABLE steward_inbox ADD CONSTRAINT steward_inbox_kind_check
    CHECK (kind IN ('UPDATE', 'RESTART', 'BACKUP', 'DOWN', 'START', 'RESTORE', 'RECREATE', 'DEPLOY', 'REMOVE_PLUGIN',
                    'INSTALL', 'SWITCH_MODE', 'LIVE_SWAP', 'ROLLBACK'));

CREATE TABLE steward_rollback
(
    request bigint PRIMARY KEY
        CONSTRAINT steward_rollback_request_fkey REFERENCES steward_inbox (id) ON DELETE CASCADE,
    source_run bigint NOT NULL CHECK (source_run > 0)
);
COMMENT ON TABLE steward_rollback IS 'The failed update whose published jars the named service rolls back to.';

GRANT SELECT ON steward_rollback TO ${role_read};
GRANT INSERT ON steward_rollback TO ${role_steward_ui};
