package eu.nordtal.season.steward.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AnnouncementsTest {

    private static Request<BotRequest> done(final BotRequest payload, final Object answer) {
        final Instant at = Instant.EPOCH;
        return new Request<>(
                1,
                payload instanceof BotRequest.PostAnnouncement ? "POST_ANNOUNCEMENT" : "EDIT_ANNOUNCEMENT",
                payload,
                InboxStatus.DONE,
                Actor.STEWARD,
                at,
                at,
                null,
                at,
                at,
                null,
                answer,
                null);
    }

    private static Request<BotRequest> draft(final BotRequest.PostAnnouncement.Posted... targets) {
        return done(
                new BotRequest.PostAnnouncement(
                        7,
                        List.of(
                                new BotRequest.PostAnnouncement.Target("de", "111"),
                                new BotRequest.PostAnnouncement.Target("en", "222"))),
                new BotRequest.PostAnnouncement.Answer(List.of(targets)));
    }

    private static Request<BotRequest> edited(final BotRequest.EditAnnouncement.Edited... targets) {
        return done(
                new BotRequest.EditAnnouncement(
                        7,
                        List.of(
                                new BotRequest.EditAnnouncement.Target("de", "111", "9001"),
                                new BotRequest.EditAnnouncement.Target("en", "222", "9002"))),
                new BotRequest.EditAnnouncement.Answer(List.of(targets)));
    }

    @Test
    void aLineTheBotDidNotPostOrEditFailedWithItsReasonNamingTheLanguage() {
        final Request<BotRequest> postRow = draft(
                new BotRequest.PostAnnouncement.Posted("en", true, "9002", null),
                new BotRequest.PostAnnouncement.Posted(
                        "de", false, null, BotRequest.DeliveryError.MISSING_PERMISSIONS));
        assertEquals(InboxStatus.FAILED, AnnouncementDeliveryApi.status(postRow, "de", null));
        assertEquals(
                StewardTexts.TEXTS.steward().said().notAnnounced("Deutsch"),
                AnnouncementDeliveryApi.result(postRow, "de", null).orElseThrow());

        final Request<BotRequest> deletedEditRow = edited(
                new BotRequest.EditAnnouncement.Edited("en", true, null),
                new BotRequest.EditAnnouncement.Edited("de", false, BotRequest.DeliveryError.MESSAGE_NOT_FOUND));
        assertEquals(InboxStatus.FAILED, AnnouncementDeliveryApi.status(deletedEditRow, "de", null));
        assertEquals(
                StewardTexts.TEXTS.steward().said().announcementDeleted("Deutsch"),
                AnnouncementDeliveryApi.result(deletedEditRow, "de", null).orElseThrow());

        final Request<BotRequest> refusedEditRow = edited(
                new BotRequest.EditAnnouncement.Edited("en", true, null),
                new BotRequest.EditAnnouncement.Edited("de", false, BotRequest.DeliveryError.MISSING_PERMISSIONS));
        assertEquals(InboxStatus.FAILED, AnnouncementDeliveryApi.status(refusedEditRow, "de", null));
        assertEquals(
                StewardTexts.TEXTS.steward().said().notEdited("Deutsch"),
                AnnouncementDeliveryApi.result(refusedEditRow, "de", null).orElseThrow());
    }

    @Test
    void aPostedOrEditedLineIsDoneWithoutWords() {
        for (final Request<BotRequest> row : List.of(
                draft(new BotRequest.PostAnnouncement.Posted("en", true, "9002", null)),
                edited(new BotRequest.EditAnnouncement.Edited("en", true, null)))) {
            assertEquals(InboxStatus.DONE, AnnouncementDeliveryApi.status(row, "en", null));
            assertTrue(AnnouncementDeliveryApi.result(row, "en", null).isEmpty());
        }
    }
}
