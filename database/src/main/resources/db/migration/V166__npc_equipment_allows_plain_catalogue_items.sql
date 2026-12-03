-- An admin can pick a plain item from the game catalogue without importing custom NBT bytes from the game.
ALTER TABLE npc_equipment
    DROP CONSTRAINT npc_equipment_data_check;
COMMENT ON COLUMN npc_equipment.data IS 'The whole stack as Base64 of its serialised bytes, or empty for a plain catalogue item.';
