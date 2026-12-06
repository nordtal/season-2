package eu.nordtal.season.internalapi.agent;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.internalapi.agent.AgentWire.Message;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Wire records for shared update previews and execution preconditions. */
public final class UpdatePreviewWire {

    private UpdatePreviewWire() {}

    /** Whether every source and registry reading for the evaluated scope completed. */
    public enum Coverage {
        COMPLETE,
        INCOMPLETE
    }

    /** Which planner category a previewed work item belongs to. */
    public enum WorkKind {
        ARTIFACT,
        SERVER_JAR,
        RETIRE_PLUGIN,
        IMAGE,
        FOREIGN_IMAGE,
        AGENT_IMAGE,
        RESOURCE_PACK,
        RELEASE
    }

    /** Whether a previewed work item can proceed, needs replacement confirmation, is held or is blocked. */
    public enum Disposition {
        READY,
        NEEDS_REPLACEMENT_CONFIRMATION,
        HELD,
        BLOCKED
    }

    /** Typed reason preventing a previewed work item from proceeding. */
    public enum BlockingReason {
        ADMINISTRATIVE_HOLD,
        SIBLING_LOOKUP_FAILURE,
        OLDER_RELEASE,
        REGISTRY_UNAVAILABLE
    }

    /** Whether a local build that an update would overwrite is a jar on disk or a container image. */
    public enum LocalTargetKind {
        JAR,
        IMAGE
    }

    /**
     * One build made on this host that the evaluated plan would replace, pinned to its exact content identity.
     *
     * @param installedDigest SHA-256 hex digest of the installed local jar bytes, or the Docker image ID
     * @param proposedDigest checksum or registry digest of the proposed replacement when known
     */
    public record LocalReplacement(
            LocalTargetKind targetKind,
            String service,
            String artifact,
            String installed,
            @Nullable String installedDigest,
            @Nullable String proposed,
            @Nullable String proposedDigest) {}

    /**
     * One proposed or blocked work item in an {@link AgentWire.UpdatePreview}.
     *
     * @param workKey stable identity joining planner and resolver rows
     * @param lookupStatus matching resolver status when backed by a lookup row, else {@code null}
     */
    public record PreviewItem(
            String workKey,
            WorkKind kind,
            @Nullable String service,
            String artifact,
            @Nullable String installed,
            @Nullable String installedDigest,
            @Nullable String proposed,
            @Nullable String proposedFileName,
            @Nullable String proposedDigest,
            Disposition disposition,
            List<BlockingReason> blockingReasons,
            @Nullable LocalReplacement localReplacement,
            @Nullable String lookupStatus,
            @Nullable Message reason) {

        public PreviewItem {
            blockingReasons = blockingReasons == null ? List.of() : List.copyOf(blockingReasons);
        }
    }

    /**
     * One typed planner or resolver diagnostic finding with its affected work keys.
     *
     * @param sourceFailure true only when this finding represents an explicit upstream source failure
     */
    public record PreviewFinding(
            @Nullable String service,
            List<String> workKeys,
            String outcome,
            @Nullable String reason,
            boolean sourceFailure,
            @Nullable Message message) {

        public PreviewFinding {
            workKeys = workKeys == null ? List.of() : List.copyOf(workKeys);
        }
    }

    /** Why an update submission's precondition did not match the freshly evaluated plan. */
    public enum PreconditionConflictReason {
        PLAN_CHANGED,
        LOCAL_REPLACEMENT_CHANGED,
        LOCAL_REPLACEMENT_CONFIRMATION_REQUIRED,
        NO_ELIGIBLE_WORK,
        INVALID_PRECONDITION
    }

    /** Request sent by Steward to verify and reserve an update precondition on steward-agent before enqueue. */
    public record PreconditionCheck(List<String> scope, String precondition, boolean replaceLocal, Actor actor) {

        public PreconditionCheck {
            scope = scope == null ? List.of() : List.copyOf(scope);
        }
    }

    /** Outcome of verifying a precondition against a fresh plan evaluation on steward-agent. */
    public record PreconditionResult(
            boolean matched,
            @Nullable String token,
            @Nullable PreconditionConflictReason conflictReason,
            @Nullable String detail,
            AgentWire.UpdatePreview preview) {}

    /** Returns a copy of {@code preview} stamped with Steward's resolver and preview revisions. */
    public static AgentWire.UpdatePreview withRevisions(
            final AgentWire.UpdatePreview preview,
            final String resolverRevision,
            final @Nullable String previewRevision) {
        return new AgentWire.UpdatePreview(
                preview.scope(),
                preview.evaluatedAt(),
                preview.resolvedAt(),
                resolverRevision,
                previewRevision,
                preview.seasonTag(),
                preview.seasonPrerelease(),
                preview.coverage(),
                preview.hasWork(),
                preview.hasFailures(),
                preview.precondition(),
                preview.items(),
                preview.changes(),
                preview.findings(),
                preview.steps(),
                preview.localReplacements());
    }
}
