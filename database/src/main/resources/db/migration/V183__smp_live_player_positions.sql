-- Live player positions published by smp for the Overworld map.
CREATE TABLE smp_player_position
(
    mc_uuid uuid             PRIMARY KEY,
    world   varchar(128)     NOT NULL
        CONSTRAINT smp_player_position_world_check CHECK (length(world) > 0),
    x       double precision NOT NULL,
    z       double precision NOT NULL,
    updated timestamptz      NOT NULL
);
COMMENT ON TABLE smp_player_position IS 'Owned by smp: current horizontal position of each online player, stamped on the writer clock and cleared at logout or stop.';

GRANT SELECT ON smp_player_position TO ${role_read};
GRANT SELECT, INSERT, UPDATE, DELETE ON smp_player_position TO ${role_smp};
