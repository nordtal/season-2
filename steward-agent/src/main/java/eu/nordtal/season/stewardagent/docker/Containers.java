package eu.nordtal.season.stewardagent.docker;

import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.RedeployResult;
import eu.nordtal.season.internalapi.agent.RuntimeResult;
import eu.nordtal.season.internalapi.agent.ServiceRuntime;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The project's containers as the daemon has them: their state, stopping and starting one, and image drift.
 *
 * Creating a container needs the compose file and belongs to {@code Compose}.
 */
public final class Containers {

    private static final Logger log = LoggerFactory.getLogger(Containers.class);

    /** The longest grace the client's wait leaves room for; a longer {@code stop_grace_period} is cut to it. */
    static final int LONGEST_GRACE_SECONDS =
            (int) AgentWire.LONGEST_STOP.minus(Docker.KILL_MARGIN).toSeconds();

    private final Docker docker;
    private final String project;
    private final Definitions definitions;
    private final Jars jars;
    private final Clock clock;
    private final String producerGeneration = UUID.randomUUID().toString();
    private final AtomicLong readSequence = new AtomicLong();
    private final Map<String, ProbeCursor> probeCursors = new ConcurrentHashMap<>();

    private record ProbeCursor(@Nullable Instant endedAt, int exitCode, long sequence) {}

    /**
     * Compose's hash of every service definition as compose.yml and the environment make it now.
     */
    @FunctionalInterface
    public interface Definitions {

        /** Nothing to compare, so only the registries tell a stale image. */
        Definitions NONE = Map::of;

        /**
         * One hash per service.
         *
         * @throws java.io.IOException if compose cannot read its file or its environment
         */
        Map<String, String> hashes() throws java.io.IOException;
    }

    /** The jars in a service's volume that were built outside a release. */
    @FunctionalInterface
    public interface Jars {

        Jars NONE = service -> List.of();

        List<String> localOf(String service);

        /** Returns SHA-256 hex digests per local jar filename when available, or empty when unread. */
        default Map<String, String> digestsOf(final String service) {
            return Map.of();
        }
    }

    public Containers(final Docker docker, final String project) {
        this(docker, project, Definitions.NONE, Jars.NONE, NetworkTime.clock());
    }

    public Containers(final Docker docker, final String project, final Definitions definitions, final Jars jars) {
        this(docker, project, definitions, jars, NetworkTime.clock());
    }

    public Containers(
            final Docker docker,
            final String project,
            final Definitions definitions,
            final Jars jars,
            final Clock clock) {
        this.docker = docker;
        this.project = project;
        this.definitions = definitions;
        this.jars = jars;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Returns every inspected container of the project with its last sample. An unreadable daemon is reported.
     *
     * @param samples the sampler's last reading per service
     */
    public AgentWire.Containers list(final Map<String, AgentWire.Reading> samples) {
        final List<AgentWire.Container> all = new ArrayList<>();
        try {
            final Map<String, Docker.Container> selected = selectByService(docker.containers(project));
            final Instant listReadAt = clock.instant();
            final long sequence = readSequence.incrementAndGet();
            for (final Docker.Container container : selected.values()) {
                final String service = Objects.requireNonNull(container.service());
                all.add(describe(container, samples.get(service), null, listReadAt, sequence));
            }
        } catch (DockerException e) {
            log.warn("containers not listed", e);
            return new AgentWire.Containers(false, messageOf(e), List.of());
        }
        all.sort(java.util.Comparator.comparing(AgentWire.Container::service));
        return new AgentWire.Containers(true, null, List.copyOf(all));
    }

    /** One service's container with the registry digests of its image, preferring the running one. */
    public Optional<AgentWire.Container> one(final String service, final AgentWire.@Nullable Reading sample) {
        final Map<String, Docker.Container> selected = selectByService(docker.containers(project));
        final Instant listReadAt = clock.instant();
        final long sequence = readSequence.incrementAndGet();
        return Optional.ofNullable(selected.get(service))
                .map(container ->
                        describe(container, sample, docker.repoDigests(container.imageId()), listReadAt, sequence));
    }

    /** Selects one container per compose service using one shared rule, preferring a running container. */
    private static Map<String, Docker.Container> selectByService(final List<Docker.Container> listed) {
        final Map<String, Docker.Container> selected = new LinkedHashMap<>();
        for (final Docker.Container container : listed) {
            final String service = container.service();
            if (service == null) {
                continue;
            }
            final Docker.Container existing = selected.get(service);
            if (existing == null || (!existing.isRunning() && container.isRunning())) {
                selected.put(service, container);
            }
        }
        return selected;
    }

    /**
     * A container that cannot be inspected keeps what the list said and does not fail the table.
     */
    private AgentWire.Container describe(
            final Docker.Container container,
            final AgentWire.@Nullable Reading sample,
            final @Nullable List<String> digests,
            final Instant listReadAt,
            final long sequence) {
        String state = String.valueOf(container.state());
        String health = null;
        String startedAt = null;
        String finishedAt = null;
        Integer exitCode = null;
        int restarts = 0;
        AgentWire.HealthObservation observation;
        try {
            final Docker.Inspection inspection = docker.inspect(container.id());
            final Instant inspectedAt = clock.instant();
            state = String.valueOf(inspection.state());
            health = inspection.health();
            startedAt = inspection.startedAt();
            finishedAt = inspection.finishedAt();
            exitCode = finishedAt == null || inspection.exitCode() < 0 ? null : inspection.exitCode();
            restarts = inspection.restartCount();
            observation = buildObservation(container.id(), inspection, listReadAt, inspectedAt, sequence);
        } catch (DockerException e) {
            log.debug("container not inspected: container={}", container.id(), e);
            observation = new AgentWire.HealthObservation(
                    AgentWire.HealthCheckKind.UNREADABLE,
                    null,
                    listReadAt,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    producerGeneration,
                    sequence);
        }
        return new AgentWire.Container(
                Objects.requireNonNull(container.service(), "only compose services are described"),
                container.id(),
                container.image(),
                container.imageId(),
                state,
                container.status(),
                health,
                startedAt,
                "running".equalsIgnoreCase(state) ? sample : null,
                digests,
                "running".equalsIgnoreCase(state) ? null : finishedAt,
                "running".equalsIgnoreCase(state) ? null : exitCode,
                restarts,
                observation);
    }

    private AgentWire.HealthObservation buildObservation(
            final String containerId,
            final Docker.Inspection inspection,
            final Instant listReadAt,
            final Instant inspectedAt,
            final long sequence) {
        if (!inspection.hasHealthcheck()) {
            return new AgentWire.HealthObservation(
                    AgentWire.HealthCheckKind.ABSENT,
                    null,
                    listReadAt,
                    inspectedAt,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    producerGeneration,
                    sequence);
        }
        final Docker.@Nullable ProbeResult probe = inspection.lastProbe();
        final @Nullable Long probeSeq = probe == null || probe.endedAt() == null
                ? null
                : nextProbeSequence(containerId, inspection.startedAt(), probe.endedAt(), probe.exitCode());
        return new AgentWire.HealthObservation(
                AgentWire.HealthCheckKind.CHECKED,
                inspection.health(),
                listReadAt,
                inspectedAt,
                probe == null ? null : probe.endedAt(),
                probe == null ? null : probe.exitCode(),
                inspection.failingStreak(),
                probeSeq,
                inspection.healthIntervalMillis(),
                inspection.healthTimeoutMillis(),
                producerGeneration,
                sequence);
    }

    private @Nullable Long nextProbeSequence(
            final String containerId, final @Nullable String startedAt, final Instant endedAt, final int exitCode) {
        final String key = containerId + "|" + Objects.requireNonNullElse(startedAt, "");
        final long[] assigned = {-1L};
        probeCursors.compute(key, (ignored, prev) -> {
            if (prev == null) {
                assigned[0] = 1L;
                return new ProbeCursor(endedAt, exitCode, 1L);
            }
            if (endedAt.equals(prev.endedAt()) && exitCode == prev.exitCode()) {
                assigned[0] = prev.sequence();
                return prev;
            }
            if (prev.endedAt() != null && endedAt.isBefore(prev.endedAt())) {
                // Older probe than the cursor must not inherit the newer probe's sequence.
                assigned[0] = -1L;
                return prev;
            }
            final long next = prev.sequence() + 1L;
            assigned[0] = next;
            return new ProbeCursor(endedAt, exitCode, next);
        });
        return assigned[0] < 0 ? null : assigned[0];
    }

    public RuntimeResult runtime() {
        try {
            final List<ServiceRuntime> services = new ArrayList<>();
            for (final Docker.Container container : docker.containers(project)) {
                final String service = container.service();
                if (service == null) {
                    continue;
                }
                // Inspect avoids parsing the status string of the list.
                final Docker.Inspection inspection;
                try {
                    inspection = docker.inspect(container.id());
                } catch (DockerException e) {
                    // A recreate can remove a container after the list. The reading is complete without it.
                    if (e.status() == 404) {
                        continue;
                    }
                    throw e;
                }
                services.add(new ServiceRuntime(
                        service, container.id(), inspection.state(), inspection.health(), inspection.restartCount()));
            }
            return RuntimeResult.of(services);
        } catch (DockerException e) {
            log.warn("container runtime unreadable", e);
            return RuntimeResult.unreachable(messageOf(e));
        }
    }

    /**
     * Stops a container within its {@code stop_grace_period} and refuses if Docker killed it (exit code 137).
     *
     * The grace comes from compose only. An unreadable end is {@link RedeployResult#unverified}.
     */
    public RedeployResult stop(final String containerId) {
        final int grace;
        try {
            grace = Math.min(docker.inspect(containerId).stopTimeout(), LONGEST_GRACE_SECONDS);
            docker.stop(containerId, grace);
        } catch (DockerException e) {
            return RedeployResult.refused("stopping " + shortId(containerId) + ": " + answerOf(e));
        }
        try {
            if (docker.inspect(containerId).wasKilled()) {
                return RedeployResult.refused(shortId(containerId) + " did not shut down within "
                        + grace + " seconds and was killed (exit 137). Whatever it was"
                        + " writing was cut off, so nothing saved from its volumes now counts as a"
                        + " backup");
            }
        } catch (DockerException e) {
            // An unknown end is not a bad end, and a refusal would take the network down.
            log.warn("container exit unreadable: container={}", shortId(containerId), e);
            return RedeployResult.unverified(shortId(containerId) + " was stopped, and how it ended"
                    + " could not be read back: " + e.getMessage());
        }
        return RedeployResult.triggered("stop asked for " + shortId(containerId));
    }

    public RedeployResult start(final String containerId) {
        try {
            docker.start(containerId);
            return RedeployResult.triggered("start asked for " + shortId(containerId));
        } catch (DockerException e) {
            return RedeployResult.refused("starting " + shortId(containerId) + ": " + answerOf(e));
        }
    }

    /**
     * Returns the services that run a container compose.yml would no longer create or a stale image.
     *
     * A new tag or env file is {@code OUTDATED} unasked, a local build {@code LOCAL}, no answer {@code UNKNOWN}.
     */
    public ImageResult images() {
        final Map<String, String> wanted = wantedDefinitions();
        try {
            final Map<String, ImageResult.State> states = new HashMap<>();
            final Set<String> unverifiable = new LinkedHashSet<>();
            // Apart from the state, every image and jar built here is named: a run that replaces one loses it.
            final Map<String, ImageResult.LocalBuild> builds = new HashMap<>();
            final Map<String, ImageResult.Identity> identities = new HashMap<>();
            // One answer per image, not per container: several services can run the same image.
            final Map<String, ImageCheck> asked = new HashMap<>();
            for (final Docker.Container container : docker.containers(project)) {
                inspectContainerImage(container, wanted, states, unverifiable, builds, identities, asked);
            }
            return ImageResult.of(states, unverifiable).withLocalBuilds(builds).withIdentities(identities);
        } catch (DockerException e) {
            log.warn("images not compared with registries", e);
            return ImageResult.unreachable(messageOf(e));
        }
    }

    private void inspectContainerImage(
            final Docker.Container container,
            final Map<String, String> wanted,
            final Map<String, ImageResult.State> states,
            final Set<String> unverifiable,
            final Map<String, ImageResult.LocalBuild> builds,
            final Map<String, ImageResult.Identity> identities,
            final Map<String, ImageCheck> asked) {
        final String service = container.service();
        if (service == null) {
            return;
        }
        final List<String> localJars = jars.localOf(service);
        final Map<String, String> jarDigests = localJars.isEmpty() ? Map.of() : jars.digestsOf(service);
        if (!localJars.isEmpty()) {
            builds.putIfAbsent(
                    service,
                    new ImageResult.LocalBuild(null, localJars, null, jarDigests.isEmpty() ? null : jarDigests));
        }
        if (!container.isRunning()) {
            return;
        }
        final String hash = wanted.get(service);
        if (hash != null && !hash.equals(container.configHash())) {
            states.put(service, ImageResult.State.OUTDATED);
            identities.put(service, new ImageResult.Identity(container.image(), container.imageId(), null));
            if (builtHere(container.imageId())) {
                builds.put(
                        service,
                        withImage(builds.get(service), String.valueOf(container.image()), container.imageId()));
            }
            return;
        }
        String reference = container.image();
        if (reference == null || reference.isBlank()) {
            states.put(service, ImageResult.State.UNKNOWN);
            unverifiable.add(service);
            identities.put(service, new ImageResult.Identity(null, container.imageId(), null));
            return;
        }
        if (isOrphanedShortId(reference, container.imageId())) {
            // A retagged local rebuild prints a bare short id; ask Config for the compose name.
            final String friendly = docker.inspect(container.id()).image();
            if (friendly != null && !friendly.isBlank()) {
                reference = friendly;
            }
        }
        final String resolvedReference = reference;
        final ImageCheck check = asked.computeIfAbsent(
                resolvedReference + "@" + container.imageId(),
                ignored -> check(resolvedReference, container.imageId()));
        states.put(service, check.state());
        identities.put(service, new ImageResult.Identity(resolvedReference, container.imageId(), check.remoteDigest()));
        if (check.state() == ImageResult.State.UNKNOWN) {
            unverifiable.add(service);
        }
        if (check.state() == ImageResult.State.LOCAL) {
            builds.put(service, withImage(builds.get(service), resolvedReference, container.imageId()));
        }
    }

    /**
     * Returns whether a service's container, running or stopped, differs from what compose makes of it now.
     *
     * {@link #images()} compares running containers only. A resting server keeps the image an update found it with.
     */
    public boolean isOutdated(final String service) {
        final String hash = wantedDefinitions().get(service);
        if (hash == null) {
            return false;
        }
        try {
            return docker.containers(project).stream()
                    .filter(container -> service.equals(container.service()))
                    .anyMatch(container -> !hash.equals(container.configHash()));
        } catch (DockerException e) {
            log.warn("container not compared with compose.yml: service={}", service, e);
            return false;
        }
    }

    /** Returns whether the image was built here and pushed nowhere. */
    private boolean builtHere(final @Nullable String imageId) {
        return docker.imageIdentity(imageId)
                .map(identity ->
                        identity.builtLocally() || identity.repoDigests().isEmpty())
                .orElse(false);
    }

    private static ImageResult.LocalBuild withImage(
            final ImageResult.@Nullable LocalBuild jarsOnly, final String image, final @Nullable String imageId) {
        return new ImageResult.LocalBuild(
                image,
                jarsOnly == null ? List.of() : jarsOnly.jars(),
                imageId,
                jarsOnly == null ? null : jarsOnly.jarDigests());
    }

    /**
     * Returns the hashes compose makes now, none when it cannot say. That is logged and leaves the registries.
     */
    private Map<String, String> wantedDefinitions() {
        try {
            return definitions.hashes();
        } catch (final java.io.IOException | RuntimeException failed) {
            log.warn("compose services unreadable: cause={}", failed.getMessage());
            return Map.of();
        }
    }

    private static boolean isOrphanedShortId(final String reference, final @Nullable String imageId) {
        return imageId != null
                && imageId.startsWith("sha256:")
                && reference.length() == 12
                && !reference.contains("/")
                && !reference.contains(":")
                && imageId.regionMatches(true, "sha256:".length(), reference, 0, reference.length());
    }

    /**
     * One image, checked against its registry.
     *
     * @param reference what the container was created from, for example {@code ghcr.io/nordtal/smp:latest}
     * @param imageId the sha256 of the image the container runs
     */
    public ImageCheck check(final String reference, final @Nullable String imageId) {
        final Optional<Docker.ImageIdentity> identity = docker.imageIdentity(imageId);
        if (identity.isEmpty()) {
            // Gone from the daemon's store; what its tag now means is still worth asking, though not proof.
            final Optional<Docker.ImageIdentity> current = docker.imageIdentity(reference);
            if (current.isPresent() && current.get().builtLocally()) {
                return new ImageCheck(
                        ImageResult.State.LOCAL,
                        reference + " no longer matches what this container runs: its tag was"
                                + " rebuilt locally while the container was only restarted, not"
                                + " recreated. The exact image this container runs cannot be read"
                                + " any more, and a --force-recreate (or a real update run) replaces"
                                + " it with that local build");
            }
            return new ImageCheck(
                    ImageResult.State.UNKNOWN,
                    reference + "'s image no longer exists in this daemon's store, and what its tag"
                            + " currently means could not be read either");
        }
        if (identity.get().builtLocally()) {
            return new ImageCheck(
                    ImageResult.State.LOCAL,
                    reference + " was built on this host and never published - the next real update"
                            + " run replaces it silently");
        }
        final List<String> local = identity.get().repoDigests();
        if (local.isEmpty()) {
            // No Identity.Build and no digest: built here and never pushed, under the graphdriver.
            return new ImageCheck(
                    ImageResult.State.LOCAL,
                    reference + " carries no registry digest and was not pulled either - built on"
                            + " this host and never published, the next real update run replaces it"
                            + " silently");
        }
        final Optional<String> remote = docker.registryDigest(reference);
        if (remote.isEmpty()) {
            return new ImageCheck(ImageResult.State.UNKNOWN, "the registry did not answer for " + reference);
        }
        final String wanted = remote.get();
        final boolean carriesIt = local.stream().anyMatch(digest -> digest.endsWith("@" + wanted));
        return new ImageCheck(carriesIt ? ImageResult.State.UP_TO_DATE : ImageResult.State.OUTDATED, null, wanted);
    }

    /** The state, why it could not be established when that is the answer, and the registry digest when read. */
    public record ImageCheck(
            ImageResult.State state,
            @Nullable String reason,
            @Nullable String remoteDigest) {

        public ImageCheck(final ImageResult.State state, final @Nullable String reason) {
            this(state, reason, null);
        }
    }

    private static String shortId(final String containerId) {
        return containerId.length() > 12 ? containerId.substring(0, 12) : containerId;
    }

    /** Docker's answer, with the cause of a failed read, which is the answer when Docker sent none. */
    private static String answerOf(final DockerException failure) {
        final Throwable cause = failure.getCause();
        return cause == null || cause.getMessage() == null
                ? messageOf(failure)
                : messageOf(failure) + " (" + cause.getMessage() + ")";
    }

    private static String messageOf(final Exception failure) {
        final String message = failure.getMessage();
        return message == null ? failure.getClass().getSimpleName() : message;
    }
}
