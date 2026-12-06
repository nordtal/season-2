-- Announcements track each language send as a typed post with attempts, per-language inbox rows and safe removal.
ALTER TABLE announcement
    ADD COLUMN removed timestamptz;

ALTER TABLE announcement_delivery_revision
    ADD CONSTRAINT announcement_delivery_revision_id_announcement_key UNIQUE (id, announcement);

ALTER TABLE announcement_channel DROP CONSTRAINT announcement_channel_last_error_check;
ALTER TABLE announcement_channel
    ADD CONSTRAINT announcement_channel_last_error_check CHECK (last_error IN (
        'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
        'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
        'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
        'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE'));

ALTER TABLE bot_post_announcement_target DROP CONSTRAINT bot_post_announcement_target_error_check;
ALTER TABLE bot_post_announcement_target
    ADD CONSTRAINT bot_post_announcement_target_error_check CHECK (error IN (
        'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
        'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
        'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
        'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE'));

ALTER TABLE bot_edit_announcement_target DROP CONSTRAINT bot_edit_announcement_target_error_check;
ALTER TABLE bot_edit_announcement_target
    ADD CONSTRAINT bot_edit_announcement_target_error_check CHECK (error IN (
        'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
        'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
        'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
        'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE'));

CREATE TABLE announcement_post
(
    id           bigserial   PRIMARY KEY
        CONSTRAINT announcement_post_id_check CHECK (id <= 2000000000),
    announcement bigint      NOT NULL
        CONSTRAINT announcement_post_announcement_fkey REFERENCES announcement (id),
    language     varchar(16) NOT NULL
        CONSTRAINT announcement_post_language_check CHECK (language ~ '^[a-z]{2,3}(-[a-z0-9]+)*$'),
    channel      varchar(32) NOT NULL
        CONSTRAINT announcement_post_channel_check CHECK (channel ~ '^[0-9]{1,32}$'),
    revision     bigint,
    request      bigint
        CONSTRAINT announcement_post_request_fkey REFERENCES bot_inbox (id) ON DELETE SET NULL,
    state        varchar(16) NOT NULL
        CONSTRAINT announcement_post_state_check CHECK (state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED', 'POSTED', 'ABSENT')),
    reason       varchar(32)
        CONSTRAINT announcement_post_reason_check CHECK (reason IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
            'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
            'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
            'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE')),
    message_id   varchar(32)
        CONSTRAINT announcement_post_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$'),
    next_check   timestamptz,
    watch_until  timestamptz,
    created      timestamptz NOT NULL DEFAULT now(),
    settled      timestamptz,
    legacy       boolean     NOT NULL DEFAULT false,
    CONSTRAINT announcement_post_legacy_revision_check CHECK (legacy OR revision IS NOT NULL),
    CONSTRAINT announcement_post_revision_announcement_fkey
        FOREIGN KEY (revision, announcement) REFERENCES announcement_delivery_revision (id, announcement),
    CONSTRAINT announcement_post_revision_target_fkey
        FOREIGN KEY (revision, language) REFERENCES announcement_delivery_target (revision, language),
    CONSTRAINT announcement_post_revision_language_key UNIQUE (revision, language)
);
COMMENT ON TABLE announcement_post IS 'Owned by steward and discord-bot: one intended Discord message for one language of an announcement delivery revision, with its marker identity and delivery outcome.';

CREATE UNIQUE INDEX announcement_post_one_open_idx
    ON announcement_post (announcement, language)
    WHERE state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED');
CREATE INDEX announcement_post_reconcile_idx
    ON announcement_post (next_check)
    WHERE state = 'UNSETTLED';
CREATE INDEX announcement_post_watch_idx
    ON announcement_post (watch_until)
    WHERE watch_until IS NOT NULL;

-- Classify legacy never-posted targets with uncertain outcomes (TIMED_OUT or DELIVERY_FAILED) as UNSETTLED.
INSERT INTO announcement_post (announcement, language, channel, state, reason, legacy)
SELECT c.announcement, c.language, c.channel, 'UNSETTLED', 'LEGACY_UNVERIFIABLE', true
FROM announcement_channel c
WHERE c.posted IS NULL
  AND c.last_error IN ('TIMED_OUT', 'DELIVERY_FAILED');

-- Classify any in-flight legacy POST_ANNOUNCEMENT targets that had not recorded a post yet.
INSERT INTO announcement_post (announcement, language, channel, request, state, reason, legacy)
SELECT DISTINCT ON (p.announcement, t.language)
       p.announcement, t.language, t.channel, i.id, 'UNSETTLED', 'LEGACY_UNVERIFIABLE', true
FROM bot_inbox i
JOIN bot_post_announcement p ON p.request = i.id
JOIN bot_post_announcement_target t ON t.request = p.request
JOIN announcement_channel c ON c.announcement = p.announcement AND c.language = t.language
WHERE i.kind = 'POST_ANNOUNCEMENT'
  AND i.status = 'RUNNING'
  AND t.posted IS NULL
  AND c.posted IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM announcement_post existing
      WHERE existing.announcement = p.announcement
        AND existing.language = t.language
        AND existing.state IN ('PENDING', 'IN_FLIGHT', 'UNSETTLED'))
ORDER BY p.announcement, t.language, i.id DESC;

-- Return 0-of-N legacy failed announcements to Drafts where no target is posted and none is UNSETTLED.
UPDATE announcement a
SET sent = NULL
WHERE a.sent IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM announcement_channel c
      WHERE c.announcement = a.id AND c.posted IS NOT NULL)
  AND NOT EXISTS (
      SELECT 1 FROM announcement_post p
      WHERE p.announcement = a.id AND p.state = 'UNSETTLED');

CREATE TABLE announcement_post_attempt
(
    id            bigserial   PRIMARY KEY,
    post          bigint      NOT NULL
        CONSTRAINT announcement_post_attempt_post_fkey REFERENCES announcement_post (id),
    request       bigint
        CONSTRAINT announcement_post_attempt_request_fkey REFERENCES bot_inbox (id) ON DELETE SET NULL,
    holder        uuid        NOT NULL,
    history_floor varchar(20) NOT NULL
        CONSTRAINT announcement_post_attempt_history_floor_check CHECK (history_floor ~ '^[0-9]{1,20}$'),
    started       timestamptz NOT NULL DEFAULT now(),
    finished      timestamptz,
    result        varchar(16)
        CONSTRAINT announcement_post_attempt_result_check CHECK (result IN ('POSTED', 'REFUSED', 'AMBIGUOUS', 'ORPHANED')),
    error         varchar(32)
        CONSTRAINT announcement_post_attempt_error_check CHECK (error IN (
            'ANNOUNCEMENT_MISSING', 'RENDER_FAILED', 'CHANNEL_NOT_FOUND', 'CHANNEL_GONE', 'CHANNEL_NOT_POSTABLE',
            'MISSING_PERMISSIONS', 'MESSAGE_NOT_FOUND', 'TIMED_OUT', 'DISCORD_REJECTED', 'DISCORD_UNAVAILABLE',
            'DELIVERY_FAILED', 'REQUEST_CANCELLED', 'REQUEST_EXPIRED', 'REQUEST_INTERRUPTED',
            'HISTORY_TOO_LONG', 'LEGACY_UNVERIFIABLE')),
    message_id    varchar(32)
        CONSTRAINT announcement_post_attempt_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$')
);
COMMENT ON TABLE announcement_post_attempt IS 'Owned by discord-bot: one send attempt for an announcement post, recorded with its holder and history floor before Discord I/O.';

CREATE INDEX announcement_post_attempt_post_idx ON announcement_post_attempt (post, id);
CREATE INDEX announcement_post_attempt_open_holder_idx
    ON announcement_post_attempt (holder)
    WHERE finished IS NULL;

CREATE TABLE bot_post_announcement_language
(
    request bigint PRIMARY KEY
        CONSTRAINT bot_post_announcement_language_request_fkey REFERENCES bot_inbox (id) ON DELETE CASCADE,
    post    bigint NOT NULL
        CONSTRAINT bot_post_announcement_language_post_fkey REFERENCES announcement_post (id)
);
COMMENT ON TABLE bot_post_announcement_language IS 'Owned by discord-bot, which claims its inbox: one language post of an announcement that a POST_ANNOUNCEMENT_LANGUAGE row delivers.';

ALTER TABLE bot_inbox DROP CONSTRAINT bot_inbox_kind_check;
ALTER TABLE bot_inbox
    ADD CONSTRAINT bot_inbox_kind_check
        CHECK (kind IN ('GRANT', 'REVOKE', 'UNLINK', 'SET_PLAYTIME', 'POST_ALERT', 'PAYMENT_BOOKED',
                        'PREVIEW_MESSAGE', 'PREVIEW_DOCUMENT', 'POST_ANNOUNCEMENT', 'EDIT_ANNOUNCEMENT',
                        'PREVIEW_PAYLOAD', 'POST_ANNOUNCEMENT_LANGUAGE'));

-- Link announcement journal entries to their announcement so receipts stay reachable after removal.
ALTER TABLE journal_entry
    ADD COLUMN announcement bigint
        CONSTRAINT journal_entry_announcement_fkey REFERENCES announcement (id) ON DELETE SET NULL;
CREATE INDEX journal_entry_announcement_idx
    ON journal_entry (announcement)
    WHERE announcement IS NOT NULL;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_action_check;
ALTER TABLE journal_entry
    ADD CONSTRAINT journal_entry_action_check CHECK (action IN (
        'ADMIN_ROOT', 'GRANT_ADMIN', 'REVOKE_ADMIN', 'ENFORCE_PACK', 'EXEMPT_PACK', 'GRANT_ACCESS', 'REVOKE_ACCESS',
        'SET_PLAYTIME', 'LINK', 'UNLINK', 'SETTLE', 'CANCEL_PAYMENT', 'REGISTER_KEY', 'HELD_KEY', 'RENAME_KEY',
        'REMOVE_KEY', 'ADD_AUTHENTICATOR', 'USED_AUTHENTICATOR', 'REMOVE_AUTHENTICATOR', 'FORGET_FACTORS',
        'WEB_PUSH_SUBSCRIBE', 'WEB_PUSH_UNSUBSCRIBE', 'WEB_PUSH_TEST', 'SET_ALERT_PREFERENCE', 'CONSOLE',
        'SAVE_SETTINGS', 'SAVE_MESSAGES', 'SAVE_NPC', 'REMOVE_NPC', 'ADD_PLUGIN', 'REMOVE_PLUGIN', 'REQUEST_RUN',
        'CANCEL_RUN', 'DOWNLOAD_BACKUP', 'CONNECT_BACKUP_ACCOUNT', 'DISCONNECT_BACKUP_ACCOUNT',
        'CHOOSE_BACKUP_ACCOUNT', 'DOWNLOAD_RECOVERY_FILE', 'ANNOUNCE', 'REMOVE_ANNOUNCEMENT',
        'DELETE_STRAY_ANNOUNCEMENT', 'COMPLETE_OBJECTIVE', 'UNLOCK_MILESTONE', 'START_GAME', 'LINK_CODES_EXHAUSTED',
        'SET_AURA', 'SET_SPINS', 'SERVICE_DOWN', 'BACKUP_STALE', 'DISK_FULL', 'MEMORY_FULL', 'IMAGE_DRIFT',
        'PACK_DEAD', 'RUN_FAILED', 'PAYMENT_NEEDS_LOOK', 'LINK_REFUSED', 'LINK_FAILED', 'PURCHASE_FAILED',
        'DM_NOT_DELIVERED', 'ROLE_NOT_CHANGED', 'ROLE_AMBIGUOUS', 'ROLE_NOT_CREATED', 'LOCK_NOT_KEPT',
        'LOCK_WITHOUT_CHANNEL', 'REMOVE_STACK', 'OPEN_INVENTORY', 'RESET_TRACK', 'SET_LAUNCH_DATE', 'LAUNCH_NOW',
        'CLOSE_SEASON', 'SET_MAINTENANCE', 'SWITCH_MODE', 'START_CHANNEL_HIDDEN', 'LANGUAGE_NOT_KEPT',
        'CHANNEL_SEEN'));

CREATE TABLE journal_stray_announcement
(
    entry        uuid        PRIMARY KEY
        CONSTRAINT journal_stray_announcement_entry_fkey REFERENCES journal_entry (id) ON DELETE CASCADE,
    channel      varchar(32) NOT NULL
        CONSTRAINT journal_stray_announcement_channel_check CHECK (channel ~ '^[0-9]{1,32}$'),
    channel_name varchar(100)
        CONSTRAINT journal_stray_announcement_channel_name_check CHECK (channel_name IS NULL OR length(channel_name) > 0),
    message_id   varchar(32) NOT NULL
        CONSTRAINT journal_stray_announcement_message_id_check CHECK (message_id ~ '^[0-9]{1,32}$')
);
COMMENT ON TABLE journal_stray_announcement IS 'Owned by steward: the channel and Discord message id of a duplicate announcement message deleted by the bot.';

GRANT SELECT ON announcement_post, announcement_post_attempt, bot_post_announcement_language TO ${role_read};
GRANT INSERT, UPDATE (state, reason, request, settled, next_check, watch_until)
    ON announcement_post TO ${role_steward_ui};
GRANT USAGE ON SEQUENCE announcement_post_id_seq TO ${role_steward_ui}, ${role_discord_bot};
GRANT INSERT ON bot_post_announcement_language TO ${role_steward_ui};
GRANT UPDATE (status, finished) ON bot_inbox TO ${role_steward_ui};
GRANT INSERT, UPDATE (state, reason, message_id, next_check, watch_until, settled)
    ON announcement_post TO ${role_discord_bot};
GRANT INSERT, UPDATE (finished, result, error, message_id)
    ON announcement_post_attempt TO ${role_discord_bot};
GRANT USAGE ON SEQUENCE announcement_post_attempt_id_seq TO ${role_discord_bot};
GRANT INSERT, UPDATE (channel) ON announcement_channel TO ${role_discord_bot};
GRANT UPDATE (sent) ON announcement TO ${role_discord_bot};
GRANT SELECT, INSERT ON journal_stray_announcement TO ${role_steward_ui}, ${role_discord_bot};
