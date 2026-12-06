-- A private test sends the exact payload Steward rendered, so a later block change cannot alter what was tested.
CREATE TABLE bot_preview_payload
(
    request  bigint      PRIMARY KEY
        CONSTRAINT bot_preview_payload_request_fkey REFERENCES bot_inbox (id) ON DELETE CASCADE,
    person   varchar(32) NOT NULL,
    language varchar(16) NOT NULL
        CONSTRAINT bot_preview_payload_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    payload  text        NOT NULL,
    revision timestamptz,
    approval bigint
);
COMMENT ON TABLE bot_preview_payload IS 'Owned by discord-bot, which claims its inbox: the Discord message Steward rendered that a PREVIEW_PAYLOAD row of bot_inbox sends the admin unchanged.';

ALTER TABLE bot_inbox DROP CONSTRAINT bot_inbox_kind_check;
ALTER TABLE bot_inbox
    ADD CONSTRAINT bot_inbox_kind_check
        CHECK (kind IN ('GRANT', 'REVOKE', 'UNLINK', 'SET_PLAYTIME', 'POST_ALERT', 'PAYMENT_BOOKED',
                        'PREVIEW_MESSAGE', 'PREVIEW_DOCUMENT', 'POST_ANNOUNCEMENT', 'EDIT_ANNOUNCEMENT',
                        'PREVIEW_PAYLOAD'));

GRANT SELECT ON bot_preview_payload TO ${role_read};
GRANT INSERT ON bot_preview_payload TO ${role_steward_ui};
