package eu.nordtal.season.database.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tests immutable PATCH revision pinning, unresolved-write acknowledgements, readbacks and deleted targets. */
class AnnouncementEditsIntegrationTest {

    private static final Actor ADMIN_1 = Actor.person(DiscordId.of("400000000000000001"));
    private static final Actor ADMIN_2 = Actor.person(DiscordId.of("400000000000000002"));
    private static final Schedule WITHIN = Schedule.within(Duration.ofMinutes(5));
    private static final Document DOC_A = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision A"}}]}]}""");
    private static final Document DOC_B = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision B"}}]}]}""");
    private static final Document DOC_C = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Revision C"}}]}]}""");

    private static AnnouncementBook.DeliveryDraft draftOf(final String source, final String text) {
        return new AnnouncementBook.DeliveryDraft(
                source, Map.of("en", "{\"components\":[{\"type\":10,\"content\":\"" + text + "\"}]}"));
    }

    private static long createAndPostEnglish(final TestDatabase database, final String messageId) {
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = steward.create(DOC_A, Map.of("en", "222"));
        final var _ = steward.send(id, ADMIN_1, WITHIN, null, false, _ -> draftOf("rev-a", "Revision A"))
                .orElseThrow();
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        final long postId = ((BotRequest.PostAnnouncementLanguage) claimed.payload()).post();
        final long attempt = botPosts.claimAttempt(postId, claimed.id(), UUID.randomUUID(), "100")
                .orElseThrow();
        assertTrue(botPosts.completePosted(postId, attempt, messageId));
        botInbox.settle(claimed.id(), Outcome.done(null));
        return id;
    }

    @Test
    void immutableEditRevisionIsPinnedOnBotEditAnnouncementAndSurvivesLaterDraftSave() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementBook botBook = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");

        final AnnouncementEdit.SubmitResult queued = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(
                        DOC_B,
                        Map.of("en", "222"),
                        "key-b",
                        List.of(new AnnouncementEdit.ExpectedTarget("en", "222", "9001")),
                        Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, queued.status());
        assertNotNull(queued.revision());
        final long reqId = queued.requests().get("en");

        // Saving draft C after approving B must not alter B's pinned revision or bot_edit_announcement.revision.
        assertTrue(
                steward.change(id, DOC_C, Map.of("en", "222"), queued.changed()).isPresent());
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        assertEquals(reqId, claimed.id());
        final var payload = (BotRequest.EditAnnouncement) claimed.payload();
        assertEquals(queued.revision(), payload.revision());
        final String frozenPayload = botBook.deliveryRevision(payload.revision())
                .orElseThrow()
                .targets()
                .getFirst()
                .payload();
        assertTrue(frozenPayload.contains("Revision B"), frozenPayload);
        assertFalse(frozenPayload.contains("Revision C"), frozenPayload);
        assertEquals(DOC_C, steward.find(id).orElseThrow().document());
    }

    @Test
    void unresolvedEarlierEditRequiresExplicitAcknowledgementAndSupersedesPendingEdit() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");

        final var editA = submit(steward, id, DOC_B, "key-a", Map.of(), "rev-a2", "Revision A2");
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, editA.status());
        final AnnouncementEdit.Edit rowA = steward.edits(id).getFirst();
        assertEquals(AnnouncementEdit.State.PENDING, rowA.state());

        final var refused = submit(steward, id, DOC_C, "key-b", Map.of(), "rev-b", "Revision B");
        assertEquals(AnnouncementEdit.SubmitResult.Status.ACKNOWLEDGEMENT_REQUIRED, refused.status());
        assertEquals(1, refused.unresolvedEdits().size());
        assertEquals(rowA.id(), refused.unresolvedEdits().getFirst().id());

        final var wrongState = submit(
                steward,
                id,
                DOC_C,
                "key-b",
                Map.of("en", new AnnouncementEdit.Acknowledgement(rowA.id(), AnnouncementEdit.State.IN_FLIGHT)),
                "rev-b",
                "Revision B");
        assertEquals(AnnouncementEdit.SubmitResult.Status.ACKNOWLEDGEMENT_REQUIRED, wrongState.status());

        final var editB = submit(
                steward,
                id,
                DOC_C,
                "key-b",
                Map.of("en", new AnnouncementEdit.Acknowledgement(rowA.id(), AnnouncementEdit.State.PENDING)),
                "rev-b",
                "Revision B");
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, editB.status());
        final List<AnnouncementEdit.Edit> all = steward.edits(id);
        assertEquals(2, all.size());
        assertEquals(AnnouncementEdit.State.SUPERSEDED, all.get(0).state());
        assertEquals(
                InboxStatus.CANCELLED,
                botInbox.find(editA.requests().get("en")).orElseThrow().status());
        assertEquals(AnnouncementEdit.State.PENDING, all.get(1).state());
        assertEquals(rowA.id(), all.get(1).acknowledgedEdit());
    }

    private static AnnouncementEdit.SubmitResult submit(
            final AnnouncementBook steward,
            final long id,
            final Document doc,
            final String key,
            final Map<String, AnnouncementEdit.Acknowledgement> acks,
            final String source,
            final String text) {
        return steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(doc, Map.of("en", "222"), key, null, acks),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf(source, text));
    }

    @Test
    void inboxClaimRaceDuringSupersedeRollsBackAndReturnsRefreshedState() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");

        final AnnouncementEdit.SubmitResult editA = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "key-a", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-a2", "Revision A2"));
        final AnnouncementEdit.Edit rowA = steward.edits(id).getFirst();

        // Bot claims A from inbox before Steward tries to supersede A (simulating claim race).
        final Request<BotRequest> claimed = botInbox.claim().orElseThrow();
        assertEquals(editA.requests().get("en"), claimed.id());

        final AnnouncementEdit.SubmitResult raced = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(
                        DOC_C,
                        Map.of("en", "222"),
                        "key-b",
                        null,
                        Map.of("en", new AnnouncementEdit.Acknowledgement(rowA.id(), AnnouncementEdit.State.PENDING))),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.ACKNOWLEDGEMENT_REQUIRED, raced.status());
        assertEquals(1, steward.edits(id).size(), "rolled-back supersede must not create edit B");
        assertEquals(
                AnnouncementEdit.State.PENDING, steward.edits(id).getFirst().state());
    }

    @Test
    void transportRetryWithSameApprovalKeyResumesWithoutDuplicatingAndRejectsOtherActor() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = createAndPostEnglish(database, "9001");
        final Instant before = steward.find(id).orElseThrow().changed();

        final AnnouncementEdit.SubmitResult first = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "retry-key", null, Map.of()),
                ADMIN_1,
                WITHIN,
                before,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, first.status());

        // Transport retry with the old If-Match revision resumes the exact existing operation.
        final AnnouncementEdit.SubmitResult resumed = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "retry-key", null, Map.of()),
                ADMIN_1,
                WITHIN,
                before,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.RESUMED, resumed.status());
        assertEquals(first.requests(), resumed.requests());
        assertEquals(first.revision(), resumed.revision());
        assertEquals(1, steward.edits(id).size());

        // A different actor reusing the same approvalKey is rejected.
        final AnnouncementEdit.SubmitResult conflict = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "retry-key", null, Map.of()),
                ADMIN_2,
                WITHIN,
                before,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.APPROVAL_KEY_CONFLICT, conflict.status());
    }

    @Test
    void overlappingInFlightEditsKeepBothReceiptsPreserveLatestApprovalAndTrackObservedRevision() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");
        final UUID holder = UUID.randomUUID();

        // Approve A and move A IN_FLIGHT.
        final AnnouncementEdit.SubmitResult submitA = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_A, Map.of("en", "222"), "k-a", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-a2", "Revision A2"));
        final long reqA = botInbox.claim().orElseThrow().id();
        final long editAId = botEdits.claimEdit(reqA, "en", holder).orElseThrow();

        // Acknowledge IN_FLIGHT A and approve B concurrently.
        final AnnouncementEdit.SubmitResult submitB = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(
                        DOC_B,
                        Map.of("en", "222"),
                        "k-b",
                        null,
                        Map.of("en", new AnnouncementEdit.Acknowledgement(editAId, AnnouncementEdit.State.IN_FLIGHT))),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, submitB.status());
        final long reqB = botInbox.claim().orElseThrow().id();
        final long editBId = botEdits.claimEdit(reqB, "en", holder).orElseThrow();

        // Save C in the editor while both A and B are in flight.
        assertTrue(steward.change(id, DOC_C, Map.of("en", "222"), submitB.changed())
                .isPresent());

        // B completes first at t2; late A completes afterward at t3 overwriting Discord with A.
        final Instant t1 = afterPost(steward, id, 10);
        final Instant t2 = t1.plusSeconds(60);
        final Instant t3 = t1.plusSeconds(120);
        assertTrue(botEdits.completeApplied(editBId, t2, t1, t2, submitB.revision()));
        assertTrue(botEdits.completeApplied(editAId, t3, t1.plusSeconds(1), t3, submitA.revision()));

        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        final AnnouncementBook.Target target = after.targets().getFirst();
        assertEquals(DOC_C, after.document(), "editable draft C stays intact");
        assertEquals(submitB.revision(), target.approvedEditRevision(), "latest approved edit stays B");
        assertEquals(submitA.revision(), target.observedRevision(), "observed Discord state reflects late A");
        assertNotEquals(target.observedRevision(), target.approvedEditRevision());
        assertEquals(2, steward.edits(id).size(), "both independent edit receipts are kept");
        assertTrue(
                steward.edits(id).stream().allMatch(edit -> edit.state() == AnnouncementEdit.State.APPLIED),
                steward.edits(id).toString());
    }

    @Test
    void outOfOrderReadbacksIgnoreProvablyOlderTimestampAndMarkUncertainOnOpposingConflictingOrder() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = createAndPostEnglish(database, "9001");

        final AnnouncementEdit.SubmitResult submitB = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "k-b", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        final long revA = steward.find(id).orElseThrow().targets().getFirst().observedRevision();
        final long revB = submitB.revision();

        final Instant t10 = afterPost(steward, id, 20);
        final Instant t20 = t10.plusSeconds(10);
        final Instant t30 = t10.plusSeconds(20);
        final Instant t40 = t10.plusSeconds(30);

        // Fresh readback sees B at discordEditedAt = t30.
        botEdits.recordReadbackPresent(id, "en", t20, t30, revB, t30, t10, t40);
        assertEquals(revB, steward.find(id).orElseThrow().targets().getFirst().observedRevision());

        // Provably older readback (discordEditedAt = t10 < t30) is ignored.
        botEdits.recordReadbackPresent(id, "en", t30, t40, revA, t10, t10, t40);
        assertEquals(revB, steward.find(id).orElseThrow().targets().getFirst().observedRevision());

        // Conflicting opposing-order readback without newer discordEditedAt marks UNCERTAIN.
        botEdits.recordReadbackPresent(id, "en", t10, t40, revA, t30, t10, t40);
        final AnnouncementBook.Target uncertain =
                steward.find(id).orElseThrow().targets().getFirst();
        assertEquals(AnnouncementEdit.ObservedState.UNCERTAIN, uncertain.observedState());
        assertNull(uncertain.observedRevision());
        assertEquals(t40, uncertain.observedAt());

        // Earlier-started readback with provably newer discordEditedAt updates revision without regressing timestamps.
        final Instant t50 = t40.plusSeconds(10);
        botEdits.recordReadbackPresent(id, "en", t10, t20, revB, t50, t10, t50);
        final AnnouncementBook.Target afterNewer =
                steward.find(id).orElseThrow().targets().getFirst();
        assertEquals(AnnouncementEdit.ObservedState.PRESENT, afterNewer.observedState());
        assertEquals(revB, afterNewer.observedRevision());
        assertEquals(t40, afterNewer.observedAt(), "observed_at must not regress");
        final Instant storedStarted = org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .withHandle(h -> h.createQuery(
                                "SELECT observed_started_at FROM announcement_channel WHERE announcement = :id AND language = 'en'")
                        .bind("id", id)
                        .mapTo(java.sql.Timestamp.class)
                        .one()
                        .toInstant());
        assertEquals(t20, storedStarted, "observed_started_at must not regress");
    }

    @Test
    void deletedOriginalTargetPreservesDeliveredHistoryBlocksEditsAndKeepsSaveAndDuplicate() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");

        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "k-del", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        final long reqId = botInbox.claim().orElseThrow().id();
        final long editId = botEdits.claimEdit(reqId, "en", UUID.randomUUID()).orElseThrow();
        final Instant now = afterPost(steward, id, 60);
        assertTrue(botEdits.completeDeletedTarget(editId, now, now));

        final AnnouncementBook.Announcement after = steward.find(id).orElseThrow();
        assertNotNull(after.sent(), "historical sent status stays preserved");
        final AnnouncementBook.Target target = after.targets().getFirst();
        assertEquals(AnnouncementBook.Delivery.POSTED, target.delivery());
        assertEquals("9001", target.discordMessageId());
        assertEquals(AnnouncementEdit.ObservedState.DELETED, target.observedState());
        assertEquals(BotRequest.DeliveryError.MESSAGE_NOT_FOUND, target.lastError());
        assertEquals(
                AnnouncementEdit.State.DELETED_TARGET,
                steward.edits(id).getFirst().state());

        // Subsequent edit is refused with ALL_TARGETS_DELETED under the announcement row lock.
        final AnnouncementEdit.SubmitResult blocked = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_C, Map.of("en", "222"), "k-after", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-c", "Revision C"));
        assertEquals(AnnouncementEdit.SubmitResult.Status.ALL_TARGETS_DELETED, blocked.status());

        // Save and Duplicate still work cleanly.
        assertTrue(
                steward.change(id, DOC_C, Map.of("en", "222"), after.changed()).isPresent());
        final long duplicateId = steward.duplicate(id).orElseThrow();
        assertEquals(DOC_C, steward.find(duplicateId).orElseThrow().document());

        // Monotonic DELETED cannot be overwritten by a late PRESENT readback.
        botEdits.recordReadbackPresent(
                id, "en", now.plusSeconds(5), now.plusSeconds(10), null, null, now, now.plusSeconds(60));
        assertEquals(
                AnnouncementEdit.ObservedState.DELETED,
                steward.find(id).orElseThrow().targets().getFirst().observedState());
    }

    @Test
    void startupTakeOverMovesDeadHolderInFlightToUnsettledCancelsLegacyEditsAndRecoversStaleInFlight() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> stewardInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.STEWARD), BotRequest.TABLE);
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");

        // Legacy revision-less PENDING edit.
        final long legacyReq = stewardInbox
                .submit(
                        new BotRequest.EditAnnouncement(
                                id, null, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9001"))),
                        ADMIN_1,
                        WITHIN)
                .id();

        // Modern edit claimed by dead holder.
        steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "k-dead", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> draftOf("rev-b", "Revision B"));
        // Claim the second request (first claim gets legacyReq, cancel/skip it first by claiming both).
        final Request<BotRequest> firstClaimed = botInbox.claim().orElseThrow();
        final Request<BotRequest> secondClaimed = botInbox.claim().orElseThrow();
        final long modernReq = firstClaimed.id() == legacyReq ? secondClaimed.id() : firstClaimed.id();
        // Put legacyReq back to PENDING so takeOverHolder cancels it.
        org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .useHandle(h ->
                        h.execute("UPDATE bot_inbox SET status = 'PENDING', started = NULL WHERE id = " + legacyReq));
        final UUID deadHolder = UUID.randomUUID();
        final long editId = botEdits.claimEdit(modernReq, "en", deadHolder).orElseThrow();

        final AnnouncementEdit.TakeOver taken = botEdits.takeOverHolder(UUID.randomUUID());
        assertEquals(1, taken.unsettledEdits());
        assertEquals(1, taken.legacyCancelled());
        assertEquals(
                InboxStatus.CANCELLED, botInbox.find(legacyReq).orElseThrow().status());
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_INTERRUPTED,
                steward.edits(id).getFirst().error());
        assertEquals(editId, steward.edits(id).getFirst().id());

        // Stale IN_FLIGHT recovery moves edit to UNSETTLED and settles its RUNNING inbox request DONE.
        org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .useHandle(h -> h.execute(
                        "UPDATE announcement_edit SET state = 'IN_FLIGHT', claimed = now() - interval '10 minutes' WHERE id = "
                                + editId));
        assertEquals(1, botEdits.recoverStaleInFlight(Instant.now().minus(Duration.ofMinutes(2))));
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        assertEquals(InboxStatus.DONE, botInbox.find(modernReq).orElseThrow().status());
    }

    @Test
    void unsettledEditAdvancesNextCheckBeforeQuietCutoffAndStopsPollingAfterCutoff() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Inbox<BotRequest> botInbox =
                Inbox.over(database.dataSourceAs(DatabaseRole.DISCORD_BOT), BotRequest.TABLE);
        final long id = createAndPostEnglish(database, "9001");
        final long revA = steward.find(id).orElseThrow().targets().getFirst().observedRevision();
        final AnnouncementEdit.SubmitResult submitB =
                submit(steward, id, DOC_B, "k-null-check", Map.of(), "rev-b", "Revision B");
        final long editId = botEdits.claimEdit(botInbox.claim().orElseThrow().id(), "en", UUID.randomUUID())
                .orElseThrow();
        final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        assertTrue(botEdits.completeAmbiguous(editId, BotRequest.DeliveryError.TIMED_OUT, now));

        // Before quietCutoff: unmatched readback advances next_check into the future so dueForReadback() is empty.
        final Instant futureCheck = now.plusSeconds(120);
        final Instant cutoff = now.minusSeconds(600);
        botEdits.recordReadbackPresent(
                id, "en", now.plusSeconds(1), now.plusSeconds(2), revA, null, cutoff, futureCheck);
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        assertEquals(futureCheck, steward.edits(id).getFirst().nextCheck());
        assertTrue(botEdits.dueForReadback().isEmpty(), "future next_check must stop immediate polling");

        // Unedited (discordEditedAt == null) or older discordEditedAt never settles UNSETTLED edit as APPLIED.
        final long revB = submitB.revision();
        botEdits.recordReadbackPresent(
                id, "en", now.plusSeconds(3), now.plusSeconds(4), revB, null, cutoff, futureCheck);
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());
        botEdits.recordReadbackPresent(
                id, "en", now.plusSeconds(5), now.plusSeconds(6), revB, now.minusSeconds(60), cutoff, futureCheck);
        assertEquals(
                AnnouncementEdit.State.UNSETTLED, steward.edits(id).getFirst().state());

        // At/after quietCutoff: next_check clears to NULL and dueForReadback() stays empty.
        botEdits.recordReadbackPresent(
                id, "en", now.plusSeconds(7), now.plusSeconds(8), revA, null, now.plusSeconds(60), futureCheck);
        assertNull(steward.edits(id).getFirst().nextCheck());
        assertTrue(botEdits.dueForReadback().isEmpty(), "next_check = NULL must stop polling");
    }

    @Test
    void commitEditFallbackRevisionPinsAnnouncementDeliveryRevision() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final long id = createAndPostEnglish(database, "9001");

        final AnnouncementEdit.SubmitResult queued = steward.submitEdit(
                id,
                new AnnouncementEdit.SubmitRequest(DOC_B, Map.of("en", "222"), "k-fallback", null, Map.of()),
                ADMIN_1,
                WITHIN,
                null,
                _ -> null);
        assertEquals(AnnouncementEdit.SubmitResult.Status.QUEUED, queued.status());
        assertNotNull(queued.revision());
        assertEquals(queued.revision(), steward.find(id).orElseThrow().deliveryRevision());
    }

    @Test
    void adoptPostedReplacementClearsStaleDeletedObservation() {
        final TestDatabase database = TestDatabase.fresh();
        final AnnouncementBook steward = AnnouncementBook.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementPosts botPosts = AnnouncementPosts.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final AnnouncementEdits botEdits = AnnouncementEdits.using(database.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final long id = createAndPostEnglish(database, "9001");
        final Instant now = Instant.now();
        botEdits.recordReadbackPresent(
                id,
                "en",
                now,
                now,
                steward.find(id).orElseThrow().deliveryRevision(),
                now,
                now.minusSeconds(600),
                now.plusSeconds(60));
        botEdits.recordReadbackDeleted(id, "en", now.plusSeconds(1), now.plusSeconds(1));
        assertEquals(
                AnnouncementEdit.ObservedState.DELETED,
                steward.find(id).orElseThrow().targets().getFirst().observedState());

        final long newRev = org.jdbi.v3.core.Jdbi.create(database.dataSource()).withHandle(h -> {
            final long rev = h.createQuery(
                            "INSERT INTO announcement_delivery_revision (announcement, source) VALUES (:id, 'rep') RETURNING id")
                    .bind("id", id)
                    .mapTo(Long.class)
                    .one();
            h.createUpdate(
                            "INSERT INTO announcement_delivery_target (revision, language, channel, payload) VALUES (:rev, 'en', '222', CAST(:payload AS jsonb))")
                    .bind("rev", rev)
                    .bind("payload", "{\"components\":[{\"type\":10,\"content\":\"Replaced\"}]}")
                    .execute();
            return rev;
        });
        final long replacementPostId = org.jdbi.v3.core.Jdbi.create(database.dataSource())
                .withHandle(h -> h.createQuery("""
                                INSERT INTO announcement_post (announcement, language, channel, revision, state)
                                VALUES (:id, 'en', '222', :rev, 'UNSETTLED') RETURNING id""")
                        .bind("id", id)
                        .bind("rev", newRev)
                        .mapTo(Long.class)
                        .one());
        assertTrue(botPosts.reconcilePosted(replacementPostId, "9002", true, "9001"));
        final AnnouncementBook.Target target =
                steward.find(id).orElseThrow().targets().getFirst();
        assertEquals("9002", target.discordMessageId());
        assertEquals(AnnouncementEdit.ObservedState.PRESENT, target.observedState());
        assertEquals(newRev, target.observedRevision());
        assertNull(target.observedDiscordEditedAt());
    }

    private static Instant afterPost(final AnnouncementBook steward, final long id, final long seconds) {
        return steward.find(id)
                .orElseThrow()
                .targets()
                .getFirst()
                .observedAt()
                .plusSeconds(seconds)
                .truncatedTo(ChronoUnit.SECONDS);
    }
}
