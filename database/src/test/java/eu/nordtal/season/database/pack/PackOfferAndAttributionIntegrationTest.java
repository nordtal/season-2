package eu.nordtal.season.database.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.PackSaveReceipt;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.AttemptState;
import eu.nordtal.season.database.pack.PackBuildStore.LaneLease;
import eu.nordtal.season.database.pack.PackBuildStore.OwnerKind;
import eu.nordtal.season.database.pack.PackBuildStore.PublishOutcome;
import eu.nordtal.season.database.pack.PackOfferStore.HandoffResult;
import eu.nordtal.season.database.pack.PackOfferStore.HandoffStatus;
import eu.nordtal.season.database.pack.PackOfferStore.OfferState;
import eu.nordtal.season.database.pack.PublishedPackStore.Kind;
import eu.nordtal.season.database.pack.PublishedPackStore.Publication;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.setting.SettingStore;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

/** Verifies MVCC save attribution, fenced build lane, compare-and-restore, and exact pack offers in PostgreSQL. */
class PackOfferAndAttributionIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-11-13T10:00:00Z");
    private static final String SHA_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String SHA_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String SHA_MAP = "cccccccccccccccccccccccccccccccccccccccc";
    private static final Actor ADMIN = Actor.STEWARD;

    @Test
    void saveAttributionUsesMvccSnapshotsSoOldFailedAttemptCannotSettleLaterSave() {
        final TestDatabase db = TestDatabase.fresh();
        final SettingStore settings = SettingStore.using(db.dataSourceAs(DatabaseRole.STEWARD));
        final PackBuildStore builds = PackBuildStore.using(db.dataSource());
        final Jdbi owner = Jdbi.create(db.dataSource());
        final UUID token = UUID.randomUUID();
        final LaneLease lease = builds.claimLane(token, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), T0)
                .orElseThrow();

        final PackSaveReceipt saveA = savePrizes(settings, "[\"A\"]");
        final PublishOutcome pubA = publishAttempt(builds, owner, token, lease, "[\"A\"]", SHA_A, T0);
        assertTrue(pubA.committed());
        assertEquals(
                AttemptState.PUBLISHED,
                builds.coveringAttempt(saveA.saveXid()).orElseThrow().state());

        final PackSaveReceipt saveB1 = savePrizes(settings, "[\"B\"]");
        assertEquals(SHA_A, saveB1.observedSha1());
        final Attempt attemptB1 = builds.startAttempt(
                        token, lease.fencingEpoch(), snapshot(owner), T0.plusSeconds(5), null)
                .orElseThrow();
        assertTrue(builds.failAttempt(
                attemptB1.id(),
                token,
                lease.fencingEpoch(),
                T0.plusSeconds(5),
                T0.plusSeconds(6),
                "[\"B\"]",
                "{}",
                "{}",
                "img:1",
                "build error"));
        assertEquals(
                AttemptState.FAILED,
                builds.coveringAttempt(saveB1.saveXid()).orElseThrow().state());

        final PackSaveReceipt saveA2 = savePrizes(settings, "[\"A\"]");
        final Attempt attemptA2 = builds.startAttempt(
                        token, lease.fencingEpoch(), snapshot(owner), T0.plusSeconds(10), null)
                .orElseThrow();
        assertTrue(builds.completeAttemptUnchanged(
                attemptA2.id(), token, lease.fencingEpoch(), pubA.publicationId(), SHA_A, T0.plusSeconds(11)));
        assertEquals(
                AttemptState.UNCHANGED,
                builds.coveringAttempt(saveA2.saveXid()).orElseThrow().state());

        final PackSaveReceipt saveB2 = savePrizes(settings, "[\"B\"]");
        assertTrue(builds.coveringAttempt(saveB2.saveXid()).isEmpty());
    }

    @Test
    void fencedOneShotPreemptsResidentAndRefusesStalePublication() {
        final TestDatabase db = TestDatabase.fresh();
        final PackBuildStore builds = PackBuildStore.using(db.dataSource());
        final PublishedPackStore packs = PublishedPackStore.using(db.dataSource());
        final Jdbi owner = Jdbi.create(db.dataSource());

        final UUID resident = UUID.randomUUID();
        final LaneLease resLease = builds.claimLane(resident, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), T0)
                .orElseThrow();
        final Attempt resAttempt = builds.startAttempt(resident, resLease.fencingEpoch(), snapshot(owner), T0, null)
                .orElseThrow();

        final UUID oneShot = UUID.randomUUID();
        final LaneLease oneShotLease = builds.claimLane(
                        oneShot, OwnerKind.ONE_SHOT, null, Duration.ofMinutes(5), T0.plusSeconds(1))
                .orElseThrow();
        assertTrue(oneShotLease.fencingEpoch() > resLease.fencingEpoch());
        assertTrue(builds.claimLane(resident, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), T0.plusSeconds(2))
                .isEmpty());

        final PublishOutcome stale = builds.commitPublishedAttempt(
                resAttempt.id(),
                resident,
                resLease.fencingEpoch(),
                T0,
                T0.plusSeconds(3),
                "[]",
                "{}",
                "{}",
                "https://pack/" + SHA_A + ".zip",
                SHA_A,
                100L,
                "img:old",
                null);
        assertFalse(stale.committed());
        assertTrue(packs.read(Kind.MAIN).isEmpty());
        assertEquals(
                AttemptState.SUPERSEDED, builds.currentAttempt().orElseThrow().state());
    }

    @Test
    void inputErrorStaysSeparateFromFailedBuildsAndRetryIsIdempotent() {
        final TestDatabase db = TestDatabase.fresh();
        final PackBuildStore agent = PackBuildStore.using(db.dataSource());
        final PackBuildStore steward = PackBuildStore.using(db.dataSourceAs(DatabaseRole.STEWARD));
        final Jdbi owner = Jdbi.create(db.dataSource());

        final UUID token = UUID.randomUUID();
        final LaneLease lease = agent.claimLane(token, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), T0)
                .orElseThrow();

        assertTrue(agent.recordInputError(token, lease.fencingEpoch(), T0.plusSeconds(1), "db timeout", null));
        assertEquals("db timeout", steward.lane().orElseThrow().inputError());
        assertTrue(steward.recent(5).isEmpty());

        final Attempt failed = agent.startAttempt(token, lease.fencingEpoch(), snapshot(owner), T0.plusSeconds(2), null)
                .orElseThrow();
        assertTrue(agent.failAttempt(
                failed.id(),
                token,
                lease.fencingEpoch(),
                T0.plusSeconds(2),
                T0.plusSeconds(3),
                "[]",
                "{}",
                "{}",
                "img:1",
                "zip failed"));
        assertNull(steward.lane().orElseThrow().inputError());

        final long retry1 = steward.requestRetry(failed.id()).orElseThrow();
        final long retry2 = steward.requestRetry(failed.id()).orElseThrow();
        assertEquals(retry1, retry2);
        assertEquals(retry1, agent.openQueuedRetry().orElseThrow().id());
    }

    @Test
    void compareAndRestorePreservesInterveningPublicationEvenWithIdenticalSha() {
        final TestDatabase db = TestDatabase.fresh();
        final PublishedPackStore packs = PublishedPackStore.using(db.dataSource());

        final Publication pub1 =
                packs.publishMain("https://pack/" + SHA_A + ".zip", SHA_A, 100L, T0, "img:1", null, null);
        final Publication pub2 = packs.publishMain(
                "https://pack/" + SHA_B + ".zip", SHA_B, 200L, T0.plusSeconds(5), "img:2", null, null);
        final Publication pub3 = packs.publishMain(
                "https://pack/" + SHA_B + ".zip", SHA_B, 200L, T0.plusSeconds(10), "img:2", null, null);
        assertNotEquals(pub2.id(), pub3.id());

        assertFalse(packs.restoreMainPublication(pub2.id(), pub1.id()));
        assertEquals(pub3.id(), packs.read(Kind.MAIN).orElseThrow().publicationId());

        assertTrue(packs.restoreMainPublication(pub3.id(), pub1.id()));
        final PublishedPack restored = packs.read(Kind.MAIN).orElseThrow();
        assertEquals(pub1.id(), restored.publicationId());
        assertEquals(SHA_A, restored.sha1());
    }

    @Test
    void exactOfferHandoffBindsMainAndMapAndDeduplicatesByRun() {
        final TestDatabase db = TestDatabase.fresh();
        final PublishedPackStore packs = PublishedPackStore.using(db.dataSource());
        final PackOfferStore agentOffers = PackOfferStore.using(db.dataSource());
        final PackOfferStore smpOffers = PackOfferStore.using(db.dataSourceAs(DatabaseRole.SMP));
        final Inbox<StewardRequest> runs = Inbox.over(db.dataSource(), StewardRequest.TABLE);
        final Inbox<SmpRequest> smpInbox = Inbox.over(db.dataSource(), SmpRequest.TABLE);

        final Publication main =
                packs.publishMain("https://pack/" + SHA_A + ".zip", SHA_A, 100L, T0, "img:1", null, null);
        packs.publishMap("https://pack/" + SHA_MAP + ".zip", SHA_MAP, 50L, T0);
        smpOffers.registerGeneration(UUID.randomUUID(), PackOfferStore.CURRENT_EFFECT_VERSION, T0);

        final long runId = runs.submit(StewardRequest.LiveSwap.manual(main.id(), SHA_A), ADMIN)
                .id();
        final HandoffResult mismatch = agentOffers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                main.id() + 99L,
                SHA_A,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                T0.plusSeconds(1),
                ADMIN,
                smpInbox);
        assertEquals(HandoffStatus.PACK_CHANGED, mismatch.status());

        final HandoffResult enqueued = agentOffers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                main.id(),
                SHA_A,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                T0.plusSeconds(2),
                ADMIN,
                smpInbox);
        assertEquals(HandoffStatus.ENQUEUED, enqueued.status());
        assertNotNull(enqueued.offer());
        assertEquals(SHA_A, enqueued.offer().mainSha1());
        assertEquals(SHA_MAP, enqueued.offer().mapSha1());
        assertTrue(agentOffers.activeReservedSha1s(T0.plusSeconds(3)).containsAll(Set.of(SHA_A, SHA_MAP)));

        final HandoffResult repeat = agentOffers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                main.id(),
                SHA_A,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                T0.plusSeconds(4),
                ADMIN,
                smpInbox);
        assertEquals(HandoffStatus.ALREADY_ENQUEUED, repeat.status());
        assertEquals(enqueued.offer().id(), repeat.offer().id());
    }

    @Test
    void generationTakeoverReconcilesInterruptedOffersAndEnforcesRecoveryGuard() {
        final TestDatabase db = TestDatabase.fresh();
        final PublishedPackStore packs = PublishedPackStore.using(db.dataSource());
        final PackOfferStore agentOffers = PackOfferStore.using(db.dataSource());
        final PackOfferStore smpOffers = PackOfferStore.using(db.dataSourceAs(DatabaseRole.SMP));
        final Inbox<StewardRequest> runs = Inbox.over(db.dataSource(), StewardRequest.TABLE);
        final Inbox<SmpRequest> smpInbox = Inbox.over(db.dataSource(), SmpRequest.TABLE);

        final Publication main =
                packs.publishMain("https://pack/" + SHA_A + ".zip", SHA_A, 100L, T0, "img:1", null, null);
        final UUID gen1 = UUID.randomUUID();
        smpOffers.registerGeneration(gen1, PackOfferStore.CURRENT_EFFECT_VERSION, T0);

        final Jdbi owner = Jdbi.create(db.dataSource());
        final long run1 = runs.submit(StewardRequest.LiveSwap.manual(main.id(), SHA_A), ADMIN)
                .id();
        final HandoffResult enq1 = enqueueManual(agentOffers, smpInbox, run1, main.id(), T0.plusSeconds(1));
        final UUID player = UUID.randomUUID();
        assertTrue(smpOffers.claimOffer(enq1.offer().id(), gen1, T0.plusSeconds(2)));
        smpOffers.recordPossibleRecipientsAndMarkSending(
                enq1.offer().id(), Map.of(player, UUID.randomUUID()), T0.plusSeconds(3));
        owner.useHandle(
                h -> h.execute("UPDATE steward_inbox SET status = 'FAILED', finished = now() WHERE id = ?", run1));

        final UUID gen2 = UUID.randomUUID();
        smpOffers.registerGeneration(gen2, PackOfferStore.CURRENT_EFFECT_VERSION, T0.plusSeconds(10));
        final PackOfferStore.Offer afterCrash =
                agentOffers.offer(enq1.offer().id()).orElseThrow();
        assertEquals(OfferState.UNCERTAIN, afterCrash.state());
        assertFalse(afterCrash.audienceUnknown());
        assertEquals(Set.of(player), smpOffers.pausedPlayers());

        final long run2 = runs.submit(StewardRequest.LiveSwap.manual(main.id(), SHA_A), ADMIN)
                .id();
        final HandoffResult enq2 = enqueueManual(agentOffers, smpInbox, run2, main.id(), T0.plusSeconds(11));
        assertTrue(smpOffers.claimOffer(enq2.offer().id(), gen2, T0.plusSeconds(12)));
        owner.useHandle(
                h -> h.execute("UPDATE steward_inbox SET status = 'FAILED', finished = now() WHERE id = ?", run2));
        smpOffers.registerGeneration(UUID.randomUUID(), PackOfferStore.CURRENT_EFFECT_VERSION, T0.plusSeconds(20));

        assertTrue(agentOffers.hasUnknownAudienceGuard());
        final long run3 = runs.submit(StewardRequest.LiveSwap.manual(main.id(), SHA_A), ADMIN)
                .id();
        final HandoffResult guarded = enqueueManual(agentOffers, smpInbox, run3, main.id(), T0.plusSeconds(21));
        assertEquals(HandoffStatus.RECOVERY_GUARD, guarded.status());

        // Operator resolution clears both the unknown-audience guard and paused players.
        final PackOfferStore stewardOffers = PackOfferStore.using(db.dataSourceAs(DatabaseRole.STEWARD));
        assertTrue(stewardOffers.resolveOffer(enq2.offer().id(), T0.plusSeconds(22)));
        assertFalse(stewardOffers.resolveOffer(enq2.offer().id(), T0.plusSeconds(23)));
        assertFalse(agentOffers.hasUnknownAudienceGuard());
        assertTrue(stewardOffers.resolveOffer(enq1.offer().id(), T0.plusSeconds(24)));
        assertTrue(smpOffers.pausedPlayers().isEmpty());
    }

    @Test
    void reservationCheckAndNonBuildingAttemptGuardsHoldInEdgeCases() {
        final TestDatabase db = TestDatabase.fresh();
        final PublishedPackStore packs = PublishedPackStore.using(db.dataSource());
        final PackOfferStore agentOffers = PackOfferStore.using(db.dataSource());
        final PackOfferStore smpOffers = PackOfferStore.using(db.dataSourceAs(DatabaseRole.SMP));
        final PackBuildStore builds = PackBuildStore.using(db.dataSource());
        final Inbox<StewardRequest> runs = Inbox.over(db.dataSource(), StewardRequest.TABLE);
        final Inbox<SmpRequest> smpInbox = Inbox.over(db.dataSource(), SmpRequest.TABLE);
        final Jdbi owner = Jdbi.create(db.dataSource());

        // Identical main and map SHA-1 still satisfies hasActiveReservation.
        final Publication main =
                packs.publishMain("https://pack/" + SHA_A + ".zip", SHA_A, 100L, T0, "img:1", null, null);
        packs.publishMap("https://pack/" + SHA_A + ".zip", SHA_A, 100L, T0);
        smpOffers.registerGeneration(UUID.randomUUID(), PackOfferStore.CURRENT_EFFECT_VERSION, T0);
        final long runId = runs.submit(StewardRequest.LiveSwap.manual(main.id(), SHA_A), ADMIN)
                .id();
        final HandoffResult enq = enqueueManual(agentOffers, smpInbox, runId, main.id(), T0.plusSeconds(1));
        assertEquals(HandoffStatus.ENQUEUED, enq.status());
        assertTrue(smpOffers.hasActiveReservation(enq.offer().id(), T0.plusSeconds(2)));

        // commitPublishedAttempt refuses an attempt that is no longer BUILDING, and releaseLane honors passed clock.
        final UUID token = UUID.randomUUID();
        final LaneLease lease = builds.claimLane(token, OwnerKind.RESIDENT, null, Duration.ofMinutes(5), T0)
                .orElseThrow();
        final Attempt attempt = builds.startAttempt(token, lease.fencingEpoch(), snapshot(owner), T0, null)
                .orElseThrow();
        assertTrue(builds.markAttemptSuperseded(attempt.id(), T0.plusSeconds(1)));
        final PublishOutcome refused = builds.commitPublishedAttempt(
                attempt.id(),
                token,
                lease.fencingEpoch(),
                T0,
                T0.plusSeconds(2),
                "[]",
                "{}",
                "{}",
                "https://pack/" + SHA_B + ".zip",
                SHA_B,
                100L,
                "img:1",
                null);
        assertFalse(refused.committed());
        assertEquals(SHA_A, packs.read(Kind.MAIN).orElseThrow().sha1());

        builds.releaseLane(token, lease.fencingEpoch(), T0.plusSeconds(5));
        assertTrue(builds.lane().orElseThrow().expiresAt().isBefore(T0.plusSeconds(5)));
    }

    private static HandoffResult enqueueManual(
            final PackOfferStore offers,
            final Inbox<SmpRequest> smpInbox,
            final long runId,
            final long mainId,
            final Instant now) {
        return offers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                mainId,
                SHA_A,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                now,
                ADMIN,
                smpInbox);
    }

    private static PackSaveReceipt savePrizes(final SettingStore settings, final String prizes) {
        return settings.changeWithReceipt("smp", "wheel", Map.of("prizes", prizes), ADMIN, rows -> true)
                .orElseThrow();
    }

    private static PublishOutcome publishAttempt(
            final PackBuildStore builds,
            final Jdbi owner,
            final UUID token,
            final LaneLease lease,
            final String prizes,
            final String sha,
            final Instant at) {
        final Attempt attempt = builds.startAttempt(token, lease.fencingEpoch(), snapshot(owner), at, null)
                .orElseThrow();
        return builds.commitPublishedAttempt(
                attempt.id(),
                token,
                lease.fencingEpoch(),
                at,
                at.plusSeconds(2),
                prizes,
                "{}",
                "{}",
                "https://pack/" + sha + ".zip",
                sha,
                100L,
                "img:1",
                null);
    }

    private static String snapshot(final Jdbi owner) {
        return owner.withHandle(handle -> handle.createQuery("SELECT pg_current_snapshot()::text")
                .mapTo(String.class)
                .one());
    }
}
