package eu.nordtal.season.stewardagent.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.internalapi.agent.AgentWire;
import java.io.IOException;
import java.nio.file.Files;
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
    void summaryOfEmptyDirectoryReportsZeroArchivesAndNoneOffsite() {
        final AgentWire.BackupSummary summary = ArchiveFiles.summary(backups, volume -> true);

        assertEquals(null, summary.latestAt());
        assertEquals(0L, summary.totalBytes());
        assertEquals(0, summary.archiveCount());
        assertEquals(AgentWire.OffsiteStatus.NONE, summary.offsite());
    }
}
