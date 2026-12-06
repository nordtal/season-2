package eu.nordtal.season.smp.pack;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.access.PackExemptions;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.RecipientState;
import eu.nordtal.season.papercommon.command.Answer;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import javax.sql.DataSource;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * Delivers exact pack offers to eligible players on the SMP using offer-specific protocol UUIDs.
 * Binds each offer to the current Paper process generation, per-join player session, and bounded movement hold.
 */
public final class PackSwap implements Listener {

    /** The longest a player stands still for one offer before the hold expires. */
    static final Duration HOLD = Duration.ofSeconds(60);

    private static final Duration LIST = Duration.ofSeconds(10);

    private final Plugin plugin;
    private final Inbox<SmpRequest> inbox;
    private final PackExemptions exemptions;
    private final PackOfferStore offers;
    private final Clock clock;
    private final Scheduler mainThread;
    private final Executor dbExecutor;
    private final Logger log;
    private final UUID generation = UUID.randomUUID();
    private final AtomicBoolean permitOpen = new AtomicBoolean(false);
    private final Map<UUID, UUID> sessions = new ConcurrentHashMap<>();

    // Main thread only.
    private final SwapHolds holds = new SwapHolds();

    public PackSwap(final Plugin plugin, final DataSource pool, final Clock clock) {
        this(
                plugin,
                pool,
                clock,
                PaperScheduler.of(Objects.requireNonNull(plugin, "plugin")).mainThread(),
                PaperScheduler.of(plugin).serial());
    }

    PackSwap(
            final Plugin plugin,
            final DataSource pool,
            final Clock clock,
            final Scheduler mainThread,
            final Executor dbExecutor) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.inbox = Inbox.over(pool, SmpRequest.TABLE);
        this.exemptions = PackExemptions.using(pool);
        this.offers = PackOfferStore.using(pool);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.dbExecutor = Objects.requireNonNull(dbExecutor, "dbExecutor");
        this.log = plugin.getLogger();
    }

    UUID generation() {
        return generation;
    }

    /** Registers this Paper process generation and reconciles offers from earlier generations before inbox takeover. */
    public void start() {
        for (final Player player : plugin.getServer().getOnlinePlayers()) {
            sessions.putIfAbsent(player.getUniqueId(), UUID.randomUUID());
        }
        offers.registerGeneration(generation, PackOfferStore.CURRENT_EFFECT_VERSION, clock.instant());
        permitOpen.set(true);
        log.info("pack swap generation registered: generation=" + generation);
    }

    /** Revokes local send permits, marks in-flight offers uncertain, and closes this process generation. */
    public void stop() {
        permitOpen.set(false);
        final Instant now = clock.instant();
        for (final UUID activeOffer : holds.activeOffers()) {
            try {
                offers.markOfferUncertain(activeOffer, false, now);
            } catch (final RuntimeException failure) {
                log.warning("active pack offer not marked uncertain on stop: offer=" + activeOffer + " cause="
                        + failure.getMessage());
            }
        }
        try {
            offers.closeGeneration(generation, now);
        } catch (final RuntimeException failure) {
            log.warning("pack swap generation not closed: generation=" + generation + " cause=" + failure.getMessage());
        }
    }

    /** Claims and dispatches one exact pack offer on the hub thread; settles asynchronously when done. */
    public Answer send(final long request, final SmpRequest.SendPack swap) {
        final @Nullable UUID offerId = swap.offerId();
        final @Nullable UUID mainProtocolId = swap.mainProtocolId();
        final @Nullable Instant deadline = swap.deadline();
        if (!permitOpen.get() || offerId == null || mainProtocolId == null || deadline == null) {
            return Answer.refused(ServerRefusal.PACK_OFFER_STALE.with());
        }
        final Instant now = clock.instant();
        if (!isFreshForGeneration(swap, offerId, deadline, now)) {
            offers.refuseOfferZeroProved(offerId, ServerRefusal.PACK_OFFER_STALE.name(), now);
            return Answer.refused(ServerRefusal.PACK_OFFER_STALE.with());
        }
        if (offers.hasUnknownAudienceGuard()) {
            offers.refuseOfferZeroProved(offerId, ServerRefusal.PACK_OFFER_GUARDED.name(), now);
            return Answer.refused(ServerRefusal.PACK_OFFER_GUARDED.with());
        }
        if (!offers.claimOffer(offerId, generation, now)) {
            offers.refuseOfferZeroProved(offerId, ServerRefusal.PACK_OFFER_STALE.name(), now);
            return Answer.refused(ServerRefusal.PACK_OFFER_STALE.with());
        }
        return dispatchClaimed(request, swap, offerId, mainProtocolId, deadline);
    }

    private boolean isFreshForGeneration(
            final SmpRequest.SendPack swap, final UUID offerId, final Instant deadline, final Instant now) {
        if (!generation.equals(swap.targetGeneration()) || !now.isBefore(deadline)) {
            return false;
        }
        if (swap.effectVersion() == null || swap.effectVersion() > PackOfferStore.CURRENT_EFFECT_VERSION) {
            return false;
        }
        return offers.hasActiveReservation(offerId, now);
    }

    private Answer dispatchClaimed(
            final long request,
            final SmpRequest.SendPack swap,
            final UUID offerId,
            final UUID mainProtocolId,
            final Instant deadline) {
        final Map<UUID, UUID> snapshot = onMainSessions();
        final Set<UUID> exempt = exemptions.exemptAmong(List.copyOf(snapshot.keySet()));
        final Set<UUID> paused = offers.pausedPlayers();
        final Map<UUID, UUID> eligible = new LinkedHashMap<>();
        snapshot.forEach((playerId, sessionId) -> {
            if (!exempt.contains(playerId) && (!paused.contains(playerId) || holds.holds(playerId, sessionId))) {
                eligible.put(playerId, sessionId);
            }
        });
        if (eligible.isEmpty()) {
            offers.markOfferCompleted(offerId, true, clock.instant());
            settleDoneSync(request);
            return Answer.open();
        }
        offers.recordPossibleRecipientsAndMarkSending(offerId, eligible, clock.instant());
        final ResourcePackRequest pack = buildPackRequest(swap, mainProtocolId);
        mainThread.execute(() -> sendOnMain(request, swap, offerId, mainProtocolId, deadline, eligible, pack));
        return Answer.open();
    }

    private void sendOnMain(
            final long request,
            final SmpRequest.SendPack swap,
            final UUID offerId,
            final UUID mainProtocolId,
            final Instant deadline,
            final Map<UUID, UUID> eligible,
            final ResourcePackRequest pack) {
        if (!permitOpen.get()
                || !generation.equals(swap.targetGeneration())
                || !clock.instant().isBefore(deadline)) {
            dbExecutor.execute(() -> {
                offers.refuseOfferZeroProved(offerId, ServerRefusal.PACK_OFFER_STALE.name(), clock.instant());
                inbox.settle(request, Outcome.refused(ServerRefusal.PACK_OFFER_STALE.with()));
            });
            return;
        }
        final List<UUID> sentPlayers = new ArrayList<>();
        final List<UUID> skippedPlayers = new ArrayList<>();
        for (final Map.Entry<UUID, UUID> entry : eligible.entrySet()) {
            final UUID uuid = entry.getKey();
            final UUID expectedSession = entry.getValue();
            final Player player = plugin.getServer().getPlayer(uuid);
            if (player == null || !expectedSession.equals(sessions.get(uuid))) {
                skippedPlayers.add(uuid);
                continue;
            }
            holds.hold(uuid, expectedSession, request, offerId, mainProtocolId, swap.mapProtocolId(), System.nanoTime())
                    .ifPresent(this::completeSuperseded);
            player.sendResourcePacks(pack);
            sentPlayers.add(uuid);
        }
        recordDispatchOutcomes(request, offerId, swap, sentPlayers, skippedPlayers);
        if (!sentPlayers.isEmpty()) {
            mainThread.after(HOLD, () -> release(request, offerId));
        }
    }

    private void recordDispatchOutcomes(
            final long request,
            final UUID offerId,
            final SmpRequest.SendPack swap,
            final List<UUID> sentPlayers,
            final List<UUID> skippedPlayers) {
        log.info("pack swap sent: request=" + request + " offer=" + offerId + " players=" + sentPlayers.size()
                + " skipped=" + skippedPlayers.size() + " sha1=" + swap.sha1() + " map_sha1=" + swap.mapSha1());
        dbExecutor.execute(() -> {
            final Instant now = clock.instant();
            for (final UUID skipped : skippedPlayers) {
                offers.markRecipientSkipped(offerId, skipped, now);
            }
            for (final UUID sent : sentPlayers) {
                offers.markRecipientSent(offerId, sent, now);
            }
            if (sentPlayers.isEmpty()) {
                offers.markOfferCompleted(offerId, true, now);
                settleDoneSync(request);
            }
        });
    }

    private static ResourcePackRequest buildPackRequest(final SmpRequest.SendPack swap, final UUID mainProtocolId) {
        final List<ResourcePackInfo> packs = new ArrayList<>();
        packs.add(ResourcePackInfo.resourcePackInfo(mainProtocolId, URI.create(swap.url()), swap.sha1()));
        if (swap.mapUrl() != null && swap.mapSha1() != null && swap.mapProtocolId() != null) {
            packs.add(
                    ResourcePackInfo.resourcePackInfo(swap.mapProtocolId(), URI.create(swap.mapUrl()), swap.mapSha1()));
        }
        return ResourcePackRequest.resourcePackRequest()
                .packs(packs)
                .replace(true)
                .required(true)
                .build();
    }

    private Map<UUID, UUID> onMainSessions() {
        final CompletableFuture<Map<UUID, UUID>> online = new CompletableFuture<>();
        mainThread.execute(() -> {
            final Map<UUID, UUID> snapshot = new LinkedHashMap<>();
            for (final Player player : plugin.getServer().getOnlinePlayers()) {
                final UUID id = player.getUniqueId();
                snapshot.put(id, sessions.computeIfAbsent(id, ignored -> UUID.randomUUID()));
            }
            online.complete(snapshot);
        });
        return online.orTimeout(LIST.toMillis(), TimeUnit.MILLISECONDS).join();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(final PlayerJoinEvent event) {
        sessions.put(event.getPlayer().getUniqueId(), UUID.randomUUID());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onStatus(final PlayerResourcePackStatusEvent event) {
        final UUID playerId = event.getPlayer().getUniqueId();
        final @Nullable UUID sessionId = sessions.get(playerId);
        holds.answer(playerId, sessionId, event.getID(), event.getStatus(), System.nanoTime())
                .ifPresent(answered -> recordReceipt(answered, event.getPlayer().getName(), event.getStatus()));
    }

    private void recordReceipt(final SwapHolds.Answered answered, final String playerName, final Status status) {
        final RecipientState state = receiptState(answered.mainStatus(), answered.mapStatus(), answered.allDone());
        dbExecutor.execute(() -> {
            if (answered.offerId() != null) {
                offers.recordRecipientReceipt(
                        answered.offerId(),
                        answered.player(),
                        state,
                        answered.mainStatus(),
                        answered.mapStatus(),
                        clock.instant());
            }
            if (answered.activeHold() && answered.allDone()) {
                log.info("pack swap answered: request=" + answered.request() + " player=" + playerName + " status="
                        + status + " ms=" + answered.millis());
                if (answered.lastOfRequest()) {
                    if (answered.offerId() != null) {
                        offers.markOfferCompleted(answered.offerId(), false, clock.instant());
                    }
                    settleDoneSync(answered.request());
                }
            }
        });
    }

    static RecipientState receiptState(
            final @Nullable String mainStatus, final @Nullable String mapStatus, final boolean allDone) {
        if (isFailedStatus(mainStatus) || isFailedStatus(mapStatus)) {
            return RecipientState.FAILED;
        }
        if (Status.DECLINED.name().equals(mainStatus) || Status.DECLINED.name().equals(mapStatus)) {
            return RecipientState.DECLINED;
        }
        return allDone ? RecipientState.LOADED : RecipientState.SENT;
    }

    private static boolean isFailedStatus(final @Nullable String status) {
        return Status.FAILED_DOWNLOAD.name().equals(status)
                || Status.INVALID_URL.name().equals(status)
                || Status.FAILED_RELOAD.name().equals(status)
                || Status.DISCARDED.name().equals(status);
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final UUID playerId = event.getPlayer().getUniqueId();
        sessions.remove(playerId);
        holds.leave(playerId)
                .ifPresent(released -> dbExecutor.execute(() -> {
                    if (released.offerId() != null) {
                        offers.recordRecipientReceipt(
                                released.offerId(),
                                released.player(),
                                RecipientState.DISCONNECTED,
                                null,
                                null,
                                clock.instant());
                        if (released.lastOfRequest()) {
                            offers.markOfferCompleted(released.offerId(), false, clock.instant());
                        }
                    }
                    if (released.lastOfRequest()) {
                        settleDoneSync(released.request());
                    }
                }));
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(final PlayerMoveEvent event) {
        final UUID playerId = event.getPlayer().getUniqueId();
        if (holds.holds(playerId, sessions.get(playerId)) && event.hasChangedPosition()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(final EntityDamageEvent event) {
        if (event.getEntity() instanceof final Player player
                && holds.holds(player.getUniqueId(), sessions.get(player.getUniqueId()))) {
            event.setCancelled(true);
        }
    }

    private void release(final long request, final UUID offerId) {
        final List<SwapHolds.Released> released = holds.release(request);
        if (released.isEmpty()) {
            return;
        }
        log.warning("pack swap hold expired: request=" + request + " offer=" + offerId + " players=" + released.size());
        dbExecutor.execute(() -> {
            final Instant now = clock.instant();
            for (final SwapHolds.Released entry : released) {
                offers.recordRecipientReceipt(offerId, entry.player(), RecipientState.TIMED_OUT, null, null, now);
            }
            offers.markOfferCompleted(offerId, false, now);
            settleDoneSync(request);
        });
    }

    private void completeSuperseded(final SwapHolds.Completed superseded) {
        dbExecutor.execute(() -> {
            if (superseded.offerId() != null) {
                offers.markOfferCompleted(superseded.offerId(), false, clock.instant());
            }
            settleDoneSync(superseded.request());
        });
    }

    private void settleDoneSync(final long request) {
        if (inbox.settle(request, Outcome.done(null)).isEmpty()) {
            log.info("pack swap settlement skipped, request no longer running: request=" + request);
        }
    }
}
