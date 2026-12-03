-- Typed journal details for backup destination actions: connecting or disconnecting a Google account,
-- choosing the destination account of a series, and downloading a recovery file.
CREATE TABLE journal_backup_destination
(
    entry       uuid PRIMARY KEY CONSTRAINT journal_backup_destination_entry_fkey REFERENCES journal_entry (id) ON DELETE CASCADE,
    email       text,
    folder_name text,
    series      varchar(16) CONSTRAINT journal_backup_destination_series_check CHECK (series IS NULL OR series IN ('stack', 'plane'))
);
COMMENT ON TABLE journal_backup_destination IS 'Owned by steward: the Google account, folder or series a backup destination action changed.';

GRANT SELECT, INSERT ON journal_backup_destination TO ${role_steward_ui}, ${role_discord_bot};
