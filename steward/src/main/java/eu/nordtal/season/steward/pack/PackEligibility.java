package eu.nordtal.season.steward.pack;

import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.AttemptState;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.ProcessGeneration;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Kind;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.update.UpdateDirectory;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Shared server-derived eligibility rules for manual resource pack applies and failed-build retries.
 * {@code GET /api/pack}, {@code POST /api/updates} ({@code LIVE_SWAP}) and {@code POST /api/pack/build} all evaluate
 * through this single contract.
 */
public final class PackEligibility {

    /** Typed reasons why a resource pack action is currently blocked. */
    public enum BlockReason {
        NO_PUBLISHED_PACK,
        BUILD_RUNNING,
        RUN_OPEN,
        AGENT_UNAVAILABLE,
        SMP_NOT_RUNNING,
        SMP_HELD,
        SMP_GENERATION_MISSING,
        SMP_GENERATION_INCOMPATIBLE,
        RECOVERY_GUARD,
        NO_FAILED_BUILD,
        RETRY_QUEUED
    }

    /** Fresh runtime reading for the SMP container and steward-agent reachability. */
    public record SmpRuntime(boolean agentAvailable, boolean running, boolean held) {}

    /** Eligibility result for applying the current published resource pack to SMP. */
    public record ActionEligibility(boolean eligible, List<BlockReason> reasons) {
        public ActionEligibility {
            reasons = List.copyOf(reasons);
        }
    }

    /** Eligibility result for retrying the latest failed resource pack build. */
    public record RetryEligibility(
            boolean eligible, @Nullable Long failedAttemptId, List<BlockReason> reasons) {
        public RetryEligibility {
            reasons = List.copyOf(reasons);
        }
    }

    private final PublishedPackStore publishedPacks;
    private final PackBuildStore builds;
    private final PackOfferStore offers;
    private final UpdateDirectory updates;
    private final Supplier<SmpRuntime> smpRuntime;

    public PackEligibility(
            final PublishedPackStore publishedPacks,
            final PackBuildStore builds,
            final PackOfferStore offers,
            final UpdateDirectory updates,
            final Supplier<SmpRuntime> smpRuntime) {
        this.publishedPacks = Objects.requireNonNull(publishedPacks, "publishedPacks");
        this.builds = Objects.requireNonNull(builds, "builds");
        this.offers = Objects.requireNonNull(offers, "offers");
        this.updates = Objects.requireNonNull(updates, "updates");
        this.smpRuntime = Objects.requireNonNull(smpRuntime, "smpRuntime");
    }

    /** Returns the current published main resource pack, when one exists. */
    public Optional<PublishedPack> mainPublication() {
        return publishedPacks.read(Kind.MAIN);
    }

    /** Returns the current published optional map pack, when one exists. */
    public Optional<PublishedPack> mapPublication() {
        return publishedPacks.read(Kind.MAP);
    }

    /** Evaluates whether the currently published main pack can be applied to SMP now. */
    public ActionEligibility apply() {
        final SmpRuntime runtime = smpRuntime.get();
        return apply(mainPublication(), openAttempt(builds.currentAttempt()), runtime);
    }

    static Optional<Attempt> openAttempt(final Optional<Attempt> current) {
        return current.filter(
                attempt -> attempt.state() == AttemptState.QUEUED || attempt.state() == AttemptState.BUILDING);
    }

    ActionEligibility apply(
            final Optional<PublishedPack> main, final Optional<Attempt> openAttempt, final SmpRuntime runtime) {
        final List<BlockReason> reasons = new ArrayList<>();
        if (main.isEmpty() || main.get().publicationId() == null) {
            reasons.add(BlockReason.NO_PUBLISHED_PACK);
        }
        if (openAttempt.isPresent()) {
            reasons.add(BlockReason.BUILD_RUNNING);
        }
        if (updates.open().isPresent()) {
            reasons.add(BlockReason.RUN_OPEN);
        }
        if (!runtime.agentAvailable()) {
            reasons.add(BlockReason.AGENT_UNAVAILABLE);
        } else {
            if (runtime.held()) {
                reasons.add(BlockReason.SMP_HELD);
            } else if (!runtime.running()) {
                reasons.add(BlockReason.SMP_NOT_RUNNING);
            }
        }
        final Optional<ProcessGeneration> generation = offers.activeGeneration();
        if (generation.isEmpty()) {
            reasons.add(BlockReason.SMP_GENERATION_MISSING);
        } else if (generation.get().effectVersion() != PackOfferStore.CURRENT_EFFECT_VERSION) {
            reasons.add(BlockReason.SMP_GENERATION_INCOMPATIBLE);
        }
        if (offers.hasUnknownAudienceGuard()) {
            reasons.add(BlockReason.RECOVERY_GUARD);
        }
        return new ActionEligibility(reasons.isEmpty(), reasons);
    }

    /** Evaluates whether the latest failed build attempt can be retried now. */
    public RetryEligibility retry() {
        final SmpRuntime runtime = smpRuntime.get();
        return retry(builds.latestNonQueuedAttempt(), openAttempt(builds.currentAttempt()), runtime);
    }

    RetryEligibility retry(
            final Optional<Attempt> latestNonQueued, final Optional<Attempt> openAttempt, final SmpRuntime runtime) {
        final List<BlockReason> reasons = new ArrayList<>();
        final @Nullable Long failedId = latestNonQueued
                .filter(attempt -> attempt.state() == AttemptState.FAILED)
                .map(Attempt::id)
                .orElse(null);
        if (failedId == null) {
            reasons.add(BlockReason.NO_FAILED_BUILD);
        }
        if (openAttempt.isPresent()) {
            reasons.add(
                    openAttempt.get().state() == AttemptState.QUEUED
                            ? BlockReason.RETRY_QUEUED
                            : BlockReason.BUILD_RUNNING);
        }
        if (!runtime.agentAvailable()) {
            reasons.add(BlockReason.AGENT_UNAVAILABLE);
        }
        return new RetryEligibility(reasons.isEmpty(), failedId, reasons);
    }

    SmpRuntime runtime() {
        return smpRuntime.get();
    }
}
