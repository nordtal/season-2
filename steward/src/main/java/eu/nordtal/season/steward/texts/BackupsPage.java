package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The words of the backups page. */
@Name("Backups page")
public interface BackupsPage {

    @Name("Back up current data before restoring")
    MessageRef saveFirst();

    @Name("Running services that use the database stop and connected players are disconnected")
    MessageRef databaseOutage();

    @Name(
            "Services using this volume stop while it is replaced. Players on those services may be moved or disconnected")
    MessageRef volumeOutage();

    /** The series a backup copies, as the backup destination routes name them. */
    enum Series {
        STACK,
        PLANE
    }

    /** How a Google sign-in for a backup account ended. */
    enum GoogleResult {
        CONNECTED,
        DECLINED,
        EXPIRED,
        UNCONFIGURED,
        FAILED
    }

    @Name("Title")
    MessageRef title();

    @Name("Back up now")
    MessageRef backUpNow();

    @Name("Latest backup")
    MessageRef latest();

    @Name("None")
    MessageRef none();

    @Name("None finished")
    MessageRef noneFinished();

    @Name("Backup status unreadable")
    MessageRef statusUnreadable();

    @Name("Storage unreadable")
    MessageRef storageUnreadable();

    @Name("Latest saved archive detail")
    MessageRef latestSavedArchive();

    @Name("Retained backup timestamp after refresh failure")
    MessageRef lastKnownUnavailable();

    @Name("Disabled restore reason for retired volume")
    MessageRef volumeNotBackedUp();

    @Name("Filtered count out of whole backup run")
    MessageRef showingOfArchives(@Arg("shown") @Example("2") int shown, @Arg("total") @Example("4") int total);

    /** How much of a backup run has been copied offsite. */
    enum OffsiteState {
        ALL,
        PARTIAL,
        NONE
    }

    @Name("Schedule and storage tab")
    MessageRef scheduleStorage();

    @Name("Database archive filter")
    MessageRef databaseFilter();

    @Name("Archive contents filter")
    MessageRef contentsFilter();

    @Name("Archive copy filter")
    MessageRef copyFilter();

    @Name("No matching archives")
    MessageRef noMatchingArchives();

    @Name("Restore target")
    MessageRef restoreTarget();

    @Name("Choose a restore target")
    MessageRef chooseTarget();

    @Name("Snapshot")
    MessageRef snapshot();

    @Name("Server stop verified")
    MessageRef stopVerified();

    @Name("Storage available")
    MessageRef storage();

    @Name("Free disk space")
    MessageRef storageFree(@Arg("free") @Example("42.5 GiB") String free);

    @Name("Disk space used of total")
    MessageRef storageOf(
            @Arg("used") @Example("18.2 GiB") String used, @Arg("total") @Example("60.7 GiB") String total);

    @Name("Archives count and total size")
    MessageRef archivesSummary(@Arg("count") @Example("4") int count, @Arg("size") @Example("2.4 GiB") String size);

    @Name("Offsite copy state")
    MessageRef offsiteState(@Arg("offsite") OffsiteState offsite);

    @Name("Server stop unverified")
    MessageRef stopUnverified();

    @Name("Archive group for a run")
    MessageRef archiveGroupRun(@Arg("id") @Example("42") long id);

    @Name("Archive group without a run")
    MessageRef archiveGroupUncatalogued();

    @Name("Archive group without a run with date")
    MessageRef archiveGroupUncataloguedDated(@Arg("date") @Example("Sep 17, 04:45") String date);

    @Name("Archive group still being written")
    MessageRef archiveGroupPartial();

    @Name("Archive actions")
    MessageRef archiveActions(@Arg("file") @Example("nordtal-s2_mc-smp-20260917T044500Z.tar.zst") String file);

    @Name("No archives on disk")
    MessageRef noArchivesOnDisk();

    @Name("Offsite copy present")
    MessageRef offsite();

    @Name("Local copy only")
    MessageRef localOnly();

    @Name("Show all backup runs")
    MessageRef showAllRuns(@Arg("count") @Example("12") int count);

    @Name("Show fewer backup runs")
    MessageRef showFewerRuns();

    @Name("Next")
    MessageRef next();

    @Name("No clock")
    MessageRef noClock();

    @Name("Runs")
    MessageRef runs();

    @Name("Status")
    MessageRef status();

    @Name("Archives")
    MessageRef archives();

    @Name("Took")
    MessageRef took();

    @Name("Restore")
    MessageRef restore();

    @Name("Nothing to restore")
    MessageRef nothingToRestore();

    @Name("All partial")
    MessageRef allPartial();

    @Name("Empty directory")
    MessageRef emptyDirectory();

    @Name("Archive")
    MessageRef archive();

    @Name("Choose an archive")
    MessageRef chooseArchive();

    @Name("Type to confirm")
    MessageRef type();

    @Name("Database replaced")
    MessageRef databaseReplaced();

    @Name("Volume replaced")
    MessageRef volumeReplaced();

    @Name("Archive contents")
    MessageRef holds(@Arg("subject") @Example("smp-world") String subject, @Arg("partial") boolean partial);

    @Name("An archive of a volume that left the backup")
    MessageRef left();

    @Name("The database")
    MessageRef database();

    @Name("Service plugins volume")
    MessageRef volumePlugins(@Arg("service") @Example("SMP") String service);

    @Name("Unknown")
    MessageRef unknown();

    @Name("A backup's title")
    MessageRef backup(@Arg("id") @Example("17") String id);

    @Name("No archive")
    MessageRef noArchive();

    @Name("No archive yet")
    MessageRef noArchiveYet();

    @Name("Archives not catalogued")
    MessageRef notCatalogued();

    @Name("Contents")
    MessageRef holdsColumn();

    @Name("Written")
    MessageRef written();

    @Name("Size")
    MessageRef size();

    @Name("Download a file")
    MessageRef downloadFile(@Arg("file") @Example("nordtal-20261020-0400.dump") String file);

    @Name("An archive a prune removed")
    MessageRef pruned(@Arg("rule") RunStep.PruneRule rule);

    @Name("An archive missing from the disk")
    MessageRef missing();

    @Name("Copies to Google Drive")
    MessageRef copies();

    @Name("Google Drive not set up")
    MessageRef copiesUnconfigured();

    @Name("How to set up Google Drive")
    MessageRef copiesUnconfiguredNote();

    @Name("Where a series copies to")
    MessageRef series(@Arg("series") Series series);

    @Name("No account chosen")
    MessageRef noAccount();

    @Name("Copied")
    MessageRef copied();

    @Name("Last copy failed")
    MessageRef copyFailed();

    @Name("Verified in Google Drive")
    MessageRef driveVerified();

    @Name("Not verified in Google Drive yet")
    MessageRef driveUnverified();

    @Name("Open in Google Drive")
    MessageRef openDriveFolder();

    @Name("Destination saved")
    MessageRef destinationSaved();

    @Name("Google accounts")
    MessageRef accounts();

    @Name("No Google account")
    MessageRef noAccounts();

    @Name("Connect a Google account")
    MessageRef connect();

    @Name("An account's folder")
    MessageRef accountFolder(@Arg("folder") @Example("Nordtal backups") String folder);

    @Name("A disconnected account")
    MessageRef accountDisconnected();

    @Name("Download a recovery file")
    MessageRef recovery(@Arg("series") Series series);

    @Name("A recovery file taken")
    MessageRef recoveryTaken(@Arg("series") Series series);

    @Name("What a recovery file is")
    MessageRef recoveryNote();

    @Name("Disconnect")
    MessageRef disconnect();

    @Name("Disconnect an account?")
    MessageRef disconnectTitle(@Arg("email") @Example("backups@example.com") String email);

    @Name("What a disconnect does")
    MessageRef disconnectNote();

    @Name("Account disconnected")
    MessageRef disconnected();

    @Name("A Google sign-in's outcome")
    MessageRef googleResult(@Arg("result") GoogleResult result);
}
