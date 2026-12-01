-- Announcements gain scheduled delivery, live edits via stored Discord message ids, per-channel error reasons and
-- saved copy-on-create templates.
ALTER TABLE announcement
    ADD COLUMN scheduled_at      timestamptz,
    ADD COLUMN scheduled_by_kind varchar(16)
        CONSTRAINT announcement_scheduled_by_kind_check CHECK (scheduled_by_kind IN ('PERSON', 'STEWARD', 'HOST')),
    ADD COLUMN scheduled_by_id   varchar(32),
    ADD CONSTRAINT announcement_scheduled_by_check CHECK (
        (scheduled_at IS NULL AND scheduled_by_kind IS NULL AND scheduled_by_id IS NULL)
        OR (scheduled_at IS NOT NULL AND scheduled_by_kind IS NOT NULL
            AND (scheduled_by_kind = 'PERSON') = (scheduled_by_id IS NOT NULL)));

ALTER TABLE announcement_channel
    ADD COLUMN discord_message_id varchar(32)
        CONSTRAINT announcement_channel_discord_message_id_check CHECK (discord_message_id ~ '^[0-9]{1,32}$'),
    ADD COLUMN edited_at          timestamptz,
    ADD COLUMN last_error         varchar(32)
        CONSTRAINT announcement_channel_last_error_check CHECK (last_error IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'MISSING_PERMISSIONS',
            'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DELIVERY_FAILED'));

CREATE TABLE announcement_template
(
    id       bigserial    PRIMARY KEY,
    name     varchar(120) NOT NULL
        CONSTRAINT announcement_template_name_check CHECK (length(btrim(name)) > 0),
    document jsonb        NOT NULL
        CONSTRAINT announcement_template_document_check CHECK (jsonb_typeof(document) = 'object'),
    changed  timestamptz  NOT NULL
);
COMMENT ON TABLE announcement_template IS 'Owned by steward: a saved announcement document copied when starting a new announcement draft.';

ALTER TABLE bot_post_announcement_target
    ADD COLUMN message_id varchar(32)
        CONSTRAINT bot_post_announcement_target_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$'),
    ADD COLUMN error      varchar(32)
        CONSTRAINT bot_post_announcement_target_error_check CHECK (error IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'MISSING_PERMISSIONS',
            'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DELIVERY_FAILED'));

CREATE TABLE bot_edit_announcement
(
    request      bigint PRIMARY KEY
        CONSTRAINT bot_edit_announcement_request_fkey REFERENCES bot_inbox (id) ON DELETE CASCADE,
    announcement bigint NOT NULL
        CONSTRAINT bot_edit_announcement_announcement_fkey REFERENCES announcement (id)
);
COMMENT ON TABLE bot_edit_announcement IS 'Owned by discord-bot, which claims its inbox: the sent announcement an EDIT_ANNOUNCEMENT row of bot_inbox edits in place.';

CREATE TABLE bot_edit_announcement_target
(
    request    bigint      NOT NULL
        CONSTRAINT bot_edit_announcement_target_request_fkey
            REFERENCES bot_edit_announcement (request) ON DELETE CASCADE,
    language   varchar(16) NOT NULL
        CONSTRAINT bot_edit_announcement_target_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    channel    varchar(32) NOT NULL
        CONSTRAINT bot_edit_announcement_target_channel_check CHECK (channel ~ '^[0-9]{1,32}$'),
    message_id varchar(32) NOT NULL
        CONSTRAINT bot_edit_announcement_target_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$'),
    edited     boolean,
    error      varchar(32)
        CONSTRAINT bot_edit_announcement_target_error_check CHECK (error IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'MISSING_PERMISSIONS',
            'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DELIVERY_FAILED')),
    CONSTRAINT bot_edit_announcement_target_pkey PRIMARY KEY (request, language)
);
COMMENT ON TABLE bot_edit_announcement_target IS 'Owned by discord-bot, which claims its inbox: one language of an EDIT_ANNOUNCEMENT row, the posted Discord message id and whether the edit succeeded.';

DELETE FROM bot_inbox WHERE kind = 'ANNOUNCE';
ALTER TABLE bot_inbox DROP CONSTRAINT bot_inbox_kind_check;
ALTER TABLE bot_inbox
    ADD CONSTRAINT bot_inbox_kind_check
        CHECK (kind IN ('GRANT', 'REVOKE', 'UNLINK', 'SET_PLAYTIME', 'POST_ALERT', 'PAYMENT_BOOKED',
                        'PREVIEW_MESSAGE', 'PREVIEW_DOCUMENT', 'POST_ANNOUNCEMENT', 'EDIT_ANNOUNCEMENT'));

GRANT SELECT ON announcement_template, bot_edit_announcement, bot_edit_announcement_target TO ${role_read};
GRANT INSERT, UPDATE, DELETE ON announcement_template TO ${role_steward_ui};
GRANT USAGE ON SEQUENCE announcement_template_id_seq TO ${role_steward_ui};
GRANT INSERT ON bot_edit_announcement, bot_edit_announcement_target TO ${role_steward_ui};
GRANT UPDATE (discord_message_id, edited_at, last_error) ON announcement_channel TO ${role_discord_bot};
GRANT UPDATE (message_id, error) ON bot_post_announcement_target TO ${role_discord_bot};
GRANT UPDATE (edited, error) ON bot_edit_announcement_target TO ${role_discord_bot};
