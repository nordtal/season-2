package eu.nordtal.season.stewardagent.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.AdminTexts;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.source.Checksum;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tests shared read-only update planning, holds, image-only rows, findings and canonical preconditions. */
class UpdatePlannerTest {

    private static final AgentWire.Topology TOPOLOGY = new AgentWire.Topology(
            List.of(
                    new AgentWire.Service(
                            "smp", "ghcr.io/nordtal/smp:0.17.0", true, true, null, null, AgentWire.Renewal.RUN),
                    new AgentWire.Service(
                            "steward",
                            "ghcr.io/nordtal/steward:0.17.0",
                            false,
                            false,
                            null,
                            null,
                            AgentWire.Renewal.RUN),
                    new AgentWire.Service("caddy", "caddy:2", false, false, null, null, AgentWire.Renewal.AFTER)),
            List.of());

    private static final RemoteFile SMP_NEW = new RemoteFile(
            "smp",
            "0.18.0",
            "smp-0.18.0.jar",
            java.net.URI.create("https://example.test/smp-0.18.0.jar"),
            Checksum.sha256("aaaa"));

    @Test
    void separatesAdministrativeHoldFromSiblingLookupFailureAndCountsOnce() {
        final UpdatePlan plan = new UpdatePlan(
                Instant.parse("2026-12-06T08:00:00Z"),
                "v0.17.0",
                false,
                List.of(
                        new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", SMP_NEW, null),
                        Change.unresolved(
                                "smp", "chunky", AdminTexts.TEXTS.report().words("modrinth timed out"))),
                List.of(),
                List.of());
        final ImageResult images = ImageResult.of(Map.of("smp", ImageResult.State.UP_TO_DATE));

        final UpdatePlanner.Evaluation both = UpdatePlanner.evaluate(
                plan,
                images,
                TOPOLOGY,
                List.of(),
                List.of("smp"),
                List.of(),
                List.of(),
                "0.17.0",
                Instant.parse("2026-12-06T08:05:00Z"),
                "res-1",
                Map.of());

        assertEquals(1, both.preview().items().size());
        final UpdatePreviewWire.PreviewItem item = both.preview().items().getFirst();
        assertEquals(UpdatePreviewWire.Disposition.HELD, item.disposition());
        assertEquals(
                List.of(
                        UpdatePreviewWire.BlockingReason.ADMINISTRATIVE_HOLD,
                        UpdatePreviewWire.BlockingReason.SIBLING_LOOKUP_FAILURE),
                item.blockingReasons());
        assertFalse(both.hasEligibleWork());
        assertEquals(UpdatePreviewWire.Coverage.INCOMPLETE, both.preview().coverage());
        assertTrue(both.preview().findings().stream().anyMatch(UpdatePreviewWire.PreviewFinding::sourceFailure));
        assertTrue(
                both.preview().steps().stream()
                        .anyMatch(step -> "smp".equals(step.service()) && "FAILED".equals(step.outcome())),
                "resolver failure on an administratively held service must stay in preview steps");
    }

    @Test
    void includesImageOnlyAndForeignImageRowsWithoutResolverWork() {
        final UpdatePlan cleanPlan = new UpdatePlan(
                Instant.parse("2026-12-06T08:00:00Z"), "v0.17.0", false, List.of(), List.of(), List.of());
        final ImageResult images = ImageResult.of(Map.of(
                        "steward", ImageResult.State.OUTDATED,
                        "caddy", ImageResult.State.OUTDATED))
                .withIdentities(Map.of(
                        "steward",
                        new ImageResult.Identity("ghcr.io/nordtal/steward:0.17.0", "sha256:old1", "sha256:new1"),
                        "caddy",
                        new ImageResult.Identity("caddy:2", "sha256:old2", "sha256:new2")));

        final UpdatePlanner.Evaluation eval = UpdatePlanner.evaluate(
                cleanPlan,
                images,
                TOPOLOGY,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                Instant.parse("2026-12-06T08:05:00Z"),
                "res-1",
                Map.of());

        assertTrue(eval.hasEligibleWork());
        assertEquals(2, eval.preview().items().size());
        assertEquals(
                List.of("image:caddy", "image:steward"),
                eval.preview().items().stream()
                        .map(UpdatePreviewWire.PreviewItem::workKey)
                        .toList());
        assertEquals(
                UpdatePreviewWire.Disposition.READY,
                eval.preview().items().getFirst().disposition());
        assertEquals("sha256:new2", eval.preview().items().getFirst().proposedDigest());
    }

    @Test
    void registryUnavailabilityMakesCoverageIncompleteEvenWhenResolverSucceeded() {
        final UpdatePlan cleanPlan = new UpdatePlan(
                Instant.parse("2026-12-06T08:00:00Z"), "v0.17.0", false, List.of(), List.of(), List.of());
        final ImageResult unreachable = ImageResult.unreachable("docker socket unreachable");

        final UpdatePlanner.Evaluation eval = UpdatePlanner.evaluate(
                cleanPlan,
                unreachable,
                TOPOLOGY,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                Instant.parse("2026-12-06T08:05:00Z"),
                "res-1",
                Map.of());

        assertEquals(UpdatePreviewWire.Coverage.INCOMPLETE, eval.preview().coverage());
        assertTrue(eval.preview().hasFailures());
        assertFalse(eval.preview().findings().stream().allMatch(UpdatePreviewWire.PreviewFinding::sourceFailure));
        assertTrue(eval.preview().steps().stream().anyMatch(step -> "UNVERIFIABLE".equals(step.reason())));
        assertFalse(eval.preview().items().isEmpty(), "unreachable registry should emit blocked image items");
        assertTrue(eval.preview().items().stream()
                .allMatch(item -> item.disposition() == UpdatePreviewWire.Disposition.BLOCKED
                        && item.blockingReasons().contains(UpdatePreviewWire.BlockingReason.REGISTRY_UNAVAILABLE)));
        assertFalse(eval.hasEligibleWork());
    }

    @Test
    void mountMissingIsNotASourceFailure() {
        final UpdatePlan plan = new UpdatePlan(
                Instant.parse("2026-12-06T08:00:00Z"),
                "v0.17.0",
                false,
                List.of(new Change("smp", "smp", Change.Status.MOUNT_MISSING, null, null, null)),
                List.of(),
                List.of());
        final ImageResult images = ImageResult.of(Map.of("smp", ImageResult.State.UP_TO_DATE));

        final UpdatePlanner.Evaluation eval = UpdatePlanner.evaluate(
                plan,
                images,
                TOPOLOGY,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                Instant.EPOCH,
                "r1",
                Map.of());

        assertEquals(UpdatePreviewWire.Coverage.INCOMPLETE, eval.preview().coverage());
        assertTrue(eval.preview().findings().stream().anyMatch(finding -> "MOUNT_MISSING".equals(finding.reason())));
        assertFalse(eval.preview().findings().stream().anyMatch(UpdatePreviewWire.PreviewFinding::sourceFailure));
    }

    @Test
    void canonicalPreconditionIgnoresClocksAndChangesWhenLocalJarBytesSwapUnderSameFilename() {
        final UpdatePlan plan = new UpdatePlan(
                Instant.parse("2026-12-06T08:00:00Z"),
                "v0.17.0",
                false,
                List.of(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.17.0.jar", SMP_NEW, null)),
                List.of(),
                List.of());
        final ImageResult buildA = localJarImage("smp", "smp-0.17.0.jar", "digest-a");
        final ImageResult buildB = localJarImage("smp", "smp-0.17.0.jar", "digest-b");

        final UpdatePlanner.Evaluation first = evaluateSmp(plan, buildA, "2026-12-06T08:05:00Z", "res-1");
        final UpdatePlanner.Evaluation laterSameBytes = evaluateSmp(plan, buildA, "2026-12-06T08:55:00Z", "res-2");
        final UpdatePlanner.Evaluation swappedBytes = evaluateSmp(plan, buildB, "2026-12-06T08:55:00Z", "res-3");

        assertEquals(first.preview().precondition(), laterSameBytes.preview().precondition());
        assertNotEquals(first.preview().precondition(), swappedBytes.preview().precondition());
        assertEquals(
                UpdatePreviewWire.Disposition.NEEDS_REPLACEMENT_CONFIRMATION,
                first.preview().items().getFirst().disposition());
        assertNotNull(first.preview().items().getFirst().localReplacement());
        assertEquals("digest-a", first.preview().localReplacements().getFirst().installedDigest());
        assertEquals(
                "digest-b",
                swappedBytes.preview().localReplacements().getFirst().installedDigest());
        assertEquals(Set.of("smp"), Set.copyOf(first.preview().scope()));
        assertTrue(UpdatePlanner.localReplacementsChanged(
                first.preview().precondition(), swappedBytes.preview().precondition()));
        assertFalse(UpdatePlanner.localReplacementsChanged(
                first.preview().precondition(), laterSameBytes.preview().precondition()));
    }

    private static ImageResult localJarImage(final String service, final String jar, final String digest) {
        return ImageResult.of(Map.of(service, ImageResult.State.UP_TO_DATE))
                .withLocalBuilds(
                        Map.of(service, new ImageResult.LocalBuild(null, List.of(jar), null, Map.of(jar, digest))));
    }

    private static UpdatePlanner.Evaluation evaluateSmp(
            final UpdatePlan plan, final ImageResult images, final String evaluatedAt, final String rev) {
        return UpdatePlanner.evaluate(
                plan,
                images,
                TOPOLOGY,
                List.of("smp"),
                List.of(),
                List.of(),
                List.of(),
                "0.17.0",
                Instant.parse(evaluatedAt),
                rev,
                Map.of());
    }
}
