package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The words of the updates page. */
@Name("Updates page")
public interface UpdatesPage {

    @Name("Could not check again")
    MessageRef checkAgainFailed();

    @Name("Check again")
    MessageRef checkAgain();

    @Name("Restart everything")
    MessageRef restartEverything();

    @Name("Update everything")
    MessageRef updateEverything();

    @Name("Available")
    MessageRef available();

    @Name("A source silent")
    MessageRef sourceSilent();

    @Name("Update status unreadable")
    MessageRef statusUnreadable();

    @Name("Checked")
    MessageRef checked();

    @Name("Next")
    MessageRef next();

    @Name("Not scheduled")
    MessageRef notScheduled();

    @Name("Nothing installed yet")
    MessageRef nothing();

    @Name("Nothing to install")
    MessageRef nothingToInstall();

    @Name("Incomplete")
    MessageRef incomplete();

    @Name("Held updates count")
    MessageRef heldCount(@Arg("count") @Example("2") int count);

    @Name("Held badge")
    MessageRef heldBadge();

    @Name("Held down reason")
    MessageRef heldDown();

    @Name("Sibling lookup failure reason")
    MessageRef siblingFailed();

    @Name("Local build replacement cue")
    MessageRef replacementConfirmBadge();

    @Name("Check warnings badge")
    MessageRef checkWarningsBadge();

    @Name("Check incomplete badge")
    MessageRef checkIncompleteBadge();

    @Name("Check warnings notice")
    MessageRef checkWarningsNotice();

    @Name("Check incomplete notice")
    MessageRef checkIncompleteNotice();

    @Name("Last successful check")
    MessageRef lastSuccessfulCheck();

    @Name("Not installed label")
    MessageRef notInstalled();

    @Name("Container image row label")
    MessageRef containerImage();

    @Name("Image update available")
    MessageRef imageUpdateAvailable();

    @Name("Image could not be checked")
    MessageRef imageCouldNotCheck();

    @Name("No eligible updates")
    MessageRef noEligibleUpdates();

    @Name("Preview unavailable")
    MessageRef previewUnavailable();

    @Name("Service")
    MessageRef service();

    @Name("Plugin")
    MessageRef plugin();

    @Name("Change")
    MessageRef change();

    @Name("State")
    MessageRef state();

    @Name("The resource pack")
    MessageRef resourcePack();

    @Name("No run yet")
    MessageRef noRun();

    @Name("Run")
    MessageRef run();

    @Name("When")
    MessageRef when();

    @Name("Kind")
    MessageRef kind();

    @Name("Status")
    MessageRef status();

    @Name("Result")
    MessageRef result();

    @Name("Initiated by")
    MessageRef initiatedBy();

    @Name("More actions")
    MessageRef moreActions();
}
