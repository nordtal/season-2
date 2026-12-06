package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.UpdateStatus;
import org.jspecify.annotations.Nullable;

/**
 * The result of one request: the status and the stage it ended in. Its steps say the rest.
 *
 * @param status DONE or FAILED, or RUNNING for a run that a one-shot steward-agent settles
 * @param swapsPack whether a live swap follows once the row is settled, because the run changed only the pack
 * @param swapPublicationId optional exact main publication id for the follow-up live swap
 * @param swapSha1 optional exact main SHA-1 for the follow-up live swap
 */
public record Outcome(
        UpdateStatus status,
        RunStage stage,
        boolean swapsPack,
        @Nullable Long swapPublicationId,
        @Nullable String swapSha1) {

    Outcome(final UpdateStatus status, final RunStage stage) {
        this(status, stage, false, null, null);
    }

    Outcome(final UpdateStatus status, final RunStage stage, final boolean swapsPack) {
        this(status, stage, swapsPack, null, null);
    }

    /** Ends a run at this stage, which fails it when the stage is {@code FAILED}. */
    static Outcome at(final RunStage stage) {
        return new Outcome(stage == RunStage.FAILED ? UpdateStatus.FAILED : UpdateStatus.DONE, stage);
    }

    static Outcome failed() {
        return at(RunStage.FAILED);
    }

    static Outcome handedOver() {
        return new Outcome(UpdateStatus.RUNNING, RunStage.RESOLVING);
    }

    /** Returns this outcome followed by a live swap, unless the run was cancelled or handed over. */
    Outcome swappingPack() {
        return swappingPack(null, null);
    }

    /** Returns this outcome followed by a live swap bound to {@code publicationId} and {@code sha1}. */
    Outcome swappingPack(final @Nullable Long publicationId, final @Nullable String sha1) {
        return isHandedOver() || stage == RunStage.CANCELLED
                ? this
                : new Outcome(status, stage, true, publicationId, sha1);
    }

    boolean isHandedOver() {
        return status == UpdateStatus.RUNNING;
    }
}
