-- Each service reports its own environment locks and refusal problems on shared network/* setting groups
-- instead of racing over the shared setting_group row. V136 policies stay intact until standing proxy and
-- limbo releases upgrade.
CREATE TABLE setting_group_consumer (
    service varchar(64) NOT NULL,
    name varchar(64) NOT NULL,
    consumer varchar(64) NOT NULL,
    problem text,
    reported timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (service, name, consumer)
);

COMMENT ON TABLE setting_group_consumer IS 'Per-consumer health and problem state for shared setting groups.';

CREATE TABLE setting_group_consumer_env (
    service varchar(64) NOT NULL,
    name varchar(64) NOT NULL,
    consumer varchar(64) NOT NULL,
    path text NOT NULL,
    PRIMARY KEY (service, name, consumer, path),
    FOREIGN KEY (service, name, consumer)
        REFERENCES setting_group_consumer (service, name, consumer) ON DELETE CASCADE
);

COMMENT ON TABLE setting_group_consumer_env IS 'Per-consumer environment-locked setting paths for shared setting groups.';

GRANT SELECT ON setting_group_consumer, setting_group_consumer_env TO ${role_read};
GRANT SELECT, INSERT, UPDATE, DELETE ON setting_group_consumer, setting_group_consumer_env
    TO ${role_discord_bot}, ${role_proxy}, ${role_limbo}, ${role_hunger_games}, ${role_smp}, ${role_steward_ui};

ALTER TABLE setting_group_consumer ENABLE ROW LEVEL SECURITY;
CREATE POLICY setting_group_consumer_read ON setting_group_consumer FOR SELECT USING (true);
CREATE POLICY setting_group_consumer_discord_bot ON setting_group_consumer FOR ALL TO ${role_discord_bot}
    USING (consumer = 'discord-bot') WITH CHECK (consumer = 'discord-bot');
CREATE POLICY setting_group_consumer_proxy ON setting_group_consumer FOR ALL TO ${role_proxy}
    USING (consumer = 'proxy') WITH CHECK (consumer = 'proxy');
CREATE POLICY setting_group_consumer_limbo ON setting_group_consumer FOR ALL TO ${role_limbo}
    USING (consumer = 'limbo') WITH CHECK (consumer = 'limbo');
CREATE POLICY setting_group_consumer_hunger_games ON setting_group_consumer FOR ALL TO ${role_hunger_games}
    USING (consumer = 'hunger-games') WITH CHECK (consumer = 'hunger-games');
CREATE POLICY setting_group_consumer_smp ON setting_group_consumer FOR ALL TO ${role_smp}
    USING (consumer = 'smp') WITH CHECK (consumer = 'smp');
CREATE POLICY setting_group_consumer_steward ON setting_group_consumer FOR ALL TO ${role_steward_ui}
    USING (consumer = 'steward') WITH CHECK (consumer = 'steward');

ALTER TABLE setting_group_consumer_env ENABLE ROW LEVEL SECURITY;
CREATE POLICY setting_group_consumer_env_read ON setting_group_consumer_env FOR SELECT USING (true);
CREATE POLICY setting_group_consumer_env_discord_bot ON setting_group_consumer_env FOR ALL TO ${role_discord_bot}
    USING (consumer = 'discord-bot') WITH CHECK (consumer = 'discord-bot');
CREATE POLICY setting_group_consumer_env_proxy ON setting_group_consumer_env FOR ALL TO ${role_proxy}
    USING (consumer = 'proxy') WITH CHECK (consumer = 'proxy');
CREATE POLICY setting_group_consumer_env_limbo ON setting_group_consumer_env FOR ALL TO ${role_limbo}
    USING (consumer = 'limbo') WITH CHECK (consumer = 'limbo');
CREATE POLICY setting_group_consumer_env_hunger_games ON setting_group_consumer_env FOR ALL TO ${role_hunger_games}
    USING (consumer = 'hunger-games') WITH CHECK (consumer = 'hunger-games');
CREATE POLICY setting_group_consumer_env_smp ON setting_group_consumer_env FOR ALL TO ${role_smp}
    USING (consumer = 'smp') WITH CHECK (consumer = 'smp');
CREATE POLICY setting_group_consumer_env_steward ON setting_group_consumer_env FOR ALL TO ${role_steward_ui}
    USING (consumer = 'steward') WITH CHECK (consumer = 'steward');
