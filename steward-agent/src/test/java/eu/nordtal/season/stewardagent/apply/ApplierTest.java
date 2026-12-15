package eu.nordtal.season.stewardagent.apply;

import static eu.nordtal.season.database.AdminTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.source.Checksum;
import eu.nordtal.season.stewardagent.source.Downloads;
import eu.nordtal.season.stewardagent.source.Fetcher;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import eu.nordtal.season.stewardagent.topology.DeclaredTopology;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Step 3 of a run: what happens on disk, above all when it fails half way through. */
class ApplierTest {

    @TempDir
    Path volumes;

    @Test
    void anOutdatedJarIsReplacedAndTheOneItSupersedesIsDeleted() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");

        final ApplyResult result = apply(new Fake(), plan(outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar")));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")));

        final ApplyResult.Outcome outcome = outcome(result, "smp", "smp");
        assertEquals(ApplyResult.Status.DONE, outcome.status());
        assertNotNull(outcome.detail());
        assertTrue(outcome.detail().contains("removed smp-0.1.0.jar"), outcome.detail());
        assertEquals("smp-0.2.0.jar", outcome.file(), "the file moved into place, which the run notes");
        assertTrue(result.restartWorthOffering());
    }

    @Test
    void aNewerJarNamedWithATrailingWordDeletesTheOlderOne() throws IOException {
        install("smp", "plugins/WorldEditDisplay-2.6.0-paper.jar");

        apply(
                new Fake(),
                plan(outdated(
                        "smp",
                        "worldeditdisplay",
                        "WorldEditDisplay-2.6.0-paper.jar",
                        "WorldEditDisplay-2.7.0-paper.jar")));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/WorldEditDisplay-2.7.0-paper.jar")));
        assertFalse(
                Files.exists(volumes.resolve("smp/plugins/WorldEditDisplay-2.6.0-paper.jar")),
                "two copies of one plugin on disk");
    }

    @Test
    void aSeasonJarTheReleaseDoesNotCarryStaysAndThePluginsBesideItStillMove() throws IOException {
        install("smp", "plugins/smp-0.9.5.jar");
        install("smp", "plugins/packetevents-spigot-2.13.0.jar");

        final ApplyResult result = apply(
                new Fake(),
                plan(
                        new Change(
                                "smp",
                                "smp",
                                Change.Status.NOT_IN_RELEASE,
                                "smp-0.9.5.jar",
                                null,
                                TEXTS.report().releaseWithoutJar("v0.9.5", "smp")),
                        outdated(
                                "smp",
                                "packetevents",
                                "packetevents-spigot-2.13.0.jar",
                                "packetevents-spigot-2.14.0.jar")));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.9.5.jar")));
        assertTrue(Files.exists(volumes.resolve("smp/plugins/packetevents-spigot-2.14.0.jar")));
        assertEquals(
                ApplyResult.Status.DONE, outcome(result, "smp", "packetevents").status());
        assertEquals(ApplyResult.Status.UNCHANGED, outcome(result, "smp", "smp").status());
    }

    @Test
    void aServerJarGoesIntoTheEntrypointsCacheNotIntoPlugins() throws IOException {
        install("limbo", ".server/paper-26.2-119.jar");

        apply(new Fake(), plan(outdated("limbo", "paper", "paper-26.2-119.jar", "paper-26.2-121.jar")));

        assertTrue(Files.exists(volumes.resolve("limbo/.server/paper-26.2-121.jar")));
        assertFalse(Files.exists(volumes.resolve("limbo/.server/paper-26.2-119.jar")));
        assertFalse(Files.exists(volumes.resolve("limbo/plugins/paper-26.2-121.jar")));
    }

    @Test
    void aServerJarMinorBumpRemovesThePreviousMinorInTheCache() throws IOException {
        install("proxy", ".server/velocity-4.3.1-21.jar");

        apply(new Fake(), plan(outdated("proxy", "velocity", "velocity-4.3.1-21.jar", "velocity-4.4.0-31.jar")));

        assertTrue(Files.exists(volumes.resolve("proxy/.server/velocity-4.4.0-31.jar")));
        assertFalse(Files.exists(volumes.resolve("proxy/.server/velocity-4.3.1-21.jar")));
    }

    @Test
    void aJarNothingAccountsForSurvivesASwapOfTheOneBesideIt() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", "plugins/SomeoneElsesPlugin-1.0.0.jar");

        apply(new Fake(), plan(outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar")));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/SomeoneElsesPlugin-1.0.0.jar")));
    }

    @Test
    void theStagingDirectoryIsGoneAfterwards() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");

        apply(new Fake(), plan(outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar")));

        assertFalse(Files.exists(volumes.resolve("smp/plugins").resolve(Applier.STAGING)));
        assertFalse(Files.exists(volumes.resolve("smp").resolve(Applier.STAGING)), "and not at the volume root either");
    }

    @Test
    void stagingHappensInsideTheDestinationDirectoryNotAtTheVolumeRoot() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", ".server/paper-26.2-121.jar");

        // plugins/ is a bind mount and .server/ is not, so a rename across that boundary is a non-atomic copy.
        final Fake fetcher = new Fake();
        apply(
                fetcher,
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        outdated("smp", "paper", "paper-26.2-121.jar", "paper-26.2-125.jar")));

        assertEquals(
                volumes.resolve("smp/plugins").resolve(Applier.STAGING),
                parentOf(fetcher, "smp-0.2.0.jar"),
                "a plugin stages inside plugins/");
        assertEquals(
                volumes.resolve("smp/.server").resolve(Applier.STAGING),
                parentOf(fetcher, "paper-26.2-125.jar"),
                "the server jar stages inside .server/");

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
        assertTrue(Files.exists(volumes.resolve("smp/.server/paper-26.2-125.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins").resolve(Applier.STAGING)));
        assertFalse(Files.exists(volumes.resolve("smp/.server").resolve(Applier.STAGING)));
    }

    @Test
    void aFileLeftInStagingByARunThatDiedIsNotInstalled() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", "plugins/" + Applier.STAGING + "/smp-0.2.0.jar");

        apply(new Fake(), plan(outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar")));

        // "old" is what install() writes. A run that dies between the phases must not reuse an unverified jar.
        assertEquals("downloaded smp-0.2.0.jar", Files.readString(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
    }

    @Test
    void aSymbolicLinkAtTheStagingPathIsRemovedWithoutTouchingItsTarget() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        final Path elsewhere = Files.createDirectories(volumes.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("world.dat"), "kept");
        final Path staging = volumes.resolve("smp/plugins").resolve(Applier.STAGING);
        Files.createSymbolicLink(staging, elsewhere);

        apply(new Fake(), plan(outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar")));

        assertEquals("kept", Files.readString(elsewhere.resolve("world.dat")));
        assertEquals(List.of(elsewhere.resolve("world.dat")), listing(elsewhere), "nothing was staged in the target");
        assertFalse(Files.exists(staging, LinkOption.NOFOLLOW_LINKS));
        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
    }

    @Test
    void theStagingDirectoryIsNeverReadBackAsAnInstalledJar() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", "plugins/" + Applier.STAGING + "/smp-9.9.9.jar");

        // A Paper server loads only jars directly in plugins/, and Installation only takes regular files.
        final var installed = eu.nordtal.season.stewardagent.plan.Installation.scan("smp", volumes.resolve("smp"))
                .plugins();

        assertEquals(
                List.of("smp-0.1.0.jar"),
                installed.stream()
                        .map(eu.nordtal.season.stewardagent.plan.Installation.Jar::fileName)
                        .toList());
    }

    @Test
    void aDownloadFailingPartWayThroughLeavesTheWholeServerExactlyAsItWas() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", "plugins/voicechat-bukkit-2.6.21.jar");

        // The second of two downloads fails: nothing must run a new season jar against an old Simple Voice Chat.
        final ApplyResult result = apply(
                new Fake().failingOn("voicechat-bukkit-2.6.23.jar"),
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        outdated("smp", "voicechat", "voicechat-bukkit-2.6.21.jar", "voicechat-bukkit-2.6.23.jar")));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")), "the old jar is still there");
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")), "the new jar was not placed");
        assertTrue(Files.exists(volumes.resolve("smp/plugins/voicechat-bukkit-2.6.21.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins").resolve(Applier.STAGING)));

        assertEquals(ApplyResult.Status.FAILED, outcome(result, "smp", "smp").status());
        assertEquals(
                ApplyResult.Status.FAILED, outcome(result, "smp", "voicechat").status());
        assertFalse(result.restartWorthOffering());
    }

    @Test
    void oneUnresolvableArtefactSkipsItsWholeServerJarsIncluded() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");

        final ApplyResult result = apply(
                new Fake(),
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        Change.unresolved("smp", "packetevents", TEXTS.report().words("Modrinth: connect timed out"))));

        // PacketEvents is required under smp; a partial swap here fails to start.
        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
        assertEquals(ApplyResult.Status.SKIPPED, outcome(result, "smp", "smp").status());
        assertTrue(outcome(result, "smp", "smp").detail().contains("packetevents"));
        assertFalse(result.changedAnything());
    }

    @Test
    void aRetiredPluginsJarAndDataFolderAreDeletedEvenWithNothingElseToInstall() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", "plugins/CoreProtect-CE-24.1.jar");
        install("smp", "plugins/CoreProtect/config.yml");
        install("smp", "plugins/CoreProtect/database.db");
        final UpdatePlan.Retiring gone =
                new UpdatePlan.Retiring("smp", "coreprotect", List.of("CoreProtect-CE-24.1.jar", "CoreProtect"));

        final ApplyResult result = apply(
                new Fake(),
                plan(List.of(gone), new Change("smp", "smp", Change.Status.UP_TO_DATE, "smp-0.1.0.jar", null, null)));

        assertFalse(Files.exists(volumes.resolve("smp/plugins/CoreProtect-CE-24.1.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins/CoreProtect")));
        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")));
        final ApplyResult.Outcome outcome = outcome(result, "smp", "coreprotect");
        assertEquals(ApplyResult.Status.DONE, outcome.status());
        assertEquals("removed CoreProtect-CE-24.1.jar, CoreProtect", outcome.detail());
        assertEquals(null, outcome.file(), "nothing was installed, so the plugin directory records nothing");
    }

    @Test
    void aRetiredPluginStaysOnAServerThatCouldNotBeChecked() throws IOException {
        install("smp", "plugins/CoreProtect-CE-24.1.jar");
        final UpdatePlan.Retiring gone =
                new UpdatePlan.Retiring("smp", "coreprotect", List.of("CoreProtect-CE-24.1.jar"));

        apply(
                new Fake(),
                plan(
                        List.of(gone),
                        Change.unresolved("smp", "packetevents", TEXTS.report().words("Modrinth: connect timed out"))));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/CoreProtect-CE-24.1.jar")));
    }

    @Test
    void anArtefactWithNoBuildForThisVersionDoesNotHoldItsServerBack() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");

        // Prism has no build for this platform; a failure row would wrongly hold back the SMP's own jar too.
        final ApplyResult result = apply(
                new Fake(),
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        Change.unsupported(
                                "smp", "prism", TEXTS.report().words("no stable release for this platform"))));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
        assertEquals(ApplyResult.Status.DONE, outcome(result, "smp", "smp").status());

        // UNCHANGED claims a file that is there and SKIPPED refuses the whole service; neither fits a partial install.
        assertEquals(
                ApplyResult.Status.UNSUPPORTED, outcome(result, "smp", "prism").status());
        assertFalse(result.skippedAnything());
        assertFalse(result.hasFailures());
        assertTrue(result.changedAnything());
    }

    @Test
    void aServerJarThatCouldNotBeResolvedDoesNotHoldThePluginsBack() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("smp", ".server/paper-26.2-121.jar");

        // The plugins are compiled against this version, not a build number, so a Fill outage protects nothing.
        final ApplyResult result = apply(
                new Fake(),
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        Change.unresolved("smp", "paper", TEXTS.report().words("PaperMC Fill: connect timed out"))));

        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")));
        assertTrue(Files.exists(volumes.resolve("smp/.server/paper-26.2-121.jar")), "the build stays");
        assertEquals(ApplyResult.Status.DONE, outcome(result, "smp", "smp").status());
        assertEquals(ApplyResult.Status.SKIPPED, outcome(result, "smp", "paper").status());
        assertTrue(outcome(result, "smp", "paper").detail().contains("Fill"));
        assertTrue(result.changedAnything());
        assertTrue(result.skippedAnything());
    }

    @Test
    void oneServerFailingDoesNotStopAnother() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        install("limbo", "plugins/limbo-0.1.0.jar");

        final ApplyResult result = apply(
                new Fake().failingOn("smp-0.2.0.jar"),
                plan(
                        outdated("smp", "smp", "smp-0.1.0.jar", "smp-0.2.0.jar"),
                        outdated("limbo", "limbo", "limbo-0.1.0.jar", "limbo-0.2.0.jar")));

        assertEquals(ApplyResult.Status.FAILED, outcome(result, "smp", "smp").status());
        assertEquals(ApplyResult.Status.DONE, outcome(result, "limbo", "limbo").status());
        assertTrue(Files.exists(volumes.resolve("limbo/plugins/limbo-0.2.0.jar")));
    }

    @Test
    void aVolumeThatIsNotMountedIsSkippedWholeNeverCreated() {
        final ApplyResult result = apply(
                new Fake(),
                plan(new Change(
                        "smp",
                        "smp",
                        Change.Status.MOUNT_MISSING,
                        null,
                        remote("smp", "smp-0.2.0.jar"),
                        TEXTS.report().notMounted("/volumes/smp"))));

        assertEquals(ApplyResult.Status.SKIPPED, outcome(result, "smp", "smp").status());
        assertFalse(result.changedAnything());
        assertFalse(Files.exists(volumes.resolve("smp")));
    }

    @Test
    void aRunWhereEverythingWasSkippedDoesNotReadAsARunWhereNothingWasNeeded() {
        // Unmounted volumes with every row skipped must not close the report with "Nothing needed doing."
        final ApplyResult result = apply(
                new Fake(),
                plan(
                        Change.unresolved("smp", "packetevents", TEXTS.report().words("Modrinth: connect timed out")),
                        new Change(
                                "smp",
                                "smp",
                                Change.Status.OUTDATED,
                                "smp-0.1.0.jar",
                                remote("smp", "smp-0.2.0.jar"),
                                null)));

        assertTrue(result.skippedAnything());
        assertFalse(result.changedAnything());
        assertFalse(result.hasFailures());
    }

    @Test
    void b4ABootstrapWhoseSeasonJarIsUnresolvedInstallsNothingForThatServer() {
        // A resolved plugin beside an unresolved season jar must not let the entrypoint start on a partial install.
        final UpdatePlan bootstrap = plan(
                        Change.unresolved(
                                "smp", "smp", TEXTS.report().words("could not read nordtal/season-2@latest: HTTP 403")),
                        new Change(
                                "smp",
                                "packetevents",
                                Change.Status.MISSING,
                                null,
                                remote("packetevents", "packetevents-spigot-2.13.0.jar"),
                                null),
                        new Change(
                                "smp",
                                "voicechat",
                                Change.Status.MISSING,
                                null,
                                remote("voicechat", "voicechat-bukkit-2.6.23.jar"),
                                null))
                .onlyMissing();

        final ApplyResult result = apply(new Fake(), bootstrap);

        assertFalse(
                Files.exists(volumes.resolve("smp/plugins/packetevents-spigot-2.13.0.jar")),
                "PacketEvents was installed beside a season that could not be resolved. That is the"
                        + " one shape of half-filled volume the empty-plugins guard cannot see.");
        assertFalse(Files.exists(volumes.resolve("smp/plugins/voicechat-bukkit-2.6.23.jar")));
        assertFalse(result.changedAnything());
        assertTrue(result.skippedAnything());
    }

    @Test
    void stagedBytesMismatchAgainstPublishedChecksumFailsWithoutTouchingInstalledJar() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.2.0",
                "smp-0.2.0.jar",
                URI.create("https://example.invalid/smp-0.2.0.jar"),
                Checksum.sha256("0".repeat(64)));

        final ApplyResult result = apply(
                new Fake(), plan(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.1.0.jar", wanted, null)));

        assertEquals(ApplyResult.Status.FAILED, outcome(result, "smp", "smp").status());
        assertTrue(Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")));
        assertFalse(Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")));
    }

    @Test
    void installedBytesMismatchAfterMoveFailsTheServiceOutcome() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        final String expectedPayload = "downloaded smp-0.2.0.jar";
        final Path temp = Files.createTempFile("expected-", ".jar");
        final String expectedSha256;
        try {
            Files.writeString(temp, expectedPayload, StandardCharsets.UTF_8);
            expectedSha256 = Downloads.digest(temp, "sha256");
        } finally {
            Files.deleteIfExists(temp);
        }
        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.2.0",
                "smp-0.2.0.jar",
                URI.create("https://example.invalid/smp-0.2.0.jar"),
                Checksum.sha256(expectedSha256));

        // Simulates replacing the file under the same filename with different bytes immediately after move.
        final ApplyResult result = apply(
                new Fake(),
                plan(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.1.0.jar", wanted, null)),
                installed -> {
                    try {
                        Files.writeString(installed, "tampered-different-bytes", StandardCharsets.UTF_8);
                    } catch (final IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                });

        final ApplyResult.Outcome out = outcome(result, "smp", "smp");
        assertEquals(ApplyResult.Status.FAILED, out.status());
        assertTrue(String.valueOf(out.detail()).contains("digest mismatch"), out.detail());
        assertFalse(result.restartWorthOffering());
        assertTrue(
                Files.exists(volumes.resolve("smp/plugins/smp-0.1.0.jar")),
                "superseded jar must remain intact when post-move verification fails");
        assertFalse(
                Files.exists(volumes.resolve("smp/plugins/smp-0.2.0.jar")),
                "mismatched jar must be removed when post-move verification fails");
    }

    @Test
    void installedBytesMismatchOnSameFileNameRestoresPreviousJar() throws IOException {
        install("smp", "plugins/smp-0.2.0.jar");
        final String expectedPayload = "downloaded smp-0.2.0.jar";
        final Path temp = Files.createTempFile("expected-same-", ".jar");
        final String expectedSha256;
        try {
            Files.writeString(temp, expectedPayload, StandardCharsets.UTF_8);
            expectedSha256 = Downloads.digest(temp, "sha256");
        } finally {
            Files.deleteIfExists(temp);
        }
        final RemoteFile wanted = new RemoteFile(
                "smp",
                "0.2.0",
                "smp-0.2.0.jar",
                URI.create("https://example.invalid/smp-0.2.0.jar"),
                Checksum.sha256(expectedSha256));

        final ApplyResult result = apply(
                new Fake(),
                plan(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.2.0.jar", wanted, null)),
                installed -> {
                    try {
                        Files.writeString(installed, "tampered-different-bytes", StandardCharsets.UTF_8);
                    } catch (final IOException failed) {
                        throw new UncheckedIOException(failed);
                    }
                });

        assertEquals(ApplyResult.Status.FAILED, outcome(result, "smp", "smp").status());
        assertEquals(
                "old",
                Files.readString(volumes.resolve("smp/plugins/smp-0.2.0.jar")),
                "previous jar bytes must be restored when same-name verification fails");
    }

    @Test
    void avoidsRedundantSha256HashingWhenPublishedChecksumIsAlreadySha256AndVerifiesSha512() throws IOException {
        install("smp", "plugins/smp-0.1.0.jar");
        final String payload = "downloaded smp-0.2.0.jar";
        final Path temp = Files.createTempFile("expected-hash-", ".jar");
        final String expectedSha256;
        final String expectedSha512;
        try {
            Files.writeString(temp, payload, StandardCharsets.UTF_8);
            expectedSha256 = Downloads.digest(temp, "sha256");
            expectedSha512 = Downloads.digest(temp, "sha512");
        } finally {
            Files.deleteIfExists(temp);
        }

        final List<String> sha256Calls = new ArrayList<>();
        final RemoteFile wantedSha256 = new RemoteFile(
                "smp",
                "0.2.0",
                "smp-0.2.0.jar",
                URI.create("https://example.invalid/smp-0.2.0.jar"),
                Checksum.sha256(expectedSha256));
        final ApplyResult sha256Result = apply(
                new Fake(),
                plan(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.1.0.jar", wantedSha256, null)),
                path -> {},
                (file, algorithm) -> {
                    sha256Calls.add(algorithm);
                    return Downloads.digest(file, algorithm);
                });
        assertEquals(
                ApplyResult.Status.DONE, outcome(sha256Result, "smp", "smp").status());
        assertEquals(List.of("sha256", "sha256"), sha256Calls);

        final List<String> sha512Calls = new ArrayList<>();
        final RemoteFile wantedSha512 = new RemoteFile(
                "smp",
                "0.3.0",
                "smp-0.2.0.jar",
                URI.create("https://example.invalid/smp-0.2.0.jar"),
                Checksum.sha512(expectedSha512));
        final ApplyResult sha512Result = apply(
                new Fake(),
                plan(new Change("smp", "smp", Change.Status.OUTDATED, "smp-0.2.0.jar", wantedSha512, null)),
                path -> {},
                (file, algorithm) -> {
                    sha512Calls.add(algorithm);
                    return Downloads.digest(file, algorithm);
                });
        assertEquals(
                ApplyResult.Status.DONE, outcome(sha512Result, "smp", "smp").status());
        assertEquals(List.of("sha256", "sha512", "sha256", "sha512"), sha512Calls);
    }

    /** A {@link Fetcher} that writes a marker instead of downloading, and can be told to fail. */
    private static final class Fake implements Fetcher {

        private final List<String> fetched = new ArrayList<>();
        private final List<Path> destinations = new ArrayList<>();
        private String failOn;

        Fake failingOn(final String fileName) {
            this.failOn = fileName;
            return this;
        }

        @Override
        public void fetch(final RemoteFile file, final Path destination) throws IOException {
            if (file.fileName().equals(failOn)) {
                throw new IOException("pretend the CDN was down");
            }
            fetched.add(file.fileName());
            destinations.add(destination);
            Files.createDirectories(destination.getParent());
            Files.writeString(destination, "downloaded " + file.fileName(), StandardCharsets.UTF_8);
        }
    }

    private ApplyResult apply(final Fetcher fetcher, final UpdatePlan plan) {
        return apply(fetcher, plan, path -> {});
    }

    private ApplyResult apply(final Fetcher fetcher, final UpdatePlan plan, final Consumer<Path> afterMove) {
        return apply(fetcher, plan, afterMove, Downloads::digest);
    }

    private ApplyResult apply(
            final Fetcher fetcher,
            final UpdatePlan plan,
            final Consumer<Path> afterMove,
            final Applier.Digester digester) {
        final eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec config =
                new eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec() {

                    @Override
                    public String volumesRoot() {
                        return volumes.toString();
                    }
                };
        return new Applier(config, fetcher, DeclaredTopology.topology(), afterMove, digester).apply(plan);
    }

    private static UpdatePlan plan(final Change... changes) {
        return plan(List.of(), changes);
    }

    private static UpdatePlan plan(final List<UpdatePlan.Retiring> retiring, final Change... changes) {
        return new UpdatePlan(
                Instant.parse("2026-09-01T18:00:00Z"),
                "v0.2.0",
                false,
                List.of(changes),
                List.of(),
                List.of(),
                retiring);
    }

    private static Change outdated(
            final String service, final String artifact, final String installed, final String wanted) {
        return new Change(service, artifact, Change.Status.OUTDATED, installed, remote(artifact, wanted), null);
    }

    private static RemoteFile remote(final String artifact, final String fileName) {
        return new RemoteFile(artifact, "x", fileName, URI.create("https://example.invalid/" + fileName), null);
    }

    private void install(final String service, final String relative) throws IOException {
        final Path file = volumes.resolve(service).resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "old", StandardCharsets.UTF_8);
    }

    private static List<Path> listing(final Path directory) throws IOException {
        try (var entries = Files.list(directory)) {
            return entries.toList();
        }
    }

    /** Where the fetcher was asked to put one file, which is the staging directory. */
    private static Path parentOf(final Fake fetcher, final String fileName) {
        return fetcher.destinations.stream()
                .filter(candidate -> candidate.getFileName().toString().equals(fileName))
                .findFirst()
                .orElseThrow(() -> new AssertionError(fileName + " was never fetched"))
                .getParent();
    }

    private static ApplyResult.Outcome outcome(final ApplyResult result, final String service, final String artifact) {
        return result.outcomes().stream()
                .filter(candidate -> candidate.artifact().equals(artifact))
                .filter(candidate ->
                        service == null ? candidate.service() == null : service.equals(candidate.service()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no outcome for " + service + "/" + artifact));
    }
}
