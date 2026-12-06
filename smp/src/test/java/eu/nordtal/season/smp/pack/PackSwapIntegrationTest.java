package eu.nordtal.season.smp.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.HandoffResult;
import eu.nordtal.season.database.pack.PackOfferStore.Offer;
import eu.nordtal.season.database.pack.PackOfferStore.OfferState;
import eu.nordtal.season.database.pack.PackOfferStore.Recipient;
import eu.nordtal.season.database.pack.PackOfferStore.RecipientState;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Publication;
import eu.nordtal.season.papercommon.command.Answer;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** End-to-end PostgreSQL tests for {@link PackSwap} permit fencing, reconnect skips, receipts and offer isolation. */
class PackSwapIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final String SHA_MAIN_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String SHA_MAIN_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String SHA_MAP = "cccccccccccccccccccccccccccccccccccccccc";
    private static final UUID ANNA_ID = new UUID(0, 1);

    @Test
    void expiredPermitOnMainThreadRefusesOfferWithZeroOfferProofAndClearsPausedPlayers() {
        final Harness h = new Harness();
        final FakePlayer anna = h.join(ANNA_ID, "Anna");
        final EnqueuedOffer enqueued = h.enqueue(SHA_MAIN_A, null, Duration.ofSeconds(30));

        // Let onMainSessions run inline, then defer sendOnMain so the deadline expires before main-thread dispatch.
        h.main.deferAfter(1);
        final Answer answer = h.swap.send(enqueued.request.id(), enqueued.payload);
        assertEquals(Answer.open(), answer);
        assertEquals(
                OfferState.SENDING,
                h.agentOffers.offer(enqueued.offer.id()).orElseThrow().state());

        h.advance(Duration.ofSeconds(31));
        h.main.runAll();
        h.db.runAll();

        assertEquals(0, anna.sent.size());
        final Offer after = h.agentOffers.offer(enqueued.offer.id()).orElseThrow();
        assertEquals(OfferState.REFUSED, after.state());
        assertTrue(after.zeroOfferProved());
        assertEquals("PACK_OFFER_STALE", after.refusalReason());
        assertTrue(h.smpOffers.pausedPlayers().isEmpty());
        assertFalse(h.smpOffers.hasActiveReservation(enqueued.offer.id(), h.now()));
        final List<Recipient> recipients = h.agentOffers.recipients(enqueued.offer.id());
        assertEquals(1, recipients.size());
        assertEquals(RecipientState.SKIPPED, recipients.getFirst().state());
        assertEquals(
                InboxStatus.REFUSED,
                h.smpInbox.find(enqueued.request.id()).orElseThrow().status());
    }

    @Test
    void reconnectBeforeMainThreadSendSkipsPlayerAndProvesZeroOffers() {
        final Harness h = new Harness();
        final FakePlayer anna = h.join(ANNA_ID, "Anna");
        final EnqueuedOffer enqueued = h.enqueue(SHA_MAIN_A, null, Duration.ofMinutes(2));

        h.main.deferAfter(1);
        assertEquals(Answer.open(), h.swap.send(enqueued.request.id(), enqueued.payload));

        // Player reconnects with a fresh session before sendOnMain runs.
        h.swap.onJoin(new PlayerJoinEvent(anna.proxy, Component.empty()));
        h.main.runAll();
        h.db.runAll();

        assertEquals(0, anna.sent.size());
        final Offer after = h.agentOffers.offer(enqueued.offer.id()).orElseThrow();
        assertEquals(OfferState.SENT, after.state());
        assertTrue(after.zeroOfferProved());
        assertTrue(h.smpOffers.pausedPlayers().isEmpty());
        final Recipient recipient =
                h.agentOffers.recipients(enqueued.offer.id()).getFirst();
        assertEquals(RecipientState.SKIPPED, recipient.state());
        assertEquals(
                InboxStatus.DONE,
                h.smpInbox.find(enqueued.request.id()).orElseThrow().status());
    }

    @Test
    void asyncReceiptsPreserveOrderAndDualPackFailures() {
        final Harness h = new Harness();
        final FakePlayer anna = h.join(ANNA_ID, "Anna");
        final EnqueuedOffer dual = h.enqueue(SHA_MAIN_A, SHA_MAP, Duration.ofMinutes(2));

        // Hold DB writes until both dispatch and client callbacks are queued to verify ordered persistence.
        h.db.defer();
        assertEquals(Answer.open(), h.swap.send(dual.request.id(), dual.payload));
        assertEquals(1, anna.sent.size());

        h.status(anna, dual.offer.mainProtocolId(), PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD);
        h.status(anna, dual.offer.mapProtocolId(), PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        h.db.runAll();

        final Recipient dualReceipt = h.agentOffers.recipients(dual.offer.id()).getFirst();
        assertEquals(RecipientState.FAILED, dualReceipt.state());
        assertEquals("FAILED_DOWNLOAD", dualReceipt.mainStatus());
        assertEquals("SUCCESSFULLY_LOADED", dualReceipt.mapStatus());

        // Even an out-of-order DB call to markRecipientSent cannot overwrite a terminal receipt.
        h.smpOffers.markRecipientSent(dual.offer.id(), ANNA_ID, h.now());
        assertEquals(
                RecipientState.FAILED,
                h.agentOffers.recipients(dual.offer.id()).getFirst().state());
    }

    @Test
    void lateTimeoutRecoveryUpdatesSameSessionOnly() {
        // Single-pack offer that times out, then gets a late SUCCESSFULLY_LOADED in the same session -> LOADED.
        final Harness single = new Harness();
        final FakePlayer singleAnna = single.join(ANNA_ID, "Anna");
        final EnqueuedOffer timedOut = single.enqueue(SHA_MAIN_B, null, Duration.ofMinutes(2));
        assertEquals(Answer.open(), single.swap.send(timedOut.request.id(), timedOut.payload));
        single.db.runAll();
        single.main.runDelayed();
        single.db.runAll();
        assertEquals(
                RecipientState.TIMED_OUT,
                single.agentOffers.recipients(timedOut.offer.id()).getFirst().state());

        single.status(
                singleAnna, timedOut.offer.mainProtocolId(), PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        single.db.runAll();
        final Recipient lateLoaded =
                single.agentOffers.recipients(timedOut.offer.id()).getFirst();
        assertEquals(RecipientState.LOADED, lateLoaded.state());
        assertEquals("SUCCESSFULLY_LOADED", lateLoaded.mainStatus());

        // Callback from a different session after reconnect cannot overwrite an earlier offer's receipt.
        final EnqueuedOffer sessionCheck = single.enqueue(SHA_MAIN_A, null, Duration.ofMinutes(2));
        assertEquals(Answer.open(), single.swap.send(sessionCheck.request.id(), sessionCheck.payload));
        single.db.runAll();
        single.main.runDelayed();
        single.db.runAll();
        single.swap.onJoin(new PlayerJoinEvent(singleAnna.proxy, Component.empty()));
        single.status(
                singleAnna,
                sessionCheck.offer.mainProtocolId(),
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        single.db.runAll();
        assertEquals(
                RecipientState.TIMED_OUT,
                single.agentOffers
                        .recipients(sessionCheck.offer.id())
                        .getFirst()
                        .state());
    }

    @Test
    void delayedCallbackFromSupersededOfferAUpdatesOfferAInDbWithoutClearingOfferB() {
        final Harness h = new Harness();
        final FakePlayer anna = h.join(ANNA_ID, "Anna");

        final EnqueuedOffer offerA = h.enqueue(SHA_MAIN_A, null, Duration.ofMinutes(2));
        assertEquals(Answer.open(), h.swap.send(offerA.request.id(), offerA.payload));
        h.db.runAll();
        assertEquals(
                OfferState.SENDING,
                h.agentOffers.offer(offerA.offer.id()).orElseThrow().state());

        final EnqueuedOffer offerB = h.enqueue(SHA_MAIN_B, null, Duration.ofMinutes(2));
        assertEquals(Answer.open(), h.swap.send(offerB.request.id(), offerB.payload));
        h.db.runAll();

        // Offer A was superseded and completed; its inbox request settled while Offer B remains SENDING.
        assertEquals(
                OfferState.SENT,
                h.agentOffers.offer(offerA.offer.id()).orElseThrow().state());
        assertEquals(
                InboxStatus.DONE,
                h.smpInbox.find(offerA.request.id()).orElseThrow().status());
        assertEquals(
                OfferState.SENDING,
                h.agentOffers.offer(offerB.offer.id()).orElseThrow().state());

        // Delayed callback for Offer A updates Offer A's DB row only; Offer B remains SENDING with SENT recipient.
        h.status(anna, offerA.offer.mainProtocolId(), PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        h.db.runAll();
        assertEquals(
                RecipientState.LOADED,
                h.agentOffers.recipients(offerA.offer.id()).getFirst().state());
        assertEquals(
                RecipientState.SENT,
                h.agentOffers.recipients(offerB.offer.id()).getFirst().state());
        assertEquals(
                OfferState.SENDING,
                h.agentOffers.offer(offerB.offer.id()).orElseThrow().state());

        // Offer B's own callback completes Offer B.
        h.status(anna, offerB.offer.mainProtocolId(), PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
        h.db.runAll();
        assertEquals(
                RecipientState.LOADED,
                h.agentOffers.recipients(offerB.offer.id()).getFirst().state());
        assertEquals(
                OfferState.SENT,
                h.agentOffers.offer(offerB.offer.id()).orElseThrow().state());
        assertEquals(
                InboxStatus.DONE,
                h.smpInbox.find(offerB.request.id()).orElseThrow().status());
    }

    private record EnqueuedOffer(Offer offer, Request<SmpRequest> request, SmpRequest.SendPack payload) {}

    private static final class Harness {

        final TestDatabase dbInstance = TestDatabase.fresh();
        final PublishedPackStore packs = PublishedPackStore.using(dbInstance.dataSource());
        final PackOfferStore agentOffers = PackOfferStore.using(dbInstance.dataSource());
        final PackOfferStore smpOffers = PackOfferStore.using(dbInstance.dataSourceAs(DatabaseRole.SMP));
        final Inbox<StewardRequest> runs = Inbox.over(dbInstance.dataSource(), StewardRequest.TABLE);
        final Inbox<SmpRequest> smpInbox = Inbox.over(dbInstance.dataSource(), SmpRequest.TABLE);
        final MutableClock clock = new MutableClock(T0);
        final ControlledScheduler main = new ControlledScheduler();
        final ControlledExecutor db = new ControlledExecutor();
        final Map<UUID, FakePlayer> online = new LinkedHashMap<>();
        final PackSwap swap;

        Harness() {
            final Server server = (Server) Proxy.newProxyInstance(
                    Server.class.getClassLoader(),
                    new Class<?>[] {Server.class},
                    (_, method, args) -> switch (method.getName()) {
                        case "getOnlinePlayers" ->
                            List.copyOf(
                                    online.values().stream().map(p -> p.proxy).toList());
                        case "getPlayer" -> {
                            final FakePlayer found = online.get(args[0]);
                            yield found == null ? null : found.proxy;
                        }
                        default -> null;
                    });
            final Plugin plugin = (Plugin) Proxy.newProxyInstance(
                    Plugin.class.getClassLoader(),
                    new Class<?>[] {Plugin.class},
                    (_, method, _) -> switch (method.getName()) {
                        case "getServer" -> server;
                        case "getLogger" -> Logger.getLogger("PackSwapIntegrationTest");
                        case "getName" -> "smp-test";
                        default -> null;
                    });
            this.swap = new PackSwap(plugin, dbInstance.dataSourceAs(DatabaseRole.SMP), clock, main, db);
            this.swap.start();
        }

        FakePlayer join(final UUID uuid, final String name) {
            final FakePlayer player = new FakePlayer(uuid, name);
            online.put(uuid, player);
            swap.onJoin(new PlayerJoinEvent(player.proxy, Component.empty()));
            return player;
        }

        EnqueuedOffer enqueue(final String mainSha, final String mapSha, final Duration validity) {
            final Publication mainPub =
                    packs.publishMain("https://pack/" + mainSha + ".zip", mainSha, 1024L, now(), "img:1", null, null);
            if (mapSha != null) {
                packs.publishMap("https://pack/" + mapSha + ".zip", mapSha, 512L, now());
            }
            final long runId = runs.submit(StewardRequest.LiveSwap.manual(mainPub.id(), mainSha), Actor.STEWARD)
                    .id();
            runs.claim().ifPresent(r -> runs.settle(r.id(), Outcome.done(null)));
            final HandoffResult result = agentOffers.enqueueOffer(
                    runId,
                    StewardRequest.LiveSwap.Source.MANUAL,
                    mainPub.id(),
                    mainSha,
                    validity,
                    Duration.ofMinutes(15),
                    now(),
                    Actor.STEWARD,
                    smpInbox);
            final Request<SmpRequest> claimed = smpInbox.claim().orElseThrow();
            return new EnqueuedOffer(result.offer(), claimed, (SmpRequest.SendPack) claimed.payload());
        }

        void status(final FakePlayer player, final UUID protocolId, final PlayerResourcePackStatusEvent.Status status) {
            swap.onStatus(new PlayerResourcePackStatusEvent(player.proxy, protocolId, status));
        }

        Instant now() {
            return clock.instant();
        }

        void advance(final Duration delta) {
            clock.advance(delta);
        }
    }

    private static final class FakePlayer {
        final List<ResourcePackRequest> sent = new ArrayList<>();
        final Player proxy;

        FakePlayer(final UUID uuid, final String name) {
            this.proxy = (Player) Proxy.newProxyInstance(
                    Player.class.getClassLoader(),
                    new Class<?>[] {Player.class},
                    (_, method, args) -> switch (method.getName()) {
                        case "getUniqueId" -> uuid;
                        case "getName" -> name;
                        case "sendResourcePacks" -> {
                            sent.add((ResourcePackRequest) args[0]);
                            yield null;
                        }
                        default -> null;
                    });
        }
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(final Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(final Duration delta) {
            current.updateAndGet(t -> t.plus(delta));
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    private static final class ControlledScheduler implements Scheduler {
        private final AtomicInteger inlineBudget = new AtomicInteger(Integer.MAX_VALUE);
        private final Deque<Runnable> immediate = new ArrayDeque<>();
        private final Deque<Runnable> delayed = new ArrayDeque<>();

        void deferAfter(final int inlineRuns) {
            inlineBudget.set(inlineRuns);
        }

        @Override
        public void execute(final Runnable work) {
            if (inlineBudget.getAndDecrement() > 0) {
                work.run();
            } else {
                immediate.add(work);
            }
        }

        @Override
        public Task after(final Duration delay, final Runnable work) {
            delayed.add(work);
            return () -> delayed.remove(work);
        }

        void runAll() {
            while (!immediate.isEmpty()) {
                immediate.poll().run();
            }
        }

        void runDelayed() {
            final Collection<Runnable> batch = new ArrayList<>(delayed);
            delayed.clear();
            batch.forEach(Runnable::run);
        }
    }

    private static final class ControlledExecutor implements java.util.concurrent.Executor {
        private boolean deferred;
        private final Deque<Runnable> queue = new ArrayDeque<>();

        void defer() {
            deferred = true;
        }

        @Override
        public void execute(final Runnable work) {
            if (deferred) {
                queue.add(work);
            } else {
                work.run();
            }
        }

        void runAll() {
            deferred = false;
            while (!queue.isEmpty()) {
                queue.poll().run();
            }
        }
    }
}
