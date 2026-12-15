package eu.nordtal.season.steward.backup;

import eu.nordtal.season.common.SecretBox;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.jdbi.v3.core.mapper.reflect.ColumnName;
import org.jspecify.annotations.Nullable;

/**
 * Stores the Google accounts, age backup keypairs and active accounts of the backup series.
 * Refresh tokens and age private identities are sealed under the backup key and bound to their row.
 */
public final class Destinations {

    /** The series that copy to Google Drive. */
    public static final Set<String> SERIES = Set.of(BackupDestinationWire.STACK, BackupDestinationWire.PLANE);

    /** The longest failure reason kept, so a tool's whole output never lands in a row. */
    static final int ERROR_CHARS = 500;

    private final DestinationDao dao;
    private final SecretBox box;
    private final AgeKeygen.Generator keygen;

    public Destinations(final DataSource dataSource, final SecretBox box) {
        this(dataSource, box, AgeKeygen::generate);
    }

    Destinations(final DataSource dataSource, final SecretBox box, final AgeKeygen.Generator keygen) {
        this.dao = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource")).onDemand(DestinationDao.class);
        this.box = Objects.requireNonNull(box, "box");
        this.keygen = Objects.requireNonNull(keygen, "keygen");
    }

    /**
     * A connected or disconnected Google account.
     *
     * @param connected whether steward holds a refresh token for it
     */
    public record BackupAccount(
            UUID id,
            String email,
            @ColumnName("folder_id") String folderId,
            @ColumnName("folder_name") String folderName,
            boolean connected,
            @ColumnName("connected_at") Instant connectedAt) {}

    /** A backup series keypair entry on one Google account, without its private identity. */
    public record BackupRepository(
            UUID id,
            @ColumnName("account_id") UUID accountId,
            String series,
            String subpath,
            @ColumnName("created_at") Instant createdAt,
            @ColumnName("recovery_downloaded_at") @Nullable Instant recoveryDownloadedAt) {}

    /** One verified encrypted archive confirmed on Google Drive. */
    public record VerifiedFile(String name, long bytes, String driveFileId) {}

    /** The latest verified Google Drive run folder and its confirmed encrypted files. */
    public record VerifiedProof(String folderId, String folderPath, Instant verifiedAt, List<VerifiedFile> files) {}

    /** The active account of a series, how its last copy went, and its verified Drive proof. */
    public record BackupSeries(
            String series,
            @Nullable UUID accountId,
            @Nullable String email,
            @Nullable Instant lastCopiedAt,
            @Nullable String lastSnapshotId,
            @Nullable Long lastBytes,
            @Nullable String lastError,
            @Nullable Instant lastFailedAt,
            @Nullable VerifiedProof verified) {}

    /** Raw database row of {@code backup_series_state}. */
    record SeriesRow(
            String series,
            @ColumnName("account_id") @Nullable UUID accountId,
            @Nullable String email,
            @ColumnName("last_copied_at") @Nullable Instant lastCopiedAt,
            @ColumnName("last_snapshot_id") @Nullable String lastSnapshotId,
            @ColumnName("last_bytes") @Nullable Long lastBytes,
            @ColumnName("last_error") @Nullable String lastError,
            @ColumnName("last_failed_at") @Nullable Instant lastFailedAt,
            @ColumnName("verified_folder_id") @Nullable String verifiedFolderId,
            @ColumnName("verified_folder_path") @Nullable String verifiedFolderPath,
            @ColumnName("verified_at") @Nullable Instant verifiedAt) {}

    /** Raw database row of {@code backup_series_verified_files}. */
    record VerifiedFileRow(
            String series,
            @ColumnName("file_name") String fileName,
            @ColumnName("encrypted_bytes") long encryptedBytes,
            @ColumnName("drive_file_id") String driveFileId) {}

    /** Key upgrade state of one repository row. */
    record RepositoryKeyState(
            UUID id, @ColumnName("age_recipient") @Nullable String ageRecipient) {}

    /** The sealed secrets of one repository and its account. */
    record Sealed(
            @ColumnName("account_id") UUID accountId,
            String email,
            @ColumnName("folder_id") String folderId,
            @ColumnName("folder_name") String folderName,
            @ColumnName("refresh_token") byte @Nullable [] refreshToken,
            @ColumnName("repository_id") UUID repositoryId,
            String subpath,
            @ColumnName("age_recipient") @Nullable String ageRecipient,
            @ColumnName("age_identity") byte @Nullable [] ageIdentity,

            @ColumnName("legacy_restic_cleaned_at") @Nullable
            Instant legacyResticCleanedAt) {}

    /** The opened age identity that a recovery file holds. */
    public record Recovery(
            String series, String email, String folderId, String folderName, String ageRecipient, String ageIdentity) {

        @Override
        public String toString() {
            return "Recovery[" + series + ", " + email + "]";
        }
    }

    /** Stores a consent, and returns the account's id. A reconnected account keeps its id and repositories. */
    public UUID connect(
            final GoogleDrive.Identity identity, final GoogleDrive.Folder folder, final String refreshToken) {
        final UUID fresh = dao.accountOf(identity.subject()).orElseGet(UUID::randomUUID);
        final UUID id = dao.connect(
                fresh,
                identity.subject(),
                identity.email(),
                folder.id(),
                folder.name(),
                sealToken(fresh, refreshToken));
        if (!id.equals(fresh)) {
            // Another connect of the same account won the insert, so the token is sealed for the wrong row.
            dao.reseal(id, sealToken(id, refreshToken));
        }
        return id;
    }

    public List<BackupAccount> accounts() {
        return dao.accounts();
    }

    public List<BackupRepository> repositories() {
        return dao.repositories();
    }

    public List<BackupSeries> series() {
        final Map<String, List<VerifiedFile>> filesBySeries = new LinkedHashMap<>();
        for (final VerifiedFileRow row : dao.verifiedFiles()) {
            filesBySeries
                    .computeIfAbsent(row.series(), ignored -> new ArrayList<>())
                    .add(new VerifiedFile(row.fileName(), row.encryptedBytes(), row.driveFileId()));
        }
        return dao.seriesRows().stream()
                .map(row -> new BackupSeries(
                        row.series(),
                        row.accountId(),
                        row.email(),
                        row.lastCopiedAt(),
                        row.lastSnapshotId(),
                        row.lastBytes(),
                        row.lastError(),
                        row.lastFailedAt(),
                        verifiedProofOf(row, filesBySeries.getOrDefault(row.series(), List.of()))))
                .toList();
    }

    private static @Nullable VerifiedProof verifiedProofOf(final SeriesRow row, final List<VerifiedFile> files) {
        if (row.verifiedFolderId() == null || row.verifiedFolderPath() == null || row.verifiedAt() == null) {
            return null;
        }
        return new VerifiedProof(
                row.verifiedFolderId(), row.verifiedFolderPath(), row.verifiedAt(), List.copyOf(files));
    }

    /** Returns the refresh token of a connected account, which a disconnect revokes. */
    public Optional<String> refreshToken(final UUID accountId) {
        return dao.refreshToken(accountId).map(row -> openToken(accountId, row));
    }

    /** Forgets the account's token and stops every series that copies to it. Repositories stay. */
    public boolean disconnect(final UUID accountId) {
        return dao.disconnect(accountId);
    }

    /**
     * Makes {@code accountId} the destination of {@code series}, or no account for {@code null}.
     * The first choice of an account creates its repository with a generated age keypair.
     *
     * @return false when the account is unknown or disconnected
     */
    public boolean choose(final String series, final @Nullable UUID accountId) {
        requireSeries(series);
        if (accountId == null) {
            dao.choose(series, null);
            return true;
        }
        final boolean connected =
                dao.accounts().stream().anyMatch(account -> account.id().equals(accountId) && account.connected());
        if (!connected) {
            return false;
        }
        final Optional<RepositoryKeyState> existing = dao.repositoryKeyState(accountId, series);
        if (existing.isEmpty()) {
            final UUID repository = UUID.randomUUID();
            final AgeKeygen.KeyPair keyPair = keygen.generate();
            dao.addRepository(
                    repository,
                    accountId,
                    series,
                    keyPair.recipient(),
                    sealAgeIdentity(repository, keyPair.identity()));
        }
        ensureAgeKeypair(accountId, series);
        dao.choose(series, accountId);
        return true;
    }

    /** Returns what the series needs for its copy, or nothing while it copies nowhere. */
    public Optional<BackupDestinationWire.Credentials> credentials(
            final String series, final String clientId, final String clientSecret) {
        requireSeries(series);
        Optional<Sealed> active = dao.active(series);
        if (active.isEmpty()) {
            return Optional.empty();
        }
        if (active.get().ageRecipient() == null) {
            ensureAgeKeypair(active.get().accountId(), series);
            active = dao.active(series);
        }
        return active.map(row -> new BackupDestinationWire.Credentials(
                row.accountId().toString(),
                row.email(),
                row.folderId(),
                row.folderName(),
                clientId,
                clientSecret,
                openToken(row.accountId(), Objects.requireNonNull(row.refreshToken(), "refresh_token")),
                Objects.requireNonNull(row.ageRecipient(), "age_recipient"),
                legacySubpathOf(row, series)));
    }

    /** Hands out the recovery file of a repository once. A second call returns nothing. */
    public Optional<Recovery> takeRecovery(final UUID accountId, final String series) {
        requireSeries(series);
        ensureAgeKeypair(accountId, series);
        return dao.takeRecovery(accountId, series)
                .map(row -> new Recovery(
                        series,
                        row.email(),
                        row.folderId(),
                        row.folderName(),
                        Objects.requireNonNull(row.ageRecipient(), "age_recipient"),
                        openAgeIdentity(
                                row.repositoryId(), Objects.requireNonNull(row.ageIdentity(), "age_identity"))));
    }

    /**
     * Records how a copy went. A report for an account that is no longer active changes nothing.
     *
     * @return false when the report names an account the series no longer copies to
     */
    public boolean report(
            final String series, final UUID accountId, final BackupDestinationWire.Report report, final Instant now) {
        requireSeries(series);
        final @Nullable Instant copiedAt = report.ok() ? Objects.requireNonNullElse(report.copiedAt(), now) : null;
        final @Nullable String error =
                report.ok() ? null : truncateError(Objects.requireNonNullElse(report.error(), "no reason given"));
        return dao.recordReport(
                series,
                accountId,
                report.ok(),
                copiedAt,
                report.runFolder(),
                report.bytes(),
                error,
                report.verifiedFolderId(),
                report.verifiedFolderPath(),
                report.verifiedAt(),
                report.verifiedFiles(),
                report.legacyCleaned());
    }

    private void ensureAgeKeypair(final UUID accountId, final String series) {
        final Optional<RepositoryKeyState> state = dao.repositoryKeyState(accountId, series);
        if (state.isPresent() && state.get().ageRecipient() == null) {
            final UUID repositoryId = state.get().id();
            final AgeKeygen.KeyPair keyPair = keygen.generate();
            dao.upgradeRepositoryToAge(
                    repositoryId, keyPair.recipient(), sealAgeIdentity(repositoryId, keyPair.identity()));
        }
    }

    private static @Nullable String legacySubpathOf(final Sealed row, final String series) {
        final String clean = row.subpath().strip().replaceAll("^/+|/+$", "");
        if (row.legacyResticCleanedAt() != null
                || clean.isEmpty()
                || clean.equals(series)
                || clean.contains("/")
                || clean.equals(".")
                || clean.equals("..")) {
            return null;
        }
        return clean;
    }

    private static String truncateError(final String error) {
        return error.length() > ERROR_CHARS ? error.substring(0, ERROR_CHARS) : error;
    }

    private static void requireSeries(final String series) {
        if (!SERIES.contains(series)) {
            throw new IllegalArgumentException("no backup series " + series);
        }
    }

    private byte[] sealToken(final UUID accountId, final String token) {
        return box.seal(token.getBytes(StandardCharsets.UTF_8), context("backup_google_accounts", accountId));
    }

    private String openToken(final UUID accountId, final byte[] closed) {
        return new String(box.open(closed, context("backup_google_accounts", accountId)), StandardCharsets.UTF_8);
    }

    private byte[] sealAgeIdentity(final UUID repositoryId, final String identity) {
        return box.seal(identity.getBytes(StandardCharsets.UTF_8), context("backup_repositories:age", repositoryId));
    }

    private String openAgeIdentity(final UUID repositoryId, final byte[] closed) {
        return new String(box.open(closed, context("backup_repositories:age", repositoryId)), StandardCharsets.UTF_8);
    }

    /** A sealed value copied to another row fails to open. */
    private static byte[] context(final String table, final UUID id) {
        return (table + ":" + id).getBytes(StandardCharsets.UTF_8);
    }
}
