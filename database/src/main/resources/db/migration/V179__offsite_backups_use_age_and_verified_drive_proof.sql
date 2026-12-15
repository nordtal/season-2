-- Expand backup_repositories for per-(account, series) age keypairs and legacy restic cleanup tracking.
ALTER TABLE backup_repositories
    ADD COLUMN age_recipient text,
    ADD COLUMN age_identity bytea,
    ADD COLUMN legacy_restic_cleaned_at timestamptz,
    ALTER COLUMN password DROP NOT NULL;

ALTER TABLE backup_repositories
    ADD CONSTRAINT backup_repositories_age_keypair_both CHECK ((age_recipient IS NULL) = (age_identity IS NULL));

-- Expand backup_series_state with verified Google Drive run proof.
ALTER TABLE backup_series_state
    ADD COLUMN verified_folder_id text,
    ADD COLUMN verified_folder_path text,
    ADD COLUMN verified_at timestamptz;

ALTER TABLE backup_series_state
    ADD CONSTRAINT backup_series_state_verified_proof_all CHECK (
        (verified_folder_id IS NULL AND verified_folder_path IS NULL AND verified_at IS NULL)
        OR (verified_folder_id IS NOT NULL AND verified_folder_path IS NOT NULL AND verified_at IS NOT NULL));

-- Verified encrypted archives in the latest Google Drive run folder of a series.
CREATE TABLE backup_series_verified_files
(
    series          varchar(8) NOT NULL
        CONSTRAINT backup_series_verified_files_series_fkey REFERENCES backup_series_state (series) ON DELETE CASCADE,
    file_name       text       NOT NULL,
    encrypted_bytes bigint     NOT NULL CONSTRAINT backup_series_verified_files_bytes_check CHECK (encrypted_bytes >= 0),
    drive_file_id   text       NOT NULL,
    CONSTRAINT backup_series_verified_files_pkey PRIMARY KEY (series, file_name)
);
COMMENT ON TABLE backup_series_verified_files IS 'Owned by steward-ui: the verified encrypted archives in the latest Google Drive run folder of a series.';

GRANT SELECT, INSERT, UPDATE, DELETE ON backup_series_verified_files TO ${role_steward_ui};
