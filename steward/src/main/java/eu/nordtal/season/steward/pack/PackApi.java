package eu.nordtal.season.steward.pack;

import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.AttemptState;
import eu.nordtal.season.database.pack.PackBuildStore.LaneLease;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.Offer;
import eu.nordtal.season.database.pack.PackOfferStore.OfferState;
import eu.nordtal.season.database.pack.PackOfferStore.Recipient;
import eu.nordtal.season.database.pack.PackOfferStore.RecipientState;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.texts.GameTexts;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The {@code /api/pack} routes: current pack publications, attempts, eligibility, watch attribution and retries. */
public final class PackApi {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private final PackBuildStore builds;
    private final PackOfferStore offers;
    private final PackEligibility eligibility;
    private final Clock clock;

    public PackApi(
            final PackBuildStore builds,
            final PackOfferStore offers,
            final PackEligibility eligibility,
            final Clock clock) {
        this.builds = Objects.requireNonNull(builds, "builds");
        this.offers = Objects.requireNonNull(offers, "offers");
        this.eligibility = Objects.requireNonNull(eligibility, "eligibility");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Authoritative snapshot of resource pack state, eligibility, unresolved offers and optional save watch. */
    public record PackStatus(
            @Nullable Build latest,
            @Nullable Build active,
            @Nullable AttemptView currentAttempt,
            @Nullable PublicationView main,
            @Nullable PublicationView map,
            @Nullable InputErrorView inputError,
            PackEligibility.ActionEligibility apply,
            PackEligibility.RetryEligibility retry,
            List<UnresolvedOffer> unresolvedOffers,
            long countdownSeconds,
            @Nullable WatchResolution watch) {

        public PackStatus {
            unresolvedOffers = List.copyOf(unresolvedOffers);
        }
    }

    /** One diagnostic pack build row, without the inputs it read. */
    public record Build(
            long id,
            PackBuildStore.State state,
            Instant started,
            @Nullable Instant finished,
            @Nullable String sha1,
            @Nullable Long sizeBytes,
            @Nullable Long durationMs,
            @Nullable String error) {

        static Build of(final PackBuildStore.PackBuild build) {
            return new Build(
                    build.id(),
                    build.state(),
                    build.started(),
                    build.finished(),
                    build.sha1(),
                    build.sizeBytes(),
                    build.duration() == null ? null : build.duration().toMillis(),
                    build.error());
        }
    }

    /** Current numbered build attempt from the fenced build lane. */
    public record AttemptView(
            long id,
            AttemptState state,
            Instant startedAt,
            @Nullable Instant finishedAt,
            @Nullable Long publicationId,
            @Nullable String publishedSha1,
            @Nullable String error,
            @Nullable Long retryOf) {

        static AttemptView of(final Attempt attempt) {
            return new AttemptView(
                    attempt.id(),
                    attempt.state(),
                    attempt.startedAt(),
                    attempt.finishedAt(),
                    attempt.publicationId(),
                    attempt.publishedSha1(),
                    attempt.error(),
                    attempt.retryOf());
        }
    }

    /** One published main or map pack; {@code sizeBytes} and {@code builtAt} are omitted when unproven. */
    public record PublicationView(
            long publicationId,
            String sha1,
            String url,
            @Nullable Long sizeBytes,
            @Nullable Instant builtAt,
            boolean legacy) {

        static @Nullable PublicationView of(final PublishedPack publication) {
            if (publication.publicationId() == null) {
                return null;
            }
            final boolean proven = !publication.legacy();
            return new PublicationView(
                    publication.publicationId(),
                    publication.sha1(),
                    publication.url(),
                    proven ? publication.sizeBytes() : null,
                    proven ? publication.builtAt() : null,
                    publication.legacy());
        }
    }

    /** Input-read failure recorded on the build lane separately from failed pack builds. */
    public record InputErrorView(String message, Instant at) {}

    /** Unresolved pack offer keeping players or the SMP pack path paused until investigated. */
    public record UnresolvedOffer(
            UUID offerId,
            @Nullable Long runId,
            String mainSha1,
            @Nullable String mapSha1,
            OfferState state,
            boolean audienceUnknown,
            List<UUID> affectedPlayers,
            Instant createdAt) {

        public UnresolvedOffer {
            affectedPlayers = List.copyOf(affectedPlayers);
        }
    }

    /** Outcome of matching a save transaction id against completed build-attempt snapshots. */
    public enum WatchState {
        PENDING,
        PUBLISHED,
        UNCHANGED,
        FAILED
    }

    /** Save-watcher resolution for one {@code watchXid} query. */
    public record WatchResolution(
            String saveXid,
            WatchState state,
            @Nullable Long attemptId,
            @Nullable Long publicationId,
            @Nullable String sha1,
            boolean changed,
            @Nullable String error) {}

    /** Optional body of {@code POST /api/pack/build} identifying the failed attempt being retried. */
    public record RetryAsk(@Nullable Long failedAttemptId) {}

    /** Response of {@code POST /api/pack/build}. */
    public record RetryQueued(long attemptId) {}

    /** Returns how the builds and offers stand now, as the live stream reads it. */
    public PackStatus read() {
        return read(null, null);
    }

    /** Returns pack status with optional save-attribution watch resolution for {@code watchXid}. */
    public PackStatus read(final @Nullable String watchXid, final @Nullable String observedSha1) {
        final @Nullable Build latest =
                builds.recent(1).stream().findFirst().map(Build::of).orElse(null);
        final @Nullable Build active = builds.active().map(Build::of).orElse(null);
        final Optional<PublishedPack> main = eligibility.mainPublication();
        final Optional<PublishedPack> map = eligibility.mapPublication();
        final Optional<Attempt> latestAttempt = builds.currentAttempt();
        final Optional<Attempt> openAttempt = PackEligibility.openAttempt(latestAttempt);
        final Optional<Attempt> latestNonQueued = builds.latestNonQueuedAttempt();
        final PackEligibility.SmpRuntime runtime = eligibility.runtime();
        final Optional<LaneLease> lane = builds.lane();
        final @Nullable InputErrorView inputError = lane.filter(
                        state -> state.inputError() != null && state.inputErrorAt() != null)
                .map(state -> new InputErrorView(
                        Objects.requireNonNull(state.inputError()), Objects.requireNonNull(state.inputErrorAt())))
                .orElse(null);
        return new PackStatus(
                latest,
                active,
                latestAttempt.map(AttemptView::of).orElse(null),
                main.map(PublicationView::of).orElse(null),
                map.map(PublicationView::of).orElse(null),
                inputError,
                eligibility.apply(main, openAttempt, runtime),
                eligibility.retry(latestNonQueued, openAttempt, runtime),
                unresolvedOffers(),
                UpdateDirectory.UPDATE_COUNTDOWN.toSeconds(),
                resolveWatch(watchXid, observedSha1));
    }

    private List<UnresolvedOffer> unresolvedOffers() {
        final List<Offer> unresolved = offers.unresolvedOffers();
        if (unresolved.isEmpty()) {
            return List.of();
        }
        final Map<UUID, List<Recipient>> recipients =
                offers.recipientsForOffers(unresolved.stream().map(Offer::id).toList());
        return unresolved.stream()
                .map(offer -> new UnresolvedOffer(
                        offer.id(),
                        offer.runId(),
                        offer.mainSha1(),
                        offer.mapSha1(),
                        offer.state(),
                        offer.audienceUnknown(),
                        recipients.getOrDefault(offer.id(), List.of()).stream()
                                .filter(r -> r.state() == RecipientState.POSSIBLE || r.state() == RecipientState.SENT)
                                .map(Recipient::playerUuid)
                                .toList(),
                        offer.createdAt()))
                .toList();
    }

    private @Nullable WatchResolution resolveWatch(
            final @Nullable String watchXid, final @Nullable String observedSha1) {
        if (watchXid == null || watchXid.isBlank()) {
            return null;
        }
        final Optional<Attempt> covering = builds.coveringAttempt(watchXid.trim());
        if (covering.isEmpty()) {
            return new WatchResolution(watchXid.trim(), WatchState.PENDING, null, null, null, false, null);
        }
        final Attempt attempt = covering.get();
        return switch (attempt.state()) {
            case QUEUED, BUILDING ->
                new WatchResolution(watchXid.trim(), WatchState.PENDING, attempt.id(), null, null, false, null);
            case PUBLISHED -> {
                final boolean changed = attempt.publishedSha1() != null
                        && !attempt.publishedSha1().equalsIgnoreCase(observedSha1);
                yield new WatchResolution(
                        watchXid.trim(),
                        WatchState.PUBLISHED,
                        attempt.id(),
                        attempt.publicationId(),
                        attempt.publishedSha1(),
                        changed,
                        null);
            }
            case UNCHANGED ->
                new WatchResolution(watchXid.trim(), WatchState.UNCHANGED, attempt.id(), null, null, false, null);
            case FAILED ->
                new WatchResolution(
                        watchXid.trim(), WatchState.FAILED, attempt.id(), null, null, false, attempt.error());
            case SUPERSEDED ->
                new WatchResolution(watchXid.trim(), WatchState.PENDING, attempt.id(), null, null, false, null);
        };
    }

    void status(final Context ctx) {
        ctx.json(read(ctx.queryParam("watchXid"), ctx.queryParam("observedSha1")));
    }

    /** Queues an idempotent retry for the latest failed build attempt when retry eligibility allows it. */
    void again(final Context ctx) {
        final @Nullable RetryAsk body = ctx.body().isBlank() ? null : ctx.bodyAsClass(RetryAsk.class);
        final @Nullable Long requestedId = body == null ? null : body.failedAttemptId();
        final Optional<Attempt> openAttempt = PackEligibility.openAttempt(builds.currentAttempt());
        if (openAttempt.isPresent() && openAttempt.get().retryOf() != null) {
            if (requestedId == null || requestedId.equals(openAttempt.get().retryOf())) {
                ctx.status(202).json(new RetryQueued(openAttempt.get().id()));
                return;
            }
            throw new RequestRefused(
                    409,
                    ANSWER.packRetryUnavailable(GameTexts.PackBlockReason.FAILED_ATTEMPT_SUPERSEDED),
                    "PACK_RETRY_UNAVAILABLE",
                    false);
        }
        final PackEligibility.RetryEligibility retry = eligibility.retry();
        if (!retry.eligible() || retry.failedAttemptId() == null) {
            final GameTexts.PackBlockReason reason = retry.reasons().isEmpty()
                    ? GameTexts.PackBlockReason.NO_FAILED_BUILD
                    : toTextReason(retry.reasons().getFirst());
            throw new RequestRefused(409, ANSWER.packRetryUnavailable(reason), "PACK_RETRY_UNAVAILABLE", false);
        }
        if (requestedId != null && !requestedId.equals(retry.failedAttemptId())) {
            throw new RequestRefused(
                    409,
                    ANSWER.packRetryUnavailable(GameTexts.PackBlockReason.FAILED_ATTEMPT_SUPERSEDED),
                    "PACK_RETRY_UNAVAILABLE",
                    false);
        }
        final Optional<Long> queued = builds.requestRetry(retry.failedAttemptId());
        if (queued.isEmpty()) {
            throw new RequestRefused(
                    409,
                    ANSWER.packRetryUnavailable(GameTexts.PackBlockReason.FAILED_ATTEMPT_SUPERSEDED),
                    "PACK_RETRY_UNAVAILABLE",
                    false);
        }
        ctx.status(202).json(new RetryQueued(queued.get()));
    }

    /** Clears an operator-investigated uncertain pack offer recovery guard. */
    void resolveOffer(final Context ctx) {
        final String raw = ctx.pathParam("id");
        final UUID offerId;
        try {
            offerId = UUID.fromString(raw);
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse(raw + " is not a pack offer id");
        }
        final PackOfferStore.Offer offer =
                offers.offer(offerId).orElseThrow(() -> new RequestRefused(404, ANSWER.noPackOffer(raw)));
        offers.resolveOffer(offerId, clock.instant());
        Journaling.line(ctx, null, new eu.nordtal.season.database.JournalDetail.PackOfferResolved(offer.runId()));
        ctx.json(read());
    }

    /** Converts a domain eligibility block reason into its message-spec enum counterpart. */
    public static GameTexts.PackBlockReason toTextReason(final PackEligibility.BlockReason reason) {
        return GameTexts.PackBlockReason.valueOf(reason.name());
    }

    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/pack", this::status, Gate.KEY_HELD);
        cfg.routes.post("/api/pack/build", this::again, Gate.KEY_HELD, Unjournaled.RETRY);
        cfg.routes.post(
                "/api/pack/offers/{id}/resolve",
                this::resolveOffer,
                Gate.KEY_HELD,
                Journaled.as(JournalAction.RESOLVE_PACK_OFFER));
    }
}
