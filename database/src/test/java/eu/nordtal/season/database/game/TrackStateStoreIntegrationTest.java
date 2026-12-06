package eu.nordtal.season.database.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.DatabaseJson;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.Journal;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.setting.SettingStore;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

/** Verifies V177 track state storage, guarded inbox payloads, refusal codes and locked coupled setting commits. */
class TrackStateStoreIntegrationTest {

    @Test
    void appliedSnapshotRefusalAndBootableOverridesRoundTripAtomically() {
        final TestDatabase database = TestDatabase.fresh();
        final Jdbi jdbi = Jdbis.over(database.dataSource());
        final TrackStateStore store = new TrackStateStore(database.dataSource());
        assertEquals(TrackStateStore.TrackState.EMPTY, store.readSnapshot().state());

        final List<TrackStateStore.AppliedMilestone> milestones = sampleMilestones();

        jdbi.useTransaction(handle -> {
            TrackLock.acquire(handle);
            TrackStateStore.recordApplied(
                    handle,
                    0L,
                    "rev-track-1",
                    "rev-border-1",
                    milestones,
                    Map.of("milestones", "[{\"key\":\"first-border\"}]"),
                    Map.of("regions", "[{\"key\":\"ring-1\"}]"));
            TrackStateStore.setReconcilePending(handle, true, "first-border");
        });

        final TrackStateStore.AppliedSnapshot applied = store.readSnapshot();
        assertEquals("rev-track-1", applied.state().appliedRevision());
        assertEquals("rev-border-1", applied.state().appliedBorderRevision());
        assertTrue(applied.state().reconcilePending());
        assertEquals("first-border", applied.state().reconcileMilestoneKey());
        assertEquals(1, applied.milestones().size());
        assertEquals(List.of("ring-1"), applied.milestones().getFirst().borderRegions());
        assertEquals(
                "Collect Iron",
                applied.milestones().getFirst().objectives().getFirst().nameEn());

        final Map<String, String> bootMilestones = jdbi.withHandle(
                handle -> TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_MILESTONES));
        assertTrue(bootMilestones.get("milestones").contains("first-border"));

        jdbi.useTransaction(handle -> {
            TrackLock.acquire(handle);
            TrackStateStore.recordRefused(handle, "rev-track-2", "rev-border-2", "unknown region");
            final long generation = TrackStateStore.bumpResetGeneration(handle);
            assertEquals(1L, generation);
            TrackStateStore.setReconcilePending(handle, false, null);
        });

        final TrackStateStore.AppliedSnapshot afterRefusal = store.readSnapshot();
        assertEquals("rev-track-1", afterRefusal.state().appliedRevision());
        assertEquals("rev-track-2", afterRefusal.state().refusedRevision());
        assertEquals("unknown region", afterRefusal.state().refusedReason());
        assertEquals(1L, afterRefusal.state().resetGeneration());
        assertFalse(afterRefusal.state().reconcilePending());
        assertNull(afterRefusal.state().reconcileMilestoneKey());
    }

    @Test
    void guardedObjectiveRequestsCheckSettingsOutcomeAndDualKeyJournalRoundTrip() {
        final TestDatabase database = TestDatabase.fresh();
        final Inbox<SmpRequest> inbox = Inbox.over(database.dataSource(), SmpRequest.TABLE);
        final Actor actor = Actor.HOST;

        final Request<SmpRequest> bound =
                inbox.submit(new SmpRequest.CompleteObjective("iron", "milestone-a", 3L), actor);
        final Request<SmpRequest> claimed = inbox.claim().orElseThrow();
        final SmpRequest.CompleteObjective payload = (SmpRequest.CompleteObjective) claimed.payload();
        assertEquals("iron", payload.key());
        assertEquals("milestone-a", payload.milestoneKey());
        assertEquals(3L, payload.resetGeneration());
        inbox.settle(bound.id(), Outcome.refused(ServerRefusal.OBJECTIVE_PARENT_NOT_ACTIVE.with()));
        final Request<SmpRequest> refused = inbox.find(bound.id()).orElseThrow();
        assertEquals(
                ServerRefusal.OBJECTIVE_PARENT_NOT_ACTIVE,
                refused.refusal().orElseThrow().reason());

        final Request<SmpRequest> trial = inbox.submit(
                new SmpRequest.CheckSettings(
                        new SettingsChange("milestones", Map.of(), List.of()),
                        List.of(new SettingsChange("custom-border", Map.of(), List.of()))),
                actor);
        final Request<SmpRequest> claimedTrial = inbox.claim().orElseThrow();
        final SmpRequest.CheckSettings trialPayload = (SmpRequest.CheckSettings) claimedTrial.payload();
        assertEquals(1, trialPayload.paired().size());
        inbox.settle(trial.id(), Outcome.done(new SmpRequest.CheckSettings.Answer("reg-hash-42")));
        final Request<SmpRequest> doneTrial = inbox.find(trial.id()).orElseThrow();
        final SmpRequest.CheckSettings.Answer answer =
                DatabaseJson.decode(doneTrial.outcome(), SmpRequest.CheckSettings.Answer.class);
        assertEquals("reg-hash-42", answer.registryIdentity());

        final UUID entryId = Jdbis.over(database.dataSource())
                .inTransaction(handle -> Journal.write(
                        handle,
                        AuditLine.of(
                                JournalAction.COMPLETE_OBJECTIVE,
                                actor,
                                new JournalDetail.ObjectiveCompleted("milestone-a", "iron"))));
        final AuditDirectory audit = AuditDirectory.using(database.dataSource());
        final var entry = audit.entry(entryId).orElseThrow();
        assertEquals("milestone-a", entry.line().args().get("milestone"));
        assertEquals("iron", entry.line().args().get("objective"));
    }

    @Test
    void changeAllIfCommitsAtomicallyOnlyWhenLockedVerificationPasses() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore store = SettingStore.using(database.dataSource());
        final Actor actor = Actor.HOST;

        final Optional<String> rejected = store.changeAllIf(
                List.of(new SettingStore.BatchChange("smp", "milestones", Map.of("milestones", "[]"), rows -> true)),
                List.of("smp/custom-border"),
                actor,
                tx -> {
                    TrackLock.acquire(tx.handle());
                    return Optional.of("conflict");
                });
        assertEquals(Optional.of("conflict"), rejected);
        assertTrue(store.overrides(List.of("smp")).isEmpty());

        final Optional<String> committed = store.changeAllIf(
                List.of(new SettingStore.BatchChange("smp", "milestones", Map.of("milestones", "[]"), rows -> true)),
                List.of("smp/custom-border"),
                actor,
                tx -> {
                    TrackLock.acquire(tx.handle());
                    return Optional.empty();
                });
        assertTrue(committed.isEmpty());
        assertEquals(1, store.overrides(List.of("smp")).size());
    }

    private static List<TrackStateStore.AppliedMilestone> sampleMilestones() {
        return List.of(new TrackStateStore.AppliedMilestone(
                0,
                "first-border",
                "First Border",
                "Erste Grenze",
                "BORDER",
                false,
                List.of("ring-1"),
                List.of(new TrackStateStore.AppliedObjective(
                        0, "iron", "Collect Iron", "Eisen sammeln", "HAND_IN", 64L, 100, 2))));
    }
}
