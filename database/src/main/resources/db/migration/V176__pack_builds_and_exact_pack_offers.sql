-- Exact pack publications, fenced build attempts, bounded shelf reservations, and offer recovery guards.
-- Every change expands the schema and keeps existing columns intact.

CREATE TABLE pack_publication
(
    id            bigint       GENERATED ALWAYS AS IDENTITY CONSTRAINT pack_publication_pkey PRIMARY KEY,
    kind          varchar(16)  NOT NULL CONSTRAINT pack_publication_kind_check CHECK (kind IN ('MAIN', 'MAP')),
    url           text         NOT NULL,
    sha1          char(40)     NOT NULL CONSTRAINT pack_publication_sha1_check CHECK (sha1 ~ '^[0-9a-f]{40}$'),
    size_bytes    bigint       CONSTRAINT pack_publication_size_bytes_check CHECK (size_bytes IS NULL OR size_bytes >= 0),
    built_at      timestamptz,
    attempt_id    bigint,
    builder_image varchar(128),
    run_id        bigint       CONSTRAINT pack_publication_run_fkey REFERENCES steward_inbox (id) ON DELETE SET NULL,
    previous_id   bigint       CONSTRAINT pack_publication_previous_fkey REFERENCES pack_publication (id),
    published_at  timestamptz  NOT NULL DEFAULT now(),
    legacy        boolean      NOT NULL DEFAULT false
);
CREATE INDEX pack_publication_kind_published_idx ON pack_publication (kind, id DESC);
COMMENT ON TABLE pack_publication IS 'Owned by steward-agent: immutable publication record for each published main or map pack with provenance and rollback lineage.';

ALTER TABLE published_pack
    ADD COLUMN publication_id bigint CONSTRAINT published_pack_publication_fkey REFERENCES pack_publication (id),
    ADD COLUMN size_bytes     bigint CONSTRAINT published_pack_size_bytes_check CHECK (size_bytes IS NULL OR size_bytes >= 0),
    ADD COLUMN built_at       timestamptz,
    ADD COLUMN builder_image  varchar(128),
    ADD COLUMN legacy         boolean NOT NULL DEFAULT false;

-- Backfill existing published_pack rows as legacy publications so every active pack has a publication id.
WITH seeded AS (
    INSERT INTO pack_publication (kind, url, sha1, published_at, legacy)
    SELECT kind, url, lower(sha1), updated, true
    FROM published_pack
    WHERE publication_id IS NULL
    RETURNING id, kind
)
UPDATE published_pack p
SET publication_id = s.id,
    legacy = true
FROM seeded s
WHERE p.kind = s.kind;

CREATE TABLE pack_build_attempt
(
    id             bigint       GENERATED ALWAYS AS IDENTITY CONSTRAINT pack_build_attempt_pkey PRIMARY KEY,
    state          varchar(16)  NOT NULL
        CONSTRAINT pack_build_attempt_state_check
        CHECK (state IN ('QUEUED', 'BUILDING', 'PUBLISHED', 'UNCHANGED', 'FAILED', 'SUPERSEDED')),
    owner_token    uuid,
    owner_kind     varchar(16)
        CONSTRAINT pack_build_attempt_owner_kind_check CHECK (owner_kind IS NULL OR owner_kind IN ('RESIDENT', 'ONE_SHOT')),
    fencing_epoch  bigint,
    input_snapshot text,
    build_id       bigint       CONSTRAINT pack_build_attempt_build_fkey REFERENCES pack_build (id),
    publication_id bigint       CONSTRAINT pack_build_attempt_publication_fkey REFERENCES pack_publication (id),
    published_sha1 char(40)
        CONSTRAINT pack_build_attempt_sha1_check CHECK (published_sha1 IS NULL OR published_sha1 ~ '^[0-9a-f]{40}$'),
    retry_of       bigint       CONSTRAINT pack_build_attempt_retry_fkey REFERENCES pack_build_attempt (id),
    started_at     timestamptz  NOT NULL DEFAULT now(),
    finished_at    timestamptz,
    error          text
);
CREATE INDEX pack_build_attempt_id_desc_idx ON pack_build_attempt (id DESC);
CREATE UNIQUE INDEX pack_build_attempt_one_open_retry_idx
    ON pack_build_attempt (retry_of)
    WHERE retry_of IS NOT NULL AND state IN ('QUEUED', 'BUILDING');
COMMENT ON TABLE pack_build_attempt IS 'Owned by steward-agent with retry inserts by steward: numbered main pack build attempts with MVCC input snapshots and outcomes.';

ALTER TABLE pack_publication
    ADD CONSTRAINT pack_publication_attempt_fkey FOREIGN KEY (attempt_id) REFERENCES pack_build_attempt (id);

ALTER TABLE pack_build
    ADD COLUMN attempt_id     bigint CONSTRAINT pack_build_attempt_fkey REFERENCES pack_build_attempt (id),
    ADD COLUMN builder_image  varchar(128),
    ADD COLUMN input_snapshot text,
    ADD COLUMN owner_token    uuid;

CREATE TABLE pack_build_lane
(
    one                  boolean      DEFAULT true CONSTRAINT pack_build_lane_pkey PRIMARY KEY CONSTRAINT pack_build_lane_one CHECK (one),
    owner_token          uuid         NOT NULL,
    owner_kind           varchar(16)  NOT NULL CONSTRAINT pack_build_lane_owner_kind_check CHECK (owner_kind IN ('RESIDENT', 'ONE_SHOT')),
    run_id               bigint       CONSTRAINT pack_build_lane_run_fkey REFERENCES steward_inbox (id) ON DELETE SET NULL,
    claimed_at           timestamptz  NOT NULL DEFAULT now(),
    expires_at           timestamptz  NOT NULL,
    fencing_epoch        bigint       NOT NULL DEFAULT 1 CHECK (fencing_epoch >= 1),
    input_error          text,
    input_error_at       timestamptz,
    input_error_snapshot text
);
COMMENT ON TABLE pack_build_lane IS 'Owned by steward-agent: single-row fenced lease for main pack builds and current input read failure diagnostics.';

CREATE TABLE pack_artifact_reservation
(
    id          bigint      GENERATED ALWAYS AS IDENTITY CONSTRAINT pack_artifact_reservation_pkey PRIMARY KEY,
    sha1        char(40)    NOT NULL CONSTRAINT pack_artifact_reservation_sha1_check CHECK (sha1 ~ '^[0-9a-f]{40}$'),
    run_id      bigint      CONSTRAINT pack_artifact_reservation_run_fkey REFERENCES steward_inbox (id) ON DELETE CASCADE,
    offer_id    uuid,
    reserved_at timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL,
    released_at timestamptz
);
CREATE INDEX pack_artifact_reservation_active_idx
    ON pack_artifact_reservation (sha1, expires_at)
    WHERE released_at IS NULL;
COMMENT ON TABLE pack_artifact_reservation IS 'Owned by steward-agent and released by smp: bounded retention holds keeping offered pack artifacts on the shelf through download.';

CREATE TABLE steward_live_swap
(
    request               bigint      PRIMARY KEY
        CONSTRAINT steward_live_swap_request_fkey REFERENCES steward_inbox (id) ON DELETE CASCADE,
    source                varchar(16) NOT NULL
        CONSTRAINT steward_live_swap_source_check CHECK (source IN ('MANUAL', 'POST_UPDATE', 'LEGACY')),
    target_publication_id bigint
        CONSTRAINT steward_live_swap_publication_fkey REFERENCES pack_publication (id),
    target_sha1           char(40)
        CONSTRAINT steward_live_swap_sha1_check CHECK (target_sha1 IS NULL OR target_sha1 ~ '^[0-9a-f]{40}$'),
    source_run_id         bigint
        CONSTRAINT steward_live_swap_source_run_fkey REFERENCES steward_inbox (id) ON DELETE SET NULL
);
COMMENT ON TABLE steward_live_swap IS 'Owned by steward and steward-agent: exact main pack publication target and trigger discriminator for a LIVE_SWAP run.';

INSERT INTO steward_live_swap (request, source)
SELECT id, 'LEGACY'
FROM steward_inbox
WHERE kind = 'LIVE_SWAP'
ON CONFLICT (request) DO NOTHING;

CREATE TABLE smp_process_generation
(
    generation     uuid        PRIMARY KEY,
    effect_version integer     NOT NULL CHECK (effect_version >= 1),
    started_at     timestamptz NOT NULL DEFAULT now(),
    ended_at       timestamptz,
    active         boolean     NOT NULL DEFAULT true
);
CREATE UNIQUE INDEX smp_process_generation_one_active_idx
    ON smp_process_generation (active)
    WHERE active;
COMMENT ON TABLE smp_process_generation IS 'Owned by smp: current running Paper process generation and supported pack-offer effect contract version.';

CREATE TABLE pack_offer
(
    id                  uuid        PRIMARY KEY,
    run_id              bigint      UNIQUE
        CONSTRAINT pack_offer_run_fkey REFERENCES steward_inbox (id) ON DELETE CASCADE,
    inbox_request_id    bigint      UNIQUE
        CONSTRAINT pack_offer_inbox_fkey REFERENCES smp_inbox (id) ON DELETE SET NULL,
    source              varchar(16) NOT NULL
        CONSTRAINT pack_offer_source_check CHECK (source IN ('MANUAL', 'POST_UPDATE', 'LEGACY')),
    effect_version      integer     NOT NULL DEFAULT 1 CHECK (effect_version >= 1),
    main_publication_id bigint
        CONSTRAINT pack_offer_main_pub_fkey REFERENCES pack_publication (id),
    main_sha1           char(40)    NOT NULL
        CONSTRAINT pack_offer_main_sha1_check CHECK (main_sha1 ~ '^[0-9a-f]{40}$'),
    main_url            text        NOT NULL,
    main_protocol_id    uuid        NOT NULL UNIQUE,
    map_publication_id  bigint
        CONSTRAINT pack_offer_map_pub_fkey REFERENCES pack_publication (id),
    map_sha1            char(40)
        CONSTRAINT pack_offer_map_sha1_check CHECK (map_sha1 IS NULL OR map_sha1 ~ '^[0-9a-f]{40}$'),
    map_url             text,
    map_protocol_id     uuid        UNIQUE,
    target_generation   uuid
        CONSTRAINT pack_offer_generation_fkey REFERENCES smp_process_generation (generation),
    deadline            timestamptz NOT NULL,
    state               varchar(16) NOT NULL
        CONSTRAINT pack_offer_state_check CHECK (state IN ('QUEUED', 'CLAIMED', 'SENDING', 'SENT', 'REFUSED', 'UNCERTAIN')),
    refusal_reason      varchar(64),
    zero_offer_proved   boolean     NOT NULL DEFAULT false,
    audience_unknown    boolean     NOT NULL DEFAULT false,
    resolved_at         timestamptz,
    created_at          timestamptz NOT NULL DEFAULT now(),
    claimed_at          timestamptz,
    completed_at        timestamptz,
    CONSTRAINT pack_offer_map_whole
        CHECK ((map_url IS NULL) = (map_sha1 IS NULL) AND (map_sha1 IS NULL) = (map_protocol_id IS NULL))
);
CREATE INDEX pack_offer_unresolved_idx
    ON pack_offer (state, created_at DESC)
    WHERE state IN ('CLAIMED', 'SENDING', 'UNCERTAIN') AND NOT zero_offer_proved AND resolved_at IS NULL;
COMMENT ON TABLE pack_offer IS 'Owned by steward-agent and updated by smp: authoritative offer record binding run, exact main and map publications, protocol UUIDs, generation, deadline and recovery guard state.';

CREATE TABLE pack_offer_recipient
(
    offer_id    uuid        NOT NULL
        CONSTRAINT pack_offer_recipient_offer_fkey REFERENCES pack_offer (id) ON DELETE CASCADE,
    player_uuid uuid        NOT NULL,
    session_id  uuid        NOT NULL,
    state       varchar(16) NOT NULL
        CONSTRAINT pack_offer_recipient_state_check
        CHECK (state IN ('POSSIBLE', 'SENT', 'SKIPPED', 'LOADED', 'DECLINED', 'FAILED', 'DISCONNECTED', 'TIMED_OUT')),
    main_status varchar(32),
    map_status  varchar(32),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pack_offer_recipient_pkey PRIMARY KEY (offer_id, player_uuid)
);
CREATE INDEX pack_offer_recipient_player_idx ON pack_offer_recipient (player_uuid, state);
COMMENT ON TABLE pack_offer_recipient IS 'Owned by smp: per-player session, possible-effect claim and observed client resource pack receipts for one pack offer.';

ALTER TABLE smp_send_pack
    ADD COLUMN offer_id          uuid CONSTRAINT smp_send_pack_offer_fkey REFERENCES pack_offer (id),
    ADD COLUMN main_protocol_id  uuid,
    ADD COLUMN map_protocol_id   uuid,
    ADD COLUMN target_generation uuid,
    ADD COLUMN deadline          timestamptz,
    ADD COLUMN effect_version    integer;

ALTER TABLE run_step DROP CONSTRAINT run_step_reason_check;
ALTER TABLE run_step ADD CONSTRAINT run_step_reason_check
    CHECK (reason IN ('UNREACHABLE', 'UNEXPECTED', 'CANCELLED', 'INTERRUPTED', 'NO_CONTAINER', 'REFUSED',
                      'NOT_HEALTHY', 'UNVERIFIED_STOP', 'PLAYERS_STAYED', 'PLAYERS_UNKNOWN', 'PLAYERS_LOST',
                      'NO_ROOM', 'TOOL_FAILED', 'NO_REPOSITORY', 'REFUSED_LOCAL_BUILD', 'RELEASED_MEANWHILE',
                      'OLDER_RELEASE', 'HELD', 'NOT_IN_SCOPE', 'NOTHING_HELD', 'UNNAMED', 'NEVER_DOWN',
                      'SELF', 'UNKNOWN', 'NOT_A_VOLUME', 'NO_VOLUMES', 'NOTHING_TO_REMOVE', 'NOT_SAVED',
                      'LEFT_DOWN', 'SOURCE_FAILED', 'NOT_IN_RELEASE', 'UNCLAIMED', 'UNVERIFIABLE',
                      'LOCAL_BUILD', 'FOREIGN_NEWER', 'VELOCITY_AHEAD', 'MISSING_SECRET', 'PROTOCOL_MISMATCH',
                      'PACK_CHANGED', 'RECOVERY_GUARD'));

ALTER TABLE smp_refusal DROP CONSTRAINT smp_refusal_reason_check;
ALTER TABLE smp_refusal
    ADD CONSTRAINT smp_refusal_reason_check CHECK (reason IN (
        'NO_ACTIVE_MILESTONE', 'NO_SUCH_OBJECTIVE', 'MILESTONE_NOT_ACTIVE', 'NOT_HERE', 'SETTINGS_REFUSED',
        'STACK_CHANGED', 'LIVE_REMOVAL_UNAVAILABLE', 'NOT_EDITABLE', 'NO_BLOCK_IN_SIGHT', 'NO_AREA_DRAFT',
        'HOTBAR_FULL', 'WRONG_WORLD', 'NO_EXAMPLE', 'CAPTURE_ACTIVE', 'NO_SPAWN_EXCEPTION_DRAFT',
        'PACK_OFFER_STALE', 'PACK_OFFER_GUARDED'));

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_action_check;
ALTER TABLE journal_entry
    ADD CONSTRAINT journal_entry_action_check CHECK (action IN (
        'ADMIN_ROOT', 'GRANT_ADMIN', 'REVOKE_ADMIN', 'ENFORCE_PACK', 'EXEMPT_PACK', 'GRANT_ACCESS', 'REVOKE_ACCESS',
        'SET_PLAYTIME', 'LINK', 'UNLINK', 'SETTLE', 'CANCEL_PAYMENT', 'REGISTER_KEY', 'HELD_KEY', 'RENAME_KEY',
        'REMOVE_KEY', 'ADD_AUTHENTICATOR', 'USED_AUTHENTICATOR', 'REMOVE_AUTHENTICATOR', 'FORGET_FACTORS',
        'WEB_PUSH_SUBSCRIBE', 'WEB_PUSH_UNSUBSCRIBE', 'WEB_PUSH_TEST', 'SET_ALERT_PREFERENCE', 'CONSOLE',
        'SAVE_SETTINGS', 'SAVE_MESSAGES', 'SAVE_NPC', 'REMOVE_NPC', 'ADD_PLUGIN', 'REMOVE_PLUGIN', 'REQUEST_RUN',
        'CANCEL_RUN', 'RESOLVE_PACK_OFFER', 'DOWNLOAD_BACKUP', 'CONNECT_BACKUP_ACCOUNT',
        'DISCONNECT_BACKUP_ACCOUNT', 'CHOOSE_BACKUP_ACCOUNT', 'DOWNLOAD_RECOVERY_FILE', 'ANNOUNCE',
        'REMOVE_ANNOUNCEMENT', 'DELETE_STRAY_ANNOUNCEMENT', 'COMPLETE_OBJECTIVE', 'UNLOCK_MILESTONE', 'START_GAME',
        'LINK_CODES_EXHAUSTED', 'SET_AURA', 'SET_SPINS', 'SERVICE_DOWN', 'BACKUP_STALE', 'DISK_FULL', 'MEMORY_FULL',
        'IMAGE_DRIFT', 'PACK_DEAD', 'RUN_FAILED', 'PAYMENT_NEEDS_LOOK', 'LINK_REFUSED', 'LINK_FAILED',
        'PURCHASE_FAILED', 'DM_NOT_DELIVERED', 'ROLE_NOT_CHANGED', 'ROLE_AMBIGUOUS', 'ROLE_NOT_CREATED',
        'LOCK_NOT_KEPT', 'LOCK_WITHOUT_CHANNEL', 'REMOVE_STACK', 'OPEN_INVENTORY', 'RESET_TRACK', 'SET_LAUNCH_DATE',
        'LAUNCH_NOW', 'CLOSE_SEASON', 'SET_MAINTENANCE', 'SWITCH_MODE', 'START_CHANNEL_HIDDEN', 'LANGUAGE_NOT_KEPT',
        'CHANNEL_SEEN'));

GRANT SELECT ON pack_publication, pack_build_attempt, pack_build_lane, pack_artifact_reservation,
    steward_live_swap, smp_process_generation, pack_offer, pack_offer_recipient TO ${role_read};

GRANT INSERT ON pack_build_attempt TO ${role_steward_ui};
GRANT USAGE, SELECT ON SEQUENCE pack_build_attempt_id_seq TO ${role_steward_ui};
GRANT INSERT ON steward_live_swap TO ${role_steward_ui};
GRANT UPDATE (resolved_at) ON pack_offer TO ${role_steward_ui};

GRANT INSERT, UPDATE (active, ended_at) ON smp_process_generation TO ${role_smp};
GRANT INSERT, UPDATE (state, refusal_reason, zero_offer_proved, audience_unknown, claimed_at, completed_at)
    ON pack_offer TO ${role_smp};
GRANT INSERT, UPDATE (state, main_status, map_status, updated_at) ON pack_offer_recipient TO ${role_smp};
GRANT UPDATE (released_at) ON pack_artifact_reservation TO ${role_smp};
