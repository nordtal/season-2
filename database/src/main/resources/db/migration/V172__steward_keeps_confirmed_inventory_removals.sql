ALTER TABLE account_link ADD COLUMN inventory_binding uuid NOT NULL DEFAULT gen_random_uuid();
ALTER TABLE game_mode_state ADD COLUMN inventory_revision uuid NOT NULL DEFAULT gen_random_uuid();

CREATE FUNCTION revise_inventory_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.discord_id, NEW.mc_uuid, NEW.linked) IS DISTINCT FROM (OLD.discord_id, OLD.mc_uuid, OLD.linked) THEN
        NEW.inventory_binding := gen_random_uuid();
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER revise_inventory_binding BEFORE UPDATE ON account_link
    FOR EACH ROW EXECUTE FUNCTION revise_inventory_binding();

CREATE FUNCTION revise_inventory_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.inventory_revision := gen_random_uuid();
    RETURN NEW;
END;
$$;

CREATE TRIGGER revise_inventory_snapshot BEFORE UPDATE ON game_mode_state
    FOR EACH ROW EXECUTE FUNCTION revise_inventory_snapshot();

-- Lock the link without giving Steward permission to update it.
CREATE FUNCTION lock_inventory_binding(person text) RETURNS uuid
    LANGUAGE sql SECURITY DEFINER SET search_path = pg_catalog, public AS $$
    SELECT inventory_binding FROM public.account_link WHERE discord_id = person FOR SHARE
$$;
REVOKE ALL ON FUNCTION lock_inventory_binding(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION lock_inventory_binding(text) TO ${role_steward_ui};

CREATE FUNCTION lock_inventory_player(player uuid) RETURNS void LANGUAGE sql AS $$
    SELECT pg_advisory_xact_lock(hashtextextended('inventory:' || player::text, 0))
$$;

-- An online insertion must order against removal even when there was no presence row to lock.
CREATE FUNCTION lock_inventory_presence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        PERFORM lock_inventory_player(OLD.mc_uuid);
        RETURN OLD;
    END IF;
    PERFORM lock_inventory_player(NEW.mc_uuid);
    RETURN NEW;
END;
$$;
CREATE TRIGGER lock_inventory_presence BEFORE INSERT OR DELETE OR UPDATE OF subject, updated ON online_player
    FOR EACH ROW EXECUTE FUNCTION lock_inventory_presence();

CREATE TABLE inventory_removal (
    operation_key uuid PRIMARY KEY,
    entry uuid NOT NULL UNIQUE REFERENCES journal_entry (id),
    person varchar(32) NOT NULL,
    player uuid NOT NULL,
    binding uuid NOT NULL,
    revision uuid NOT NULL,
    server varchar(64) NOT NULL,
    mode varchar(16) NOT NULL,
    container varchar(16) NOT NULL,
    slot smallint NOT NULL,
    item varchar(64) NOT NULL,
    amount integer NOT NULL CHECK (amount > 0),
    stack bytea NOT NULL,
    settled timestamptz NOT NULL DEFAULT clock_timestamp()
);
COMMENT ON TABLE inventory_removal IS
    'A confirmed stored removal and its original stack. The receipt and Journal entry commit with the deletion.';
GRANT SELECT (entry, item, amount, operation_key) ON inventory_removal TO ${role_read};
GRANT SELECT, INSERT ON inventory_removal TO ${role_steward_ui};

ALTER TABLE smp_store_mode_state
    ADD COLUMN mode varchar(16) CHECK (mode IN ('SURVIVAL', 'CREATIVE')),
    ADD COLUMN captured_mode varchar(16) CHECK (captured_mode IN ('SURVIVAL', 'CREATIVE')),
    ADD COLUMN revision uuid,
    ADD COLUMN saved timestamptz;
GRANT UPDATE (captured_mode, revision, saved) ON smp_store_mode_state TO ${role_smp};

ALTER TABLE hunger_games_store_mode_state
    ADD COLUMN mode varchar(16) CHECK (mode IN ('SURVIVAL', 'CREATIVE')),
    ADD COLUMN captured_mode varchar(16) CHECK (captured_mode IN ('SURVIVAL', 'CREATIVE')),
    ADD COLUMN revision uuid,
    ADD COLUMN saved timestamptz;
GRANT UPDATE (captured_mode, revision, saved) ON hunger_games_store_mode_state TO ${role_hunger_games};
