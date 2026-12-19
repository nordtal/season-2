package eu.nordtal.season.stewardagent.apply;

import eu.nordtal.season.database.DatabaseText;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.JarName;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.descriptor.LocalJars;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.Installation;
import eu.nordtal.season.stewardagent.plan.PluginsApi;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.source.Checksum;
import eu.nordtal.season.stewardagent.source.Downloads;
import eu.nordtal.season.stewardagent.source.Fetcher;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Turns an {@link UpdatePlan} into files on disk, one whole service at a time.
 *
 * Downloads are staged on the same filesystem and moved atomically once every artefact of a service is present.
 */
@Slf4j
public final class Applier {

    public static final String STAGING = ".nordtal-staging";

    /** Computes a file digest by algorithm; replaceable in tests to verify digest counts. */
    @FunctionalInterface
    interface Digester {

        String digest(Path file, String algorithm) throws IOException;
    }

    private final AgentEnvironmentSpec config;
    private final Fetcher fetcher;
    private final AgentWire.Topology topology;
    private final Consumer<Path> afterMove;
    private final Digester digester;

    public Applier(final AgentEnvironmentSpec config, final Fetcher fetcher, final AgentWire.Topology topology) {
        this(config, fetcher, topology, path -> {}, Downloads::digest);
    }

    /**
     * Package-visible hook so tests can observe or tamper with the destination before post-install byte verification.
     */
    Applier(
            final AgentEnvironmentSpec config,
            final Fetcher fetcher,
            final AgentWire.Topology topology,
            final Consumer<Path> afterMove) {
        this(config, fetcher, topology, afterMove, Downloads::digest);
    }

    Applier(
            final AgentEnvironmentSpec config,
            final Fetcher fetcher,
            final AgentWire.Topology topology,
            final Consumer<Path> afterMove,
            final Digester digester) {
        this.config = config;
        this.fetcher = fetcher;
        this.topology = topology;
        this.afterMove = Objects.requireNonNull(afterMove, "afterMove");
        this.digester = Objects.requireNonNull(digester, "digester");
    }

    public ApplyResult apply(final UpdatePlan plan) {
        return apply(plan, Map.of());
    }

    /**
     * Applies {@code plan}, verifying that every pinned local jar still holds its approved SHA-256 bytes before moving.
     *
     * @param pinnedLocalJars per service, local jar filename to expected lowercase hex SHA-256 digest
     */
    public ApplyResult apply(final UpdatePlan plan, final Map<String, Map<String, String>> pinnedLocalJars) {
        final List<ApplyResult.Outcome> outcomes = new ArrayList<>();
        final Path root = Path.of(config.volumesRoot());

        // A service moves together or not at all.
        final Map<String, List<Change>> byService = new LinkedHashMap<>();
        for (final Change change : plan.changes()) {
            if (change.service() != null) {
                byService
                        .computeIfAbsent(change.service(), key -> new ArrayList<>())
                        .add(change);
            }
        }

        for (final Map.Entry<String, List<Change>> entry : byService.entrySet()) {
            final List<UpdatePlan.Retiring> retiring = plan.retiring().stream()
                    .filter(gone -> gone.service().equals(entry.getKey()))
                    .toList();
            outcomes.addAll(applyService(
                    root,
                    entry.getKey(),
                    entry.getValue(),
                    retiring,
                    pinnedLocalJars.getOrDefault(entry.getKey(), Map.of())));
        }

        outcomes.addAll(fillStandbys(root, byService.keySet()));

        return new ApplyResult(List.copyOf(outcomes));
    }

    /** Fills the standby volumes, last and always. */
    private List<ApplyResult.Outcome> fillStandbys(final Path root, final Set<String> services) {
        return Standbys.fill(root, services, topology);
    }

    private List<ApplyResult.Outcome> applyService(
            final Path root,
            final String service,
            final List<Change> changes,
            final List<UpdatePlan.Retiring> retiring,
            final Map<String, String> pinnedJars) {
        final List<ApplyResult.Outcome> outcomes = new ArrayList<>();

        final Change blocked = UpdatePlan.blocker(changes);
        if (blocked != null) {
            markServiceBlocked(service, changes, blocked, outcomes);
            return outcomes;
        }

        markUnresolvedServerJarsSkipped(service, changes, outcomes);

        final List<Change> work = changes.stream()
                .filter(change -> change.status().isWork())
                .filter(change -> change.wanted() != null)
                .toList();

        markUnsupportedOrUnchanged(service, changes, outcomes);
        final Path volume = root.resolve(service);

        if (work.isEmpty()) {
            retiring.forEach(gone -> outcomes.add(retire(volume, gone)));
            return outcomes;
        }

        final Map<Path, Path> stagingByDestination = new LinkedHashMap<>();
        final Map<String, StagedArtifact> staged;
        try {
            staged = stageWork(volume, work, stagingByDestination);
        } catch (final IOException failed) {
            log.warn("staging failed: service={} cause={}", service, failed.getMessage());
            final String why = "download failed (" + failed.getMessage() + "); nothing on this server was moved";
            work.forEach(change ->
                    outcomes.add(new ApplyResult.Outcome(service, change.artifact(), ApplyResult.Status.FAILED, why)));
            stagingByDestination.values().forEach(Applier::quietlyDelete);
            return outcomes;
        }

        final @Nullable String localDrift = verifyPinnedLocalJars(volume, work, pinnedJars);
        if (localDrift != null) {
            work.forEach(change -> outcomes.add(
                    new ApplyResult.Outcome(service, change.artifact(), ApplyResult.Status.FAILED, localDrift)));
            stagingByDestination.values().forEach(Applier::quietlyDelete);
            return outcomes;
        }

        retiring.forEach(gone -> outcomes.add(retire(volume, gone)));
        outcomes.addAll(moveIntoPlace(service, volume, work, staged));
        stagingByDestination.values().forEach(Applier::quietlyDelete);
        return outcomes;
    }

    /** Verifies every pinned local jar on disk still matches its approved SHA-256 bytes before replacing any file. */
    private static @Nullable String verifyPinnedLocalJars(
            final Path volume, final List<Change> work, final Map<String, String> pinnedJars) {
        if (pinnedJars.isEmpty()) {
            return null;
        }
        for (final Change change : work) {
            final @Nullable String installed = change.installed();
            if (installed == null || !pinnedJars.containsKey(installed)) {
                continue;
            }
            final String expected = pinnedJars.get(installed);
            final Path jarPath = directoryFor(volume, change.artifact()).resolve(installed);
            if (!Files.isRegularFile(jarPath)) {
                return "local build " + installed + " disappeared before install; nothing on this server was moved";
            }
            try {
                final String actual = LocalJars.sha256(jarPath);
                if (!expected.equalsIgnoreCase(actual)) {
                    return "local build " + installed
                            + " changed on disk since confirmation; nothing on this server was moved";
                }
            } catch (final IOException unreadable) {
                return "local build " + installed + " could not be verified (" + unreadable.getMessage()
                        + "); nothing on this server was moved";
            }
        }
        return null;
    }

    private static void markServiceBlocked(
            final String service,
            final List<Change> changes,
            final Change blocked,
            final List<ApplyResult.Outcome> outcomes) {
        final String why =
                blocked.artifact() + " could not be checked" + why(blocked) + ", so nothing on this server was touched";
        changes.forEach(change ->
                outcomes.add(new ApplyResult.Outcome(service, change.artifact(), ApplyResult.Status.SKIPPED, why)));
    }

    private static void markUnresolvedServerJarsSkipped(
            final String service, final List<Change> changes, final List<ApplyResult.Outcome> outcomes) {
        // A server jar that could not be resolved does not block the plugins, which compile against the version.
        changes.stream()
                .filter(change -> change.status().isFailure())
                .filter(change -> isServerJar(change.artifact()))
                .forEach(change -> outcomes.add(new ApplyResult.Outcome(
                        service,
                        change.artifact(),
                        ApplyResult.Status.SKIPPED,
                        "could not be checked" + why(change)
                                + "; the build in .server/ stays, and the plugins were not held back for it")));
    }

    private static void markUnsupportedOrUnchanged(
            final String service, final List<Change> changes, final List<ApplyResult.Outcome> outcomes) {
        changes.stream()
                .filter(change -> !change.status().isWork())
                .filter(change -> !change.status().isFailure())
                .forEach(change -> outcomes.add(
                        change.status() == Change.Status.UNSUPPORTED
                                // Not UNCHANGED: nothing is there and nothing was attempted.
                                ? new ApplyResult.Outcome(
                                        service,
                                        change.artifact(),
                                        ApplyResult.Status.UNSUPPORTED,
                                        "no build for this Minecraft version yet")
                                : new ApplyResult.Outcome(
                                        service, change.artifact(), ApplyResult.Status.UNCHANGED, change.installed())));
    }

    /** Verified staged file pinned by exact byte count and SHA-256 before moving into place. */
    private record StagedArtifact(
            Path path, long bytes, String sha256, @Nullable Checksum publishedChecksum) {}

    private Map<String, StagedArtifact> stageWork(
            final Path volume, final List<Change> work, final Map<Path, Path> byDestination) throws IOException {
        final Map<String, StagedArtifact> staged = new LinkedHashMap<>();
        for (final Change change : work) {
            final RemoteFile wanted = Objects.requireNonNull(change.wanted(), "work is filtered to wanted() != null");
            final Path destination = directoryFor(volume, change.artifact());
            final Path staging = stagingFor(byDestination, destination);
            final Path target = staging.resolve(wanted.fileName());
            fetcher.fetch(wanted, target);
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException(wanted.fileName() + " was not staged as a regular file");
            }
            final String sha256 = digester.digest(target, "sha256");
            verifyPublishedChecksum(target, wanted.fileName(), wanted.checksum(), sha256);
            final long bytes = Files.size(target);
            staged.put(change.artifact(), new StagedArtifact(target, bytes, sha256, wanted.checksum()));
        }
        return staged;
    }

    private List<ApplyResult.Outcome> moveIntoPlace(
            final String service,
            final Path volume,
            final List<Change> work,
            final Map<String, StagedArtifact> staged) {
        final List<ApplyResult.Outcome> outcomes = new ArrayList<>();
        for (final Change change : work) {
            final RemoteFile wanted = Objects.requireNonNull(change.wanted(), "work is filtered to wanted() != null");
            final StagedArtifact pinned = Objects.requireNonNull(staged.get(change.artifact()), "staged artifact");
            final Path destination = directoryFor(volume, change.artifact()).resolve(wanted.fileName());
            final Path destinationDirectory =
                    Objects.requireNonNull(destination.getParent(), "resolved against a directory");
            Path backup = null;
            boolean movedIntoPlace = false;
            try {
                Files.createDirectories(destinationDirectory);
                if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                    final Path staging = Objects.requireNonNull(pinned.path().getParent(), "staged file parent");
                    backup = staging.resolve(wanted.fileName() + ".previous");
                    Files.move(
                            destination, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                }
                // ATOMIC_MOVE only: a silent copy fallback could leave a half-written jar.
                Files.move(
                        pinned.path(),
                        destination,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                movedIntoPlace = true;
                afterMove.accept(destination);
                verifyInstalledBytes(service, change.artifact(), destination, pinned);
                final List<String> removed =
                        removeSuperseded(destinationDirectory, change.artifact(), wanted.fileName());
                outcomes.add(new ApplyResult.Outcome(
                        service,
                        change.artifact(),
                        ApplyResult.Status.DONE,
                        describe(change, wanted, removed),
                        wanted.fileName()));
            } catch (final IOException failed) {
                restoreAfterFailure(destination, backup, movedIntoPlace);
                // This is the one case in which a server can be left mixed.
                outcomes.add(new ApplyResult.Outcome(
                        service,
                        change.artifact(),
                        ApplyResult.Status.FAILED,
                        "could not install " + wanted.fileName() + ": " + failed.getMessage()
                                + ". This server may now be part-updated; check it before restarting."));
            }
        }
        return outcomes;
    }

    /** Restores a replaced jar or deletes an unverified file so a failed check never strands rollback. */
    private static void restoreAfterFailure(
            final Path destination, final @Nullable Path backup, final boolean movedIntoPlace) {
        if (backup != null && Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.move(backup, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final IOException restoreFailed) {
                log.warn("could not restore previous jar: path={} cause={}", destination, restoreFailed.getMessage());
            }
        } else if (movedIntoPlace) {
            try {
                Files.deleteIfExists(destination);
            } catch (final IOException cleanupFailed) {
                log.warn("could not delete unverified jar: path={} cause={}", destination, cleanupFailed.getMessage());
            }
        }
    }

    /** Verifies the installed file on disk matches the exact requested and staged bytes for {@code service}. */
    private void verifyInstalledBytes(
            final String service, final String artifact, final Path installed, final StagedArtifact expected)
            throws IOException {
        if (!Files.isRegularFile(installed, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(
                    "installed artefact for " + service + "/" + artifact + " is missing or not a regular file");
        }
        final long actualBytes = Files.size(installed);
        if (actualBytes != expected.bytes()) {
            throw new IOException("installed artefact bytes mismatch for " + service + "/" + artifact + ": expected "
                    + expected.bytes() + " bytes, got " + actualBytes);
        }
        final String actualSha256 = digester.digest(installed, "sha256");
        if (!actualSha256.equalsIgnoreCase(expected.sha256())) {
            throw new IOException("installed artefact digest mismatch for " + service + "/" + artifact
                    + ": expected sha256 " + expected.sha256() + ", got " + actualSha256);
        }
        verifyPublishedChecksum(
                installed, installed.getFileName().toString(), expected.publishedChecksum(), actualSha256);
    }

    private void verifyPublishedChecksum(
            final Path file, final String fileName, final @Nullable Checksum expected, final String actualSha256)
            throws IOException {
        if (expected == null) {
            return;
        }
        final String actual =
                "sha256".equals(expected.algorithm()) ? actualSha256 : digester.digest(file, expected.algorithm());
        if (!actual.equalsIgnoreCase(expected.hex())) {
            throw new IOException(fileName + " does not match expected " + expected.algorithm() + ": expected "
                    + expected.hex() + ", got " + actual);
        }
    }

    /** Returns the staging directory of one destination, created on first use and emptied first. */
    private static Path stagingFor(final Map<Path, Path> known, final Path destination) throws IOException {
        final Path existing = known.get(destination);
        if (existing != null) {
            return existing;
        }
        final Path staging = destination.resolve(STAGING);
        deleteRecursively(staging);
        Files.createDirectories(staging);
        known.put(destination, staging);
        return staging;
    }

    private static Path directoryFor(final Path volume, final String artifact) {
        return isServerJar(artifact) ? volume.resolve(Installation.SERVER_CACHE) : volume.resolve(Installation.PLUGINS);
    }

    /** Deletes a retired plugin's jars and data folder; a failure names the file it stopped at. */
    private static ApplyResult.Outcome retire(final Path volume, final UpdatePlan.Retiring gone) {
        final Path plugins = volume.resolve(Installation.PLUGINS);
        final List<String> removed = new ArrayList<>();
        for (final String name : gone.files()) {
            try {
                PluginsApi.deleteTree(plugins.resolve(name));
                removed.add(name);
            } catch (final IOException failed) {
                return new ApplyResult.Outcome(
                        gone.service(),
                        gone.artifact(),
                        ApplyResult.Status.FAILED,
                        "could not remove " + name + ": " + failed.getMessage());
            }
        }
        return new ApplyResult.Outcome(
                gone.service(), gone.artifact(), ApplyResult.Status.DONE, "removed " + String.join(", ", removed));
    }

    private static boolean isServerJar(final String artifact) {
        return Topology.PAPER.equals(artifact) || Topology.VELOCITY.equals(artifact);
    }

    private static List<String> removeSuperseded(final Path directory, final String artifact, final String installed)
            throws IOException {
        final List<String> removed = new ArrayList<>();
        final boolean serverJar = isServerJar(artifact);
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (final Path entry : entries) {
                final String name = entry.getFileName().toString();
                final boolean superseded = serverJar
                        ? Installation.looksSupersededServerJar(name, installed)
                        : JarName.looksSuperseded(name, installed);
                if (Files.isRegularFile(entry) && superseded) {
                    Files.delete(entry);
                    removed.add(name);
                }
            }
        }
        return removed;
    }

    private static String describe(final Change change, final RemoteFile wanted, final List<String> removed) {
        final StringBuilder detail = new StringBuilder();
        if (change.installed() != null) {
            detail.append(change.installed()).append(" -> ");
        }
        detail.append(wanted.fileName());
        if (!removed.isEmpty()) {
            detail.append(" (removed ").append(String.join(", ", removed)).append(')');
        }
        return detail.toString();
    }

    private static void deleteRecursively(final @Nullable Path directory) throws IOException {
        if (directory == null) {
            return;
        }
        // The game's account owns the destination, so a link here could point the cleanup at a world or a secret.
        if (Files.isSymbolicLink(directory)) {
            Files.delete(directory);
            return;
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (final Path entry : entries) {
                Files.deleteIfExists(entry);
            }
        }
        Files.deleteIfExists(directory);
    }

    private static void quietlyDelete(final Path directory) {
        try {
            deleteRecursively(directory);
        } catch (final IOException leftBehind) {
            // The jars are in place, and the next run empties the directory before use.
            log.warn("directory not cleaned up: dir={} cause={}", directory, leftBehind.getMessage());
        }
    }

    private static String why(final Change change) {
        final MessageRef reason = change.reason();
        return reason == null ? "" : " (" + DatabaseText.english(reason) + ")";
    }
}
