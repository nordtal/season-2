package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.update.RunLines;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Shared read-only update planner used by both {@code GET /api/plan/preview} and {@link Kinds#update}.
 *
 * Computes eligible work, holds, diagnostics, local replacements and a canonical precondition without side effects.
 */
public final class UpdatePlanner {

    private UpdatePlanner() {}

    /**
     * Full evaluated planning snapshot shared between read-only previews and execution-time precondition checks.
     */
    public record Evaluation(
            AgentWire.UpdatePreview preview,
            UpdatePlan unheldPlan,
            Work planned,
            List<String> foreign,
            Release.Standing standing,
            List<UpdatePreviewWire.LocalReplacement> localReplacements,
            @Nullable String ownVersion,
            List<String> holds,
            List<Work.Finding> missingSecrets) {

        public Evaluation {
            holds = holds == null ? List.of() : List.copyOf(holds);
            missingSecrets = missingSecrets == null ? List.of() : List.copyOf(missingSecrets);
        }

        /** Returns whether at least one preview item is eligible to run (with or without local-build confirmation). */
        public boolean hasEligibleWork() {
            return preview.items().stream()
                    .anyMatch(item -> item.disposition() == UpdatePreviewWire.Disposition.READY
                            || item.disposition() == UpdatePreviewWire.Disposition.NEEDS_REPLACEMENT_CONFIRMATION);
        }
    }

    /** Evaluates the read-only update plan from live agent dependencies without side effects. */
    public static Evaluation evaluateLive(
            final eu.nordtal.season.stewardagent.config.RunSpec config,
            final eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec environment,
            final ContainerOps containers,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final List<String> scope,
            final List<String> holds,
            final List<String> resting,
            final Instant evaluatedAt,
            final boolean freshLocalDigests) {
        final AgentWire.Topology topology = containers.topology();
        final ImageResult images = containers.images();
        final UpdatePlan fullPlan = Runs.resolve(config, environment, topology, plugins);
        final List<Work.Finding> missingSecrets = MissingSecrets.of(containers, topology, scope, holds);
        final Map<String, Map<String, String>> freshDigests = freshLocalDigests
                ? PreconditionStore.freshLocalJarDigests(environment.volumesRoot(), images)
                : Map.of();
        return evaluate(
                fullPlan,
                images,
                topology,
                scope,
                holds,
                resting,
                missingSecrets,
                Release.ownVersion(),
                evaluatedAt,
                resolverRevisionOf(fullPlan),
                freshDigests);
    }

    /** Evaluates the read-only update plan for {@code scope} using real release, image, hold and secret inputs. */
    public static Evaluation evaluate(
            final UpdatePlan fullPlan,
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> resting,
            final List<Work.Finding> missingSecrets,
            final @Nullable String ownVersion,
            final Instant evaluatedAt,
            final String resolverRevision,
            final Map<String, Map<String, String>> freshJarDigests) {
        final List<String> normalizedScope = scope.stream().distinct().toList();
        final UpdatePlan scopedPlan = fullPlan.onlyServices(normalizedScope);
        final UpdatePlan unheldPlan = scopedPlan.withoutServices(holds);
        final Work planned = ForeignImages.withImages(Work.of(unheldPlan), images, topology, normalizedScope)
                .without(holds)
                .with(missingSecrets);
        final Work stepWork = ForeignImages.withImages(Work.of(scopedPlan), images, topology, normalizedScope)
                .without(holds)
                .with(missingSecrets);
        final List<String> foreignAll = ForeignImages.foreign(topology);
        final List<String> foreign = Kinds.renewed(
                ForeignImages.staleForeign(topology, images),
                normalizedScope,
                Stream.concat(holds.stream(), resting.stream()).toList());
        final Release.Standing standing = Release.of(unheldPlan.seasonTag(), ownVersion);
        final List<UpdatePreviewWire.LocalReplacement> localReplacements = LocalBuilds.replacements(
                images,
                unheldPlan,
                planned,
                foreign,
                standing == Release.Standing.NEWER,
                normalizedScope,
                holds,
                freshJarDigests);
        final List<UpdatePreviewWire.PreviewItem> items = buildItems(
                scopedPlan,
                images,
                topology,
                normalizedScope,
                holds,
                foreignAll,
                standing,
                ownVersion,
                localReplacements);
        final List<UpdatePreviewWire.PreviewFinding> findings =
                buildFindings(scopedPlan, images, topology, normalizedScope, missingSecrets, standing);
        final AgentWire.UpdatePreview preview = assemblePreview(
                fullPlan,
                scopedPlan,
                unheldPlan,
                stepWork,
                images,
                normalizedScope,
                holds,
                standing,
                ownVersion,
                evaluatedAt,
                resolverRevision,
                items,
                findings,
                localReplacements);
        return new Evaluation(
                preview, unheldPlan, planned, foreign, standing, localReplacements, ownVersion, holds, missingSecrets);
    }

    private static AgentWire.UpdatePreview assemblePreview(
            final UpdatePlan fullPlan,
            final UpdatePlan scopedPlan,
            final UpdatePlan unheldPlan,
            final Work planned,
            final ImageResult images,
            final List<String> normalizedScope,
            final List<String> holds,
            final Release.Standing standing,
            final @Nullable String ownVersion,
            final Instant evaluatedAt,
            final String resolverRevision,
            final List<UpdatePreviewWire.PreviewItem> items,
            final List<UpdatePreviewWire.PreviewFinding> findings,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements) {
        final List<AgentWire.PlannedStep> steps =
                buildSteps(unheldPlan, planned, holds, normalizedScope, standing, ownVersion);
        final UpdatePreviewWire.Coverage coverage = coverageOf(scopedPlan, images, normalizedScope, standing);
        final boolean hasFailures = scopedPlan.hasFailures()
                || standing == Release.Standing.OLDER
                || findings.stream().anyMatch(finding -> "FAILED".equals(finding.outcome()));
        final boolean hasWork = items.stream()
                .anyMatch(item -> item.disposition() == UpdatePreviewWire.Disposition.READY
                        || item.disposition() == UpdatePreviewWire.Disposition.NEEDS_REPLACEMENT_CONFIRMATION);
        final String precondition = canonicalPrecondition(
                normalizedScope,
                scopedPlan.seasonTag(),
                scopedPlan.seasonPrerelease(),
                standing,
                coverage,
                items,
                localReplacements,
                findings);
        return new AgentWire.UpdatePreview(
                normalizedScope,
                evaluatedAt,
                fullPlan.resolvedAt(),
                resolverRevision,
                null,
                scopedPlan.seasonTag(),
                scopedPlan.seasonPrerelease(),
                coverage,
                hasWork,
                hasFailures,
                precondition,
                items,
                PlanView.changesOf(scopedPlan),
                findings,
                steps,
                localReplacements);
    }

    /** Returns a deterministic revision string for a resolver snapshot based on its timestamp and material rows. */
    public static String resolverRevisionOf(final UpdatePlan plan) {
        final Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("resolvedAt", plan.resolvedAt().toString());
        canonical.put("seasonTag", plan.seasonTag());
        canonical.put("seasonPrerelease", plan.seasonPrerelease());
        canonical.put("changes", PlanView.changesOf(plan));
        canonical.put("retiring", plan.retiring());
        canonical.put("unclaimed", plan.unclaimed());
        return "res-" + PreconditionHash.sha256(Json.encode(canonical)).substring(0, 16);
    }

    /** Returns the stable work key for a service artefact or whole-stack resource pack. */
    public static String artifactWorkKey(final @Nullable String service, final String artifact) {
        return service == null ? "stack:" + artifact : "artifact:" + service + ":" + artifact;
    }

    /** Returns the stable work key for a service's container image. */
    public static String imageWorkKey(final String service) {
        return "image:" + service;
    }

    private static List<UpdatePreviewWire.PreviewItem> buildItems(
            final UpdatePlan scopedPlan,
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> foreignAll,
            final Release.Standing standing,
            final @Nullable String ownVersion,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements) {
        final List<UpdatePreviewWire.PreviewItem> items = new ArrayList<>();
        final Set<String> seenKeys = new LinkedHashSet<>();
        addArtifactItems(scopedPlan, holds, standing, localReplacements, items, seenKeys);
        addRetiringItems(scopedPlan, holds, standing, items, seenKeys);
        addImageItems(images, topology, scope, holds, foreignAll, standing, localReplacements, items, seenKeys);
        if (standing == Release.Standing.NEWER && items.isEmpty() && scope.isEmpty()) {
            final String proposed = scopedPlan.seasonTag() == null ? null : Release.version(scopedPlan.seasonTag());
            items.add(new UpdatePreviewWire.PreviewItem(
                    "stack:release",
                    UpdatePreviewWire.WorkKind.RELEASE,
                    null,
                    "release",
                    ownVersion,
                    null,
                    proposed,
                    null,
                    null,
                    UpdatePreviewWire.Disposition.READY,
                    List.of(),
                    null,
                    null,
                    null));
        }
        items.sort(Comparator.comparing(UpdatePreviewWire.PreviewItem::workKey));
        return List.copyOf(items);
    }

    private static void addArtifactItems(
            final UpdatePlan scopedPlan,
            final List<String> holds,
            final Release.Standing standing,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        for (final Change change : scopedPlan.changes()) {
            if (!change.status().isWork()) {
                continue;
            }
            final String key = artifactWorkKey(change.service(), change.artifact());
            if (!seenKeys.add(key)) {
                continue;
            }
            final List<UpdatePreviewWire.BlockingReason> blocking =
                    blockingReasons(change.service(), holds, scopedPlan, standing);
            final UpdatePreviewWire.@Nullable LocalReplacement replacement = blocking.isEmpty()
                    ? findReplacement(
                            localReplacements,
                            UpdatePreviewWire.LocalTargetKind.JAR,
                            change.service(),
                            change.artifact())
                    : null;
            final @Nullable RemoteFile wanted = change.wanted();
            final @Nullable String proposedDigest = wanted == null || wanted.checksum() == null
                    ? null
                    : wanted.checksum().algorithm() + ":" + wanted.checksum().hex();
            items.add(new UpdatePreviewWire.PreviewItem(
                    key,
                    workKindOf(change),
                    change.service(),
                    change.artifact(),
                    change.installed(),
                    replacement == null ? null : replacement.installedDigest(),
                    wanted == null ? null : wanted.version(),
                    wanted == null ? null : wanted.fileName(),
                    proposedDigest,
                    dispositionOf(blocking, replacement),
                    blocking,
                    replacement,
                    change.status().name(),
                    change.reason() == null ? null : PlanView.wire(change.reason())));
        }
    }

    private static void addRetiringItems(
            final UpdatePlan scopedPlan,
            final List<String> holds,
            final Release.Standing standing,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        for (final UpdatePlan.Retiring gone : scopedPlan.retiring()) {
            final String key = artifactWorkKey(gone.service(), gone.artifact());
            if (!seenKeys.add(key)) {
                continue;
            }
            final List<UpdatePreviewWire.BlockingReason> blocking =
                    blockingReasons(gone.service(), holds, scopedPlan, standing);
            items.add(new UpdatePreviewWire.PreviewItem(
                    key,
                    UpdatePreviewWire.WorkKind.RETIRE_PLUGIN,
                    gone.service(),
                    gone.artifact(),
                    gone.files().isEmpty() ? null : gone.files().getFirst(),
                    null,
                    null,
                    null,
                    null,
                    dispositionOf(blocking, null),
                    blocking,
                    null,
                    "OUTDATED",
                    null));
        }
    }

    private static void addImageItems(
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> foreignAll,
            final Release.Standing standing,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        addOutdatedImageItems(images, topology, scope, holds, foreignAll, standing, localReplacements, items, seenKeys);
        addLocalImageItems(holds, foreignAll, standing, localReplacements, items, seenKeys);
        addUnreachableImageItems(images, topology, scope, holds, foreignAll, standing, items, seenKeys);
    }

    private static void addOutdatedImageItems(
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> foreignAll,
            final Release.Standing standing,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        final List<String> recreatable = topology.renewed(AgentWire.Renewal.RUN);
        final Map<String, AgentWire.Service> byName = new LinkedHashMap<>();
        topology.services().forEach(service -> byName.put(service.name(), service));

        for (final Map.Entry<String, ImageResult.State> entry :
                images.services().entrySet()) {
            final String service = entry.getKey();
            if ((!scope.isEmpty() && !scope.contains(service))
                    || entry.getValue() != ImageResult.State.OUTDATED
                    || Topology.MIGRATE.equals(service)) {
                continue;
            }
            final boolean isAgent = AgentWire.SERVICE.equals(service);
            final boolean isForeign = foreignAll.contains(service);
            if ((!isAgent && !isForeign && !recreatable.contains(service)) || !seenKeys.add(imageWorkKey(service))) {
                continue;
            }
            final List<UpdatePreviewWire.BlockingReason> blocking = imageBlockingReasons(service, holds, standing);
            final UpdatePreviewWire.@Nullable LocalReplacement replacement = blocking.isEmpty()
                    ? findReplacement(
                            localReplacements, UpdatePreviewWire.LocalTargetKind.IMAGE, service, UpdateRun.IMAGE)
                    : null;
            final ImageResult.@Nullable Identity identity = images.identity(service);
            final AgentWire.@Nullable Service spec = byName.get(service);
            final @Nullable String installed = identity != null && identity.reference() != null
                    ? identity.reference()
                    : spec == null ? null : spec.image();
            final @Nullable String proposed = spec != null && spec.image() != null ? spec.image() : installed;
            items.add(new UpdatePreviewWire.PreviewItem(
                    imageWorkKey(service),
                    imageWorkKind(service, foreignAll),
                    service,
                    UpdateRun.IMAGE,
                    installed,
                    identity == null ? null : identity.imageId(),
                    proposed,
                    null,
                    identity == null ? null : identity.remoteDigest(),
                    dispositionOf(blocking, replacement),
                    blocking,
                    replacement,
                    null,
                    null));
        }
    }

    private static void addLocalImageItems(
            final List<String> holds,
            final List<String> foreignAll,
            final Release.Standing standing,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        // Local images replaced because of a newer release or moving container also require explicit confirmation.
        for (final UpdatePreviewWire.LocalReplacement replacement : localReplacements) {
            if (replacement.targetKind() != UpdatePreviewWire.LocalTargetKind.IMAGE
                    || !seenKeys.add(imageWorkKey(replacement.service()))) {
                continue;
            }
            final List<UpdatePreviewWire.BlockingReason> blocking =
                    imageBlockingReasons(replacement.service(), holds, standing);
            final UpdatePreviewWire.@Nullable LocalReplacement active = blocking.isEmpty() ? replacement : null;
            items.add(new UpdatePreviewWire.PreviewItem(
                    imageWorkKey(replacement.service()),
                    imageWorkKind(replacement.service(), foreignAll),
                    replacement.service(),
                    UpdateRun.IMAGE,
                    replacement.installed(),
                    replacement.installedDigest(),
                    replacement.proposed(),
                    null,
                    replacement.proposedDigest(),
                    dispositionOf(blocking, active),
                    blocking,
                    active,
                    null,
                    null));
        }
    }

    private static void addUnreachableImageItems(
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> foreignAll,
            final Release.Standing standing,
            final List<UpdatePreviewWire.PreviewItem> items,
            final Set<String> seenKeys) {
        final List<String> unreachable = unreachableImageServices(images, topology, scope, foreignAll);
        if (unreachable.isEmpty()) {
            return;
        }
        final Map<String, AgentWire.Service> byName = new LinkedHashMap<>();
        topology.services().forEach(service -> byName.put(service.name(), service));
        final AgentWire.@Nullable Message reason = !images.reached()
                        && images.message() != null
                        && !images.message().isBlank()
                ? PlanView.wire(
                        eu.nordtal.season.database.AdminTexts.TEXTS.report().words(images.message()))
                : null;
        for (final String service : unreachable) {
            if (!seenKeys.add(imageWorkKey(service))) {
                continue;
            }
            final List<UpdatePreviewWire.BlockingReason> blocking =
                    new ArrayList<>(imageBlockingReasons(service, holds, standing));
            blocking.add(UpdatePreviewWire.BlockingReason.REGISTRY_UNAVAILABLE);
            final ImageResult.@Nullable Identity identity = images.identity(service);
            final AgentWire.@Nullable Service spec = byName.get(service);
            final @Nullable String installed = identity != null && identity.reference() != null
                    ? identity.reference()
                    : spec == null ? null : spec.image();
            items.add(new UpdatePreviewWire.PreviewItem(
                    imageWorkKey(service),
                    imageWorkKind(service, foreignAll),
                    service,
                    UpdateRun.IMAGE,
                    installed,
                    identity == null ? null : identity.imageId(),
                    null,
                    null,
                    null,
                    dispositionOf(blocking, null),
                    List.copyOf(blocking),
                    null,
                    "UNRESOLVED",
                    reason));
        }
    }

    private static List<String> unreachableImageServices(
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> foreignAll) {
        final List<String> recreatable = topology.renewed(AgentWire.Renewal.RUN);
        final Stream<String> candidates;
        if (!images.reached()) {
            candidates = topology.services().stream()
                    .map(AgentWire.Service::name)
                    .filter(name ->
                            AgentWire.SERVICE.equals(name) || foreignAll.contains(name) || recreatable.contains(name));
        } else if (!images.unverifiable().isEmpty()) {
            candidates = images.unverifiable().stream();
        } else if (images.nothingCompared() && !images.services().isEmpty()) {
            candidates = images.services().entrySet().stream()
                    .filter(entry -> entry.getValue() == ImageResult.State.UNKNOWN)
                    .map(Map.Entry::getKey);
        } else {
            return List.of();
        }
        return candidates
                .filter(service -> !Topology.MIGRATE.equals(service))
                .filter(service -> scope.isEmpty() || scope.contains(service))
                .distinct()
                .sorted()
                .toList();
    }

    private static UpdatePreviewWire.WorkKind imageWorkKind(final String service, final List<String> foreignAll) {
        if (AgentWire.SERVICE.equals(service)) {
            return UpdatePreviewWire.WorkKind.AGENT_IMAGE;
        }
        return foreignAll.contains(service)
                ? UpdatePreviewWire.WorkKind.FOREIGN_IMAGE
                : UpdatePreviewWire.WorkKind.IMAGE;
    }

    private static List<UpdatePreviewWire.PreviewFinding> buildFindings(
            final UpdatePlan scopedPlan,
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<Work.Finding> missingSecrets,
            final Release.Standing standing) {
        final List<UpdatePreviewWire.PreviewFinding> findings = new ArrayList<>();
        for (final Change change : scopedPlan.changes()) {
            final String key = artifactWorkKey(change.service(), change.artifact());
            final AgentWire.@Nullable Message msg = change.reason() == null ? null : PlanView.wire(change.reason());
            if (change.status() == Change.Status.UNRESOLVED) {
                findings.add(new UpdatePreviewWire.PreviewFinding(
                        change.service(), List.of(key), "FAILED", "SOURCE_FAILED", true, msg));
            } else if (change.status() == Change.Status.MOUNT_MISSING) {
                findings.add(new UpdatePreviewWire.PreviewFinding(
                        change.service(), List.of(key), "FAILED", "MOUNT_MISSING", false, msg));
            } else if (change.status() == Change.Status.NOT_IN_RELEASE) {
                findings.add(new UpdatePreviewWire.PreviewFinding(
                        change.service(), List.of(key), "WARNING", "NOT_IN_RELEASE", false, msg));
            }
        }
        for (final UpdatePlan.Unclaimed unclaimed : scopedPlan.unclaimed()) {
            findings.add(new UpdatePreviewWire.PreviewFinding(
                    unclaimed.service(), List.of(), "WARNING", "UNCLAIMED", false, null));
        }
        for (final var note : scopedPlan.notes()) {
            final String reason =
                    "report.velocity-ahead".equals(note.key()) ? RunStep.Reason.VELOCITY_AHEAD.name() : "SOURCE_FAILED";
            findings.add(new UpdatePreviewWire.PreviewFinding(
                    null, List.of(), "WARNING", reason, "SOURCE_FAILED".equals(reason), PlanView.wire(note)));
        }
        addImageFindings(images, topology, scope, findings);
        for (final Work.Finding secret : missingSecrets) {
            findings.add(new UpdatePreviewWire.PreviewFinding(
                    secret.service(),
                    List.of(),
                    secret.outcome().name(),
                    secret.reason().name(),
                    false,
                    null));
        }
        if (standing == Release.Standing.OLDER) {
            findings.add(new UpdatePreviewWire.PreviewFinding(
                    null, List.of("stack:release"), "FAILED", RunStep.Reason.OLDER_RELEASE.name(), false, null));
        }
        return List.copyOf(findings);
    }

    private static void addImageFindings(
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<UpdatePreviewWire.PreviewFinding> findings) {
        if (!images.reached() || images.nothingCompared()) {
            findings.add(new UpdatePreviewWire.PreviewFinding(null, List.of(), "FAILED", "UNVERIFIABLE", false, null));
            return;
        }
        final List<String> unverifiable = images.unverifiable().stream()
                .filter(service -> scope.isEmpty() || scope.contains(service))
                .sorted()
                .toList();
        for (final String service : unverifiable) {
            findings.add(new UpdatePreviewWire.PreviewFinding(
                    service, List.of(imageWorkKey(service)), "WARNING", "UNVERIFIABLE", false, null));
        }
        final List<String> recreatable = topology.renewed(AgentWire.Renewal.RUN);
        final List<String> foreignAll = ForeignImages.foreign(topology);
        images.services().entrySet().stream()
                .filter(entry -> entry.getValue() == ImageResult.State.OUTDATED)
                .map(Map.Entry::getKey)
                .filter(service -> scope.isEmpty() || scope.contains(service))
                .filter(service -> !AgentWire.SERVICE.equals(service)
                        && !Topology.MIGRATE.equals(service)
                        && !foreignAll.contains(service)
                        && !recreatable.contains(service))
                .sorted()
                .forEach(service -> findings.add(new UpdatePreviewWire.PreviewFinding(
                        service, List.of(imageWorkKey(service)), "WARNING", "FOREIGN_NEWER", false, null)));
    }

    private static List<AgentWire.PlannedStep> buildSteps(
            final UpdatePlan unheldPlan,
            final Work planned,
            final List<String> holds,
            final List<String> scope,
            final Release.Standing standing,
            final @Nullable String ownVersion) {
        final CollectedSteps collected = new CollectedSteps();
        final Steps record = new Steps(collected, 1);
        final Steps.Step resolving = record.begin(RunStep.Kind.RESOLVE);
        holds.stream()
                .filter(service -> scope.isEmpty() || scope.contains(service))
                .forEach(service ->
                        record.ended(RunStep.Kind.SCOPE, service, RunStep.Outcome.SKIPPED, RunStep.Reason.HELD));
        Resolved.services(record, planned);
        Release.changed(unheldPlan.seasonTag(), ownVersion)
                .ifPresent(release -> resolving.change("release", ownVersion, release, null));
        if (standing == Release.Standing.OLDER) {
            resolving.failed(RunStep.Reason.OLDER_RELEASE);
        } else {
            Resolved.run(planned).on(resolving);
        }
        return collected.rows().stream()
                .map(step -> new AgentWire.PlannedStep(
                        step.step().name(),
                        step.service(),
                        step.outcome() == null ? null : step.outcome().name(),
                        step.reason() == null ? null : step.reason().name(),
                        RunLines.of(step).stream().map(PlanView::wire).toList()))
                .toList();
    }

    private static UpdatePreviewWire.Coverage coverageOf(
            final UpdatePlan scopedPlan,
            final ImageResult images,
            final List<String> scope,
            final Release.Standing standing) {
        if (scopedPlan.hasFailures()
                || !images.reached()
                || images.nothingCompared()
                || standing == Release.Standing.OLDER) {
            return UpdatePreviewWire.Coverage.INCOMPLETE;
        }
        final boolean scopedUnverifiable =
                images.unverifiable().stream().anyMatch(service -> scope.isEmpty() || scope.contains(service));
        return scopedUnverifiable ? UpdatePreviewWire.Coverage.INCOMPLETE : UpdatePreviewWire.Coverage.COMPLETE;
    }

    private static List<UpdatePreviewWire.BlockingReason> blockingReasons(
            final @Nullable String service,
            final List<String> holds,
            final UpdatePlan scopedPlan,
            final Release.Standing standing) {
        final List<UpdatePreviewWire.BlockingReason> reasons = new ArrayList<>();
        if (standing == Release.Standing.OLDER) {
            reasons.add(UpdatePreviewWire.BlockingReason.OLDER_RELEASE);
        }
        if (service != null && holds.contains(service)) {
            reasons.add(UpdatePreviewWire.BlockingReason.ADMINISTRATIVE_HOLD);
        }
        if (service != null && scopedPlan.blocker(service) != null) {
            reasons.add(UpdatePreviewWire.BlockingReason.SIBLING_LOOKUP_FAILURE);
        }
        return List.copyOf(reasons);
    }

    private static List<UpdatePreviewWire.BlockingReason> imageBlockingReasons(
            final String service, final List<String> holds, final Release.Standing standing) {
        final List<UpdatePreviewWire.BlockingReason> reasons = new ArrayList<>();
        if (standing == Release.Standing.OLDER) {
            reasons.add(UpdatePreviewWire.BlockingReason.OLDER_RELEASE);
        }
        if (holds.contains(service)) {
            reasons.add(UpdatePreviewWire.BlockingReason.ADMINISTRATIVE_HOLD);
        }
        return List.copyOf(reasons);
    }

    private static UpdatePreviewWire.Disposition dispositionOf(
            final List<UpdatePreviewWire.BlockingReason> blocking,
            final UpdatePreviewWire.@Nullable LocalReplacement replacement) {
        if (blocking.contains(UpdatePreviewWire.BlockingReason.OLDER_RELEASE)
                || blocking.contains(UpdatePreviewWire.BlockingReason.REGISTRY_UNAVAILABLE)) {
            return UpdatePreviewWire.Disposition.BLOCKED;
        }
        if (blocking.contains(UpdatePreviewWire.BlockingReason.ADMINISTRATIVE_HOLD)
                || blocking.contains(UpdatePreviewWire.BlockingReason.SIBLING_LOOKUP_FAILURE)) {
            return UpdatePreviewWire.Disposition.HELD;
        }
        return replacement != null
                ? UpdatePreviewWire.Disposition.NEEDS_REPLACEMENT_CONFIRMATION
                : UpdatePreviewWire.Disposition.READY;
    }

    private static UpdatePreviewWire.WorkKind workKindOf(final Change change) {
        if (change.service() == null && Topology.RESOURCE_PACK.equals(change.artifact())) {
            return UpdatePreviewWire.WorkKind.RESOURCE_PACK;
        }
        if (Topology.PAPER.equals(change.artifact()) || Topology.VELOCITY.equals(change.artifact())) {
            return UpdatePreviewWire.WorkKind.SERVER_JAR;
        }
        return UpdatePreviewWire.WorkKind.ARTIFACT;
    }

    private static UpdatePreviewWire.@Nullable LocalReplacement findReplacement(
            final List<UpdatePreviewWire.LocalReplacement> replacements,
            final UpdatePreviewWire.LocalTargetKind kind,
            final @Nullable String service,
            final String artifact) {
        if (service == null) {
            return null;
        }
        return replacements.stream()
                .filter(one ->
                        one.targetKind() == kind && service.equals(one.service()) && artifact.equals(one.artifact()))
                .findFirst()
                .orElse(null);
    }

    /** Computes an opaque SHA-256 precondition over canonical material plan facts, excluding clocks and text. */
    static String canonicalPrecondition(
            final List<String> scope,
            final @Nullable String seasonTag,
            final boolean seasonPrerelease,
            final Release.Standing standing,
            final UpdatePreviewWire.Coverage coverage,
            final List<UpdatePreviewWire.PreviewItem> items,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final List<UpdatePreviewWire.PreviewFinding> findings) {
        return PreconditionHash.compute(
                scope, seasonTag, seasonPrerelease, standing, coverage, items, localReplacements, findings);
    }

    /** Returns whether two preconditions carry different local-replacement digests. */
    public static boolean localReplacementsChanged(
            final String previousPrecondition, final String currentPrecondition) {
        return PreconditionHash.localReplacementsChanged(previousPrecondition, currentPrecondition);
    }
}
