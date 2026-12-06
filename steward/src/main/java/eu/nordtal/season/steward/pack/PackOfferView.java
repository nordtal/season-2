package eu.nordtal.season.steward.pack;

import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.Offer;
import eu.nordtal.season.database.pack.PackOfferStore.OfferState;
import eu.nordtal.season.database.pack.PackOfferStore.Recipient;
import eu.nordtal.season.database.pack.PackOfferStore.RecipientState;
import eu.nordtal.season.database.update.UpdateDirectory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Exact pack offer details and observed outcomes attached to a {@code LIVE_SWAP} run in run detail and journal. */
public record PackOfferView(
        StewardRequest.LiveSwap.Source source,
        @Nullable Long targetPublicationId,
        @Nullable String targetSha1,
        @Nullable UUID offerId,
        @Nullable String mainSha1,
        @Nullable String mapSha1,
        @Nullable OfferState state,
        @Nullable String refusalReason,
        boolean zeroOfferProved,
        boolean audienceUnknown,
        int sentCount,
        int loadedCount,
        int failedCount,
        int unresolvedCount,
        List<UUID> affectedPlayers) {

    public PackOfferView {
        affectedPlayers = List.copyOf(affectedPlayers);
    }

    /** Builds the offer view for one {@code LIVE_SWAP} run, or {@code null} when neither request nor offer exists. */
    public static @Nullable PackOfferView forRun(
            final long runId, final UpdateDirectory updates, final PackOfferStore offers) {
        final StewardRequest.@Nullable LiveSwap swap = updates.requestOf(runId)
                .filter(StewardRequest.LiveSwap.class::isInstance)
                .map(StewardRequest.LiveSwap.class::cast)
                .orElse(null);
        final Optional<Offer> offer = offers.offerForRun(runId);
        if (swap == null && offer.isEmpty()) {
            return null;
        }
        final List<Recipient> recipients =
                offer.map(value -> offers.recipients(value.id())).orElse(List.of());
        return assemble(swap, offer.orElse(null), recipients);
    }

    /** Builds offer views for a batch of {@code LIVE_SWAP} run ids in minimal queries. */
    public static Map<Long, PackOfferView> forRuns(
            final Collection<Long> runIds, final UpdateDirectory updates, final PackOfferStore offers) {
        if (runIds.isEmpty()) {
            return Map.of();
        }
        final Map<Long, Offer> byRun = offers.offersForRuns(runIds);
        final List<UUID> offerIds = byRun.values().stream().map(Offer::id).toList();
        final Map<UUID, List<Recipient>> recipientsByOffer = offers.recipientsForOffers(offerIds);
        final Map<Long, PackOfferView> views = new LinkedHashMap<>();
        for (final long runId : runIds) {
            final StewardRequest.@Nullable LiveSwap swap = updates.requestOf(runId)
                    .filter(StewardRequest.LiveSwap.class::isInstance)
                    .map(StewardRequest.LiveSwap.class::cast)
                    .orElse(null);
            final @Nullable Offer offer = byRun.get(runId);
            if (swap == null && offer == null) {
                continue;
            }
            final List<Recipient> recipients =
                    offer == null ? List.of() : recipientsByOffer.getOrDefault(offer.id(), List.of());
            views.put(runId, assemble(swap, offer, recipients));
        }
        return views;
    }

    private static PackOfferView assemble(
            final StewardRequest.@Nullable LiveSwap swap,
            final @Nullable Offer offer,
            final List<Recipient> recipients) {
        int sent = 0;
        int loaded = 0;
        int failed = 0;
        int unresolved = 0;
        final List<UUID> affected = new ArrayList<>();
        for (final Recipient recipient : recipients) {
            final RecipientState state = recipient.state();
            if (state != RecipientState.SKIPPED && state != RecipientState.POSSIBLE) {
                sent++;
            }
            switch (state) {
                case LOADED -> loaded++;
                case DECLINED, FAILED, DISCONNECTED, TIMED_OUT -> failed++;
                case POSSIBLE, SENT -> {
                    unresolved++;
                    affected.add(recipient.playerUuid());
                }
                case SKIPPED -> {}
            }
        }
        final StewardRequest.LiveSwap.Source source =
                offer != null ? offer.source() : swap != null ? swap.source() : StewardRequest.LiveSwap.Source.LEGACY;
        final @Nullable Long targetPubId =
                swap != null ? swap.targetPublicationId() : offer == null ? null : offer.mainPublicationId();
        final @Nullable String targetSha1 = swap != null ? swap.targetSha1() : offer == null ? null : offer.mainSha1();
        return new PackOfferView(
                source,
                targetPubId,
                targetSha1,
                offer == null ? null : offer.id(),
                offer == null ? null : offer.mainSha1(),
                offer == null ? null : offer.mapSha1(),
                offer == null ? null : offer.state(),
                offer == null ? null : offer.refusalReason(),
                offer != null && offer.zeroOfferProved(),
                offer != null && offer.audienceUnknown(),
                sent,
                loaded,
                failed,
                unresolved,
                affected);
    }
}
