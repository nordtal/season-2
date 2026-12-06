package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Finds the builds made on this host that an update run would overwrite. It overwrites them only when asked.
 */
final class LocalBuilds {

    private LocalBuilds() {}

    /**
     * The services whose local build this run would replace, sorted.
     *
     * An image goes with its container, so always on a newer release. A jar goes when its row is work.
     * @param planned what the plan moves, whose moving services the run recreates
     * @param renewed the services whose foreign image the run recreates last
     * @param newer whether the run installs a newer release
     * @param scope the services of the run, empty for the whole network
     * @param held the services the run leaves alone
     */
    static List<String> replaced(
            final ImageResult images,
            final UpdatePlan plan,
            final Work planned,
            final List<String> renewed,
            final boolean newer,
            final List<String> scope,
            final List<String> held) {
        return replacements(images, plan, planned, renewed, newer, scope, held, Map.of()).stream()
                .map(UpdatePreviewWire.LocalReplacement::service)
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * Returns every local jar and image replacement this update plan would perform, pinned to its exact content digest.
     */
    static List<UpdatePreviewWire.LocalReplacement> replacements(
            final ImageResult images,
            final UpdatePlan plan,
            final Work planned,
            final List<String> renewed,
            final boolean newer,
            final List<String> scope,
            final List<String> held,
            final Map<String, Map<String, String>> freshJarDigests) {
        final List<UpdatePreviewWire.LocalReplacement> found = new ArrayList<>();
        for (final Map.Entry<String, ImageResult.LocalBuild> entry :
                images.localBuilds().entrySet()) {
            final String service = entry.getKey();
            if ((!scope.isEmpty() && !scope.contains(service)) || held.contains(service)) {
                continue;
            }
            final ImageResult.LocalBuild build = entry.getValue();
            if (imageGoes(entry, images, planned, renewed, newer)) {
                final ImageResult.@Nullable Identity identity = images.identity(service);
                final @Nullable String imageId =
                        build.imageId() != null ? build.imageId() : identity == null ? null : identity.imageId();
                final @Nullable String remoteDigest = identity == null ? null : identity.remoteDigest();
                final @Nullable String proposedRef = newer && plan.seasonTag() != null
                        ? build.image() + " (" + plan.seasonTag() + ")"
                        : build.image();
                found.add(new UpdatePreviewWire.LocalReplacement(
                        UpdatePreviewWire.LocalTargetKind.IMAGE,
                        service,
                        UpdateRun.IMAGE,
                        String.valueOf(build.image()),
                        imageId,
                        proposedRef,
                        remoteDigest));
            }
            addJarReplacements(service, build, plan, freshJarDigests.getOrDefault(service, Map.of()), found);
        }
        found.sort(Comparator.comparing(UpdatePreviewWire.LocalReplacement::service)
                .thenComparing(replacement -> replacement.targetKind().name())
                .thenComparing(UpdatePreviewWire.LocalReplacement::artifact)
                .thenComparing(UpdatePreviewWire.LocalReplacement::installed));
        return List.copyOf(found);
    }

    private static void addJarReplacements(
            final String service,
            final ImageResult.LocalBuild build,
            final UpdatePlan plan,
            final Map<String, String> freshDigests,
            final List<UpdatePreviewWire.LocalReplacement> out) {
        if (plan.blocker(service) != null) {
            return;
        }
        for (final Change change : plan.changes()) {
            if (!service.equals(change.service()) || !change.status().isWork()) {
                continue;
            }
            final @Nullable String installed = change.installed();
            if (installed == null || !build.jars().contains(installed)) {
                continue;
            }
            final @Nullable String installedDigest =
                    freshDigests.containsKey(installed) ? freshDigests.get(installed) : build.jarDigest(installed);
            final @Nullable RemoteFile wanted = change.wanted();
            final @Nullable String proposed = wanted == null ? null : wanted.fileName();
            final @Nullable String proposedDigest = wanted == null || wanted.checksum() == null
                    ? null
                    : wanted.checksum().algorithm() + ":" + wanted.checksum().hex();
            out.add(new UpdatePreviewWire.LocalReplacement(
                    UpdatePreviewWire.LocalTargetKind.JAR,
                    service,
                    change.artifact(),
                    installed,
                    installedDigest == null || installedDigest.isBlank() ? null : installedDigest,
                    proposed,
                    proposedDigest));
        }
    }

    private static boolean imageGoes(
            final Map.Entry<String, ImageResult.LocalBuild> build,
            final ImageResult images,
            final Work planned,
            final List<String> renewed,
            final boolean newer) {
        final String service = build.getKey();
        // An outdated agent is recreated by a one-shot and has no line of its own.
        final boolean agentRenewed = AgentWire.SERVICE.equals(service) && images.isOutdated(service);
        return build.getValue().image() != null
                && (newer || agentRenewed || planned.moving().contains(service) || renewed.contains(service));
    }
}
