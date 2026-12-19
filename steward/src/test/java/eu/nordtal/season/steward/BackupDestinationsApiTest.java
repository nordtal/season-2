package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.SecretBox;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import eu.nordtal.season.steward.backup.Destinations;
import eu.nordtal.season.steward.backup.GoogleDrive;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Chooses a Google account for a backup series, hands its secrets to the series alone and keeps verified proof. */
class BackupDestinationsApiTest extends WebTestSupport {

    private static Destinations store() {
        return new Destinations(
                WebFixture.postgres.dataSource(),
                SecretBox.of(webEnvironment.backupKey()).orElseThrow());
    }

    private static UUID connected(final String subject) {
        return store().connect(
                        new GoogleDrive.Identity(subject, subject + "@example.com"),
                        new GoogleDrive.Folder("folder-" + subject, GoogleDrive.FOLDER),
                        "refresh-" + subject);
    }

    private static HttpResponse<String> internal(
            final String method,
            final String series,
            final String path,
            final @Nullable String token,
            final String body)
            throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + webPort + BackupDestinationWire.of(path, series)))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return java.net.http.HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> credentials(final String series, final @Nullable String token)
            throws Exception {
        return internal("GET", series, BackupDestinationWire.CREDENTIALS, token, "");
    }

    @BeforeEach
    void noAccountIsConnected() throws Exception {
        sql("DELETE FROM backup_series_verified_files");
        sql("UPDATE backup_series_state SET account_id = NULL, last_copied_at = NULL, last_snapshot_id = NULL,"
                + " last_bytes = NULL, last_error = NULL, last_failed_at = NULL,"
                + " verified_folder_id = NULL, verified_folder_path = NULL, verified_at = NULL");
        sql("DELETE FROM backup_repositories");
        sql("DELETE FROM backup_google_accounts");
    }

    @Test
    void aSeriesWithoutAnAccountGetsNoContentAndAWrongTokenGetsNothing() throws Exception {
        final HttpResponse<String> none = credentials(BackupDestinationWire.STACK, WebFixture.AGENT_TOKEN);
        assertEquals(204, none.statusCode(), none.body());
        assertEquals(Optional.of("no-store"), none.headers().firstValue("Cache-Control"));

        assertEquals(401, credentials(BackupDestinationWire.STACK, null).statusCode());
        assertEquals(
                401,
                credentials(BackupDestinationWire.STACK, WebFixture.PLANE_BACKUP_TOKEN)
                        .statusCode());
        assertEquals(
                401,
                credentials(BackupDestinationWire.PLANE, WebFixture.AGENT_TOKEN).statusCode());
        assertEquals(404, credentials("worlds", WebFixture.AGENT_TOKEN).statusCode());
    }

    @Test
    void aChosenAccountHandsItsAgeRecipientToItsSeriesAndTheRecoveryFileOnce() throws Exception {
        final UUID account = connected("subject-1");

        final HttpResponse<String> chosen = put(
                "/api/backup-destinations/series/" + BackupDestinationWire.PLANE,
                "{\"accountId\":\"" + account + "\"}");
        assertEquals(204, chosen.statusCode(), chosen.body());
        journalledBy(WebFixture.memberId.get(), "CHOOSE_BACKUP_ACCOUNT");
        final var chooseEntry = eu.nordtal.season.database.audit.AuditDirectory.using(WebFixture.postgres.dataSource())
                .recent(1)
                .getFirst();
        assertEquals("journal.choose-backup-account", chooseEntry.line().key());

        final HttpResponse<String> plane = credentials(BackupDestinationWire.PLANE, WebFixture.PLANE_BACKUP_TOKEN);
        assertEquals(200, plane.statusCode(), plane.body());
        assertEquals(Optional.of("no-store"), plane.headers().firstValue("Cache-Control"));
        final JsonObject secrets = GSON.fromJson(plane.body(), JsonObject.class);
        assertEquals(account.toString(), secrets.get("accountId").getAsString());
        assertEquals("folder-subject-1", secrets.get("folderId").getAsString());
        assertEquals("refresh-subject-1", secrets.get("refreshToken").getAsString());
        assertEquals(config.googleDrive().clientId(), secrets.get("clientId").getAsString());
        assertTrue(secrets.get("ageRecipient").getAsString().startsWith("age1"), plane.body());
        assertFalse(secrets.has("legacyResticSubpath")
                && !secrets.get("legacyResticSubpath").isJsonNull());
        assertEquals(
                204,
                credentials(BackupDestinationWire.STACK, WebFixture.AGENT_TOKEN).statusCode());

        final String overview = get("/api/backup-destinations").body();
        assertFalse(overview.contains("refresh-subject-1"), overview);
        assertFalse(overview.contains("AGE-SECRET-KEY-1"), overview);

        final String recovery = "/api/backup-destinations/accounts/" + account + "/repositories/plane/recovery";
        final HttpResponse<String> file = post(recovery, "");
        assertEquals(200, file.statusCode(), file.body());
        assertTrue(file.body().contains("AGE-SECRET-KEY-1"), file.body());
        assertTrue(file.body().contains(secrets.get("ageRecipient").getAsString()), file.body());
        assertTrue(file.body().contains("age -d -i recovery.key"), file.body());
        final var recoveryEntry = eu.nordtal.season.database.audit.AuditDirectory.using(
                        WebFixture.postgres.dataSource())
                .recent(1)
                .getFirst();
        assertEquals("journal.download-recovery-file", recoveryEntry.line().key());
        assertEquals(410, post(recovery, "").statusCode(), "a recovery file is handed out once");
    }

    @Test
    void aLegacyResticRepositoryUpgradesLazilyToAgeResetsRecoveryAndClearsLegacyAfterReport() throws Exception {
        final UUID account = connected("legacy-1");
        final UUID repoId = UUID.randomUUID();
        sql(
                "INSERT INTO backup_repositories (id, account_id, series, subpath, password, created_at, recovery_downloaded_at)"
                        + " VALUES ('"
                        + repoId
                        + "', '"
                        + account
                        + "', 'stack', 'stack-legacy1234', E'\\\\x0102', now(), now())");
        sql("UPDATE backup_series_state SET account_id = '" + account + "' WHERE series = 'stack'");

        final HttpResponse<String> creds = credentials(BackupDestinationWire.STACK, WebFixture.AGENT_TOKEN);
        assertEquals(200, creds.statusCode(), creds.body());
        final JsonObject json = GSON.fromJson(creds.body(), JsonObject.class);
        assertTrue(json.get("ageRecipient").getAsString().startsWith("age1"), creds.body());
        assertEquals("stack-legacy1234", json.get("legacyResticSubpath").getAsString());

        final Destinations.BackupRepository upgraded = store().repositories().getFirst();
        assertNull(upgraded.recoveryDownloadedAt(), "upgrading from restic to age must reset recovery_downloaded_at");

        final Instant verifiedAt = Instant.parse("2026-12-15T02:30:00Z");
        final String report = Json.encode(new BackupDestinationWire.Report(
                account.toString(),
                true,
                verifiedAt,
                "2026-12-15T023000Z",
                1234L,
                null,
                "drive-folder-1",
                "stack/2026-12-15T023000Z",
                verifiedAt,
                List.of(new BackupDestinationWire.VerifiedFile("nordtal.dump.age", 1234L, "drive-file-1")),
                true));
        assertEquals(
                204,
                internal(
                                "POST",
                                BackupDestinationWire.STACK,
                                BackupDestinationWire.REPORT,
                                WebFixture.AGENT_TOKEN,
                                report)
                        .statusCode());

        final HttpResponse<String> afterClean = credentials(BackupDestinationWire.STACK, WebFixture.AGENT_TOKEN);
        final JsonObject afterJson = GSON.fromJson(afterClean.body(), JsonObject.class);
        assertFalse(afterJson.has("legacyResticSubpath")
                && !afterJson.get("legacyResticSubpath").isJsonNull());
    }

    @Test
    void aReportStoresVerifiedProofKeepsItOnLaterFailureAndDropsForAnotherAccount() throws Exception {
        final UUID first = connected("subject-1");
        final UUID second = connected("subject-2");
        assertTrue(store().choose(BackupDestinationWire.STACK, first));

        final Instant verifiedAt = Instant.parse("2026-12-15T03:00:00Z");
        final String ok = Json.encode(new BackupDestinationWire.Report(
                first.toString(),
                true,
                verifiedAt,
                "2026-12-15T030000Z",
                400L,
                null,
                "folder-abc",
                "stack/2026-12-15T030000Z",
                verifiedAt,
                List.of(new BackupDestinationWire.VerifiedFile("nordtal-20261215T030000Z.dump.age", 400L, "file-1")),
                false));
        assertEquals(204, reportStack(WebFixture.AGENT_TOKEN, ok).statusCode());
        final Destinations.BackupSeries stack = stack();
        assertEquals(verifiedAt, stack.lastCopiedAt());
        assertEquals("2026-12-15T030000Z", stack.lastSnapshotId());
        assertNotNull(stack.verified());
        assertEquals("folder-abc", stack.verified().folderId());
        assertEquals("stack/2026-12-15T030000Z", stack.verified().folderPath());
        assertEquals(1, stack.verified().files().size());

        final String failed = Json.encode(new BackupDestinationWire.Report(
                first.toString(), false, null, null, null, "network down", null, null, null, null, false));
        assertEquals(204, reportStack(WebFixture.AGENT_TOKEN, failed).statusCode());
        final Destinations.BackupSeries afterFail = stack();
        assertEquals("network down", afterFail.lastError());
        assertNotNull(afterFail.verified(), "last verified proof must remain visible after a later failure");
        assertEquals("folder-abc", afterFail.verified().folderId());

        assertTrue(store().choose(BackupDestinationWire.STACK, second));
        assertNull(stack().lastCopiedAt(), "a copy to the first account is not the second one's");
        assertNull(stack().verified(), "verified proof must clear when switching accounts");
        final String late = Json.encode(new BackupDestinationWire.Report(
                first.toString(), false, null, null, null, "the copy failed", null, null, null, null, false));
        assertEquals(204, reportStack(WebFixture.AGENT_TOKEN, late).statusCode());
        assertNull(stack().lastError(), "a report of the account before the switch was kept");
        assertEquals(401, reportStack(null, ok).statusCode());
    }

    private static HttpResponse<String> reportStack(final @Nullable String token, final String body) throws Exception {
        return internal("POST", BackupDestinationWire.STACK, BackupDestinationWire.REPORT, token, body);
    }

    @Test
    void aDisconnectStopsEverySeriesAndKeepsTheRepositories() {
        final UUID account = connected("subject-1");
        assertTrue(store().choose(BackupDestinationWire.STACK, account));
        assertTrue(store().choose(BackupDestinationWire.PLANE, account));

        assertTrue(store().disconnect(account));

        assertEquals(Optional.empty(), store().credentials(BackupDestinationWire.STACK, "id", "secret"));
        assertNull(stack().accountId());
        assertEquals(2, store().repositories().size());
        assertFalse(store().choose(BackupDestinationWire.STACK, account), "a disconnected account is chosen");
        final UUID again = connected("subject-1");
        assertEquals(account, again, "a reconnected account is a new row");
        assertTrue(store().choose(BackupDestinationWire.STACK, again));
        assertEquals(2, store().repositories().size(), "a reconnect made a second repository");
    }

    @Test
    void aSealedSecretMovedToAnotherRowDoesNotOpen() throws Exception {
        final UUID first = connected("subject-1");
        final UUID second = connected("subject-2");
        sql("UPDATE backup_google_accounts SET refresh_token = (SELECT refresh_token FROM backup_google_accounts"
                + " WHERE id = '"
                + first
                + "') WHERE id = '"
                + second
                + "'");
        assertNotEquals(first, second);

        final RuntimeException refused = assertThrows(RuntimeException.class, () -> store().refreshToken(second));

        assertFalse(String.valueOf(refused.getMessage()).contains("refresh-subject-1"), refused.getMessage());
    }

    @Test
    void googleCallbackRedirectsToOperationsStorageTab() throws Exception {
        final HttpResponse<String> response = get("/api/backup-destinations/google/callback?state=unknown");
        assertEquals(302, response.statusCode(), response.body());
        assertEquals(
                Optional.of("/operations?tab=storage&google=expired"),
                response.headers().firstValue("Location"));
    }

    private static Destinations.BackupSeries stack() {
        return store().series().stream()
                .filter(series -> series.series().equals(BackupDestinationWire.STACK))
                .findFirst()
                .orElseThrow();
    }
}
