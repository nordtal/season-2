-- Stores each environment-overridden setting's variable name and effective non-secret value alongside its path,
-- and publishes Discord guild roles for Steward's role pickers.

CREATE TABLE setting_group_env (
    service varchar(64) NOT NULL,
    name varchar(64) NOT NULL,
    path text NOT NULL,
    variable text NOT NULL,
    value jsonb,
    PRIMARY KEY (service, name, path),
    FOREIGN KEY (service, name) REFERENCES setting_group (service, name) ON DELETE CASCADE
);

COMMENT ON TABLE setting_group_env IS 'Environment-locked setting paths with variable names and non-secret effective values.';

GRANT SELECT ON setting_group_env TO ${role_read};
GRANT SELECT, INSERT, UPDATE, DELETE ON setting_group_env
    TO ${role_discord_bot}, ${role_proxy}, ${role_limbo}, ${role_hunger_games}, ${role_smp}, ${role_steward_ui};

ALTER TABLE setting_group_env ENABLE ROW LEVEL SECURITY;
CREATE POLICY setting_group_env_read ON setting_group_env FOR SELECT USING (true);
CREATE POLICY setting_group_env_discord_bot ON setting_group_env FOR ALL TO ${role_discord_bot}
    USING (service IN ('discord-bot', 'network')) WITH CHECK (service IN ('discord-bot', 'network'));
CREATE POLICY setting_group_env_proxy ON setting_group_env FOR ALL TO ${role_proxy}
    USING (service IN ('proxy', 'network')) WITH CHECK (service IN ('proxy', 'network'));
CREATE POLICY setting_group_env_limbo ON setting_group_env FOR ALL TO ${role_limbo}
    USING (service IN ('limbo', 'network')) WITH CHECK (service IN ('limbo', 'network'));
CREATE POLICY setting_group_env_hunger_games ON setting_group_env FOR ALL TO ${role_hunger_games}
    USING (service IN ('hunger-games', 'network')) WITH CHECK (service IN ('hunger-games', 'network'));
CREATE POLICY setting_group_env_smp ON setting_group_env FOR ALL TO ${role_smp}
    USING (service IN ('smp', 'network')) WITH CHECK (service IN ('smp', 'network'));
CREATE POLICY setting_group_env_steward ON setting_group_env FOR ALL TO ${role_steward_ui}
    USING (service IN ('steward', 'network')) WITH CHECK (service IN ('steward', 'network'));

ALTER TABLE setting_group_consumer_env
    ADD COLUMN variable text NOT NULL DEFAULT '',
    ADD COLUMN value jsonb;

CREATE TABLE guild_roles (
    guild_id varchar(32) NOT NULL CONSTRAINT guild_roles_guild_id_check CHECK (guild_id ~ '^[0-9]{1,20}$'),
    -- Every role in the guild's own order, excluding @everyone, as the GuildRole record writes them.
    roles jsonb NOT NULL CONSTRAINT guild_roles_roles_check CHECK (jsonb_typeof(roles) = 'array'),
    published timestamptz NOT NULL,
    CONSTRAINT guild_roles_pkey PRIMARY KEY (guild_id)
);

COMMENT ON TABLE guild_roles IS 'Owned by discord-bot, written at start and whenever a role of its guild changes. steward reads it for the role pickers.';

GRANT SELECT ON guild_roles TO ${role_steward_ui};
GRANT SELECT (guild_id), INSERT, UPDATE ON guild_roles TO ${role_discord_bot};
