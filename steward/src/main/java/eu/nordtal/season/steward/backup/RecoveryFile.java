package eu.nordtal.season.steward.backup;

/** Writes the recovery file of one series: its age private identity and the steps to decrypt Drive archives. */
public final class RecoveryFile {

    private RecoveryFile() {}

    public static String name(final String series) {
        return "nordtal-" + series + "-backup-recovery.txt";
    }

    public static String text(final Destinations.Recovery recovery) {
        return """
                Nordtal backup recovery file

                This file holds the only copy of the age private key outside Steward. Keep it offline.
                Anyone with this file and access to the Google account can decrypt the backups.

                Series:          %1$s
                Google account:  %2$s
                Drive folder:    %3$s
                Drive folder ID: %4$s
                Age public key:  %5$s
                Age private key: %6$s

                Restore without Steward

                1. Install age.
                2. Open the Google Drive folder %3$s as %2$s and download the .age archive(s) from %1$s/<timestamp>/.
                3. Save the age private key line above into a file with mode 600, for example recovery.key:

                   printf '%%s\\n' '%6$s' > recovery.key
                   chmod 600 recovery.key

                4. Decrypt each downloaded archive:

                   age -d -i recovery.key <archive>.age > <archive>

                5. Restore the decrypted archive as deploy/README.md (stack) or docs/agents/dev-host.md (Plane) describes.
                """.formatted(
                        recovery.series(),
                        recovery.email(),
                        recovery.folderName(),
                        recovery.folderId(),
                        recovery.ageRecipient(),
                        recovery.ageIdentity());
    }
}
