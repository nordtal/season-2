package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Publication;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tests shared pack eligibility, exact live-swap submission, save attribution and retry routes. */
class PackApiTest extends WebTestSupport {

    private static final String SHA_1 = "1111111111111111111111111111111111111111";
    private static final String SHA_2 = "2222222222222222222222222222222222222222";
    private static final String MAP_SHA = "3333333333333333333333333333333333333333";

    @AfterEach
    void cleanPackTables() throws Exception {
        settleOpenRuns();
        sql("DELETE FROM smp_send_pack");
        sql("DELETE FROM smp_inbox");
        sql("DELETE FROM steward_live_swap");
        sql("DELETE FROM journal_entry WHERE run IN (SELECT id FROM steward_inbox WHERE kind = 'LIVE_SWAP')");
        sql("DELETE FROM steward_inbox WHERE kind = 'LIVE_SWAP'");
        sql("DELETE FROM pack_offer_recipient");
        sql("DELETE FROM pack_offer");
        sql("DELETE FROM pack_artifact_reservation");
        sql("DELETE FROM smp_process_generation");
        sql("UPDATE pack_publication SET attempt_id = NULL, previous_id = NULL");
        sql("UPDATE pack_build_attempt SET publication_id = NULL, build_id = NULL, retry_of = NULL");
        sql("DELETE FROM pack_build");
        sql("DELETE FROM pack_build_attempt");
        sql("DELETE FROM pack_build_lane");
        sql("DELETE FROM published_pack");
        sql("DELETE FROM pack_publication");
    }

    @Test
    void liveSwapEnforcesSharedEligibilityAndExactMainPublicationAndEnrichesRunAndJournal() throws Exception {
        final PublishedPackStore packs = PublishedPackStore.using(postgres.dataSource());
        final PackOfferStore offers = PackOfferStore.using(postgres.dataSource());
        final Publication first =
                packs.publishMain("https://pack/" + SHA_1 + ".zip", SHA_1, 1024L, Instant.now(), "img:1", null, null);
        packs.publishMap("https://pack/" + MAP_SHA + ".zip", MAP_SHA, 512L, Instant.now());

        // Without an active SMP generation, eligibility blocks apply.
        final JsonObject blocked = GSON.fromJson(get("/api/pack").body(), JsonObject.class);
        assertFalse(blocked.getAsJsonObject("apply").get("eligible").getAsBoolean());
        assertTrue(blocked.getAsJsonObject("apply")
                .getAsJsonArray("reasons")
                .toString()
                .contains("SMP_GENERATION_MISSING"));

        final HttpResponse<String> refusedIneligible = post(
                "/api/updates",
                "{\"kind\":\"LIVE_SWAP\",\"packPublicationId\":" + first.id() + ",\"packSha1\":\"" + SHA_1 + "\"}");
        assertEquals(409, refusedIneligible.statusCode(), refusedIneligible.body());
        assertTrue(refusedIneligible.body().contains("\"code\":\"PACK_INELIGIBLE\""), refusedIneligible.body());

        // Register compatible SMP generation and replace main pack -> stale approval gets PACK_CHANGED.
        final UUID gen = UUID.randomUUID();
        offers.registerGeneration(gen, PackOfferStore.CURRENT_EFFECT_VERSION, Instant.now());
        final Publication second =
                packs.publishMain("https://pack/" + SHA_2 + ".zip", SHA_2, 2048L, Instant.now(), "img:2", null, null);

        final HttpResponse<String> changed = post(
                "/api/updates",
                "{\"kind\":\"LIVE_SWAP\",\"packPublicationId\":" + first.id() + ",\"packSha1\":\"" + SHA_1 + "\"}");
        assertEquals(409, changed.statusCode(), changed.body());
        assertTrue(changed.body().contains("\"code\":\"PACK_CHANGED\""), changed.body());

        // Matching exact publication succeeds and enriches run detail and journal.
        final HttpResponse<String> accepted = post(
                "/api/updates",
                "{\"kind\":\"LIVE_SWAP\",\"packPublicationId\":" + second.id() + ",\"packSha1\":\"" + SHA_2 + "\"}");
        assertEquals(202, accepted.statusCode(), accepted.body());
        final long runId =
                GSON.fromJson(accepted.body(), JsonObject.class).get("id").getAsLong();

        final Inbox<SmpRequest> smpInbox = Inbox.over(postgres.dataSource(), SmpRequest.TABLE);
        offers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                second.id(),
                SHA_2,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                Instant.now(),
                Actor.STEWARD,
                smpInbox);
        assertPackOfferRecorded(runId, SHA_2, MAP_SHA);
    }

    private static void assertPackOfferRecorded(final long runId, final String mainSha, final String mapSha)
            throws Exception {
        final JsonObject detail = GSON.fromJson(get("/api/updates/" + runId).body(), JsonObject.class);
        final JsonObject runOffer = detail.getAsJsonObject("packOffer");
        assertNotNull(runOffer);
        assertEquals(mainSha, runOffer.get("mainSha1").getAsString());
        assertEquals(mapSha, runOffer.get("mapSha1").getAsString());

        final JsonArray journalItems = GSON.fromJson(
                        get("/api/journal?limit=20").body(), JsonObject.class)
                .getAsJsonArray("items");
        final JsonObject swapJournal = journalItems.asList().stream()
                .map(el -> el.getAsJsonObject())
                .filter(item -> item.has("run")
                        && item.get("run").isJsonObject()
                        && item.getAsJsonObject("run").get("id").getAsLong() == runId)
                .findFirst()
                .orElseThrow();
        assertEquals(
                mainSha,
                swapJournal.getAsJsonObject("packOffer").get("mainSha1").getAsString());
        assertEquals(
                mapSha, swapJournal.getAsJsonObject("packOffer").get("mapSha1").getAsString());
    }

    @Test
    void retryRequiresLatestFailedAttemptAndIsIdempotent() throws Exception {
        final HttpResponse<String> noFailure = post("/api/pack/build", "{}");
        assertEquals(409, noFailure.statusCode(), noFailure.body());

        final PackBuildStore builds = PackBuildStore.using(postgres.dataSource());
        final UUID owner = UUID.randomUUID();
        final Instant now = Instant.now();
        final long failedId = failOneAttempt(builds, owner, now);

        final JsonObject status = GSON.fromJson(get("/api/pack").body(), JsonObject.class);
        assertTrue(status.getAsJsonObject("retry").get("eligible").getAsBoolean());
        assertEquals(
                failedId, status.getAsJsonObject("retry").get("failedAttemptId").getAsLong());

        final long retryAttemptId = assertRetryAccepted("{\"failedAttemptId\":" + failedId + "}");
        assertTrue(retryAttemptId > failedId);

        // Repeat submissions targeting the same failed attempt are idempotent while QUEUED.
        assertEquals(retryAttemptId, assertRetryAccepted("{\"failedAttemptId\":" + failedId + "}"));

        // Repeat submissions remain idempotent after promotion to BUILDING.
        final PackBuildStore.LaneLease nextLease = builds.claimLane(
                        owner, PackBuildStore.OwnerKind.RESIDENT, null, Duration.ofMinutes(2), now.plusSeconds(3))
                .orElseThrow();
        final PackBuildStore.Attempt promoted = builds.startAttempt(
                        owner, nextLease.fencingEpoch(), "101:101:", now.plusSeconds(4), retryAttemptId)
                .orElseThrow();
        assertEquals(retryAttemptId, promoted.id());

        assertEquals(retryAttemptId, assertRetryAccepted("{\"failedAttemptId\":" + failedId + "}"));
        assertEquals(retryAttemptId, assertRetryAccepted("{}"));

        // A retry targeting a different failed attempt is refused.
        final HttpResponse<String> staleTarget =
                post("/api/pack/build", "{\"failedAttemptId\":" + (failedId + 999L) + "}");
        assertEquals(409, staleTarget.statusCode(), staleTarget.body());
        assertTrue(staleTarget.body().contains("\"code\":\"PACK_RETRY_UNAVAILABLE\""), staleTarget.body());
    }

    private long failOneAttempt(final PackBuildStore builds, final UUID owner, final Instant now) {
        final PackBuildStore.LaneLease lease = builds.claimLane(
                        owner, PackBuildStore.OwnerKind.RESIDENT, null, Duration.ofMinutes(2), now)
                .orElseThrow();
        final long failedId = builds.startAttempt(owner, lease.fencingEpoch(), "100:100:", now, null)
                .orElseThrow()
                .id();
        builds.failAttempt(
                failedId,
                owner,
                lease.fencingEpoch(),
                now,
                now.plusSeconds(1),
                "[]",
                "[]",
                "[]",
                "img:1",
                "missing texture");
        builds.releaseLane(owner, lease.fencingEpoch(), now.plusSeconds(2));
        return failedId;
    }

    private long assertRetryAccepted(final String body) throws Exception {
        final HttpResponse<String> response = post("/api/pack/build", body);
        assertEquals(202, response.statusCode(), response.body());
        return GSON.fromJson(response.body(), JsonObject.class).get("attemptId").getAsLong();
    }

    @Test
    void resolveOfferClearsRecoveryGuardAndJournalsAction() throws Exception {
        final long[] runRef = new long[1];
        final UUID offerId = seedGuardedOffer(runRef);

        final JsonObject guarded = GSON.fromJson(get("/api/pack").body(), JsonObject.class);
        assertFalse(guarded.getAsJsonObject("apply").get("eligible").getAsBoolean());
        assertTrue(guarded.getAsJsonObject("apply")
                .getAsJsonArray("reasons")
                .toString()
                .contains("RECOVERY_GUARD"));
        assertEquals(1, guarded.getAsJsonArray("unresolvedOffers").size());

        final HttpResponse<String> resolved = post("/api/pack/offers/" + offerId + "/resolve", "{}");
        assertEquals(200, resolved.statusCode(), resolved.body());
        final JsonObject after = GSON.fromJson(resolved.body(), JsonObject.class);
        assertTrue(after.getAsJsonObject("apply").get("eligible").getAsBoolean());
        assertEquals(0, after.getAsJsonArray("unresolvedOffers").size());

        final JsonArray journalItems = GSON.fromJson(
                        get("/api/journal?limit=10").body(), JsonObject.class)
                .getAsJsonArray("items");
        final JsonObject resolvedEntry = journalItems.asList().stream()
                .map(com.google.gson.JsonElement::getAsJsonObject)
                .filter(el -> "RESOLVE_PACK_OFFER"
                        .equals(el.getAsJsonObject("entry").get("action").getAsString()))
                .findFirst()
                .orElseThrow();
        final JsonObject resolvedLine = resolvedEntry.getAsJsonObject("entry").getAsJsonObject("line");
        assertEquals(
                "journal.resolve-pack-offer-for-run", resolvedLine.get("key").getAsString());
        assertEquals(
                runRef[0],
                resolvedLine
                        .getAsJsonObject("args")
                        .getAsJsonObject("run")
                        .get("value")
                        .getAsLong());
    }

    private UUID seedGuardedOffer(final long[] runRef) throws Exception {
        final PublishedPackStore packs = PublishedPackStore.using(postgres.dataSource());
        final PackOfferStore offers = PackOfferStore.using(postgres.dataSource());
        final Inbox<SmpRequest> smpInbox = Inbox.over(postgres.dataSource(), SmpRequest.TABLE);
        final Instant now = Instant.now();
        final Publication pub =
                packs.publishMain("https://pack/" + SHA_1 + ".zip", SHA_1, 100L, now, "img:1", null, null);
        final UUID gen1 = UUID.randomUUID();
        offers.registerGeneration(gen1, PackOfferStore.CURRENT_EFFECT_VERSION, now);
        final HttpResponse<String> accepted = post(
                "/api/updates",
                "{\"kind\":\"LIVE_SWAP\",\"packPublicationId\":" + pub.id() + ",\"packSha1\":\"" + SHA_1 + "\"}");
        assertEquals(202, accepted.statusCode(), accepted.body());
        final long runId =
                GSON.fromJson(accepted.body(), JsonObject.class).get("id").getAsLong();
        runRef[0] = runId;
        final PackOfferStore.HandoffResult handoff = offers.enqueueOffer(
                runId,
                StewardRequest.LiveSwap.Source.MANUAL,
                pub.id(),
                SHA_1,
                Duration.ofMinutes(2),
                Duration.ofMinutes(15),
                now.plusSeconds(1),
                Actor.STEWARD,
                smpInbox);
        final UUID offerId = handoff.offer().id();
        assertTrue(offers.claimOffer(offerId, gen1, now.plusSeconds(2)));
        settleOpenRuns();
        offers.registerGeneration(UUID.randomUUID(), PackOfferStore.CURRENT_EFFECT_VERSION, now.plusSeconds(5));
        return offerId;
    }

    @Test
    void npcWriteReturnsSaveAttributionAndWatchXidResolvesAgainstCoveringAttempt() throws Exception {
        final PublishedPackStore packs = PublishedPackStore.using(postgres.dataSource());
        final PackBuildStore builds = PackBuildStore.using(postgres.dataSource());
        packs.publishMain("https://pack/" + SHA_1 + ".zip", SHA_1, 100L, Instant.now(), "img:1", null, null);

        final UUID npcId = UUID.randomUUID();
        final String body = """
                {"version":0,"npc":{"id":"%s","name":{"en":"Pack Tester","de":"Pack Tester"},
                "place":{"world":"world","x":0,"y":64,"z":0,"yaw":0},"pose":"STAND","pitch":1.0,
                "equipment":{},"dialogue":{"start":"hello","steps":[{"id":"hello","x":0,"y":0,
                "pages":[{"en":"Hi","de":"Hi"}],"answers":[]}]}}}""".formatted(npcId);
        final HttpResponse<String> saved = put("/api/npcs/" + npcId, body);
        assertEquals(200, saved.statusCode(), saved.body());
        final JsonObject watch = GSON.fromJson(saved.body(), JsonObject.class).getAsJsonObject("packWatch");
        assertNotNull(watch);
        final String saveXid = watch.get("saveXid").getAsString();
        assertEquals(SHA_1, watch.get("observedSha1").getAsString());

        // Before a covering build runs, watchXid reports PENDING.
        final JsonObject pending = GSON.fromJson(
                get("/api/pack?watchXid=" + saveXid + "&observedSha1=" + SHA_1).body(), JsonObject.class);
        assertEquals("PENDING", pending.getAsJsonObject("watch").get("state").getAsString());

        // Publish a covering build attempt using a current snapshot that sees saveXid.
        final long attemptId = publishCoveringAttempt(builds, SHA_2);

        final JsonObject resolved = GSON.fromJson(
                get("/api/pack?watchXid=" + saveXid + "&observedSha1=" + SHA_1).body(), JsonObject.class);
        final JsonObject watchView = resolved.getAsJsonObject("watch");
        assertEquals("PUBLISHED", watchView.get("state").getAsString());
        assertTrue(watchView.get("changed").getAsBoolean());
        assertEquals(SHA_2, watchView.get("sha1").getAsString());
        assertEquals(attemptId, watchView.get("attemptId").getAsLong());

        // Delete also emits attribution headers on 204.
        final HttpResponse<String> deleted = mutate("DELETE", "/api/npcs/" + npcId, "", "1");
        assertEquals(204, deleted.statusCode(), deleted.body());
        assertTrue(deleted.headers().firstValue("X-Pack-Save-Xid").isPresent());
        assertEquals(SHA_2, deleted.headers().firstValue("X-Pack-Observed-Sha1").orElseThrow());
    }

    private static long publishCoveringAttempt(final PackBuildStore builds, final String sha1) throws Exception {
        final String snapshot;
        try (var conn = postgres.dataSource().getConnection();
                var st = conn.createStatement();
                var rs = st.executeQuery("SELECT pg_current_snapshot()::text")) {
            rs.next();
            snapshot = rs.getString(1);
        }
        final UUID owner = UUID.randomUUID();
        final Instant now = Instant.now();
        final PackBuildStore.LaneLease lease = builds.claimLane(
                        owner, PackBuildStore.OwnerKind.RESIDENT, null, Duration.ofMinutes(2), now)
                .orElseThrow();
        final long attemptId = builds.startAttempt(owner, lease.fencingEpoch(), snapshot, now, null)
                .orElseThrow()
                .id();
        builds.commitPublishedAttempt(
                attemptId,
                owner,
                lease.fencingEpoch(),
                now,
                now.plusSeconds(1),
                "[]",
                "[]",
                "[]",
                "https://pack/" + sha1 + ".zip",
                sha1,
                200L,
                "img:2",
                null);
        builds.releaseLane(owner, lease.fencingEpoch(), now.plusSeconds(2));
        return attemptId;
    }
}
