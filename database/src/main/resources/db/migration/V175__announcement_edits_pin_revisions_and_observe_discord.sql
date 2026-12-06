-- Announcement live edits pin their immutable approved revision, record independent per-target edit receipts
-- and track observed Discord message state separately from the latest operator approval.
ALTER TABLE bot_edit_announcement
    ADD COLUMN revision bigint,
    ADD CONSTRAINT bot_edit_announcement_revision_fkey
        FOREIGN KEY (revision, announcement) REFERENCES announcement_delivery_revision (id, announcement);

CREATE TABLE announcement_edit
(
    id                bigserial   PRIMARY KEY,
    announcement      bigint      NOT NULL
        CONSTRAINT announcement_edit_announcement_fkey REFERENCES announcement (id),
    language          varchar(16) NOT NULL
        CONSTRAINT announcement_edit_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    channel           varchar(32) NOT NULL
        CONSTRAINT announcement_edit_channel_check CHECK (channel ~ '^[0-9]{1,32}$'),
    message_id        varchar(32) NOT NULL
        CONSTRAINT announcement_edit_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$'),
    revision          bigint      NOT NULL,
    request           bigint
        CONSTRAINT announcement_edit_request_fkey REFERENCES bot_inbox (id) ON DELETE SET NULL,
    approval_key      varchar(64)
        CONSTRAINT announcement_edit_approval_key_check CHECK (approval_key IS NULL OR length(btrim(approval_key)) > 0),
    actor_kind        varchar(16) NOT NULL
        CONSTRAINT announcement_edit_actor_kind_check CHECK (actor_kind IN ('PERSON', 'STEWARD', 'HOST')),
    actor_id          varchar(32),
    acknowledged_edit bigint
        CONSTRAINT announcement_edit_acknowledged_fkey REFERENCES announcement_edit (id),
    state             varchar(16) NOT NULL
        CONSTRAINT announcement_edit_state_check CHECK (state IN (
            'PENDING', 'IN_FLIGHT', 'UNSETTLED', 'APPLIED', 'FAILED', 'DELETED_TARGET', 'SUPERSEDED')),
    holder            uuid,
    error             varchar(32)
        CONSTRAINT announcement_edit_error_check CHECK (error IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
            'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
            'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
            'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE')),
    discord_edited_at timestamptz,
    created           timestamptz NOT NULL DEFAULT now(),
    claimed           timestamptz,
    settled           timestamptz,
    next_check        timestamptz,
    CONSTRAINT announcement_edit_actor_check CHECK (
        (actor_kind = 'PERSON') = (actor_id IS NOT NULL)),
    CONSTRAINT announcement_edit_revision_announcement_fkey
        FOREIGN KEY (revision, announcement) REFERENCES announcement_delivery_revision (id, announcement),
    CONSTRAINT announcement_edit_revision_target_fkey
        FOREIGN KEY (revision, language) REFERENCES announcement_delivery_target (revision, language)
);
COMMENT ON TABLE announcement_edit IS 'Owned by steward and discord-bot: one operator-approved live PATCH for one posted language target, binding its original channel, Discord message id, immutable revision and independent outcome.';

CREATE UNIQUE INDEX announcement_edit_approval_key_idx
    ON announcement_edit (announcement, language, approval_key)
    WHERE approval_key IS NOT NULL;
CREATE INDEX announcement_edit_target_idx
    ON announcement_edit (announcement, language, id);
CREATE INDEX announcement_edit_reconcile_idx
    ON announcement_edit (next_check)
    WHERE state = 'UNSETTLED';
CREATE INDEX announcement_edit_open_holder_idx
    ON announcement_edit (holder)
    WHERE state = 'IN_FLIGHT';

ALTER TABLE announcement_channel
    ADD COLUMN approved_edit_revision     bigint,
    ADD COLUMN observed_state             varchar(16)
        CONSTRAINT announcement_channel_observed_state_check CHECK (observed_state IN (
            'UNKNOWN', 'PRESENT', 'UNCERTAIN', 'DELETED')),
    ADD COLUMN observed_revision          bigint,
    ADD COLUMN observed_at                timestamptz,
    ADD COLUMN observed_discord_edited_at timestamptz,
    ADD COLUMN observed_started_at        timestamptz,
    ADD COLUMN readback_requested_at      timestamptz,
    ADD CONSTRAINT announcement_channel_approved_edit_rev_fkey
        FOREIGN KEY (approved_edit_revision, announcement) REFERENCES announcement_delivery_revision (id, announcement),
    ADD CONSTRAINT announcement_channel_observed_rev_fkey
        FOREIGN KEY (observed_revision, announcement) REFERENCES announcement_delivery_revision (id, announcement);

GRANT SELECT ON announcement_edit TO ${role_read};
GRANT INSERT, UPDATE (state, error, settled, request, next_check) ON announcement_edit TO ${role_steward_ui};
GRANT USAGE ON SEQUENCE announcement_edit_id_seq TO ${role_steward_ui};
GRANT UPDATE (state, holder, error, discord_edited_at, claimed, settled, next_check)
    ON announcement_edit TO ${role_discord_bot};
GRANT UPDATE (observed_state, observed_revision, observed_at, observed_discord_edited_at,
    observed_started_at, readback_requested_at) ON announcement_channel TO ${role_discord_bot};
