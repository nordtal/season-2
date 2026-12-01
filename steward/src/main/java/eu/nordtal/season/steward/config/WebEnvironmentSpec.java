package eu.nordtal.season.steward.config;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Secret;

/** Deploy-only port and secrets for Steward's web server, read from the environment alone. */
@ConfigSpec
public interface WebEnvironmentSpec {

    @Key("port")
    @Positive
    @NoExplanationNeeded
    default int port() {
        return 8080;
    }

    @Key("totp-key")
    @Secret
    @NoExplanationNeeded
    default String totpKey() {
        return "";
    }

    @Key("backup-key")
    @Secret
    @NoExplanationNeeded
    default String backupKey() {
        return "";
    }

    @Key("plane-backup-token")
    @Secret
    @NoExplanationNeeded
    default String planeBackupToken() {
        return "";
    }

    @Key("discord")
    @NoExplanationNeeded
    DiscordSecrets discord();

    @Key("google-drive")
    @NoExplanationNeeded
    GoogleDriveSecrets googleDrive();

    @Key("web-push")
    @NoExplanationNeeded
    WebPushSecrets webPush();

    /** Deploy-only Discord OAuth client secret from {@code NORDTAL_STEWARD_WEB_DISCORD_CLIENT_SECRET}. */
    @ConfigSpec
    interface DiscordSecrets {

        @Key("client-secret")
        @Secret
        @NoExplanationNeeded
        default String clientSecret() {
            return "";
        }
    }

    /** Deploy-only Google Drive OAuth client secret from {@code NORDTAL_STEWARD_WEB_GOOGLE_DRIVE_CLIENT_SECRET}. */
    @ConfigSpec
    interface GoogleDriveSecrets {

        @Key("client-secret")
        @Secret
        @NoExplanationNeeded
        default String clientSecret() {
            return "";
        }
    }

    /** Deploy-only Web Push VAPID private key from {@code NORDTAL_STEWARD_WEB_WEB_PUSH_PRIVATE_KEY}. */
    @ConfigSpec
    interface WebPushSecrets {

        @Key("private-key")
        @Secret
        @NoExplanationNeeded
        default String privateKey() {
            return "";
        }
    }
}
