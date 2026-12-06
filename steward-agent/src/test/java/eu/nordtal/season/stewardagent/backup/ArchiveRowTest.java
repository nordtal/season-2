package eu.nordtal.season.stewardagent.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.Javalin;
import io.javalin.json.JavalinGson;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the archive list, which is read while the thing it lists is written. */
class ArchiveRowTest {

    @TempDir
    private Path backups;

    @Test
    void theSizeAndTheSizeInWordsAreTheSameMomentNotTwo() throws IOException {
        final Path archive =
                Files.writeString(backups.resolve("mc-smp-data-20260913T041500Z.tar.zst"), "x".repeat(2048));

        final AgentWire.Archive row = ArchiveFiles.row(archive, volume -> true).orElseThrow();

        assertEquals(2048L, row.bytes());
        assertEquals("2.0 KiB", row.human());
        assertEquals(false, row.partial());
    }

    @Test
    void aFinishedArchiveSaysWhatARestoreOfItReplacesAndAPartialSaysNothing() throws IOException {
        assertEquals(
                "nordtal-s2_mc-smp",
                ArchiveFiles.row(
                                Files.writeString(backups.resolve("nordtal-s2_mc-smp-20260913T041500Z.tar.zst"), "x"),
                                volume -> true)
                        .orElseThrow()
                        .restoresInto());
        assertEquals(
                "nordtal",
                ArchiveFiles.row(
                                Files.writeString(backups.resolve("nordtal-20260913T041500Z.dump"), "x"),
                                volume -> true)
                        .orElseThrow()
                        .restoresInto());
        assertEquals(
                null,
                ArchiveFiles.row(
                                Files.writeString(backups.resolve("nordtal-20260913T041500Z.dump.partial"), "x"),
                                volume -> true)
                        .orElseThrow()
                        .restoresInto());
    }

    @Test
    void aPartialIsListedAsOneBecauseADirectoryThatHidesThemIsLying() throws IOException {
        final Path running = Files.writeString(backups.resolve("mc-smp-data-20260913T041500Z.tar.zst.partial"), "half");

        assertTrue(ArchiveFiles.row(running, volume -> true).orElseThrow().partial());
    }

    @Test
    void anEntryThatVanishedLosesItsRowNotTheWholeListing() {
        // The rename that finishes a backup does this to a path the directory stream already handed out.
        final Optional<AgentWire.Archive> row = ArchiveFiles.row(backups.resolve("gone.tar.zst"), volume -> true);

        assertTrue(row.isEmpty());
    }

    @Test
    void aDirectoryIsNotAnArchive() throws IOException {
        assertTrue(ArchiveFiles.row(Files.createDirectory(backups.resolve("sources")), volume -> true)
                .isEmpty());
    }

    @Test
    void anArchiveOfAVolumeThatLeftTheBackupSaysSoAndTheDatabaseNeverDoes() throws IOException {
        final Predicate<String> set = "nordtal-s2_mc-smp"::equals;
        final Path kept = Files.writeString(backups.resolve("nordtal-s2_mc-smp-20260913T041500Z.tar.zst"), "x");
        final Path left = Files.writeString(backups.resolve("nordtal-s2_mc-proxy-20260913T041500Z.tar.zst"), "x");
        final Path dump = Files.writeString(backups.resolve("nordtal-20260913T041500Z.dump"), "x");

        assertTrue(ArchiveFiles.row(kept, set).orElseThrow().inBackup());
        assertEquals(false, ArchiveFiles.row(left, set).orElseThrow().inBackup());
        assertTrue(ArchiveFiles.row(dump, set).orElseThrow().inBackup());
    }

    @Test
    void listOrdersTiedTimestampsBySizeDescendingThenName() throws IOException {
        final Instant same = Instant.parse("2026-09-13T04:15:00Z");
        final Path small = Files.writeString(backups.resolve("nordtal-s2_mc-plugins-20260913T041500Z.tar.zst"), "x");
        final Path large =
                Files.writeString(backups.resolve("nordtal-s2_mc-world-20260913T041500Z.tar.zst"), "x".repeat(4096));
        Files.setLastModifiedTime(small, FileTime.from(same));
        Files.setLastModifiedTime(large, FileTime.from(same));

        final List<AgentWire.Archive> listed = ArchiveFiles.list(backups, volume -> true);

        assertEquals(
                List.of(
                        "nordtal-s2_mc-world-20260913T041500Z.tar.zst",
                        "nordtal-s2_mc-plugins-20260913T041500Z.tar.zst"),
                listed.stream().map(AgentWire.Archive::name).toList());
    }

    @Test
    void summarySumsLatestRunWithinWindowAndReportsOffsiteAndDiskSpace() throws IOException {
        final Instant latest = Instant.parse("2026-09-14T04:15:00Z");
        final Instant earlierInSameRun = Instant.parse("2026-09-14T04:05:00Z");
        final Instant previousRunSameDay = Instant.parse("2026-09-14T03:00:00Z");

        final Path smpToday =
                Files.writeString(backups.resolve("nordtal-s2_mc-smp-20260914T041500Z.tar.zst"), "x".repeat(3000));
        final Path dumpToday = Files.writeString(backups.resolve("nordtal-20260914T040500Z.dump"), "x".repeat(1000));
        final Path limboEarlierRun =
                Files.writeString(backups.resolve("nordtal-s2_mc-limbo-20260914T030000Z.tar.zst"), "x".repeat(9000));

        Files.setLastModifiedTime(smpToday, FileTime.from(latest));
        Files.setLastModifiedTime(dumpToday, FileTime.from(earlierInSameRun));
        Files.setLastModifiedTime(limboEarlierRun, FileTime.from(previousRunSameDay));
        final Path marks = Files.createDirectories(backups.resolve(OffsiteCopy.MARKS));
        Files.writeString(marks.resolve(smpToday.getFileName().toString()), "");

        final AgentWire.BackupSummary summary = ArchiveFiles.summary(backups, volume -> true);

        assertEquals(latest, summary.latestAt());
        assertEquals(4000L, summary.totalBytes());
        assertEquals(2, summary.archiveCount());
        assertEquals(AgentWire.OffsiteStatus.PARTIAL, summary.offsite());
        assertTrue(summary.diskTotalBytes() != null && summary.diskTotalBytes() > 0);
        assertTrue(summary.diskUsableBytes() != null && summary.diskUsableBytes() >= 0);
    }

    @Test
    void summarySkipsInProgressPartialRunInFavourOfPreviousCompleteRun() throws IOException {
        final Instant inProgress = Instant.parse("2026-09-14T04:15:00Z");
        final Instant yesterday = Instant.parse("2026-09-13T04:15:00Z");

        final Path smpToday =
                Files.writeString(backups.resolve("nordtal-s2_mc-smp-20260914T041500Z.tar.zst"), "x".repeat(3000));
        final Path partial = Files.writeString(
                backups.resolve("nordtal-s2_mc-limbo-20260914T041600Z.tar.zst.partial"), "x".repeat(500));
        final Path smpYesterday =
                Files.writeString(backups.resolve("nordtal-s2_mc-smp-20260913T041500Z.tar.zst"), "x".repeat(9000));

        Files.setLastModifiedTime(smpToday, FileTime.from(inProgress));
        Files.setLastModifiedTime(partial, FileTime.from(inProgress.plusSeconds(60)));
        Files.setLastModifiedTime(smpYesterday, FileTime.from(yesterday));
        final Path marks = Files.createDirectories(backups.resolve(OffsiteCopy.MARKS));
        Files.writeString(marks.resolve(smpYesterday.getFileName().toString()), "");

        final AgentWire.BackupSummary summary = ArchiveFiles.summary(backups, volume -> true);

        assertEquals(yesterday, summary.latestAt());
        assertEquals(9000L, summary.totalBytes());
        assertEquals(1, summary.archiveCount());
        assertEquals(AgentWire.OffsiteStatus.ALL, summary.offsite());
    }

    @Test
    void summaryOfEmptyDirectoryReportsZeroArchivesAndNoneOffsite() throws IOException {
        final AgentWire.BackupSummary summary = ArchiveFiles.summary(backups, volume -> true);

        assertEquals(null, summary.latestAt());
        assertEquals(0L, summary.totalBytes());
        assertEquals(0, summary.archiveCount());
        assertEquals(AgentWire.OffsiteStatus.NONE, summary.offsite());
    }

    @Test
    void missingDirectoryFailsListAndSummaryInsteadOfReturningEmpty() {
        final Path missing = backups.resolve("missing");

        assertThrows(BackupStorageUnavailableException.class, () -> ArchiveFiles.list(missing, volume -> true));
        assertThrows(BackupStorageUnavailableException.class, () -> ArchiveFiles.summary(missing, volume -> true));
    }

    @Test
    void missingMountFailsEvenWhenEmptyHostDirectoryExists() throws IOException {
        final Path mountInfo = backups.resolve("mountinfo");
        Files.writeString(mountInfo, "36 35 98:0 / / rw,noatime - ext4 /dev/sda1 rw\n");
        final Path emptyDir = Files.createDirectories(backups.resolve("unmounted"));
        final ArchiveFiles.MountCheck check = ArchiveFiles.MountCheck.fromMountInfo(mountInfo);

        assertThrows(BackupStorageUnavailableException.class, () -> ArchiveFiles.list(emptyDir, volume -> true, check));
        assertThrows(
                BackupStorageUnavailableException.class, () -> ArchiveFiles.summary(emptyDir, volume -> true, check));

        // Adding the expected mount point makes the empty directory a verified empty scan.
        Files.writeString(
                mountInfo,
                "36 35 98:0 / / rw,noatime - ext4 /dev/sda1 rw\n" + "42 36 0:50 / " + emptyDir.toRealPath()
                        + " rw - ext4 /dev/sdb1 rw\n");
        assertEquals(List.of(), ArchiveFiles.list(emptyDir, volume -> true, check));
        assertEquals(0, ArchiveFiles.summary(emptyDir, volume -> true, check).archiveCount());
    }

    @Test
    void interruptedEnumerationFailsInsteadOfReturningPartialRows() throws IOException {
        final Path first = Files.writeString(backups.resolve("nordtal-20260914T040500Z.dump"), "x");
        final ArchiveFiles.DirectoryScanner failingScanner = (dir, consumer) -> {
            consumer.accept(first);
            throw new DirectoryIteratorException(new IOException("I/O error mid-scan"));
        };

        assertThrows(
                BackupStorageUnavailableException.class,
                () -> ArchiveFiles.list(
                        backups,
                        volume -> true,
                        dir -> true,
                        failingScanner,
                        path -> Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class)));
    }

    @Test
    void unreadableCandidateMetadataFailsWhileGenuinelyDisappearedFileIsSkipped() throws IOException {
        final Path unreadable = Files.writeString(backups.resolve("nordtal-20260914T040500Z.dump"), "x");
        final Path vanished = backups.resolve("vanished-20260914T040600Z.dump.partial");

        assertThrows(
                BackupStorageUnavailableException.class,
                () -> ArchiveFiles.list(
                        backups, volume -> true, dir -> true, ArchiveFiles.DirectoryScanner.defaultScanner(), path -> {
                            if (path.equals(unreadable)) {
                                throw new AccessDeniedException(path.toString());
                            }
                            return Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class);
                        }));

        // Rechecking a genuinely vanished entry skips it cleanly without failing the scan.
        final List<AgentWire.Archive> withVanished = ArchiveFiles.list(
                backups,
                volume -> true,
                dir -> true,
                (dir, consumer) -> {
                    consumer.accept(unreadable);
                    consumer.accept(vanished);
                },
                path -> {
                    if (path.equals(vanished)) {
                        throw new NoSuchFileException(path.toString());
                    }
                    return Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class);
                });
        assertEquals(
                List.of("nordtal-20260914T040500Z.dump"),
                withVanished.stream().map(AgentWire.Archive::name).toList());
    }

    @Test
    void backupRoutesReturnServiceUnavailableWhenStorageScanCannotComplete() throws Exception {
        final BackupRoutes routes = new BackupRoutes(backups, List::of, dir -> false);
        final Javalin app = Javalin.create(config -> {
                    config.jsonMapper(new JavalinGson(Json.gson(), true));
                    routes.register(config);
                })
                .start(0);
        try {
            final HttpClient client = HttpClient.newHttpClient();
            final HttpResponse<String> listResponse = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + AgentWire.BACKUPS))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            final HttpResponse<String> summaryResponse = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port() + AgentWire.BACKUP_SUMMARY))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(503, listResponse.statusCode(), listResponse.body());
            assertEquals(503, summaryResponse.statusCode(), summaryResponse.body());
            assertFalse(listResponse.body().contains("[]"), "must not masquerade as an empty backup list");
            assertTrue(listResponse.body().contains("steward-agent"), listResponse.body());
        } finally {
            app.stop();
        }
    }
}
