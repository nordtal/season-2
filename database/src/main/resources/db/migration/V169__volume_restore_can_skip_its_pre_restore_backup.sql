ALTER TABLE steward_restore ADD COLUMN backup_first boolean;

COMMENT ON COLUMN steward_restore.backup_first IS 'Whether to save the volume before replacing it. Null keeps the default of saving it.';
