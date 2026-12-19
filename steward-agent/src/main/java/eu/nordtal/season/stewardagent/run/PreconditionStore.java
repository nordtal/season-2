package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.descriptor.LocalJars;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Holds verified update preconditions between Steward enqueue and agent run execution, including one-shot hand-over.
 */
@Slf4j
public final class PreconditionStore {

    /** How long an unbound reservation remains valid while Steward writes the inbox row. */
    private static final Duration RESERVATION_TTL = Duration.ofMinutes(5);

    private static final String TOKEN_PATTERN = "[A-Za-z0-9-]+";
    private static final String PENDING_PREFIX = "pending-";
    private static final String RUN_PREFIX = "run-";
    private static final String JSON_SUFFIX = ".json";

    private final @Nullable Path directory;
    private final Supplier<Instant> now;
    private final Map<String, Bound> pending = new ConcurrentHashMap<>();
    private final Map<Long, Bound> byRun = new ConcurrentHashMap<>();

    private PreconditionStore(final @Nullable Path directory, final Supplier<Instant> now) {
        this.directory = directory;
        this.now = Objects.requireNonNull(now, "now");
    }

    /** Creates an in-memory precondition store for tests. */
    public static PreconditionStore inMemory(final Supplier<Instant> now) {
        return new PreconditionStore(null, now);
    }

    /** Creates a precondition store backed by {@code directory} so restarts and one-shot runs see entries. */
    public static PreconditionStore inDirectory(final Path directory, final Supplier<Instant> now) {
        return new PreconditionStore(Objects.requireNonNull(directory, "directory"), now);
    }

    /** One operator-verified precondition bound to its scope, local-build consent and pinned local targets. */
    public record Bound(
            String token,
            List<String> scope,
            String precondition,
            boolean replaceLocal,
            Actor actor,
            List<UpdatePreviewWire.LocalReplacement> localReplacements,
            Instant reservedAt,
            @Nullable String ownVersion,
            @Nullable String seasonTag,
            @Nullable List<String> holds,
            @Nullable List<String> missingSecrets) {

        public Bound {
            scope = scope == null ? List.of() : List.copyOf(scope);
            localReplacements = localReplacements == null ? List.of() : List.copyOf(localReplacements);
            holds = holds == null ? null : List.copyOf(holds);
            missingSecrets = missingSecrets == null ? null : List.copyOf(missingSecrets);
        }

        public Bound(
                final String token,
                final List<String> scope,
                final String precondition,
                final boolean replaceLocal,
                final Actor actor,
                final List<UpdatePreviewWire.LocalReplacement> localReplacements,
                final Instant reservedAt,
                final @Nullable String ownVersion) {
            this(
                    token,
                    scope,
                    precondition,
                    replaceLocal,
                    actor,
                    localReplacements,
                    reservedAt,
                    ownVersion,
                    null,
                    null,
                    null);
        }

        public Bound(
                final String token,
                final List<String> scope,
                final String precondition,
                final boolean replaceLocal,
                final Actor actor,
                final List<UpdatePreviewWire.LocalReplacement> localReplacements,
                final Instant reservedAt) {
            this(token, scope, precondition, replaceLocal, actor, localReplacements, reservedAt, null);
        }
    }

    /** Reserves a verified precondition and returns its token. */
    public String reserve(
            final List<String> scope,
            final String precondition,
            final boolean replaceLocal,
            final Actor actor,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements) {
        return reserve(scope, precondition, replaceLocal, actor, localReplacements, null);
    }

    /** Reserves a verified precondition evaluated under {@code ownVersion} and persists it on disk when configured. */
    public String reserve(
            final List<String> scope,
            final String precondition,
            final boolean replaceLocal,
            final Actor actor,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final @Nullable String ownVersion) {
        return reserve(
                scope, precondition, replaceLocal, actor, localReplacements, ownVersion, null, List.of(), List.of());
    }

    /** Reserves a verified precondition with its handover invariants and persists it on disk when configured. */
    public String reserve(
            final List<String> scope,
            final String precondition,
            final boolean replaceLocal,
            final Actor actor,
            final List<UpdatePreviewWire.LocalReplacement> localReplacements,
            final @Nullable String ownVersion,
            final @Nullable String seasonTag,
            final List<String> holds,
            final List<Work.Finding> missingSecrets) {
        pruneExpired();
        final String token = UUID.randomUUID().toString();
        final List<String> normalized = scope.stream().sorted().toList();
        final List<String> normalizedHolds = holds.stream().distinct().sorted().toList();
        final Bound entry = new Bound(
                token,
                normalized,
                precondition,
                replaceLocal,
                actor,
                localReplacements,
                now.get(),
                ownVersion,
                seasonTag,
                normalizedHolds,
                missingSecretKeys(missingSecrets));
        if (directory != null) {
            writeAtomic(pendingFile(token), entry);
        }
        pending.put(token, entry);
        return token;
    }

    /**
     * Attaches a previously reserved precondition to {@code runId} so execution and one-shot handover read it.
     *
     * @return {@code true} when the reservation existed, was unexpired and was persisted; {@code false} otherwise
     */
    public boolean bind(final String token, final long runId) {
        if (token == null || !token.matches(TOKEN_PATTERN) || runId <= 0) {
            return false;
        }
        pruneExpired();
        final Instant cutoff = now.get().minus(RESERVATION_TTL);
        Bound reserved = pending.remove(token);
        if (reserved == null && directory != null) {
            reserved = readFile(pendingFile(token)).orElse(null);
        }
        if (reserved == null || reserved.reservedAt().isBefore(cutoff)) {
            deleteQuietly(pendingFileOrNull(token));
            return false;
        }
        if (directory != null) {
            writeAtomic(runFile(runId), reserved);
            deleteQuietly(pendingFile(token));
        }
        byRun.put(runId, reserved);
        return true;
    }

    /** Drops an unused reservation when enqueueing failed before creating a run row. */
    public void release(final String token) {
        if (token == null || !token.matches(TOKEN_PATTERN)) {
            return;
        }
        pending.remove(token);
        deleteQuietly(pendingFileOrNull(token));
    }

    /** Returns the bound precondition explicitly attached to {@code runId}, never adopting unbound reservations. */
    public Optional<Bound> findForRun(final long runId) {
        pruneExpired();
        final Bound bound = byRun.get(runId);
        if (bound != null) {
            return Optional.of(bound);
        }
        final Optional<Bound> fromDisk = readRunFile(runId);
        fromDisk.ifPresent(loaded -> byRun.put(runId, loaded));
        return fromDisk;
    }

    /** Removes the stored precondition for {@code runId} after the run has settled without hand-over. */
    public void clearRun(final long runId) {
        byRun.remove(runId);
        deleteQuietly(runFileOrNull(runId));
    }

    /** Removes bound preconditions whose run is no longer open (after orphan settlement or crash recovery). */
    public void pruneSettled(final LongPredicate stillOpen) {
        Objects.requireNonNull(stillOpen, "stillOpen");
        pruneExpired();
        final Set<Long> boundIds = new LinkedHashSet<>(byRun.keySet());
        if (directory != null && Files.isDirectory(directory)) {
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory, RUN_PREFIX + "*" + JSON_SUFFIX)) {
                for (final Path entry : entries) {
                    parseRunId(entry.getFileName().toString()).ifPresent(boundIds::add);
                }
            } catch (final IOException unreadable) {
                log.debug("bound precondition directory unreadable: cause={}", unreadable.getMessage());
            }
        }
        for (final Long runId : boundIds) {
            if (!stillOpen.test(runId)) {
                clearRun(runId);
            }
        }
    }

    private void pruneExpired() {
        final Instant cutoff = now.get().minus(RESERVATION_TTL);
        pending.entrySet().removeIf(entry -> entry.getValue().reservedAt().isBefore(cutoff));
        if (directory == null || !Files.isDirectory(directory)) {
            return;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory, PENDING_PREFIX + "*" + JSON_SUFFIX)) {
            for (final Path entry : entries) {
                final Optional<Bound> loaded = readFile(entry);
                if (loaded.isEmpty() || loaded.get().reservedAt().isBefore(cutoff)) {
                    deleteQuietly(entry);
                }
            }
        } catch (final IOException unreadable) {
            log.debug("pending precondition directory unreadable: cause={}", unreadable.getMessage());
        }
    }

    private static Optional<Long> parseRunId(final String fileName) {
        if (!fileName.startsWith(RUN_PREFIX) || !fileName.endsWith(JSON_SUFFIX)) {
            return Optional.empty();
        }
        final String middle = fileName.substring(RUN_PREFIX.length(), fileName.length() - JSON_SUFFIX.length());
        try {
            return Optional.of(Long.parseLong(middle));
        } catch (final NumberFormatException malformed) {
            return Optional.empty();
        }
    }

    private Path runFile(final long runId) {
        return Objects.requireNonNull(directory).resolve(RUN_PREFIX + runId + JSON_SUFFIX);
    }

    private @Nullable Path runFileOrNull(final long runId) {
        return directory == null ? null : runFile(runId);
    }

    private Path pendingFile(final String token) {
        return Objects.requireNonNull(directory).resolve(PENDING_PREFIX + token + JSON_SUFFIX);
    }

    private @Nullable Path pendingFileOrNull(final String token) {
        return directory == null ? null : pendingFile(token);
    }

    private void writeAtomic(final Path target, final Bound bound) {
        final Path dir = Objects.requireNonNull(directory);
        try {
            Files.createDirectories(dir);
            final Path tmp = dir.resolve(target.getFileName() + ".tmp");
            Files.writeString(tmp, Json.encode(bound), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (final IOException failed) {
            throw new IllegalStateException("precondition could not be persisted: " + failed.getMessage(), failed);
        }
    }

    private Optional<Bound> readRunFile(final long runId) {
        return directory == null ? Optional.empty() : readFile(runFile(runId));
    }

    private Optional<Bound> readFile(final Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(Json.decode(Files.readString(file, StandardCharsets.UTF_8), Bound.class));
        } catch (final IOException | RuntimeException unreadable) {
            log.warn("precondition file unreadable: file={} cause={}", file.getFileName(), unreadable.getMessage());
            return Optional.empty();
        }
    }

    private static void deleteQuietly(final @Nullable Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (final IOException ignored) {
            log.debug("precondition file not deleted: file={}", file.getFileName(), ignored);
        }
    }

    /** Re-evaluates the plan with freshly hashed local jars under the run lock and returns any mismatch sentence. */
    static @Nullable String verify(
            final String volumesRoot,
            final UpdatePlan fullPlan,
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> scope,
            final List<String> holds,
            final List<String> resting,
            final List<Work.Finding> missingSecrets,
            final Instant evaluatedAt,
            final @Nullable String ownVersion,
            final boolean oneShot,
            final Bound bound) {
        if (oneShot) {
            return verifyOneShot(volumesRoot, fullPlan, images, scope, holds, missingSecrets, bound);
        }
        final Map<String, Map<String, String>> freshDigests = freshLocalJarDigests(volumesRoot, images);
        final UpdatePlanner.Evaluation current = UpdatePlanner.evaluate(
                fullPlan,
                images,
                topology,
                scope,
                holds,
                resting,
                missingSecrets,
                ownVersion,
                evaluatedAt,
                UpdatePlanner.resolverRevisionOf(fullPlan),
                freshDigests);
        if (!current.localReplacements().equals(bound.localReplacements())) {
            return "A local build changed since confirmation. Review the refreshed plan before running again.";
        }
        if (!current.preview().precondition().equals(bound.precondition())) {
            return "The update plan changed since confirmation. Review the refreshed plan before running again.";
        }
        return null;
    }

    /** Verifies cross-handover invariants for a one-shot run without comparing the pre-handover plan hash. */
    private static @Nullable String verifyOneShot(
            final String volumesRoot,
            final UpdatePlan fullPlan,
            final ImageResult images,
            final List<String> scope,
            final List<String> holds,
            final List<Work.Finding> missingSecrets,
            final Bound bound) {
        if (bound.seasonTag() != null && !bound.seasonTag().equals(fullPlan.seasonTag())) {
            return "The update plan changed since confirmation. Review the refreshed plan before running again.";
        }
        final @Nullable List<String> boundHolds = bound.holds();
        if (boundHolds != null) {
            final Set<String> currentScopedHolds = holds.stream()
                    .filter(service -> scope.isEmpty() || scope.contains(service))
                    .collect(java.util.stream.Collectors.toSet());
            final Set<String> boundScopedHolds = boundHolds.stream()
                    .filter(service -> scope.isEmpty() || scope.contains(service))
                    .collect(java.util.stream.Collectors.toSet());
            if (!currentScopedHolds.equals(boundScopedHolds)) {
                return "The update plan changed since confirmation. Review the refreshed plan before running again.";
            }
        }
        final @Nullable List<String> boundMissingSecrets = bound.missingSecrets();
        if (boundMissingSecrets != null) {
            final boolean hasNewMissingSecret =
                    missingSecretKeys(missingSecrets).stream().anyMatch(key -> !boundMissingSecrets.contains(key));
            if (hasNewMissingSecret) {
                return "The update plan changed since confirmation. Review the refreshed plan before running again.";
            }
        }
        final Map<String, Map<String, String>> freshDigests = freshLocalJarDigests(volumesRoot, images, bound);
        if (!boundLocalTargetsUnchanged(images, freshDigests, bound)
                || hasUnconfirmedLocalTarget(fullPlan, images, freshDigests, scope, holds, bound)) {
            return "A local build changed since confirmation. Review the refreshed plan before running again.";
        }
        return null;
    }

    private static boolean boundLocalTargetsUnchanged(
            final ImageResult images, final Map<String, Map<String, String>> freshDigests, final Bound bound) {
        for (final UpdatePreviewWire.LocalReplacement replacement : bound.localReplacements()) {
            final String service = replacement.service();
            if (replacement.targetKind() == UpdatePreviewWire.LocalTargetKind.JAR) {
                final @Nullable String actual =
                        freshDigests.getOrDefault(service, Map.of()).get(replacement.installed());
                if (actual == null || !Objects.equals(replacement.installedDigest(), actual)) {
                    return false;
                }
            } else if (replacement.targetKind() == UpdatePreviewWire.LocalTargetKind.IMAGE) {
                final @Nullable String currentImageId = currentImageIdOf(images, service);
                if (currentImageId == null || !Objects.equals(replacement.installedDigest(), currentImageId)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hasUnconfirmedLocalTarget(
            final UpdatePlan fullPlan,
            final ImageResult images,
            final Map<String, Map<String, String>> freshDigests,
            final List<String> scope,
            final List<String> holds,
            final Bound bound) {
        for (final Map.Entry<String, ImageResult.LocalBuild> entry :
                images.localBuilds().entrySet()) {
            final String service = entry.getKey();
            if ((!scope.isEmpty() && !scope.contains(service)) || holds.contains(service)) {
                continue;
            }
            if (entry.getValue().image() != null
                    && (images.isOutdated(service) || hasServiceWork(fullPlan, service))
                    && !hasBoundTarget(bound, UpdatePreviewWire.LocalTargetKind.IMAGE, service, null)) {
                return true;
            }
        }
        for (final Change change : fullPlan.changes()) {
            final @Nullable String service = change.service();
            final @Nullable String installed = change.installed();
            if (service == null
                    || installed == null
                    || !change.status().isWork()
                    || (!scope.isEmpty() && !scope.contains(service))
                    || holds.contains(service)) {
                continue;
            }
            if (freshDigests.getOrDefault(service, Map.of()).containsKey(installed)
                    && !hasBoundTarget(bound, UpdatePreviewWire.LocalTargetKind.JAR, service, installed)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasServiceWork(final UpdatePlan plan, final String service) {
        return plan.changes().stream()
                .anyMatch(change ->
                        service.equals(change.service()) && change.status().isWork());
    }

    private static boolean hasBoundTarget(
            final Bound bound,
            final UpdatePreviewWire.LocalTargetKind kind,
            final String service,
            final @Nullable String installed) {
        return bound.localReplacements().stream()
                .anyMatch(one -> one.targetKind() == kind
                        && service.equals(one.service())
                        && (installed == null || installed.equals(one.installed())));
    }

    private static @Nullable String currentImageIdOf(final ImageResult images, final String service) {
        final ImageResult.@Nullable LocalBuild build = images.localBuilds().get(service);
        if (build != null && build.imageId() != null) {
            return build.imageId();
        }
        final ImageResult.@Nullable Identity identity = images.identity(service);
        return identity == null ? null : identity.imageId();
    }

    private static List<String> missingSecretKeys(final List<Work.Finding> missingSecrets) {
        final List<String> keys = new ArrayList<>();
        for (final Work.Finding finding : missingSecrets) {
            final String service = Objects.toString(finding.service(), "");
            if (finding.names().isEmpty()) {
                keys.add(service);
            } else {
                for (final String name : finding.names()) {
                    keys.add(service + ":" + name);
                }
            }
        }
        return keys.stream().distinct().sorted().toList();
    }

    static Map<String, Map<String, String>> freshLocalJarDigests(final String volumesRoot, final ImageResult images) {
        return freshLocalJarDigests(volumesRoot, images, null);
    }

    private static Map<String, Map<String, String>> freshLocalJarDigests(
            final String volumesRoot, final ImageResult images, final @Nullable Bound bound) {
        final Set<String> services = new LinkedHashSet<>(images.localBuilds().keySet());
        if (bound != null) {
            for (final UpdatePreviewWire.LocalReplacement replacement : bound.localReplacements()) {
                if (replacement.targetKind() == UpdatePreviewWire.LocalTargetKind.JAR) {
                    services.add(replacement.service());
                }
            }
        }
        if (services.isEmpty()) {
            return Map.of();
        }
        final LocalJars localJars = new LocalJars(Path.of(volumesRoot));
        final Map<String, Map<String, String>> digests = new LinkedHashMap<>();
        for (final String service : services) {
            final Map<String, String> serviceDigests = localJars.freshDigestsOf(service);
            if (!serviceDigests.isEmpty()) {
                digests.put(service, serviceDigests);
            }
        }
        return Map.copyOf(digests);
    }

    static Map<String, Map<String, String>> pinnedLocalJarsOf(final @Nullable Bound bound) {
        if (bound == null || bound.localReplacements().isEmpty()) {
            return Map.of();
        }
        final Map<String, Map<String, String>> pinned = new LinkedHashMap<>();
        for (final UpdatePreviewWire.LocalReplacement replacement : bound.localReplacements()) {
            if (replacement.targetKind() == UpdatePreviewWire.LocalTargetKind.JAR
                    && replacement.installedDigest() != null
                    && !replacement.installedDigest().isBlank()) {
                pinned.computeIfAbsent(replacement.service(), ignored -> new LinkedHashMap<>())
                        .put(replacement.installed(), replacement.installedDigest());
            }
        }
        return pinned;
    }
}
