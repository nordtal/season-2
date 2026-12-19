package eu.nordtal.season.stewardagent.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.PluginJars;
import eu.nordtal.season.stewardagent.apply.Applier;
import eu.nordtal.season.stewardagent.apply.ApplyResult;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.descriptor.LocalJars;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.plan.Work;
import eu.nordtal.season.stewardagent.source.Checksum;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests byte-pinned local-build replacement verification and precondition store persistence. */
class PreconditionExecutionTest {

    @TempDir
    Path temp;

    @Test
    void swappingLocalJarBytesUnderTheSameFilenameRefusesInstallWithoutMovingFiles() throws IOException {
        final Path volumes = temp.resolve("volumes");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final FileTime originalMtime = Files.getLastModifiedTime(localJar);

        final LocalJars scanner = new LocalJars(volumes);
        final String digestA = scanner.freshDigestsOf("smp").get("smp-0.17.0.jar");

        // Replace A by B under the exact same filename and restore the timestamp to defeat mtime caches.
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-B"));
        Files.setLastModifiedTime(localJar, originalMtime);

        final String digestB = scanner.freshDigestsOf("smp").get("smp-0.17.0.jar");
        assertNotEquals(digestA, digestB);

        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.18.0",
                "smp-0.18.0.jar",
                java.net.URI.create("https://example.test/smp-0.18.0.jar"),
                Checksum.sha256(PreconditionHash.sha256("new-release-bytes")));
        final UpdatePlan plan = new UpdatePlan(
                Instant.EPOCH,
                "v0.18.0",
                false,
                List.of(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", wanted, null)),
                List.of(),
                List.of());
        final Applier applier = new Applier(
                new AgentEnvironmentSpec() {
                    @Override
                    public String volumesRoot() {
                        return volumes.toString();
                    }
                },
                (file, target) -> Files.writeString(target, "new-release-bytes"),
                new AgentWire.Topology(List.of(), List.of()));

        final ApplyResult refused = applier.apply(plan, Map.of("smp", Map.of("smp-0.17.0.jar", digestA)));
        assertTrue(refused.hasFailures());
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.18.0.jar")));
        assertTrue(Files.exists(localJar));
        assertEquals(digestB, LocalJars.sha256(localJar));

        final ApplyResult accepted = applier.apply(plan, Map.of("smp", Map.of("smp-0.17.0.jar", digestB)));
        assertFalse(accepted.hasFailures());
        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.18.0.jar")));
        assertFalse(Files.exists(localJar));
    }

    @Test
    void pinnedLocalJarDriftPreventsDeletingRetiredPlugins() throws IOException {
        final Path volumes = temp.resolve("volumes-retire");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        final Path retiredJar = volumes.resolve("smp/plugins/old-plugin-1.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        Files.writeString(retiredJar, "retired-jar-bytes");
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-B"));

        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.18.0",
                "smp-0.18.0.jar",
                java.net.URI.create("https://example.test/smp-0.18.0.jar"),
                Checksum.sha256(PreconditionHash.sha256("new-release-bytes")));
        final UpdatePlan plan = new UpdatePlan(
                Instant.EPOCH,
                "v0.18.0",
                false,
                List.of(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", wanted, null)),
                List.of(),
                List.of(),
                List.of(new UpdatePlan.Retiring("smp", "old-plugin", List.of("old-plugin-1.0.jar"))));
        final Applier applier = new Applier(
                new AgentEnvironmentSpec() {
                    @Override
                    public String volumesRoot() {
                        return volumes.toString();
                    }
                },
                (file, target) -> Files.writeString(target, "new-release-bytes"),
                new AgentWire.Topology(List.of(), List.of()));

        final ApplyResult refused = applier.apply(plan, Map.of("smp", Map.of("smp-0.17.0.jar", digestA)));
        assertTrue(refused.hasFailures());
        assertTrue(Files.exists(retiredJar), "retired plugin must not be deleted when a pinned local jar drifted");
    }

    @Test
    void preconditionStorePersistsBoundRunsAcrossRestartsAndOneShotHandOver() {
        final Path storeDir = temp.resolve("preconditions");
        final Instant now = Instant.parse("2026-12-06T09:00:00Z");
        final Actor operator = Actor.person(eu.nordtal.season.common.id.DiscordId.of("12345"));
        final List<UpdatePreviewWire.LocalReplacement> replacements = List.of(new UpdatePreviewWire.LocalReplacement(
                UpdatePreviewWire.LocalTargetKind.JAR,
                "smp",
                "smp",
                "smp-0.17.0.jar",
                "digest-a",
                "smp-0.18.0.jar",
                "sha256:bbbb"));

        final PreconditionStore writer = PreconditionStore.inDirectory(storeDir, () -> now);
        final String token = writer.reserve(List.of("smp"), "plan-abc", true, operator, replacements, "0.17.0");
        assertTrue(writer.bind(token, 42L));

        final PreconditionStore oneShotReader = PreconditionStore.inDirectory(storeDir, () -> now);
        final PreconditionStore.Bound found = oneShotReader.findForRun(42L).orElseThrow();

        assertEquals("plan-abc", found.precondition());
        assertEquals(replacements, found.localReplacements());
        assertEquals("0.17.0", found.ownVersion());

        oneShotReader.clearRun(42L);
        assertTrue(oneShotReader.findForRun(42L).isEmpty());
    }

    @Test
    void pendingReservationsPersistAcrossRestartsFailClosedOnMissingTokenAndCannotBeStolen() {
        final Path storeDir = temp.resolve("preconditions-pending");
        final Instant now = Instant.parse("2026-12-06T09:00:00Z");
        final Actor operator = Actor.person(eu.nordtal.season.common.id.DiscordId.of("12345"));

        final PreconditionStore beforeRestart = PreconditionStore.inDirectory(storeDir, () -> now);
        final String token = beforeRestart.reserve(List.of("smp"), "plan-abc", true, operator, List.of(), "0.17.0");

        // An unpinned run with matching scope/actor/replaceLocal must never steal a pending reservation.
        assertTrue(beforeRestart.findForRun(99L).isEmpty());

        // After a restart, the persisted pending reservation can still be explicitly bound by token.
        final PreconditionStore afterRestart = PreconditionStore.inDirectory(storeDir, () -> now);
        assertFalse(afterRestart.bind("missing-token", 77L));
        assertTrue(afterRestart.bind(token, 77L));
        assertFalse(afterRestart.bind(token, 78L), "a consumed token cannot be bound twice");
        assertEquals("plan-abc", afterRestart.findForRun(77L).orElseThrow().precondition());
    }

    @Test
    void oneShotHandoverVerifiesBoundPreconditionWhenOwnVersionEqualsTargetRelease() throws IOException {
        final Path volumes = temp.resolve("volumes-oneshot");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        final Instant evaluatedAt = Instant.parse("2026-12-06T09:01:00Z");
        final UpdatePlan releasePlan = smpReleasePlan("v0.18.0");
        final PreconditionStore.Bound bound = reserveReleaseHandover(releasePlan, digestA, evaluatedAt, 50L);
        final AgentWire.Topology newTopology = smpTopology("ghcr.io/nordtal/smp:0.18.0");
        final ImageResult newImages =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage1", "sha256:remote2");

        // One-shot container runs at 0.18.0 with the new-release topology and OUTDATED ImageResult.
        assertNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of(),
                List.of(),
                evaluatedAt.plusSeconds(10),
                bound));

        // A changed local image ID must be refused across handover.
        final ImageResult driftedImage =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage2", "sha256:remote2");
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                driftedImage,
                newTopology,
                List.of(),
                List.of(),
                evaluatedAt.plusSeconds(15),
                bound));

        // If a local jar changes on disk before the one-shot runs, verification must still refuse.
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-B"));
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of(),
                List.of(),
                evaluatedAt.plusSeconds(20),
                bound));
    }

    @Test
    void oneShotHandoverRefusesDifferentSeasonTagNewHoldOrMissingSecret() throws IOException {
        final Path volumes = temp.resolve("volumes-oneshot-invariants");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        final Instant evaluatedAt = Instant.parse("2026-12-06T09:01:00Z");
        final UpdatePlan releasePlan = smpReleasePlan("v0.18.0");
        final PreconditionStore.Bound bound = reserveReleaseHandover(releasePlan, digestA, evaluatedAt, 51L);
        final AgentWire.Topology newTopology = smpTopology("ghcr.io/nordtal/smp:0.18.0");
        final ImageResult newImages =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage1", "sha256:remote2");

        assertNotNull(verifyOneShot(
                volumes,
                smpReleasePlan("v0.19.0"),
                newImages,
                newTopology,
                List.of(),
                List.of(),
                evaluatedAt.plusSeconds(12),
                bound));
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of("smp"),
                List.of(),
                evaluatedAt.plusSeconds(13),
                bound));
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of(),
                List.of(new Work.Finding(
                        "smp", RunStep.Outcome.WARNING, RunStep.Reason.MISSING_SECRET, List.of("KEY"))),
                evaluatedAt.plusSeconds(14),
                bound));
    }

    @Test
    void oneShotHandoverRefusesWhenAnExistingHoldIsLifted() throws IOException {
        final Path volumes = temp.resolve("volumes-oneshot-lifted-hold");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        final Instant evaluatedAt = Instant.parse("2026-12-06T09:01:00Z");
        final UpdatePlan releasePlan = smpReleasePlan("v0.18.0");
        final UpdatePlanner.Evaluation reviewed = UpdatePlanner.evaluate(
                releasePlan,
                smpLocalImageAndJar(ImageResult.State.LOCAL, digestA, "sha256:localimage1", "sha256:remote1"),
                smpTopology("ghcr.io/nordtal/smp:0.17.0"),
                List.of(),
                List.of("limbo"),
                List.of(),
                List.of(),
                "0.17.0",
                evaluatedAt,
                UpdatePlanner.resolverRevisionOf(releasePlan),
                Map.of("smp", Map.of("smp-0.17.0.jar", digestA)));
        final PreconditionStore.Bound bound = reserveAndBind(reviewed, evaluatedAt, 52L);
        final AgentWire.Topology newTopology = smpTopology("ghcr.io/nordtal/smp:0.18.0");
        final ImageResult newImages =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage1", "sha256:remote2");

        // Same hold still active passes; lifting the hold changes the scoped hold set and must refuse.
        assertNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of("limbo"),
                List.of(),
                evaluatedAt.plusSeconds(10),
                bound));
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of(),
                List.of(),
                evaluatedAt.plusSeconds(11),
                bound));
    }

    @Test
    void oneShotHandoverAcceptsLegacyBoundJsonWithoutInvariantsWhenHoldsAndMissingSecretsExist() throws IOException {
        final Path volumes = temp.resolve("volumes-oneshot-legacy");
        final Path storeDir = temp.resolve("preconditions-legacy");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        final Instant evaluatedAt = Instant.parse("2026-12-06T09:01:00Z");
        final UpdatePlan releasePlan = smpReleasePlan("v0.18.0");
        final PreconditionStore.Bound current = reserveReleaseHandover(releasePlan, digestA, evaluatedAt, 53L);

        // Simulate a run-<id>.json persisted by an older resident agent without seasonTag, holds or missingSecrets.
        final var legacyJson = Json.tree(Json.encode(current)).getAsJsonObject();
        legacyJson.remove("seasonTag");
        legacyJson.remove("holds");
        legacyJson.remove("missingSecrets");
        Files.createDirectories(storeDir);
        Files.writeString(storeDir.resolve("run-53.json"), legacyJson.toString());

        final PreconditionStore.Bound legacyBound = PreconditionStore.inDirectory(
                        storeDir, () -> evaluatedAt.plusSeconds(10))
                .findForRun(53L)
                .orElseThrow();
        final AgentWire.Topology newTopology = smpTopology("ghcr.io/nordtal/smp:0.18.0");
        final ImageResult newImages =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage1", "sha256:remote2");
        final List<Work.Finding> missingSecrets = List.of(
                new Work.Finding("smp", RunStep.Outcome.WARNING, RunStep.Reason.MISSING_SECRET, List.of("KEY")));

        assertNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of("hunger-games"),
                missingSecrets,
                evaluatedAt,
                legacyBound));

        // Pinned local targets remain enforced for legacy handovers.
        final ImageResult driftedImage =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage2", "sha256:remote2");
        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                driftedImage,
                newTopology,
                List.of("hunger-games"),
                missingSecrets,
                evaluatedAt,
                legacyBound));
    }

    @Test
    void oneShotHandoverRoundTrippedEmptyInvariantsStillRefuseNewHoldOrMissingSecret() throws IOException {
        final Path volumes = temp.resolve("volumes-oneshot-roundtrip");
        final Path storeDir = temp.resolve("preconditions-roundtrip");
        final Path localJar = volumes.resolve("smp/plugins/smp-0.17.0.jar");
        PluginJars.write(localJar, "{\"id\": \"smp\", \"local\": true}", Map.of("build.txt", "build-A"));
        final String digestA = new LocalJars(volumes).freshDigestsOf("smp").get("smp-0.17.0.jar");

        final Instant evaluatedAt = Instant.parse("2026-12-06T09:01:00Z");
        final UpdatePlan releasePlan = smpReleasePlan("v0.18.0");
        final PreconditionStore.Bound current = reserveReleaseHandover(releasePlan, digestA, evaluatedAt, 54L);
        Files.createDirectories(storeDir);
        Files.writeString(storeDir.resolve("run-54.json"), Json.encode(current));

        final PreconditionStore.Bound fromDisk = PreconditionStore.inDirectory(
                        storeDir, () -> evaluatedAt.plusSeconds(10))
                .findForRun(54L)
                .orElseThrow();
        final AgentWire.Topology newTopology = smpTopology("ghcr.io/nordtal/smp:0.18.0");
        final ImageResult newImages =
                smpLocalImageAndJar(ImageResult.State.OUTDATED, digestA, "sha256:localimage1", "sha256:remote2");
        final List<Work.Finding> missingSecrets = List.of(
                new Work.Finding("smp", RunStep.Outcome.WARNING, RunStep.Reason.MISSING_SECRET, List.of("KEY")));

        assertNotNull(verifyOneShot(
                volumes,
                releasePlan,
                newImages,
                newTopology,
                List.of("hunger-games"),
                List.of(),
                evaluatedAt,
                fromDisk));
        assertNotNull(verifyOneShot(
                volumes, releasePlan, newImages, newTopology, List.of(), missingSecrets, evaluatedAt, fromDisk));
    }

    private static PreconditionStore.Bound reserveReleaseHandover(
            final UpdatePlan releasePlan, final String digestA, final Instant evaluatedAt, final long runId) {
        final UpdatePlanner.Evaluation reviewed = UpdatePlanner.evaluate(
                releasePlan,
                smpLocalImageAndJar(ImageResult.State.LOCAL, digestA, "sha256:localimage1", "sha256:remote1"),
                smpTopology("ghcr.io/nordtal/smp:0.17.0"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                evaluatedAt,
                UpdatePlanner.resolverRevisionOf(releasePlan),
                Map.of("smp", Map.of("smp-0.17.0.jar", digestA)));
        assertEquals(Release.Standing.NEWER, reviewed.standing());
        assertEquals(2, reviewed.localReplacements().size());
        return reserveAndBind(reviewed, evaluatedAt, runId);
    }

    private static AgentWire.Topology smpTopology(final String image) {
        return new AgentWire.Topology(
                List.of(new AgentWire.Service("smp", image, true, true, null, null, AgentWire.Renewal.RUN)), List.of());
    }

    private static UpdatePlan smpReleasePlan(final String tag) {
        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.18.0",
                "smp-0.18.0.jar",
                java.net.URI.create("https://example.test/smp-0.18.0.jar"),
                Checksum.sha256("aaaa"));
        return new UpdatePlan(
                Instant.parse("2026-12-06T09:00:00Z"),
                tag,
                false,
                List.of(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", wanted, null)),
                List.of(),
                List.of());
    }

    private static ImageResult smpLocalImageAndJar(
            final ImageResult.State state, final String jarDigest, final String imageId, final String remoteDigest) {
        return ImageResult.of(Map.of("smp", state))
                .withLocalBuilds(Map.of(
                        "smp",
                        new ImageResult.LocalBuild(
                                "ghcr.io/nordtal/smp:0.17.0",
                                List.of("smp-0.17.0.jar"),
                                imageId,
                                Map.of("smp-0.17.0.jar", jarDigest))))
                .withIdentities(
                        Map.of("smp", new ImageResult.Identity("ghcr.io/nordtal/smp:0.17.0", imageId, remoteDigest)));
    }

    private static PreconditionStore.Bound reserveAndBind(
            final UpdatePlanner.Evaluation reviewed, final Instant at, final long runId) {
        final PreconditionStore store = PreconditionStore.inMemory(() -> at);
        final Actor operator = Actor.person(eu.nordtal.season.common.id.DiscordId.of("12345"));
        final String token = store.reserve(
                List.of(),
                reviewed.preview().precondition(),
                true,
                operator,
                reviewed.localReplacements(),
                reviewed.ownVersion(),
                reviewed.preview().seasonTag(),
                reviewed.holds(),
                reviewed.missingSecrets());
        assertTrue(store.bind(token, runId));
        return store.findForRun(runId).orElseThrow();
    }

    private static @Nullable String verifyOneShot(
            final Path volumes,
            final UpdatePlan releasePlan,
            final ImageResult images,
            final AgentWire.Topology topology,
            final List<String> holds,
            final List<Work.Finding> missingSecrets,
            final Instant at,
            final PreconditionStore.Bound bound) {
        return PreconditionStore.verify(
                volumes.toString(),
                releasePlan,
                images,
                topology,
                List.of(),
                holds,
                List.of(),
                missingSecrets,
                at,
                "0.18.0",
                true,
                bound);
    }

    @Test
    void unreachableRuntimeClearsBoundPrecondition() {
        final Path storeDir = temp.resolve("preconditions-runtime");
        final Instant now = Instant.parse("2026-12-06T09:00:00Z");
        final PreconditionStore store = PreconditionStore.inDirectory(storeDir, () -> now);
        final FakeDirectory directory = new FakeDirectory();
        final var request = directory.submit(
                eu.nordtal.season.database.update.UpdateKind.UPDATE, Actor.HOST, java.time.Duration.ZERO);
        final String token = store.reserve(List.of(), "plan-1", false, Actor.HOST, List.of());
        assertTrue(store.bind(token, request.id()));

        final FakeContainers containers = new FakeContainers().unreachable();
        final eu.nordtal.season.database.TestDatabase postgres = eu.nordtal.season.database.TestDatabase.fresh();
        try (eu.nordtal.season.settings.Database database = eu.nordtal.season.settings.Database.open(
                new eu.nordtal.season.settings.DatabaseSpec() {
                    @Override
                    public String jdbcUrl() {
                        return postgres.jdbcUrl();
                    }

                    @Override
                    public String username() {
                        return postgres.username();
                    }

                    @Override
                    public String password() {
                        return postgres.password();
                    }
                },
                "steward-test")) {
            final Runner runner = new Runner(
                            eu.nordtal.season.spec.Specs.createDefault(
                                    eu.nordtal.season.stewardagent.config.RunSpec.class),
                            database,
                            containers,
                            new FakeSnapshots(containers.calls),
                            directory,
                            eu.nordtal.season.common.time.Waiting.on(
                                    java.time.Clock.fixed(now, java.time.ZoneOffset.UTC)))
                    .withPreconditions(store);

            final Outcome outcome = runner.run(request, stage -> {});
            assertEquals(eu.nordtal.season.database.update.RunStage.FAILED, outcome.stage());
            assertTrue(store.findForRun(request.id()).isEmpty(), "bound precondition file must be removed");
            assertFalse(Files.exists(storeDir.resolve("run-" + request.id() + ".json")));
        }
    }
}
