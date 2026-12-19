package eu.nordtal.season.stewardagent.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.Retention;
import eu.nordtal.season.internalapi.agent.SnapshotResult;
import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import eu.nordtal.season.stewardagent.run.Snapshots;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies age encryption, Drive read-back proof, partial cleanup, retention pruning and legacy restic cleanup. */
class OffsiteCopyTest {

    private static final Retention POLICY = new Retention(14, 8, 6, 3);
    private static final Instant FIXED_NOW = Instant.parse("2026-12-15T02:30:00Z");
    private static final String FIXED_RUN_FOLDER = "2026-12-15T023000Z";
    private static final String RECIPIENT = "age1ql3z7hjy54pw3hyww5ayyfg7zqgvc7w3j2elw8zmrj2kg5sfn9aqmcac8p";

    @TempDir
    Path backups;

    private OffsiteCopy copy(final OffsiteCopy.Destination destination) {
        return new OffsiteCopy(backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private static BackupDestinationWire.Credentials credentials(
            final String folderId, final @Nullable String legacySubpath) {
        return new BackupDestinationWire.Credentials(
                "account-1",
                "admin@example.com",
                folderId,
                "Nordtal Backups",
                "client-1",
                "secret-1",
                "refresh \"1\"",
                RECIPIENT,
                legacySubpath);
    }

    private static final class Recording implements OffsiteCopy.Destination {

        private final boolean reachable;
        private final BackupDestinationWire.@Nullable Credentials credentials;
        final List<BackupDestinationWire.Report> reports = new ArrayList<>();

        Recording(final boolean reachable, final BackupDestinationWire.@Nullable Credentials credentials) {
            this.reachable = reachable;
            this.credentials = credentials;
        }

        @Override
        public Optional<BackupDestinationWire.Credentials> credentials() throws IOException {
            if (!reachable) {
                throw new IOException("connection refused");
            }
            return Optional.ofNullable(credentials);
        }

        @Override
        public void report(final BackupDestinationWire.Report outcome) {
            reports.add(outcome);
        }
    }

    private void touch(final String... names) throws IOException {
        for (final String name : names) {
            Files.writeString(backups.resolve(name), name);
        }
    }

    @Test
    void theNewestFinishedArchiveOfEverySeriesIsPickedAndNothingElse() throws IOException {
        touch(
                "nordtal-20261004T024500Z.dump",
                "nordtal-20261005T024500Z.dump",
                "nordtal-s2_mc-smp-20261004T024600Z.tar.zst",
                "nordtal-s2_mc-smp-20261005T024600Z.tar.zst",
                "nordtal-s2_mc-smp-20261005T030000Z.tar.zst.partial",
                "nordtal-s2_mc-smp-20261005T024600Z.tar.zst.unverified",
                "nordtal-s2_bot-config-20261003T024600Z.tar.zst");
        Files.createDirectories(backups.resolve("runs"));

        final List<String> picked = copy(OffsiteCopy.Destination.NONE).newestOfEverySeries().stream()
                .map(path -> path.getFileName().toString())
                .toList();

        assertEquals(
                List.of(
                        "nordtal-20261005T024500Z.dump",
                        "nordtal-s2_bot-config-20261003T024600Z.tar.zst",
                        "nordtal-s2_mc-smp-20261005T024600Z.tar.zst"),
                picked);
    }

    @Test
    void withoutADestinationThereIsNoCopyAndNoReport() throws IOException {
        touch("nordtal-20261005T024500Z.dump");
        final Recording destination = new Recording(true, null);

        assertEquals(Optional.empty(), copy(destination).copy(POLICY));
        assertEquals(List.of(), destination.reports);
    }

    @Test
    void aStewardThatDoesNotAnswerFailsTheCopyAndHearsNothing() throws IOException {
        touch("nordtal-20261005T024500Z.dump");
        final Recording destination = new Recording(false, null);

        final SnapshotResult result = copy(destination).copy(POLICY).orElseThrow();

        assertFalse(result.ok(), String.valueOf(result));
        assertTrue(String.valueOf(result.message()).contains("steward did not name the destination"), result.message());
        assertEquals(List.of(), destination.reports);
    }

    @Test
    void aCopyThatCouldNotRunFailsMarksNothingAndTellsStewardForWhichAccount() throws IOException {
        touch("nordtal-20261005T024500Z.dump");
        final Recording destination = new Recording(true, credentials("folder\nscope = drive", null));

        final SnapshotResult result = copy(destination).copy(POLICY).orElseThrow();

        assertFalse(result.ok(), String.valueOf(result));
        assertEquals(Snapshots.OFFSITE, result.name());
        assertFalse(OffsiteCopy.isCopied(backups, "nordtal-20261005T024500Z.dump"));
        final BackupDestinationWire.Report report = destination.reports.getFirst();
        assertEquals("account-1", report.accountId());
        assertFalse(report.ok());
        assertEquals(result.message(), report.error());
        assertNull(report.copiedAt());
        assertNull(report.verifiedFolderId());
    }

    @Test
    void theRcloneConfigRootsTheRemoteAtTheFolderAndHoldsTheTokenAsJson() {
        final String text = RcloneConfig.text(credentials("folder-1", null));

        assertTrue(text.startsWith("[gdrive]\ntype = drive\nscope = drive.file\n"), text);
        assertTrue(text.contains("\nroot_folder_id = folder-1\n"), text);
        assertTrue(text.contains("\nclient_id = client-1\n"), text);
        assertTrue(text.contains("\"refresh_token\":\"refresh \\\"1\\\"\""), text);
        assertTrue(text.contains("\nuse_trash = false\n"), text);
    }

    @Test
    void theRcloneTokenHasExpiredSoRcloneRefreshesItBeforeItsFirstCall() {
        final String line = RcloneConfig.text(credentials("folder-1", null))
                .lines()
                .filter(each -> each.startsWith("token = "))
                .findFirst()
                .orElseThrow();
        final JsonObject token = Json.decode(line.substring("token = ".length()), JsonObject.class);

        assertFalse(token.get("access_token").getAsString().isEmpty(), line);
        assertEquals("refresh \"1\"", token.get("refresh_token").getAsString());
        final Instant expiry = Instant.parse(token.get("expiry").getAsString());
        assertTrue(expiry.isAfter(Instant.EPOCH) && expiry.isBefore(Instant.now()), line);
    }

    @Test
    void theRcloneConfigIsReadableByThisProcessAloneAndGoneAfterwards() throws IOException {
        final Path file = RcloneConfig.write(credentials("folder-1", null));
        final Path directory = file.getParent();
        try {
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)));
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
            Files.writeString(directory.resolve("rclone.conf.renewed"), "token");
        } finally {
            RcloneConfig.delete(file);
        }

        assertFalse(Files.exists(directory), "the directory with the refresh token is left behind");
    }

    @Test
    void theCredentialsNeverPrintTheirSecrets() {
        final String printed = credentials("folder-1", "stack-old").toString();

        assertTrue(printed.contains("admin@example.com"), printed);
        assertFalse(printed.contains("refresh"), printed);
        assertFalse(printed.contains("secret-1"), printed);
    }

    @Test
    void encryptsUploadsVerifiesCleansLegacyAndReportsVerifiedProof() throws IOException {
        touch("nordtal-20261215T020000Z.dump", "nordtal-s2_mc-smp-20261215T020100Z.tar.zst");
        final FakeDrive drive = new FakeDrive();
        drive.rootDirs.add("stack-legacy123");
        drive.stackDirs.add("notes");
        drive.stackDirs.add("2026-12-15T010000Z");

        final Recording destination = new Recording(true, credentials("folder-1", "stack-legacy123"));
        final OffsiteCopy offsite =
                new OffsiteCopy(backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), drive);

        final SnapshotResult result = offsite.copy(POLICY).orElseThrow();

        assertTrue(result.ok(), String.valueOf(result));
        assertFalse(drive.stagedPaths.isEmpty());
        for (final Path staged : drive.stagedPaths) {
            assertTrue(
                    staged.toAbsolutePath()
                            .normalize()
                            .startsWith(
                                    backups.resolve(".staging").toAbsolutePath().normalize()),
                    "staged .age file must live under backups/.staging, was: " + staged);
        }
        assertEquals(FIXED_RUN_FOLDER, result.file());
        assertTrue(OffsiteCopy.isCopied(backups, "nordtal-20261215T020000Z.dump"));
        assertTrue(OffsiteCopy.isCopied(backups, "nordtal-s2_mc-smp-20261215T020100Z.tar.zst"));
        assertEquals(
                AgentWire.OffsiteStatus.ALL,
                ArchiveFiles.summary(backups, volume -> true).offsite());

        final BackupDestinationWire.Report report = destination.reports.getFirst();
        assertTrue(report.ok());
        assertTrue(report.legacyCleaned());
        assertEquals("dir-" + FIXED_RUN_FOLDER, report.verifiedFolderId());
        assertEquals("stack/" + FIXED_RUN_FOLDER, report.verifiedFolderPath());
        assertEquals(FIXED_NOW, report.verifiedAt());
        assertNotNull(report.verifiedFiles());
        assertEquals(2, report.verifiedFiles().size());
        assertTrue(drive.purgedTargets.contains("gdrive:stack-legacy123"));
        assertTrue(drive.purgedTargets.contains("gdrive:stack/2026-12-15T010000Z"));
        assertFalse(drive.purgedTargets.contains("gdrive:stack/notes"));
    }

    @Test
    void failedVerificationPurgesPartialRunFolderAndMarksNothing() throws IOException {
        touch("nordtal-20261215T020000Z.dump");
        final FakeDrive drive = new FakeDrive();
        drive.tamperSize = true;

        final Recording destination = new Recording(true, credentials("folder-1", null));
        final OffsiteCopy offsite =
                new OffsiteCopy(backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), drive);

        final SnapshotResult result = offsite.copy(POLICY).orElseThrow();

        assertFalse(result.ok());
        assertFalse(OffsiteCopy.isCopied(backups, "nordtal-20261215T020000Z.dump"));
        assertTrue(drive.purgedTargets.contains("gdrive:stack/" + FIXED_RUN_FOLDER));
        final BackupDestinationWire.Report report = destination.reports.getFirst();
        assertFalse(report.ok());
        assertNull(report.verifiedFolderId());
    }

    @Test
    void pruningFailureFailsRunWhilePreservingVerifiedDriveProof() throws IOException {
        touch("nordtal-20261215T020000Z.dump");
        final FakeDrive drive = new FakeDrive();
        drive.stackDirs.add("2026-12-15T010000Z");
        drive.failPurgeTarget = "gdrive:stack/2026-12-15T010000Z";

        final Recording destination = new Recording(true, credentials("folder-1", null));
        final OffsiteCopy offsite =
                new OffsiteCopy(backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), drive);

        final SnapshotResult result = offsite.copy(POLICY).orElseThrow();

        assertFalse(result.ok());
        assertTrue(String.valueOf(result.message()).contains("retention failed"), result.message());
        assertTrue(OffsiteCopy.isCopied(backups, "nordtal-20261215T020000Z.dump"));
        final BackupDestinationWire.Report report = destination.reports.getFirst();
        assertFalse(report.ok());
        assertEquals("dir-" + FIXED_RUN_FOLDER, report.verifiedFolderId());
        assertEquals("stack/" + FIXED_RUN_FOLDER, report.verifiedFolderPath());
        assertEquals(1, report.verifiedFiles().size());
    }

    @Test
    void legacyCleanupFailureDoesNotFailVerifiedBackup() throws IOException {
        touch("nordtal-20261215T020000Z.dump");
        final FakeDrive drive = new FakeDrive();
        drive.rootDirs.add("stack-legacy123");
        drive.failPurgeTarget = "gdrive:stack-legacy123";

        final Recording destination = new Recording(true, credentials("folder-1", "stack-legacy123"));
        final OffsiteCopy offsite =
                new OffsiteCopy(backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), drive);

        final SnapshotResult result = offsite.copy(POLICY).orElseThrow();

        assertTrue(result.ok(), String.valueOf(result));
        final BackupDestinationWire.Report report = destination.reports.getFirst();
        assertTrue(report.ok());
        assertFalse(report.legacyCleaned());
    }

    @Test
    void cleanStaleStagingRemovesLeftoverDirectoriesUnderBackupsStaging() throws IOException {
        final Path leftover =
                Files.createDirectories(backups.resolve(OffsiteCopy.STAGING).resolve("age-upload-old"));
        Files.writeString(leftover.resolve("half.dump.age"), "partial", StandardCharsets.UTF_8);

        OffsiteCopy.cleanStaleStaging(backups);

        assertFalse(Files.exists(leftover));
    }

    @Test
    void insufficientStagingSpaceFailsFastBeforeRunningAge() throws IOException {
        touch("nordtal-20261215T020000Z.dump");
        final long exactArchiveBytes = Files.size(backups.resolve("nordtal-20261215T020000Z.dump"));
        final FakeDrive drive = new FakeDrive();
        final Recording destination = new Recording(true, credentials("folder-1", null));
        final OffsiteCopy offsite = new OffsiteCopy(
                backups, destination, Clock.fixed(FIXED_NOW, ZoneOffset.UTC), drive, () -> exactArchiveBytes);

        final SnapshotResult result = offsite.copy(POLICY).orElseThrow();

        assertFalse(result.ok());
        assertTrue(String.valueOf(result.message()).contains("not enough free space"), result.message());
        assertTrue(
                drive.stagedPaths.isEmpty(), "age must not run when staging volume lacks room for encryption overhead");
    }

    @Test
    void retentionKeepsDailyNewestPerUtcDayWeeklySundaysMonthlyFirstsAndIgnoresOtherNames() {
        final List<String> folders = List.of(
                "not-a-timestamp",
                "2026-12-15T023000Z",
                "2026-12-15T010000Z",
                "2026-12-14T020000Z",
                "2026-12-13T020000Z", // Sunday
                "2026-12-06T020000Z", // Sunday
                "2026-12-01T020000Z", // 1st
                "2026-11-29T020000Z", // Sunday
                "2026-11-15T020000Z", // Sunday
                "2026-11-01T020000Z", // 1st and Sunday
                "2026-10-15T020000Z"); // neither

        final List<String> expired =
                DriveRetention.expiredFolders(folders, new Retention(2, 2, 2, 3), "2026-12-15T023000Z");

        assertFalse(expired.contains("not-a-timestamp"));
        assertFalse(expired.contains("2026-12-15T023000Z"));
        assertFalse(expired.contains("2026-12-14T020000Z"));
        assertFalse(expired.contains("2026-12-13T020000Z"));
        assertFalse(expired.contains("2026-12-06T020000Z"));
        assertFalse(expired.contains("2026-12-01T020000Z"));
        assertFalse(expired.contains("2026-11-01T020000Z"));
        assertTrue(expired.contains("2026-12-15T010000Z"));
        assertTrue(expired.contains("2026-11-29T020000Z"));
        assertTrue(expired.contains("2026-11-15T020000Z"));
        assertTrue(expired.contains("2026-10-15T020000Z"));
    }

    private static final class FakeDrive implements OffsiteCopy.ToolRunner {

        final Map<String, Map<String, Long>> uploaded = new LinkedHashMap<>();
        final List<String> stackDirs = new ArrayList<>();
        final List<String> rootDirs = new ArrayList<>();
        final List<String> purgedTargets = new ArrayList<>();
        final List<Path> stagedPaths = new ArrayList<>();
        boolean tamperSize;

        @Nullable
        String failPurgeTarget;

        @Override
        public Pipeline.Result run(
                final Map<String, String> environment, final @Nullable Path stdout, final List<String> command)
                throws IOException {
            final String tool = command.getFirst();
            if ("age".equals(tool)) {
                final Path out = Path.of(command.get(4));
                final Path in = Path.of(command.get(5));
                stagedPaths.add(out);
                Files.writeString(out, "AGE:" + Files.readString(in), StandardCharsets.UTF_8);
                return new Pipeline.Result(List.of(0), "");
            }
            if (!"rclone".equals(tool)) {
                return new Pipeline.Result(List.of(1), "unexpected tool " + tool);
            }
            return switch (command.get(1)) {
                case "copyto" -> handleCopyTo(Path.of(command.get(3)), command.get(4));
                case "lsjson" -> handleLsJson(stdout, command.get(2), command.get(3));
                case "delete" -> handleDelete(command.get(3));
                case "rmdirs" -> handleRmdirs(command.get(3));
                default -> new Pipeline.Result(List.of(1), "unexpected rclone subcommand " + command.get(1));
            };
        }

        private Pipeline.Result handleCopyTo(final Path src, final String dst) throws IOException {
            final int slash = dst.lastIndexOf('/');
            final String folder = dst.substring(0, slash);
            final String name = dst.substring(slash + 1);
            uploaded.computeIfAbsent(folder, ignored -> new LinkedHashMap<>()).put(name, Files.size(src));
            if (folder.startsWith("gdrive:stack/")) {
                final String runFolder = folder.substring("gdrive:stack/".length());
                if (!stackDirs.contains(runFolder)) {
                    stackDirs.add(runFolder);
                }
            }
            return new Pipeline.Result(List.of(0), "");
        }

        private Pipeline.Result handleLsJson(final @Nullable Path stdout, final String flag, final String target)
                throws IOException {
            final StringBuilder json = new StringBuilder("[");
            if ("--files-only".equals(flag)) {
                final Map<String, Long> files = uploaded.getOrDefault(target, Map.of());
                int i = 0;
                for (final Map.Entry<String, Long> entry : files.entrySet()) {
                    if (i++ > 0) {
                        json.append(',');
                    }
                    final long reportedSize = tamperSize ? entry.getValue() + 1 : entry.getValue();
                    json.append("{\"Name\":\"")
                            .append(entry.getKey())
                            .append("\",\"Size\":")
                            .append(reportedSize)
                            .append(",\"ID\":\"file-")
                            .append(i)
                            .append("\",\"IsDir\":false}");
                }
            } else if ("--dirs-only".equals(flag)) {
                final List<String> dirs = "gdrive:stack".equals(target) ? stackDirs : rootDirs;
                for (int i = 0; i < dirs.size(); i++) {
                    if (i > 0) {
                        json.append(',');
                    }
                    json.append("{\"Name\":\"")
                            .append(dirs.get(i))
                            .append("\",\"Size\":-1,\"ID\":\"dir-")
                            .append(dirs.get(i))
                            .append("\",\"IsDir\":true}");
                }
            }
            json.append(']');
            if (stdout != null) {
                Files.writeString(stdout, json.toString(), StandardCharsets.UTF_8);
            }
            return new Pipeline.Result(List.of(0), "");
        }

        private Pipeline.Result handleDelete(final String target) {
            if (target.equals(failPurgeTarget)) {
                return new Pipeline.Result(List.of(1), "simulated delete failure");
            }
            return new Pipeline.Result(List.of(0), "");
        }

        private Pipeline.Result handleRmdirs(final String target) {
            purgedTargets.add(target);
            if (target.equals(failPurgeTarget)) {
                return new Pipeline.Result(List.of(1), "simulated rmdirs failure");
            }
            return new Pipeline.Result(List.of(0), "");
        }
    }
}
