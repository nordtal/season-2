package eu.nordtal.season.stewardagent.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.Notifications;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.pack.MemoryPublishedPackStore;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import eu.nordtal.season.settings.PackState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** A good build commits shelf, publication, and attempt atomically; failures and input errors stay isolated. */
class PackBuildsTest {

    @TempDir
    Path shelfDir;

    private final MemoryPublishedPackStore settings = new MemoryPublishedPackStore();
    private final Recorded record = new Recorded(settings);
    private final AtomicReference<PackInputs> inputs =
            new AtomicReference<>(new PackInputs("[{\"item\":\"diamond\",\"amount\":2}]", "{}", "{}"));
    private final AtomicInteger zips = new AtomicInteger();
    private final ManualScheduler scheduler = new ManualScheduler();
    private boolean failing;
    private boolean unreadable;
    private Runnable duringZip = () -> {};
    private Runnable afterRead = () -> {};

    private PackBuilds builds() {
        final PackBuilds builds = new PackBuilds(
                () -> {
                    if (unreadable) {
                        throw new IOException("db read failed");
                    }
                    final PackInputs read = inputs.get();
                    final Runnable hook = afterRead;
                    afterRead = () -> {};
                    hook.run();
                    return read;
                },
                record,
                settings,
                new PackShelf(shelfDir, 5, Clock.systemUTC()),
                (facts, prizes, zip, roots) -> {
                    zips.incrementAndGet();
                    duringZip.run();
                    if (failing) {
                        throw new IOException("the pack builder exited with 1");
                    }
                    Files.writeString(zip, Files.readString(prizes), StandardCharsets.UTF_8);
                },
                shelfDir.resolve("facts.zip"),
                List.of(),
                "https://pack.example/",
                Clock.fixed(Instant.parse("2026-11-13T12:00:00Z"), ZoneOffset.UTC));
        builds.debounceWith(new Debounce(scheduler, Duration.ofSeconds(30), scheduler, builds::build));
        return builds;
    }

    private static PackInputs inputsOf(final String prizes) {
        return new PackInputs(prizes, "{}", "{}");
    }

    private static PackBuildStore.PackBuild activeRow(final String sha1, final String prizes) {
        return new PackBuildStore.PackBuild(
                1,
                PackBuildStore.State.ACTIVE,
                Instant.EPOCH,
                Instant.EPOCH,
                prizes,
                Map.of(),
                "{}",
                "{}",
                sha1,
                4L,
                Duration.ZERO,
                null);
    }

    private String shelved(final String sha1) throws IOException {
        Files.writeString(shelfDir.resolve(sha1 + ".zip"), "pack");
        final String imageHash = PackBuilds.fingerprint(shelfDir.resolve("facts.zip"), List.of());
        settings.publishMain("https://pack.example/" + sha1 + ".zip", sha1, 4L, Instant.EPOCH, imageHash, null, null);
        Files.writeString(shelfDir.resolve(PackBuilds.IMAGE_MARK), imageHash);
        return sha1;
    }

    @Test
    void aNewImageBuildsThePackAnewAfterTheStart() throws IOException {
        final String sha1 = "f".repeat(40);
        Files.writeString(shelfDir.resolve(sha1 + ".zip"), "pack");
        settings.publishMain("https://pack.example/" + sha1 + ".zip", sha1, 4L, Instant.EPOCH, "old-image", null, null);
        record.active = Optional.of(activeRow(sha1, "[{\"item\": \"diamond\", \"amount\": 2}]"));

        builds().start();
        assertEquals(0, zips.get());
        scheduler.runPending();

        assertEquals(1, zips.get());
        assertEquals(sha1Of(inputs.get().prizes()), PackState.read(settings).sha1());
    }

    @Test
    void theFingerprintFollowsTheImageFiles() throws IOException {
        final Path base = Files.createDirectories(shelfDir.resolve("base"));
        Files.writeString(base.resolve("pack.mcmeta"), "{}");
        final String before = PackBuilds.fingerprint(shelfDir.resolve("facts.zip"), List.of(base));

        Files.writeString(base.resolve("pack.mcmeta"), "{\"pack\":{}}");

        assertFalse(before.equals(PackBuilds.fingerprint(shelfDir.resolve("facts.zip"), List.of(base))));
    }

    @Test
    void aRestartWithTheSamePrizesAsTheDatabaseSpellsThemBuildsNothing() throws IOException {
        final String sha1 = shelved("c".repeat(40));
        record.active = Optional.of(activeRow(sha1, "[{\"item\": \"diamond\", \"amount\": 2}]"));

        final PackBuilds builds = builds();
        builds.start();
        builds.catchUp();
        scheduler.runPending();

        assertEquals(0, zips.get());
        assertEquals(sha1, PackState.read(settings).sha1());
    }

    @Test
    void aChangeBackDuringABuildEndsWithThePackOfTheChangeBack() {
        final PackBuilds builds = builds();
        final String first = builds.build().orElseThrow();
        final PackInputs original = inputs.get();

        inputs.set(inputsOf("[{\"item\":\"emerald\",\"amount\":1}]"));
        builds.requestIfChanged();
        duringZip = () -> {
            duringZip = () -> {};
            inputs.set(original);
            builds.requestIfChanged();
        };
        scheduler.runPending();
        scheduler.runPending();

        assertEquals(first, PackState.read(settings).sha1());
        assertEquals(3, zips.get());
    }

    @Test
    void aChangeBackWhileABuildReadsItsInputsEndsWithThePackOfTheChangeBack() {
        final PackBuilds builds = builds();
        final String first = builds.build().orElseThrow();
        final PackInputs original = inputs.get();

        inputs.set(inputsOf("[{\"item\":\"emerald\",\"amount\":1}]"));
        builds.requestIfChanged();
        afterRead = () -> {
            inputs.set(original);
            builds.requestIfChanged();
        };
        scheduler.runPending();
        scheduler.runPending();

        assertEquals(first, PackState.read(settings).sha1());
        assertEquals(3, zips.get());
    }

    @Test
    void aTrailingSlashOfTheBaseAddressIsDropped() {
        assertEquals("https://pack.example/" + "a".repeat(40) + ".zip", builds().url("a".repeat(40)));
    }

    @Test
    void aGoodBuildPutsTheZipOnTheShelfAndCommitsPublication() {
        final Optional<String> sha1 = builds().build();

        final String expected = sha1Of(inputs.get().prizes());
        assertEquals(Optional.of(expected), sha1);
        assertTrue(Files.exists(shelfDir.resolve(expected + ".zip")));
        assertEquals(new PackState("https://pack.example/" + expected + ".zip", expected), PackState.read(settings));
        assertTrue(record.calls.contains("commit " + expected));
    }

    @Test
    void aFailedBuildLeavesTheActivePackAsItWas() {
        final PackBuilds builds = builds();
        final String first = builds.build().orElseThrow();
        final PackState before = PackState.read(settings);

        inputs.set(inputsOf("[{\"item\":\"emerald\",\"amount\":1}]"));
        failing = true;
        final Optional<String> after = builds.build();

        assertEquals(Optional.of(first), after);
        assertEquals(before, PackState.read(settings));
        assertTrue(record.calls.stream().anyMatch(c -> c.startsWith("failAttempt")));
        assertTrue(Files.exists(shelfDir.resolve(first + ".zip")));
    }

    @Test
    void inputReadErrorRecordsLaneDiagnosticWithoutCreatingFailedBuild() {
        final PackBuilds builds = builds();
        builds.build();
        unreadable = true;

        builds.build();

        assertEquals("db read failed", record.inputError);
        assertFalse(record.calls.stream().anyMatch(c -> c.startsWith("failAttempt")));

        // A clean read with unchanged pack inputs clears the lane input error.
        unreadable = false;
        builds.requestIfChanged();
        assertEquals(null, record.inputError);
        assertTrue(record.calls.contains("clearInputError"));
    }

    @Test
    void noOpSaveAndRevertAfterFailureRecordUnchangedAttemptWithoutRebuilding() {
        final PackBuilds builds = builds();
        inputs.set(new PackInputs(
                "[{\"item\":\"diamond\",\"amount\":2}]", "{}", "{}", Map.of(), Map.of(), "10:10:", "rev1"));
        final String first = builds.build().orElseThrow();
        assertEquals(1, zips.get());

        // No-op save changes revision/snapshot while drawing the same pack -> UNCHANGED without re-zipping.
        inputs.set(new PackInputs(
                "[{\"item\":\"diamond\",\"amount\":2}]", "{}", "{}", Map.of(), Map.of(), "11:11:", "rev2"));
        builds.requestIfChanged();
        scheduler.runPending();
        assertEquals(1, zips.get());
        assertEquals(1, record.calls.stream().filter("unchanged"::equals).count());

        // Failed build followed by revert to active pack -> UNCHANGED without re-zipping.
        inputs.set(new PackInputs(
                "[{\"item\":\"emerald\",\"amount\":1}]", "{}", "{}", Map.of(), Map.of(), "12:12:", "rev3"));
        failing = true;
        builds.build();
        assertEquals(2, zips.get());
        failing = false;
        inputs.set(new PackInputs(
                "[{\"item\":\"diamond\",\"amount\":2}]", "{}", "{}", Map.of(), Map.of(), "13:13:", "rev4"));
        builds.requestIfChanged();
        scheduler.runPending();
        assertEquals(2, zips.get());
        assertEquals(2, record.calls.stream().filter("unchanged"::equals).count());
        assertEquals(first, PackState.read(settings).sha1());
    }

    @Test
    void oneShotHoldsAndRefreshesLaneUntilClosed() {
        final PackBuilds oneShot = new PackBuilds(
                inputs::get,
                record,
                settings,
                null,
                new PackShelf(shelfDir, 5, Clock.systemUTC()),
                (facts, prizes, zip, roots) -> {
                    zips.incrementAndGet();
                    Files.writeString(zip, Files.readString(prizes), StandardCharsets.UTF_8);
                },
                shelfDir.resolve("facts.zip"),
                List.of(),
                "https://pack.example/",
                Clock.fixed(Instant.parse("2026-11-13T12:00:00Z"), ZoneOffset.UTC),
                PackBuildStore.OwnerKind.ONE_SHOT,
                scheduler);
        oneShot.beforeRun(42L);
        assertFalse(record.calls.contains("releaseLane"));

        assertEquals(
                List.of(PackBuilds.LANE_TTL.dividedBy(3)),
                scheduler.pending().stream().map(ManualScheduler.Pending::delay).toList());
        scheduler.runPending();
        assertTrue(record.calls.contains("refreshLane"));
        assertFalse(record.calls.contains("releaseLane"));

        oneShot.close();
        assertTrue(record.calls.contains("releaseLane"));
    }

    @Test
    void supersededCommitCollectsOrphanedShelfFileWithoutAnnouncing() {
        final PackBuilds builds = builds();
        record.refuseCommit = true;

        final Optional<String> result = builds.build();

        assertTrue(result.isEmpty());
        final String orphanSha = sha1Of(inputs.get().prizes());
        assertFalse(Files.exists(shelfDir.resolve(orphanSha + ".zip")));
    }

    @Test
    void theSameInputsAreNotBuiltTwice() {
        final PackBuilds builds = builds();
        builds.build();
        builds.build();

        assertEquals(1, zips.get());
    }

    @Test
    void aStartWithoutAPackOnTheShelfBuildsOneNow() {
        settings.publish(
                PublishedPackStore.Kind.MAIN, "https://pack.example/" + "a".repeat(40) + ".zip", "a".repeat(40));

        builds().start();

        assertEquals(1, zips.get());
        assertEquals(sha1Of(inputs.get().prizes()), PackState.read(settings).sha1());
        assertEquals("reconcileAndClaimLane", record.calls.getFirst());
    }

    @Test
    void anUpdateWhoseImageDrewTheActivePackBuildsNothingBeforeItsCountdown() throws IOException {
        final String sha1 = shelved("d".repeat(40));
        record.active = Optional.of(activeRow(sha1, "[{\"item\": \"diamond\", \"amount\": 2}]"));

        assertEquals(Optional.of(sha1), builds().beforeRun());

        assertEquals(0, zips.get());
        assertEquals(sha1, PackState.read(settings).sha1());
    }

    @Test
    void anAdminsAskBuildsOnceHoweverOftenTheHubWakes() throws Exception {
        final PackBuilds builds = builds();
        record.asked = Optional.of(Instant.EPOCH);
        final BlockingQueue<Set<Channel>> wakes = new LinkedBlockingQueue<>();
        final Semaphore waiting = new Semaphore(0);
        final SignalHub hub = new SignalHub(
                channels -> new Notifications() {
                    @Override
                    public Set<Channel> awaitNotification(final Duration timeout) throws SQLException {
                        waiting.release();
                        try {
                            return wakes.take();
                        } catch (final InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new SQLException("interrupted", interrupted);
                        }
                    }

                    @Override
                    public void close() {
                        wakes.add(Set.of());
                    }
                },
                "pack-builds-test",
                LoggerFactory.getLogger(PackBuildsTest.class));
        builds.listen(hub);
        hub.start();
        try {
            waitForRound(waiting);
            for (int wake = 0; wake < 3; wake++) {
                wakes.add(Set.of(Channel.PACK_BUILD));
                waitForRound(waiting);
            }
            assertEquals(0, zips.get(), "the hub's wakes alone build nothing");

            record.asked = Optional.of(Instant.EPOCH.plusSeconds(1));
            wakes.add(Set.of(Channel.PACK_BUILD));
            waitForRound(waiting);
            wakes.add(Set.of(Channel.PACK_BUILD));
            waitForRound(waiting);

            assertEquals(1, zips.get(), "one ask builds once");
        } finally {
            hub.close();
        }
    }

    private static String sha1Of(final String prizes) {
        return ReproducibleZip.sha1(prizes.getBytes(StandardCharsets.UTF_8));
    }

    private static void waitForRound(final Semaphore waiting) throws InterruptedException {
        assertTrue(waiting.tryAcquire(10, TimeUnit.SECONDS), "the hub stopped re-reading");
    }

    private static final class Recorded implements PackBuildStore {

        private final MemoryPublishedPackStore packs;
        private final AtomicLong ids = new AtomicLong();
        final List<String> calls = new ArrayList<>();
        Optional<PackBuild> active = Optional.empty();
        volatile Optional<Instant> asked = Optional.empty();
        boolean refuseCommit;

        @Nullable
        String inputError;

        long epoch = 1L;

        Recorded(final MemoryPublishedPackStore packs) {
            this.packs = packs;
        }

        @Override
        public long start(
                final Instant started,
                final String prizes,
                final Map<String, String> label,
                final String npcs,
                final String artworks) {
            calls.add("start");
            return ids.incrementAndGet();
        }

        @Override
        public void succeed(final long id, final Instant finished, final String sha1, final long sizeBytes) {
            calls.add("succeed " + sha1);
        }

        @Override
        public void fail(final long id, final Instant finished, final String error) {
            calls.add("fail " + error);
        }

        @Override
        public void abandon(final Instant finished, final String error) {
            calls.add("abandon");
        }

        @Override
        public void askAgain() {
            calls.add("askAgain");
        }

        @Override
        public Optional<Instant> asked() {
            return asked;
        }

        @Override
        public Optional<PackBuild> active() {
            return active;
        }

        @Override
        public List<PackBuild> recent(final int limit) {
            return List.of();
        }

        @Override
        public Optional<LaneLease> claimLane(
                final UUID ownerToken,
                final OwnerKind kind,
                final @Nullable Long runId,
                final Duration ttl,
                final Instant now) {
            return Optional.of(
                    new LaneLease(ownerToken, kind, runId, epoch, now, now.plus(ttl), inputError, null, null));
        }

        @Override
        public Optional<LaneLease> reconcileAndClaimLane(
                final UUID ownerToken,
                final OwnerKind kind,
                final @Nullable Long runId,
                final Duration ttl,
                final Instant now,
                final String strandedReason) {
            calls.add("reconcileAndClaimLane");
            return claimLane(ownerToken, kind, runId, ttl, now);
        }

        @Override
        public boolean refreshLane(
                final UUID ownerToken, final long fencingEpoch, final Duration ttl, final Instant now) {
            calls.add("refreshLane");
            return true;
        }

        @Override
        public void releaseLane(final UUID ownerToken, final long fencingEpoch, final Instant now) {
            calls.add("releaseLane");
        }

        @Override
        public Optional<LaneLease> lane() {
            return Optional.empty();
        }

        @Override
        public boolean recordInputError(
                final UUID ownerToken,
                final long fencingEpoch,
                final Instant at,
                final String error,
                final @Nullable String snapshot) {
            this.inputError = error;
            calls.add("inputError " + error);
            return true;
        }

        @Override
        public boolean clearInputError(final UUID ownerToken, final long fencingEpoch) {
            this.inputError = null;
            calls.add("clearInputError");
            return true;
        }

        @Override
        public Optional<Attempt> startAttempt(
                final UUID ownerToken,
                final long fencingEpoch,
                final String inputSnapshot,
                final Instant startedAt,
                final @Nullable Long queuedAttemptId) {
            final long id = ids.incrementAndGet();
            calls.add("startAttempt");
            return Optional.of(new Attempt(
                    id,
                    AttemptState.BUILDING,
                    ownerToken,
                    OwnerKind.RESIDENT,
                    fencingEpoch,
                    inputSnapshot,
                    null,
                    null,
                    null,
                    null,
                    startedAt,
                    null,
                    null));
        }

        @Override
        public Optional<Attempt> openQueuedRetry() {
            return Optional.empty();
        }

        @Nullable
        Attempt latestAttempt;

        @Override
        public boolean completeAttemptUnchanged(
                final long attemptId,
                final UUID ownerToken,
                final long fencingEpoch,
                final @Nullable Long activePublicationId,
                final @Nullable String activeSha1,
                final Instant finishedAt) {
            calls.add("unchanged");
            latestAttempt = new Attempt(
                    attemptId,
                    AttemptState.UNCHANGED,
                    ownerToken,
                    OwnerKind.RESIDENT,
                    fencingEpoch,
                    null,
                    null,
                    activePublicationId,
                    activeSha1,
                    null,
                    finishedAt,
                    finishedAt,
                    null);
            return true;
        }

        @Override
        public PublishOutcome commitPublishedAttempt(
                final long attemptId,
                final UUID ownerToken,
                final long fencingEpoch,
                final Instant startedAt,
                final Instant finishedAt,
                final String prizes,
                final String npcs,
                final String artworks,
                final String url,
                final String sha1,
                final long sizeBytes,
                final @Nullable String builderImage,
                final @Nullable Long runId) {
            if (refuseCommit) {
                calls.add("superseded " + sha1);
                return new PublishOutcome(false, null, null, null);
            }
            final PublishedPackStore.Publication pub =
                    packs.publishMain(url, sha1, sizeBytes, finishedAt, builderImage, attemptId, runId);
            active = Optional.of(activeRow(sha1, prizes));
            calls.add("commit " + sha1);
            latestAttempt = new Attempt(
                    attemptId,
                    AttemptState.PUBLISHED,
                    ownerToken,
                    OwnerKind.RESIDENT,
                    fencingEpoch,
                    null,
                    null,
                    pub.id(),
                    sha1,
                    null,
                    startedAt,
                    finishedAt,
                    null);
            return new PublishOutcome(true, pub.id(), pub.previousId(), ids.incrementAndGet());
        }

        @Override
        public boolean failAttempt(
                final long attemptId,
                final UUID ownerToken,
                final long fencingEpoch,
                final Instant startedAt,
                final Instant finishedAt,
                final String prizes,
                final String npcs,
                final String artworks,
                final @Nullable String builderImage,
                final String error) {
            calls.add("failAttempt " + error);
            latestAttempt = new Attempt(
                    attemptId,
                    AttemptState.FAILED,
                    ownerToken,
                    OwnerKind.RESIDENT,
                    fencingEpoch,
                    null,
                    null,
                    null,
                    null,
                    null,
                    startedAt,
                    finishedAt,
                    error);
            return true;
        }

        @Override
        public boolean markAttemptSuperseded(final long attemptId, final Instant finishedAt) {
            return true;
        }

        @Override
        public Optional<Long> requestRetry(final long failedAttemptId) {
            return Optional.empty();
        }

        @Override
        public Optional<Attempt> currentAttempt() {
            return Optional.ofNullable(latestAttempt);
        }

        @Override
        public Optional<Attempt> latestNonQueuedAttempt() {
            return Optional.ofNullable(latestAttempt);
        }

        @Override
        public Optional<Attempt> coveringAttempt(final String saveXid) {
            return Optional.empty();
        }
    }
}
