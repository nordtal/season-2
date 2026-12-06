-- Persist the SMP milestone track's applied snapshot, reset generation and refusal state, bind objective and milestone
-- inbox requests to their milestone and generation, and allow CHECK_SETTINGS to return its registry identity.
ALTER TABLE smp_complete_objective
    ADD COLUMN milestone_key    text,
    ADD COLUMN reset_generation bigint;
COMMENT ON COLUMN smp_complete_objective.milestone_key IS 'The milestone that owns the objective to complete, or NULL for legacy unbound requests.';
COMMENT ON COLUMN smp_complete_objective.reset_generation IS 'The track reset generation the caller observed, or NULL for legacy unbound requests.';

ALTER TABLE smp_unlock_milestone
    ADD COLUMN reset_generation bigint;
COMMENT ON COLUMN smp_unlock_milestone.reset_generation IS 'The track reset generation the caller observed, or NULL for legacy requests.';

ALTER TABLE journal_objective
    ADD COLUMN milestone text;
COMMENT ON COLUMN journal_objective.milestone IS 'The milestone key owning the completed objective, or NULL on older entries.';

ALTER TABLE smp_inbox DROP CONSTRAINT smp_inbox_outcome_only_answered;
ALTER TABLE smp_inbox
    ADD CONSTRAINT smp_inbox_outcome_only_answered
        CHECK (outcome IS NULL
            OR (status = 'DONE' AND kind IN ('AREA_DRAFT', 'SPAWN_EXCEPTION_DRAFT', 'CHECK_SETTINGS')));
COMMENT ON COLUMN smp_inbox.outcome IS 'The answer left by a done AREA_DRAFT, SPAWN_EXCEPTION_DRAFT or CHECK_SETTINGS request.';

ALTER TABLE smp_refusal DROP CONSTRAINT smp_refusal_reason_check;
ALTER TABLE smp_refusal
    ADD CONSTRAINT smp_refusal_reason_check CHECK (reason IN (
        'NO_ACTIVE_MILESTONE', 'NO_SUCH_OBJECTIVE', 'MILESTONE_NOT_ACTIVE', 'NOT_HERE', 'SETTINGS_REFUSED',
        'STACK_CHANGED', 'LIVE_REMOVAL_UNAVAILABLE', 'NOT_EDITABLE', 'NO_BLOCK_IN_SIGHT', 'NO_AREA_DRAFT',
        'HOTBAR_FULL', 'WRONG_WORLD', 'NO_EXAMPLE', 'CAPTURE_ACTIVE', 'NO_SPAWN_EXCEPTION_DRAFT',
        'PACK_OFFER_STALE', 'PACK_OFFER_GUARDED',
        'OBJECTIVE_PARENT_NOT_ACTIVE', 'OBJECTIVE_ALREADY_COMPLETE', 'TRACK_RESET_CHANGED',
        'UNBOUND_OBJECTIVE_REQUEST'));

CREATE TABLE smp_track_state
(
    id                      boolean     PRIMARY KEY DEFAULT true CONSTRAINT smp_track_state_singleton CHECK (id),
    reset_generation        bigint      NOT NULL DEFAULT 0
        CONSTRAINT smp_track_state_reset_generation_check CHECK (reset_generation >= 0),
    applied_revision        text,
    applied_border_revision text,
    applied_at              timestamptz,
    refused_revision        text,
    refused_border_revision text,
    refused_reason          text,
    reconcile_pending       boolean     NOT NULL DEFAULT false,
    reconcile_milestone_key text,
    registry_identity       text
);
COMMENT ON TABLE smp_track_state IS 'Owned by smp: the applied milestones and border revisions, reset generation, last reload refusal and pending milestone reconciliation.';

CREATE TABLE smp_applied_milestone
(
    key            text        PRIMARY KEY,
    ordinal        integer     NOT NULL CONSTRAINT smp_applied_milestone_ordinal_check CHECK (ordinal >= 0),
    name_en        text        NOT NULL DEFAULT '',
    name_de        text        NOT NULL DEFAULT '',
    unlocks        varchar(16) NOT NULL
        CONSTRAINT smp_applied_milestone_unlocks_check CHECK (unlocks IN ('BORDER', 'NETHER', 'END', 'NOTHING')),
    admin_unlocked boolean     NOT NULL DEFAULT false,
    CONSTRAINT smp_applied_milestone_ordinal_key UNIQUE (ordinal)
);
COMMENT ON TABLE smp_applied_milestone IS 'Owned by smp: the ordered milestones currently applied by the live SMP track.';

CREATE TABLE smp_applied_milestone_region
(
    milestone_key text    NOT NULL
        CONSTRAINT smp_applied_milestone_region_milestone_fkey REFERENCES smp_applied_milestone (key) ON DELETE CASCADE,
    ordinal       integer NOT NULL CONSTRAINT smp_applied_milestone_region_ordinal_check CHECK (ordinal >= 0),
    region        text    NOT NULL,
    CONSTRAINT smp_applied_milestone_region_pkey PRIMARY KEY (milestone_key, ordinal)
);
COMMENT ON TABLE smp_applied_milestone_region IS 'Owned by smp: the border regions unlocked by each applied milestone, in declaration order.';

CREATE TABLE smp_applied_objective
(
    milestone_key text        NOT NULL
        CONSTRAINT smp_applied_objective_milestone_fkey REFERENCES smp_applied_milestone (key) ON DELETE CASCADE,
    key           text        NOT NULL,
    ordinal       integer     NOT NULL CONSTRAINT smp_applied_objective_ordinal_check CHECK (ordinal >= 0),
    name_en       text        NOT NULL DEFAULT '',
    name_de       text        NOT NULL DEFAULT '',
    type          varchar(16) NOT NULL
        CONSTRAINT smp_applied_objective_type_check CHECK (type IN ('HAND_IN', 'STATISTIC', 'ADVANCEMENT')),
    target        bigint      NOT NULL CONSTRAINT smp_applied_objective_target_check CHECK (target > 0),
    aura_budget   integer     NOT NULL DEFAULT 0 CONSTRAINT smp_applied_objective_aura_check CHECK (aura_budget >= 0),
    spin_budget   integer     NOT NULL DEFAULT 0 CONSTRAINT smp_applied_objective_spin_check CHECK (spin_budget >= 0),
    CONSTRAINT smp_applied_objective_pkey PRIMARY KEY (milestone_key, key),
    CONSTRAINT smp_applied_objective_ordinal_key UNIQUE (milestone_key, ordinal)
);
COMMENT ON TABLE smp_applied_objective IS 'Owned by smp: the ordered objectives currently applied for each milestone on the live SMP track.';

CREATE TABLE smp_applied_setting_node
(
    group_name varchar(32)  NOT NULL
        CONSTRAINT smp_applied_setting_node_group_check CHECK (group_name IN ('milestones', 'custom-border')),
    path       varchar(128) NOT NULL,
    node       smallint     NOT NULL CONSTRAINT smp_applied_setting_node_node_check CHECK (node >= 0),
    parent     smallint,
    field      varchar(128),
    ordinal    smallint     CONSTRAINT smp_applied_setting_node_ordinal_check CHECK (ordinal >= 0),
    kind       varchar(8)   NOT NULL
        CONSTRAINT smp_applied_setting_node_kind_check
            CHECK (kind IN ('STRING', 'NUMBER', 'BOOLEAN', 'NULL', 'LIST', 'OBJECT')),
    string     text,
    number     numeric,
    flag       boolean,
    CONSTRAINT smp_applied_setting_node_pkey PRIMARY KEY (group_name, path, node),
    CONSTRAINT smp_applied_setting_node_parent_fkey FOREIGN KEY (group_name, path, parent)
        REFERENCES smp_applied_setting_node (group_name, path, node) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT smp_applied_setting_node_root_iff_no_parent CHECK ((node = 0) = (parent IS NULL)),
    CONSTRAINT smp_applied_setting_node_field_or_ordinal
        CHECK (parent IS NULL AND field IS NULL AND ordinal IS NULL
            OR parent IS NOT NULL AND (field IS NULL) <> (ordinal IS NULL)),
    CONSTRAINT smp_applied_setting_node_string_iff_string CHECK ((kind = 'STRING') = (string IS NOT NULL)),
    CONSTRAINT smp_applied_setting_node_number_iff_number CHECK ((kind = 'NUMBER') = (number IS NOT NULL)),
    CONSTRAINT smp_applied_setting_node_flag_iff_boolean CHECK ((kind = 'BOOLEAN') = (flag IS NOT NULL))
);
COMMENT ON TABLE smp_applied_setting_node IS 'Owned by smp: the last validated milestones and custom-border override values persisted as atomic nodes for boot recovery.';

CREATE FUNCTION smp_applied_setting_value(group_name text, path text, node smallint DEFAULT 0)
    RETURNS jsonb
    LANGUAGE plpgsql STABLE AS $$
DECLARE
    own smp_applied_setting_node;
BEGIN
    SELECT * INTO own FROM smp_applied_setting_node AS n
    WHERE n.group_name = $1 AND n.path = $2 AND n.node = $3;
    RETURN CASE own.kind
        WHEN 'STRING' THEN to_jsonb(own.string)
        WHEN 'NUMBER' THEN to_jsonb(own.number)
        WHEN 'BOOLEAN' THEN to_jsonb(own.flag)
        WHEN 'NULL' THEN 'null'::jsonb
        WHEN 'LIST' THEN coalesce((
            SELECT jsonb_agg(smp_applied_setting_value($1, $2, c.node) ORDER BY c.ordinal)
            FROM smp_applied_setting_node AS c
            WHERE c.group_name = $1 AND c.path = $2 AND c.parent = $3), '[]')
        WHEN 'OBJECT' THEN coalesce((
            SELECT jsonb_object_agg(c.field, smp_applied_setting_value($1, $2, c.node))
            FROM smp_applied_setting_node AS c
            WHERE c.group_name = $1 AND c.path = $2 AND c.parent = $3), '{}')
    END;
END
$$;

GRANT SELECT, INSERT, UPDATE, DELETE ON smp_track_state, smp_applied_milestone, smp_applied_milestone_region,
    smp_applied_objective, smp_applied_setting_node TO ${role_smp};
GRANT SELECT ON smp_track_state, smp_applied_milestone, smp_applied_milestone_region,
    smp_applied_objective TO ${role_steward_ui};
