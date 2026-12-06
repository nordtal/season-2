package eu.nordtal.season.stewardagent.pack;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PackBuildStore.Attempt;
import eu.nordtal.season.database.pack.PackBuildStore.LaneLease;
import eu.nordtal.season.database.pack.PackBuildStore.OwnerKind;
import eu.nordtal.season.database.pack.PackBuildStore.PublishOutcome;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.packbuilder.PackBuilderMain;
import eu.nordtal.season.packbuilder.zip.ReproducibleZip;
import eu.nordtal.season.settings.PackState;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds the main resource pack from wheel prizes, NPC skins, NPC artworks, and fixed image assets.
 * Uses a fenced build-lane owner token, MVCC input snapshots, and atomic shelf-and-database publication.
 */
public final class PackBuilds implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(PackBuilds.class);

    /** Reads the effective inputs as they apply now. */
    @FunctionalInterface
    interface Source {

        PackInputs read() throws IOException;
    }

    /** Quiet window after the latest observed change before building. */
    static final Duration QUIET = Duration.ofSeconds(30);
    /** Maximum build duration before failing. */
    static final Duration TIMEOUT = Duration.ofMinutes(5);
    /** Fenced build-lane lease duration. */
    static final Duration LANE_TTL = Duration.ofMinutes(10);
    /** How many of the newest packs stay on the shelf besides published and reserved ones. */
    static final int KEEP = 5;
    /** Shelf file recording the image fingerprint of the active pack. */
    static final String IMAGE_MARK = "image";

    private static final String STRANDED_REASON = "the agent stopped during the build";

    private final Source source;
    private final PackBuildStore record;
    private final PublishedPackStore packs;
    private final @Nullable PackOfferStore offers;
    private final PackShelf shelf;
    private final PackZipper zipper;
    private final Path facts;
    private final List<Path> roots;
    private final String baseUrl;
    private final Clock clock;
    private final OwnerKind ownerKind;
    private final @Nullable Scheduler scheduler;
    private final UUID ownerToken = UUID.randomUUID();

    private volatile long fencingEpoch;
    private volatile @Nullable PackInputs built;
    private volatile @Nullable PackInputs wanted;
    private volatile @Nullable PackInputs building;
    private volatile @Nullable String lastObservedRevision;
    private volatile boolean hasInputError;
    private volatile boolean reading;
    private volatile Scheduler.@Nullable Task laneRefresh;

    private @Nullable Debounce debounce;
    private List<Path> code = List.of();
    private @Nullable String image;

    PackBuilds(
            final Source source,
            final PackBuildStore record,
            final PublishedPackStore packs,
            final PackShelf shelf,
            final PackZipper zipper,
            final Path facts,
            final List<Path> roots,
            final String baseUrl,
            final Clock clock) {
        this(source, record, packs, null, shelf, zipper, facts, roots, baseUrl, clock, OwnerKind.RESIDENT, null);
    }

    PackBuilds(
            final Source source,
            final PackBuildStore record,
            final PublishedPackStore packs,
            final @Nullable PackOfferStore offers,
            final PackShelf shelf,
            final PackZipper zipper,
            final Path facts,
            final List<Path> roots,
            final String baseUrl,
            final Clock clock,
            final OwnerKind ownerKind,
            final @Nullable Scheduler scheduler) {
        this.source = Objects.requireNonNull(source, "source");
        this.record = Objects.requireNonNull(record, "record");
        this.packs = Objects.requireNonNull(packs, "packs");
        this.offers = offers;
        this.shelf = Objects.requireNonNull(shelf, "shelf");
        this.zipper = Objects.requireNonNull(zipper, "zipper");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.roots = List.copyOf(roots);
        this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl").replaceAll("/+$", "");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ownerKind = Objects.requireNonNull(ownerKind, "ownerKind");
        this.scheduler = scheduler;
    }

    /** Returns pack builds from the files shipped in this agent's image. */
    public static PackBuilds fromImage(
            final DataSource dataSource,
            final Path image,
            final Path shelf,
            final String baseUrl,
            final Scheduler scheduler,
            final Clock clock,
            final OwnerKind ownerKind)
            throws IOException {
        final Path prizes = image.resolve("wheel-prizes.json");
        Files.createDirectories(shelf);
        final PackBuilds builds = new PackBuilds(
                () -> PackInputs.readSnapshot(dataSource, prizes),
                PackBuildStore.using(dataSource),
                PublishedPackStore.using(dataSource),
                PackOfferStore.using(dataSource),
                new PackShelf(shelf, KEEP, clock),
                new ChildZipper(TIMEOUT),
                image.resolve("vanilla-facts.zip"),
                List.of(image.resolve("base")),
                baseUrl,
                clock,
                ownerKind,
                scheduler);
        builds.code = builderCode();
        builds.debounceWith(new Debounce(scheduler, QUIET, scheduler.serial(), builds::build));
        return builds;
    }

    /** Builds the pack for an update run under a fenced lane lease; one-shot ownership lasts until {@link #close()}. */
    public synchronized Optional<String> beforeRun(final @Nullable Long runId) {
        final Optional<LaneLease> lease = claimLane(runId, true);
        if (lease.isEmpty()) {
            log.warn("pack build lane held by higher-priority owner, pre-run build skipped");
            return active();
        }
        if (ownerKind == OwnerKind.ONE_SHOT) {
            startLaneRefresh();
        }
        if (built == null) {
            adoptSafe();
        }
        return buildInternal(runId);
    }

    synchronized Optional<String> beforeRun() {
        return beforeRun(null);
    }

    /** Stops lane refresh and releases one-shot lane ownership once an update run ends. */
    @Override
    public synchronized void close() {
        final Scheduler.Task task = laneRefresh;
        laneRefresh = null;
        if (task != null) {
            task.cancel();
        }
        if (ownerKind == OwnerKind.ONE_SHOT) {
            releaseLaneSafe();
        }
    }

    /** Listens only to wheel settings, NPCs, and pack retry signals (never texts or building blocks). */
    public void listen(final SignalHub signals) {
        signals.on(Channel.SETTINGS, "the wheel prizes", this::requestIfChanged);
        signals.on(Channel.NPC, "the NPC skins and artworks", this::requestIfChanged);
        signals.watch(
                Channel.PACK_BUILD, "a pack build asked for", askedAtListen(), record::asked, asked -> buildNow());
        signals.on(Channel.PACK_BUILD, "a queued pack retry", this::runIfRetryQueued);
    }

    private void runIfRetryQueued() {
        try {
            if (record.openQueuedRetry().isPresent()) {
                buildNow();
            }
        } catch (final RuntimeException unreadable) {
            log.warn("queued pack retry unreadable: cause={}", unreadable.getMessage());
        }
    }

    private Optional<Instant> askedAtListen() {
        try {
            return record.asked();
        } catch (final RuntimeException unread) {
            log.warn("last pack build request unreadable: cause={}", unread.getMessage());
            return Optional.empty();
        }
    }

    /** Requests an immediate build on the debounced worker lane. */
    void buildNow() {
        log.info("pack build requested");
        final Debounce lane = debounce;
        if (lane != null) {
            lane.now();
        }
    }

    void debounceWith(final Debounce debounce) {
        this.debounce = debounce;
    }

    String url(final String sha1) {
        return PackShelf.url(baseUrl, sha1);
    }

    /** Reconciles stranded attempts under a fresh owner token and settles startup pack state. */
    public synchronized void start() {
        final Optional<LaneLease> lease = claimLane(null, true);
        if (lease.isEmpty()) {
            log.info("pack build lane currently owned by active one-shot, startup build deferred");
            return;
        }
        try {
            shelf.clearUnfinished();
            final Optional<PublishedPack> current = packs.read(PublishedPackStore.Kind.MAIN);
            final String sha1 = current.map(PublishedPack::sha1).orElse(null);
            if (sha1 == null || !shelf.has(sha1)) {
                log.info("active pack missing, build selected: sha1={}", sha1);
                buildInternal(null);
                return;
            }
            if (isProvenCurrent(current.get())) {
                record.active()
                        .filter(active -> sha1.equals(active.sha1()))
                        .ifPresent(active -> built = PackInputs.drawnBy(active));
            } else {
                log.info("pack provenance incomplete or image changed, rebuild selected");
            }
        } catch (final RuntimeException failure) {
            log.warn("pack startup reconciliation failed: cause={}", failure.getMessage());
            return;
        }
        requestIfChanged(true);
    }

    /** Checks for input changes that occurred before the signal hub connected. */
    public void catchUp() {
        requestIfChanged(false);
    }

    /** Schedules a build after the quiet window when inputs, source revision, or failure state require an attempt. */
    void requestIfChanged() {
        requestIfChanged(false);
    }

    private void requestIfChanged(final boolean baseline) {
        final PackInputs now;
        try {
            now = source.read();
        } catch (final IOException | RuntimeException unreadable) {
            recordInputReadFailure(unreadable);
            return;
        }
        clearInputErrorSafe();
        final @Nullable String previousRevision = lastObservedRevision;
        final boolean revisionChanged = now.sourceRevision() != null
                && !baseline
                && (previousRevision == null || !previousRevision.equals(now.sourceRevision()));
        if (baseline && now.sourceRevision() != null) {
            lastObservedRevision = now.sourceRevision();
        }
        final PackInputs waiting = wanted;
        final PackInputs running = building;
        final PackInputs last = waiting != null ? waiting : running != null ? running : built;
        if (!reading
                && last != null
                && last.drawsSame(now)
                && !revisionChanged
                && !hasQueuedRetry()
                && !latestAttemptIsFailed()) {
            return;
        }
        wanted = now;
        final Debounce lane = debounce;
        if (lane != null) {
            lane.request();
        }
    }

    /** Builds the main pack now if needed, returning the active SHA-1 afterwards. */
    synchronized Optional<String> build() {
        return buildInternal(null);
    }

    private Optional<String> buildInternal(final @Nullable Long runId) {
        wanted = null;
        if (claimLane(runId, false).isEmpty()) {
            return active();
        }
        final PackInputs inputs;
        reading = true;
        try {
            inputs = source.read();
        } catch (final IOException | RuntimeException unreadable) {
            reading = false;
            recordInputReadFailure(unreadable);
            return active();
        }
        clearInputErrorSafe();
        final Optional<Attempt> queuedRetry = readQueuedRetrySafe();
        final Optional<PublishedPack> current = readMainSafe();
        final boolean provenSame = built != null
                && built.drawsSame(inputs)
                && current.filter(this::isProvenCurrent).isPresent();
        if (provenSame) {
            reading = false;
            recordUnchangedAttempt(inputs, queuedRetry.orElse(null), current.get());
            lastObservedRevision = inputs.sourceRevision();
            return active();
        }
        building = inputs;
        reading = false;
        try {
            return executeAttempt(inputs, queuedRetry.orElse(null), runId);
        } finally {
            building = null;
        }
    }

    private void recordUnchangedAttempt(
            final PackInputs inputs, final @Nullable Attempt queuedRetry, final PublishedPack current) {
        if (inputs.snapshot() == null
                && inputs.sourceRevision() == null
                && queuedRetry == null
                && !latestAttemptIsFailed()) {
            return;
        }
        try {
            final Instant now = clock.instant();
            final String snapshot = inputs.snapshot() == null ? "0:0:" : inputs.snapshot();
            final Optional<Attempt> attempt = record.startAttempt(
                    ownerToken, fencingEpoch, snapshot, now, queuedRetry == null ? null : queuedRetry.id());
            if (attempt.isPresent()) {
                record.completeAttemptUnchanged(
                        attempt.get().id(),
                        ownerToken,
                        fencingEpoch,
                        current.publicationId(),
                        current.sha1(),
                        clock.instant());
            }
        } catch (final RuntimeException failure) {
            log.warn("unchanged pack attempt not recorded: cause={}", failure.getMessage());
        }
    }

    private Optional<String> executeAttempt(
            final PackInputs inputs, final @Nullable Attempt queuedRetry, final @Nullable Long runId) {
        final Instant startedAt = clock.instant();
        final Optional<Attempt> attempt = startAttemptSafe(inputs, queuedRetry, startedAt);
        if (attempt.isEmpty()) {
            return active();
        }
        final long attemptId = attempt.get().id();
        Path work = null;
        String shelvedSha1 = null;
        boolean newlyShelved = false;
        try {
            work = shelf.workspace();
            final BuiltZip builtZip = zipInputs(work, inputs);
            final String sha1 = builtZip.sha1();
            final String imageHash = image();
            newlyShelved = shelf.put(builtZip.zip(), sha1);
            shelvedSha1 = sha1;
            final PublishOutcome outcome = record.commitPublishedAttempt(
                    attemptId,
                    ownerToken,
                    fencingEpoch,
                    startedAt,
                    clock.instant(),
                    inputs.prizes(),
                    inputs.npcs(),
                    inputs.artworks(),
                    url(sha1),
                    sha1,
                    builtZip.sizeBytes(),
                    imageHash,
                    runId);
            if (!outcome.committed()) {
                log.info("pack build superseded before commit: attempt={} sha1={}", attemptId, sha1);
                if (newlyShelved) {
                    shelf.collectOrphan(sha1, packs, offers);
                }
                return active();
            }
            built = inputs;
            lastObservedRevision = inputs.sourceRevision();
            markImage();
            log.info("pack built: attempt={} sha1={} bytes={}", attemptId, sha1, builtZip.sizeBytes());
            shelf.prune(packs, offers, sha1);
            return Optional.of(sha1);
        } catch (final IOException | RuntimeException failure) {
            if (newlyShelved && shelvedSha1 != null) {
                shelf.collectOrphan(shelvedSha1, packs, offers);
            }
            recordAttemptFailure(attemptId, startedAt, inputs, failure);
            return active();
        } finally {
            if (work != null) {
                PackShelf.deleteQuietly(work);
            }
        }
    }

    private record BuiltZip(Path zip, String sha1, long sizeBytes) {}

    private BuiltZip zipInputs(final Path work, final PackInputs inputs) throws IOException {
        final Path prizes = Files.writeString(work.resolve("prizes.json"), inputs.prizes(), StandardCharsets.UTF_8);
        final Path zip = work.resolve("pack.zip");
        final Path npcRoot = Files.createDirectories(work.resolve("npc"));
        if (!inputs.skins().isEmpty() || !inputs.pictures().isEmpty()) {
            NpcPack.write(npcRoot, inputs.skins(), inputs.pictures(), NpcPack.vanilla(facts));
        }
        zipper.zip(
                facts,
                prizes,
                zip,
                Stream.concat(roots.stream(), Stream.of(npcRoot)).toList());
        final byte[] bytes = Files.readAllBytes(zip);
        return new BuiltZip(zip, ReproducibleZip.sha1(bytes), bytes.length);
    }

    private Optional<Attempt> startAttemptSafe(
            final PackInputs inputs, final @Nullable Attempt queuedRetry, final Instant startedAt) {
        try {
            final String snapshot = inputs.snapshot() == null ? "0:0:" : inputs.snapshot();
            return record.startAttempt(
                    ownerToken, fencingEpoch, snapshot, startedAt, queuedRetry == null ? null : queuedRetry.id());
        } catch (final RuntimeException unwritten) {
            log.warn("pack attempt not started: cause={}", unwritten.getMessage());
            return Optional.empty();
        }
    }

    private void recordAttemptFailure(
            final long attemptId, final Instant startedAt, final PackInputs inputs, final Exception failure) {
        log.warn("pack build failed, active pack kept: attempt={} cause={}", attemptId, failure.getMessage());
        try {
            final String imageHash = imageSafe();
            record.failAttempt(
                    attemptId,
                    ownerToken,
                    fencingEpoch,
                    startedAt,
                    clock.instant(),
                    inputs.prizes(),
                    inputs.npcs(),
                    inputs.artworks(),
                    imageHash,
                    String.valueOf(failure.getMessage()));
        } catch (final RuntimeException unwritten) {
            log.warn("failed pack attempt not recorded: attempt={} cause={}", attemptId, unwritten.getMessage());
        }
    }

    private void recordInputReadFailure(final Exception unreadable) {
        log.warn("pack inputs unreadable, active pack kept: cause={}", unreadable.getMessage());
        hasInputError = true;
        try {
            if (fencingEpoch > 0) {
                record.recordInputError(
                        ownerToken, fencingEpoch, clock.instant(), String.valueOf(unreadable.getMessage()), null);
            }
        } catch (final RuntimeException unwritten) {
            log.warn("pack input error not recorded: cause={}", unwritten.getMessage());
        }
    }

    private void clearInputErrorSafe() {
        if (!hasInputError || fencingEpoch <= 0) {
            return;
        }
        try {
            record.clearInputError(ownerToken, fencingEpoch);
            hasInputError = false;
        } catch (final RuntimeException failure) {
            log.warn("pack input error not cleared: cause={}", failure.getMessage());
        }
    }

    private void startLaneRefresh() {
        final Scheduler activeScheduler = scheduler;
        if (activeScheduler == null || laneRefresh != null) {
            return;
        }
        final Duration period = LANE_TTL.dividedBy(3);
        laneRefresh = activeScheduler.every(period, period, this::refreshLaneSafe);
    }

    private void refreshLaneSafe() {
        final long epoch = fencingEpoch;
        if (epoch <= 0) {
            return;
        }
        try {
            if (!record.refreshLane(ownerToken, epoch, LANE_TTL, clock.instant())) {
                log.warn("one-shot pack build lane lost during refresh: epoch={}", epoch);
            }
        } catch (final RuntimeException failure) {
            log.warn("one-shot pack build lane not refreshed: cause={}", failure.getMessage());
        }
    }

    private Optional<LaneLease> claimLane(final @Nullable Long runId, final boolean reconcile) {
        try {
            final Optional<LaneLease> lease = reconcile
                    ? record.reconcileAndClaimLane(
                            ownerToken, ownerKind, runId, LANE_TTL, clock.instant(), STRANDED_REASON)
                    : record.claimLane(ownerToken, ownerKind, runId, LANE_TTL, clock.instant());
            lease.ifPresent(held -> {
                fencingEpoch = held.fencingEpoch();
                if (held.inputError() != null) {
                    hasInputError = true;
                }
            });
            return lease;
        } catch (final RuntimeException failure) {
            log.warn("pack build lane claim failed: cause={}", failure.getMessage());
            return Optional.empty();
        }
    }

    private void releaseLaneSafe() {
        try {
            if (fencingEpoch > 0) {
                record.releaseLane(ownerToken, fencingEpoch, clock.instant());
            }
        } catch (final RuntimeException failure) {
            log.warn("pack build lane not released: cause={}", failure.getMessage());
        }
    }

    private void adoptSafe() {
        try {
            final Optional<PublishedPack> current = packs.read(PublishedPackStore.Kind.MAIN);
            if (current.isEmpty() || !isProvenCurrent(current.get())) {
                return;
            }
            record.active()
                    .filter(active -> current.get().sha1().equals(active.sha1()))
                    .ifPresent(active -> built = PackInputs.drawnBy(active));
        } catch (final RuntimeException failure) {
            log.warn("active pack unreadable, rebuild selected: cause={}", failure.getMessage());
        }
    }

    private boolean isProvenCurrent(final PublishedPack current) {
        if (current.legacy() || !shelf.has(current.sha1())) {
            return false;
        }
        final String expectedImage = imageSafe();
        if (expectedImage == null) {
            return false;
        }
        if (current.builderImage() != null) {
            return expectedImage.equals(current.builderImage());
        }
        return builtFromThisImage();
    }

    private boolean hasQueuedRetry() {
        return readQueuedRetrySafe().isPresent();
    }

    private boolean latestAttemptIsFailed() {
        try {
            return record.latestNonQueuedAttempt()
                    .filter(attempt -> attempt.state() == PackBuildStore.AttemptState.FAILED)
                    .isPresent();
        } catch (final RuntimeException unreadable) {
            return false;
        }
    }

    private Optional<Attempt> readQueuedRetrySafe() {
        try {
            return record.openQueuedRetry();
        } catch (final RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private Optional<PublishedPack> readMainSafe() {
        try {
            return packs.read(PublishedPackStore.Kind.MAIN);
        } catch (final RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private boolean builtFromThisImage() {
        try {
            final Path mark = shelf.dir().resolve(IMAGE_MARK);
            return Files.isRegularFile(mark) && Files.readString(mark).equals(image());
        } catch (final IOException failure) {
            log.warn("active pack image unreadable, rebuild selected: cause={}", failure.getMessage());
            return false;
        }
    }

    private void markImage() {
        try {
            Files.writeString(shelf.dir().resolve(IMAGE_MARK), image());
        } catch (final IOException | RuntimeException failure) {
            log.warn("pack image fingerprint not stored: cause={}", failure.getMessage());
        }
    }

    private @Nullable String imageSafe() {
        try {
            return image();
        } catch (final IOException failure) {
            return null;
        }
    }

    private String image() throws IOException {
        if (image == null) {
            image = fingerprint(
                    facts, Stream.concat(roots.stream(), code.stream()).toList());
        }
        return image;
    }

    private static List<Path> builderCode() {
        try {
            final Path jar = Path.of(PackBuilderMain.class
                    .getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .toURI());
            return Files.isRegularFile(jar) ? List.of(jar) : List.of();
        } catch (final URISyntaxException | RuntimeException unknown) {
            log.warn("pack builder code unreadable: cause={}", unknown.getMessage());
            return List.of();
        }
    }

    /** Returns the SHA-1 over the facts zip and every file under {@code roots}. */
    static String fingerprint(final Path facts, final List<Path> roots) throws IOException {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-1");
        } catch (final NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
        if (Files.isRegularFile(facts)) {
            digest.update(Files.readAllBytes(facts));
        }
        for (final Path root : roots) {
            final List<Path> files;
            try (Stream<Path> walk = Files.walk(root)) {
                files = walk.filter(Files::isRegularFile).sorted().toList();
            }
            for (final Path file : files) {
                digest.update(("\0" + root.relativize(file) + "\0").getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private Optional<String> active() {
        try {
            return Optional.ofNullable(PackState.read(packs).sha1());
        } catch (final RuntimeException unreadable) {
            log.warn("active pack unreadable: cause={}", unreadable.getMessage());
            return Optional.empty();
        }
    }
}
