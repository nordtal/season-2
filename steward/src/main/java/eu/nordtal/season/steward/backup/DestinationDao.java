package eu.nordtal.season.steward.backup;

import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.jdbi.v3.sqlobject.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Holds the SQL of {@link Destinations}. */
@RegisterConstructorMapper(Destinations.BackupAccount.class)
@RegisterConstructorMapper(Destinations.BackupRepository.class)
@RegisterConstructorMapper(Destinations.SeriesRow.class)
@RegisterConstructorMapper(Destinations.VerifiedFileRow.class)
@RegisterConstructorMapper(Destinations.Sealed.class)
@RegisterConstructorMapper(Destinations.RepositoryKeyState.class)
public interface DestinationDao {

    @SqlQuery("SELECT id FROM backup_google_accounts WHERE google_subject = :subject")
    Optional<UUID> accountOf(@Bind("subject") String subject);

    /** Returns the id of the row, which differs from {@code id} when the subject was connected before. */
    @SqlQuery("""
            INSERT INTO backup_google_accounts
                (id, google_subject, email, folder_id, folder_name, refresh_token, connected_at)
            VALUES (:id, :subject, :email, :folderId, :folderName, :token, now())
            ON CONFLICT (google_subject) DO UPDATE
                SET email = excluded.email,
                    folder_id = excluded.folder_id,
                    folder_name = excluded.folder_name,
                    refresh_token = excluded.refresh_token,
                    connected_at = excluded.connected_at,
                    disconnected_at = NULL
            RETURNING id
            """)
    UUID connect(
            @Bind("id") UUID id,
            @Bind("subject") String subject,
            @Bind("email") String email,
            @Bind("folderId") String folderId,
            @Bind("folderName") String folderName,
            @Bind("token") byte[] token);

    @SqlUpdate("UPDATE backup_google_accounts SET refresh_token = :token WHERE id = :id")
    int reseal(@Bind("id") UUID id, @Bind("token") byte[] token);

    @SqlQuery("""
            SELECT id, email, folder_id, folder_name, refresh_token IS NOT NULL AS connected, connected_at
            FROM backup_google_accounts
            ORDER BY connected_at, id
            """)
    List<Destinations.BackupAccount> accounts();

    @SqlQuery("SELECT refresh_token FROM backup_google_accounts WHERE id = :id AND refresh_token IS NOT NULL")
    Optional<byte[]> refreshToken(@Bind("id") UUID id);

    @SqlUpdate("""
            UPDATE backup_google_accounts SET refresh_token = NULL, disconnected_at = now()
            WHERE id = :id AND refresh_token IS NOT NULL
            """)
    int clearToken(@Bind("id") UUID id);

    @SqlUpdate("UPDATE backup_series_state SET account_id = NULL WHERE account_id = :id")
    int forgetAccount(@Bind("id") UUID id);

    /** Clears the token and every series that copies to the account, in one transaction. */
    @Transaction
    default boolean disconnect(final UUID id) {
        final int cleared = clearToken(id);
        forgetAccount(id);
        return cleared == 1;
    }

    @SqlUpdate("""
            INSERT INTO backup_repositories
                (id, account_id, series, subpath, age_recipient, age_identity, legacy_restic_cleaned_at, created_at)
            VALUES (:id, :accountId, :series, :series, :ageRecipient, :ageIdentity, now(), now())
            ON CONFLICT (account_id, series) DO NOTHING
            """)
    int addRepository(
            @Bind("id") UUID id,
            @Bind("accountId") UUID accountId,
            @Bind("series") String series,
            @Bind("ageRecipient") String ageRecipient,
            @Bind("ageIdentity") byte[] ageIdentity);

    @SqlQuery("SELECT id, age_recipient FROM backup_repositories WHERE account_id = :accountId AND series = :series")
    Optional<Destinations.RepositoryKeyState> repositoryKeyState(
            @Bind("accountId") UUID accountId, @Bind("series") String series);

    /** Upgrades a legacy restic repository to age and resets recovery_downloaded_at so Steward offers the new file. */
    @SqlUpdate("""
            UPDATE backup_repositories
            SET age_recipient = :ageRecipient,
                age_identity = :ageIdentity,
                recovery_downloaded_at = NULL
            WHERE id = :id AND age_recipient IS NULL
            """)
    int upgradeRepositoryToAge(
            @Bind("id") UUID id, @Bind("ageRecipient") String ageRecipient, @Bind("ageIdentity") byte[] ageIdentity);

    @SqlQuery("""
            SELECT id, account_id, series, subpath, created_at,
                   CASE WHEN age_recipient IS NULL THEN NULL ELSE recovery_downloaded_at END AS recovery_downloaded_at
            FROM backup_repositories
            ORDER BY created_at, id
            """)
    List<Destinations.BackupRepository> repositories();

    /** Moves the series to {@code accountId}, or to nowhere. A move forgets the last copy and verified Drive proof. */
    @SqlUpdate("""
            UPDATE backup_series_state
            SET account_id = :accountId,
                last_copied_at = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN last_copied_at END,
                last_snapshot_id = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN last_snapshot_id END,
                last_bytes = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN last_bytes END,
                last_error = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN last_error END,
                last_failed_at = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN last_failed_at END,
                verified_folder_id = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN verified_folder_id END,
                verified_folder_path = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN verified_folder_path END,
                verified_at = CASE WHEN account_id IS NOT DISTINCT FROM :accountId THEN verified_at END
            WHERE series = :series
            """)
    int chooseState(@Bind("series") String series, @Bind("accountId") @Nullable UUID accountId);

    @SqlQuery("SELECT account_id FROM backup_series_state WHERE series = :series")
    @Nullable
    UUID currentAccount(@Bind("series") String series);

    @SqlUpdate("DELETE FROM backup_series_verified_files WHERE series = :series")
    int clearVerifiedFiles(@Bind("series") String series);

    @Transaction
    default void choose(final String series, final @Nullable UUID accountId) {
        final @Nullable UUID previous = currentAccount(series);
        chooseState(series, accountId);
        if (!java.util.Objects.equals(previous, accountId)) {
            clearVerifiedFiles(series);
        }
    }

    @SqlQuery("""
            SELECT s.series, s.account_id, a.email, s.last_copied_at, s.last_snapshot_id, s.last_bytes,
                   s.last_error, s.last_failed_at, s.verified_folder_id, s.verified_folder_path, s.verified_at
            FROM backup_series_state s
            LEFT JOIN backup_google_accounts a ON a.id = s.account_id
            ORDER BY s.series DESC
            """)
    List<Destinations.SeriesRow> seriesRows();

    @SqlQuery("""
            SELECT series, file_name, encrypted_bytes, drive_file_id
            FROM backup_series_verified_files
            ORDER BY series, file_name
            """)
    List<Destinations.VerifiedFileRow> verifiedFiles();

    /** Returns the sealed secrets of the series' active account, if it has one and it is connected. */
    @SqlQuery("""
            SELECT a.id AS account_id, a.email, a.folder_id, a.folder_name, a.refresh_token, r.id AS repository_id,
                   r.subpath, r.age_recipient, r.age_identity, r.legacy_restic_cleaned_at
            FROM backup_series_state s
            JOIN backup_google_accounts a ON a.id = s.account_id
            JOIN backup_repositories r ON r.account_id = s.account_id AND r.series = s.series
            WHERE s.series = :series AND a.refresh_token IS NOT NULL
            """)
    Optional<Destinations.Sealed> active(@Bind("series") String series);

    /** Marks the recovery file handed out and returns its age identity, or nothing when handed out before. */
    @SqlQuery("""
            UPDATE backup_repositories r
            SET recovery_downloaded_at = now()
            FROM backup_google_accounts a
            WHERE a.id = r.account_id AND r.account_id = :accountId AND r.series = :series
              AND r.recovery_downloaded_at IS NULL AND r.age_identity IS NOT NULL
            RETURNING a.id AS account_id, a.email, a.folder_id, a.folder_name, NULL::bytea AS refresh_token,
                      r.id AS repository_id, r.subpath, r.age_recipient, r.age_identity, r.legacy_restic_cleaned_at
            """)
    Optional<Destinations.Sealed> takeRecovery(@Bind("accountId") UUID accountId, @Bind("series") String series);

    @SqlUpdate("""
            UPDATE backup_series_state
            SET last_copied_at = :copiedAt, last_snapshot_id = :runFolder, last_bytes = :bytes,
                last_error = NULL
            WHERE series = :series AND account_id = :accountId
            """)
    int copied(
            @Bind("series") String series,
            @Bind("accountId") UUID accountId,
            @Bind("copiedAt") Instant copiedAt,
            @Bind("runFolder") @Nullable String runFolder,
            @Bind("bytes") @Nullable Long bytes);

    @SqlUpdate("""
            UPDATE backup_series_state SET last_error = :error, last_failed_at = now()
            WHERE series = :series AND account_id = :accountId
            """)
    int failed(@Bind("series") String series, @Bind("accountId") UUID accountId, @Bind("error") String error);

    @SqlUpdate("""
            UPDATE backup_series_state
            SET verified_folder_id = :folderId,
                verified_folder_path = :folderPath,
                verified_at = :verifiedAt
            WHERE series = :series AND account_id = :accountId
            """)
    int setVerifiedProof(
            @Bind("series") String series,
            @Bind("accountId") UUID accountId,
            @Bind("folderId") String folderId,
            @Bind("folderPath") String folderPath,
            @Bind("verifiedAt") Instant verifiedAt);

    @SqlUpdate("""
            INSERT INTO backup_series_verified_files (series, file_name, encrypted_bytes, drive_file_id)
            VALUES (:series, :fileName, :encryptedBytes, :driveFileId)
            """)
    int addVerifiedFile(
            @Bind("series") String series,
            @Bind("fileName") String fileName,
            @Bind("encryptedBytes") long encryptedBytes,
            @Bind("driveFileId") String driveFileId);

    @SqlUpdate("""
            UPDATE backup_repositories
            SET legacy_restic_cleaned_at = COALESCE(legacy_restic_cleaned_at, now())
            WHERE account_id = :accountId AND series = :series
            """)
    int markLegacyCleaned(@Bind("accountId") UUID accountId, @Bind("series") String series);

    /** Records a copy report, its verified Drive proof if present, and legacy restic cleanup atomically. */
    @Transaction
    default boolean recordReport(
            final String series,
            final UUID accountId,
            final boolean ok,
            final @Nullable Instant copiedAt,
            final @Nullable String runFolder,
            final @Nullable Long bytes,
            final @Nullable String error,
            final @Nullable String verifiedFolderId,
            final @Nullable String verifiedFolderPath,
            final @Nullable Instant verifiedAt,
            final @Nullable List<BackupDestinationWire.VerifiedFile> files,
            final boolean legacyCleaned) {
        final int updated = ok
                ? copied(series, accountId, java.util.Objects.requireNonNull(copiedAt), runFolder, bytes)
                : failed(series, accountId, java.util.Objects.requireNonNull(error));
        if (updated != 1) {
            return false;
        }
        if (verifiedFolderId != null
                && verifiedFolderPath != null
                && verifiedAt != null
                && files != null
                && !files.isEmpty()) {
            setVerifiedProof(series, accountId, verifiedFolderId, verifiedFolderPath, verifiedAt);
            clearVerifiedFiles(series);
            for (final BackupDestinationWire.VerifiedFile file : files) {
                addVerifiedFile(series, file.name(), file.bytes(), file.driveFileId());
            }
        }
        if (legacyCleaned) {
            markLegacyCleaned(accountId, series);
        }
        return true;
    }
}
