package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the global draft and pending-restart review tab and its shell indicator. */
@Name("Pending review")
public interface PendingPage {

    @Name("Empty pending review")
    MessageRef empty();

    @Name("Unsaved drafts section")
    MessageRef draftsHeading();

    @Name("No unsaved drafts")
    MessageRef noDrafts();

    @Name("Open editor")
    MessageRef openEditor();

    @Name("Discard all drafts")
    MessageRef discardAll();

    @Name("Discard all drafts confirmation title")
    MessageRef discardAllTitle();

    @Name("Discard all drafts confirmation body")
    MessageRef discardAllBody(@Arg("count") @Example("3") int count);

    @Name("Saved value label")
    MessageRef savedColumn();

    @Name("Draft value label")
    MessageRef draftColumn();

    @Name("Services waiting for restart section")
    MessageRef restartsHeading();

    @Name("No pending restarts")
    MessageRef noRestarts();

    @Name("Restart all eligible services")
    MessageRef restartAll(@Arg("count") @Example("2") int count);

    @Name("Waiting since timestamp")
    MessageRef waitingSince(@Arg("when") @Example("5 minutes ago") String when);

    @Name("Steward agent restart note")
    MessageRef skipAgent();

    @Name("Resting game mode restart note")
    MessageRef skipResting();

    @Name("Pending indicator label")
    MessageRef indicatorLabel();

    @Name("Pending indicator drafts count")
    MessageRef indicatorDrafts(@Arg("count") @Example("2") int count);

    @Name("Pending indicator restarts count")
    MessageRef indicatorRestarts(@Arg("count") @Example("1") int count);
}
