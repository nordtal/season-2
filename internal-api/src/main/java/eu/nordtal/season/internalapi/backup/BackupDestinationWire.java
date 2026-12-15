package eu.nordtal.season.internalapi.backup;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The routes on which a backup series asks steward where its remote copy goes and tells it how the copy went.
 * Each series sends its own Bearer token: the stack the agent token, Plane the Plane backup token.
 */
public final class BackupDestinationWire {

    /** The series of the stack's own backups, copied by steward-agent. */
    public static final String STACK = "stack";

    /** The series of the Plane backups, copied by the host's Plane backup job. */
    public static final String PLANE = "plane";

    /** GET {@link Credentials}, or 204 while the series copies nowhere. */
    public static final String CREDENTIALS = "/api/internal/backup-destinations/{series}/credentials";

    /** POST a {@link Report}, answered with 204. */
    public static final String REPORT = "/api/internal/backup-destinations/{series}/report";

    private BackupDestinationWire() {}

    /** Returns {@code path} with its {@code {series}} filled in. */
    public static String of(final String path, final String series) {
        return path.replace("{series}", series);
    }

    /**
     * What a series needs to encrypt and upload its archives into the chosen Google Drive folder.
     *
     * @param refreshToken the OAuth refresh token that rclone trades for access tokens
     * @param ageRecipient the public age recipient key used to encrypt each archive
     * @param legacyResticSubpath the legacy restic folder below {@code folderId} to purge after a verified upload, or
     *     {@code null} once cleaned
     */
    public record Credentials(
            String accountId,
            String email,
            String folderId,
            String folderName,
            String clientId,
            String clientSecret,
            String refreshToken,
            String ageRecipient,
            @Nullable String legacyResticSubpath) {

        /** Keeps the secrets out of a log line that prints the record. */
        @Override
        public String toString() {
            return "Credentials[" + email + ", " + folderName + "]";
        }
    }

    /** One uploaded archive confirmed by reading the Google Drive run folder back. */
    public record VerifiedFile(String name, long bytes, String driveFileId) {}

    /**
     * How one remote copy went.
     *
     * @param accountId the account of the {@link Credentials} the copy used, so a copy that ran while an admin chose
     *     another account is not credited to the new one
     * @param copiedAt when the copy finished, or {@code null} if it failed
     * @param runFolder the UTC timestamp folder created for the run, or {@code null} if it failed before upload
     * @param bytes total encrypted bytes confirmed on Drive, or {@code null} if it failed before verification
     * @param error the reason of the failure, or {@code null} if it copied
     * @param verifiedFolderId the Google Drive folder ID of the verified run folder, or {@code null} if unverified
     * @param verifiedFolderPath the Drive path of the verified run folder, or {@code null} if unverified
     * @param verifiedAt when Drive read-back verification succeeded, or {@code null} if unverified
     * @param verifiedFiles the verified encrypted files in the run folder, or {@code null} if unverified
     * @param legacyCleaned whether the legacy restic folder was confirmed absent or purged
     */
    public record Report(
            String accountId,
            boolean ok,
            @Nullable Instant copiedAt,
            @Nullable String runFolder,
            @Nullable Long bytes,
            @Nullable String error,
            @Nullable String verifiedFolderId,
            @Nullable String verifiedFolderPath,
            @Nullable Instant verifiedAt,
            @Nullable List<VerifiedFile> verifiedFiles,
            boolean legacyCleaned) {}
}
