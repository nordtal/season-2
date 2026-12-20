package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.time.Backoff;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.HandoffResult;
import eu.nordtal.season.database.pack.PackOfferStore.Offer;
import eu.nordtal.season.database.pack.PackOfferStore.OfferState;
import eu.nordtal.season.database.pack.PackOfferStore.ProcessGeneration;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Kind;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.internalapi.agent.RuntimeResult;
import eu.nordtal.season.internalapi.agent.Topology;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * A live swap: verifies target main publication, counts down, then atomically hands off an exact offer to SMP.
 * Selects and reserves the latest eligible optional map pack at handoff after the countdown.
 */
@Slf4j
final class LiveSwap {

    /** Main resource pack artefact name in run steps. */
    static final String ARTEFACT = "resource-pack";

    /** Optional map pack artefact name in run steps. */
    static final String MAP_ARTEFACT = "map-pack";

    /** How long SMP has to consume and settle a pack offer request. */
    static final Duration PATIENCE = Duration.ofMinutes(3);

    /** Bounded shelf retention window for offered artifacts while Paper processes and clients download them. */
    static final Duration RESERVATION_TTL = Duration.ofMinutes(15);

    private static final Backoff POLL = Backoff.fixed(Duration.ofMillis(200));

    private LiveSwap() {}

    /** Carries the swap out within the planner, since nothing stops, and answers with how it ended. */
    static Kinds.Planned carryOut(
            final Runner runner, final UpdateRequest request, final Consumer<RunStage> progress, final Steps record) {
        final String smp = Topology.SMP;
        final PublishedPackStore packs = PublishedPackStore.using(runner.database.dataSource());
        final PackOfferStore offers = PackOfferStore.using(runner.database.dataSource());
        final StewardRequest.LiveSwap payload = payloadOf(runner, request.id());

        final @Nullable PublishedPack main = packs.read(Kind.MAIN).orElse(null);
        final Kinds.@Nullable Planned preflight = preflight(runner, offers, payload, main, smp, record);
        if (preflight != null) {
            return preflight;
        }
        final PublishedPack approved = Objects.requireNonNull(main);
        final @Nullable Long expectedPubId =
                payload.targetPublicationId() != null ? payload.targetPublicationId() : approved.publicationId();
        final String expectedSha1 = payload.targetSha1() != null ? payload.targetSha1() : approved.sha1();

        if (!runner.countDownInPlace(request.id(), UpdateDirectory.UPDATE_COUNTDOWN, progress, record)) {
            return Kinds.Planned.outcome(Runner.cancelled());
        }
        progress.accept(RunStage.INSTALLING);
        return handoffAndWait(runner, request, offers, payload, expectedPubId, expectedSha1, smp, record);
    }

    private static Kinds.@Nullable Planned preflight(
            final Runner runner,
            final PackOfferStore offers,
            final StewardRequest.LiveSwap payload,
            final @Nullable PublishedPack main,
            final String smp,
            final Steps record) {
        if (main == null) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.SKIPPED, RunStep.Reason.UNKNOWN);
            return Kinds.Planned.outcome(Outcome.at(RunStage.NOTHING_TO_DO));
        }
        if (!matchesTarget(main, payload)) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.FAILED, RunStep.Reason.PACK_CHANGED);
            return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
        }
        if (runner.directory.isHeld(smp)) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.SKIPPED, RunStep.Reason.HELD);
            return Kinds.Planned.outcome(Outcome.at(RunStage.NOTHING_TO_DO));
        }
        final RuntimeResult runtime = runner.containers.runtime();
        final boolean smpRunning = runtime.service(smp)
                .map(state -> "running".equalsIgnoreCase(state.status()))
                .orElse(false);
        if (!smpRunning) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.SKIPPED, RunStep.Reason.NO_CONTAINER);
            return Kinds.Planned.outcome(Outcome.at(RunStage.NOTHING_TO_DO));
        }
        if (offers.hasUnknownAudienceGuard()) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.FAILED, RunStep.Reason.RECOVERY_GUARD);
            return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
        }
        final Optional<ProcessGeneration> generation = offers.activeGeneration();
        if (generation.isEmpty()) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.FAILED, RunStep.Reason.NOT_HEALTHY);
            return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
        }
        if (generation.get().effectVersion() < PackOfferStore.CURRENT_EFFECT_VERSION) {
            record.ended(RunStep.Kind.SCOPE, smp, RunStep.Outcome.FAILED, RunStep.Reason.PROTOCOL_MISMATCH);
            return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
        }
        return null;
    }

    private static Kinds.Planned handoffAndWait(
            final Runner runner,
            final UpdateRequest request,
            final PackOfferStore offers,
            final StewardRequest.LiveSwap payload,
            final @Nullable Long expectedPubId,
            final String expectedSha1,
            final String smp,
            final Steps record) {
        final Inbox<SmpRequest> smpInbox = Inbox.over(runner.database.dataSource(), SmpRequest.TABLE);
        final HandoffResult handoff = offers.enqueueOffer(
                request.id(),
                payload.source(),
                expectedPubId,
                expectedSha1,
                PATIENCE,
                RESERVATION_TTL,
                runner.waiting.now(),
                Actor.STEWARD,
                smpInbox);
        return switch (handoff.status()) {
            case PACK_CHANGED -> failInstall(record, smp, RunStep.Reason.PACK_CHANGED);
            case RECOVERY_GUARD -> failInstall(record, smp, RunStep.Reason.RECOVERY_GUARD);
            case NO_GENERATION -> failInstall(record, smp, RunStep.Reason.NOT_HEALTHY);
            case UNSUPPORTED_EFFECT_VERSION -> failInstall(record, smp, RunStep.Reason.PROTOCOL_MISMATCH);
            case ENQUEUED, ALREADY_ENQUEUED ->
                awaitOffer(
                        runner,
                        request,
                        offers,
                        smpInbox,
                        Objects.requireNonNull(handoff.offer()),
                        Objects.requireNonNull(handoff.inboxRequestId()),
                        smp,
                        record);
        };
    }

    private static Kinds.Planned awaitOffer(
            final Runner runner,
            final UpdateRequest request,
            final PackOfferStore offers,
            final Inbox<SmpRequest> smpInbox,
            final Offer offer,
            final long smpRequestId,
            final String smp,
            final Steps record) {
        final Steps.Step install =
                record.begin(RunStep.Kind.INSTALL, smp).change(ARTEFACT, null, offer.mainSha1(), null);
        if (offer.mapSha1() != null) {
            install.change(MAP_ARTEFACT, null, offer.mapSha1(), null);
        }
        final Optional<Request<SmpRequest>> answer = runner.waiting.until(
                () -> smpInbox.find(smpRequestId)
                        .filter(row -> row.status() != InboxStatus.PENDING && row.status() != InboxStatus.RUNNING),
                PATIENCE,
                POLL);
        if (answer.isEmpty()) {
            return handleTimeout(runner, request, offers, smpInbox, offer, smpRequestId, install);
        }
        if (answer.get().status() != InboxStatus.DONE) {
            return handleRefusalOrFailure(request, answer.get(), install);
        }
        install.done();
        log.info(
                "live swap completed: request={} offer={} sha1={} mapSha1={}",
                request.id(),
                offer.id(),
                offer.mainSha1(),
                offer.mapSha1());
        return Kinds.Planned.outcome(Outcome.at(RunStage.DONE));
    }

    private static Kinds.Planned handleTimeout(
            final Runner runner,
            final UpdateRequest request,
            final PackOfferStore offers,
            final Inbox<SmpRequest> smpInbox,
            final Offer offer,
            final long smpRequestId,
            final Steps.Step install) {
        final boolean cancelledPending = smpInbox.cancel(smpRequestId, null).isPresent();
        final Optional<Offer> latest = offers.offer(offer.id());
        if (cancelledPending && latest.map(Offer::state).orElse(OfferState.QUEUED) == OfferState.QUEUED) {
            offers.refuseOfferZeroProved(offer.id(), ServerRefusal.PACK_OFFER_STALE.name(), runner.waiting.now());
        } else if (latest.isPresent()
                && (latest.get().state() == OfferState.CLAIMED || latest.get().state() == OfferState.SENDING)) {
            final boolean unknown = offers.recipients(offer.id()).isEmpty();
            offers.markOfferUncertain(offer.id(), unknown, runner.waiting.now());
        }
        log.warn(
                "live swap unanswered by smp: request={} offer={} sha1={}", request.id(), offer.id(), offer.mainSha1());
        install.failed(RunStep.Reason.NOT_HEALTHY);
        return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
    }

    private static Kinds.Planned handleRefusalOrFailure(
            final UpdateRequest request, final Request<SmpRequest> answer, final Steps.Step install) {
        final boolean guarded = answer.refusal()
                .map(refusal -> refusal.reason() == ServerRefusal.PACK_OFFER_GUARDED)
                .orElse(false);
        log.warn("live swap refused by smp: request={} status={}", request.id(), answer.status());
        install.failed(guarded ? RunStep.Reason.RECOVERY_GUARD : RunStep.Reason.REFUSED);
        return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
    }

    private static Kinds.Planned failInstall(final Steps record, final String smp, final RunStep.Reason reason) {
        record.ended(RunStep.Kind.INSTALL, smp, RunStep.Outcome.FAILED, reason);
        return Kinds.Planned.outcome(Outcome.at(RunStage.FAILED));
    }

    private static boolean matchesTarget(final PublishedPack main, final StewardRequest.LiveSwap payload) {
        if (payload.targetPublicationId() != null
                && !payload.targetPublicationId().equals(main.publicationId())) {
            return false;
        }
        return payload.targetSha1() == null || payload.targetSha1().equals(main.sha1());
    }

    private static StewardRequest.LiveSwap payloadOf(final Runner runner, final long runId) {
        return runner.directory
                .requestOf(runId)
                .filter(StewardRequest.LiveSwap.class::isInstance)
                .map(StewardRequest.LiveSwap.class::cast)
                .orElseGet(StewardRequest.LiveSwap::new);
    }
}
