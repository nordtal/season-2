package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The words of the announcements tab: the drafts and the sent ones beside the one open. */
@Name("Announcements")
public interface AnnouncementsPage {

    @Name("Tab")
    MessageRef tab();

    @Name("Compose")
    MessageRef compose();

    @Name("Drafts")
    MessageRef drafts();

    @Name("No drafts")
    MessageRef noDrafts();

    @Name("Sent")
    MessageRef sent();

    @Name("Search")
    MessageRef search();

    @Name("No match")
    MessageRef noMatch();

    @Name("Empty")
    MessageRef empty();

    @Name("None open")
    MessageRef noneOpen();

    @Name("Draft")
    MessageRef draft();

    @Name("Untitled")
    MessageRef untitled();

    @Name("Changed")
    MessageRef changed(@Arg("time") @Example("5 minutes ago") String time);

    @Name("Sent at")
    MessageRef sentAt(@Arg("time") @Example("Nov 1, 18:00") String time);

    @Name("Channel")
    MessageRef channel(@Arg("language") @Example("Deutsch") String language);

    @Name("Not everywhere")
    MessageRef notEverywhere(@Arg("count") @Example("1") int count);

    @Name("Retry")
    MessageRef retry(@Arg("languages") @Example("Deutsch") String languages);

    @Name("Delete")
    MessageRef delete();

    @Name("Deleted")
    MessageRef deleted();

    @Name("Saved")
    MessageRef saved();

    @Name("Send")
    MessageRef send();

    @Name("Send short")
    MessageRef sendShort();

    @Name("Ask")
    MessageRef ask();

    @Name("Where")
    MessageRef where(@Arg("channels") @Example("#news, #updates") String channels);

    @Name("No channel")
    MessageRef noChannel();

    @Name("Posted")
    MessageRef posted(@Arg("language") @Example("Deutsch") String language);

    @Name("Not posted")
    MessageRef notPosted(@Arg("language") @Example("Deutsch") String language);

    @Name("Posting")
    MessageRef posting(@Arg("language") @Example("Deutsch") String language);

    @Name("Compose unavailable")
    MessageRef composeUnavailable();

    @Name("Duplicate")
    MessageRef duplicate();

    @Name("Duplicated")
    MessageRef duplicated();

    @Name("Schedule")
    MessageRef schedule();

    @Name("Reschedule")
    MessageRef reschedule();

    @Name("Scheduled at")
    MessageRef scheduledAt(@Arg("time") @Example("Nov 1, 18:00") String time);

    @Name("Schedule title")
    MessageRef scheduleTitle();

    @Name("Schedule set")
    MessageRef scheduleSet();

    @Name("Schedule cleared")
    MessageRef scheduleCleared();

    @Name("Unschedule")
    MessageRef unschedule();

    @Name("Scheduled channels note")
    MessageRef scheduledChannels();

    @Name("Saved draft differs from the posted message")
    MessageRef postedSourceChanged();

    @Name("Frozen delivery")
    MessageRef deliveryFrozen();

    @Name("Saved draft differs from the approval")
    MessageRef deliverySourceChanged();

    @Name("Preview source switch")
    MessageRef previewSource();

    @Name("Approved preview option")
    MessageRef previewApproved();

    @Name("Posted preview option")
    MessageRef previewPosted();

    @Name("Approved test sent")
    MessageRef testSentApproved(@Arg("approval") @Example("4") long approval);

    @Name("Saved draft test sent")
    MessageRef testSentSaved(@Arg("time") @Example("Nov 1, 18:00") String time);

    @Name("Unsaved draft test sent")
    MessageRef testSentUnsaved();

    @Name("Draft edited while test ran")
    MessageRef testEditedSince(@Arg("language") @Example("English") String language);

    @Name("Edit sent")
    MessageRef editSent();

    @Name("Update Discord")
    MessageRef updateDiscord();

    @Name("Edited at")
    MessageRef editedAt(@Arg("time") @Example("Nov 1, 18:10") String time);

    @Name("Templates")
    MessageRef templates();

    @Name("Save template")
    MessageRef saveTemplate();

    @Name("Template name")
    MessageRef templateName();

    @Name("Template saved")
    MessageRef templateSaved();

    @Name("Template deleted")
    MessageRef templateDeleted();

    @Name("Use template")
    MessageRef useTemplate();

    @Name("No templates")
    MessageRef noTemplates();

    @Name("Delete template")
    MessageRef deleteTemplate();

    @Name("Delete template ask")
    MessageRef deleteTemplateAsk(@Arg("name") @Example("Maintenance") String name);

    @Name("Edit unavailable")
    MessageRef editUnavailable();

    @Name("Delivery error")
    MessageRef deliveryError(@Arg("error") eu.nordtal.season.database.inbox.BotRequest.DeliveryError error);

    @Name("Base template")
    MessageRef baseTemplate();

    @Name("Template")
    MessageRef template();

    @Name("Open in Discord")
    MessageRef openInDiscord();

    @Name("Open one language message in Discord")
    MessageRef openInDiscordLanguage(@Arg("language") @Example("English") String language);

    @Name("Target channels")
    MessageRef channels();

    @Name("Edit conflict")
    MessageRef conflict();

    @Name("Edit conflict note")
    MessageRef conflictNote();

    @Name("Saved version of a conflict")
    MessageRef conflictSaved(@Arg("title") @Example("Season starts") String title);

    @Name("Own version of a conflict")
    MessageRef conflictMine(@Arg("title") @Example("Season starts soon") String title);

    @Name("Languages that differ in a conflict")
    MessageRef conflictLanguages(@Arg("languages") @Example("English, Deutsch") String languages);

    @Name("Reload the saved version")
    MessageRef conflictReload();

    @Name("Keep own version")
    MessageRef conflictKeep();

    @Name("Live edit waiting")
    MessageRef editing(@Arg("languages") @Example("Deutsch") String languages);

    @Name("Ask before a live edit")
    MessageRef updateAsk();

    @Name("Base template note")
    MessageRef baseTemplateNote();

    @Name("Sending status")
    MessageRef sending();

    @Name("Sending paused status")
    MessageRef sendingPaused();

    @Name("Waiting for the Discord bot")
    MessageRef waitingBot();

    @Name("Waiting for Discord to confirm")
    MessageRef waitingDiscord();

    @Name("Cancel sending")
    MessageRef cancelSending();

    @Name("Ask before cancelling sending")
    MessageRef cancelSendingAsk();

    @Name("Keep waiting")
    MessageRef keepWaiting();

    @Name("Sending cancelled")
    MessageRef sendingCancelled();

    @Name("Blocker reason for paused send")
    MessageRef blocker(
            @Arg("error") @Example("missing-permissions")
                    eu.nordtal.season.database.inbox.BotRequest.DeliveryError error,
            @Arg("channel") @Example("#news") String channel);

    @Name("Ask before removing draft")
    MessageRef removeAsk();

    @Name("Removal consequence per language")
    MessageRef removeConsequence(
            @Arg("consequence") eu.nordtal.season.database.announce.AnnouncementPost.Consequence consequence,
            @Arg("language") @Example("Deutsch") String language,
            @Arg("channel") @Example("#news") String channel);

    @Name("Removal cancels schedule")
    MessageRef removeScheduled(@Arg("time") @Example("Nov 1, 18:00") String time);

    @Name("Removal consequences changed")
    MessageRef removeConsequencesChanged();

    @Name("Removed badge")
    MessageRef removedBadge();

    @Name("Removed timestamp")
    MessageRef removedAt(@Arg("time") @Example("Nov 1, 18:10") String time);

    @Name("Delivery receipts heading")
    MessageRef receiptsHeading();

    @Name("Open announcement receipt from journal")
    MessageRef openReceipt();

    @Name("Post state label")
    MessageRef postState(@Arg("state") eu.nordtal.season.database.announce.AnnouncementPost.State state);

    @Name("Deleted in Discord badge")
    MessageRef deletedInDiscord();

    @Name("Deleted in Discord caption")
    MessageRef deletedInDiscordNote();

    @Name("Deleted in Discord update blocked")
    MessageRef deletedInDiscordUpdateBlocked();

    @Name("Observed preview option")
    MessageRef previewObserved();

    @Name("Observed timestamp")
    MessageRef observedAt(@Arg("time") @Example("Nov 1, 18:12") String time);

    @Name("Discord edit timestamp")
    MessageRef discordEditedAt(@Arg("time") @Example("Nov 1, 18:11") String time);

    @Name("Observed content uncertain")
    MessageRef observedUncertain();

    @Name("Observed content uncertain timestamp")
    MessageRef observedUncertainAt(@Arg("time") @Example("Nov 1, 18:12") String time);

    @Name("Observed content differs from latest approval")
    MessageRef observedDiffers();

    @Name("Observed content unrecognized")
    MessageRef observedUnknownRevision();

    @Name("Inspect message on Discord")
    MessageRef inspectDiscord();

    @Name("Inspect requested")
    MessageRef inspectRequested();

    @Name("Unresolved earlier update warning")
    MessageRef updateUnresolvedWarning();

    @Name("Unresolved earlier update acknowledgement")
    MessageRef updateUnresolvedAck();

    @Name("Update state changed while confirming")
    MessageRef updateStateChanged();

    @Name("One target of a live edit with message id")
    MessageRef updateTargetId(
            @Arg("language") @Example("Deutsch") String language,
            @Arg("channel") @Example("#news") String channel,
            @Arg("messageId") @Example("9001") String messageId);

    @Name("Edit receipts heading")
    MessageRef editReceiptsHeading();

    @Name("Edit state label")
    MessageRef editState(@Arg("state") eu.nordtal.season.database.announce.AnnouncementEdit.State state);

    @Name("Revision number label")
    MessageRef editRevision(@Arg("revision") @Example("7") long revision);

    @Name("Latest approved revision label")
    MessageRef latestApproved(@Arg("revision") @Example("7") long revision);

    @Name("Observed revision label")
    MessageRef observedRevision(@Arg("revision") @Example("6") long revision);

    @Name("Editor unavailable")
    MessageRef editorUnavailable();

    @Name("Editor unavailable detail")
    MessageRef editorUnavailableDetail();
}
