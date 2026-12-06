package eu.nordtal.season.stewardagent.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PackOfferStore.Offer;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.pack.PublishedPackStore.Kind;
import eu.nordtal.season.database.pack.PublishedPackStore.Publication;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.PackState;
import eu.nordtal.season.stewardagent.apply.PackWriter;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.schema.Schema;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Drives exact live swaps, map-at-dispatch, recovery guards, and compare-and-restore against PostgreSQL. */
class LiveSwapTest {

    private static final String URL = "https://pack.nordtal.eu/packs/abc.zip";
    private static final String SHA1 = "6f1ed002ab5595859014ebf0951522d9d0f2ee34";
    private static final String OTHER_URL = "https://pack.nordtal.eu/packs/def.zip";
    private static final String OTHER_SHA1 = "0b2f9c4a6e8d1f3a5c7e9b1d3f5a7c9e1b3d5f7a";
    private static final String MAP_SHA1 = "0123456789abcdef0123456789abcdef01234567";
    private static final String MAP_URL = "https://pack.nordtal.eu/" + MAP_SHA1 + ".zip";

    private final FakeContainers containers = new FakeContainers().running("proxy", "limbo", "smp");
    private final List<RunStage> progress = new ArrayList<>();

    private boolean smpAnswers = true;
    private Runnable onCountdownSleep = () -> {};

    private TestDatabase postgres;
    private Database database;
    private UpdateDirectory directory;
    private Runner runner;

    @BeforeEach
    void open() {
        open(TestDatabase::fresh);
    }

    void open(final Supplier<TestDatabase> databases) {
        postgres = databases.get();
        database = Database.open(
                new DatabaseSpec() {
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
                "steward-test");
        directory = Schema.updates(database);
        final Waiting waiting = driven();
        final SeasonDirectory season = SeasonDirectory.using(
                database.dataSource(), ((java.time.InstantSource) waiting::now).withZone(ZoneOffset.UTC));
        if (season.state().mode() != SeasonMode.SMP) {
            season.setMode(SeasonMode.SMP, Actor.HOST, null);
        }
        PackOfferStore.using(database.dataSource())
                .registerGeneration(UUID.randomUUID(), PackOfferStore.CURRENT_EFFECT_VERSION, waiting.now());
        runner = new Runner(
                defaults(),
                database,
                containers,
                new FakeSnapshots(containers.calls),
                directory,
                waiting,
                PluginRemoval.NONE);
    }

    Database database() {
        return database;
    }

    @AfterEach
    void close() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void aSwapCountsDownThenHandsOffExactOfferAndIncludesMapPublishedDuringCountdown() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        final Publication main = packs.publishMain(URL, SHA1, 100L, Instant.now(), "img:1", null, null);
        onCountdownSleep = () -> {
            onCountdownSleep = () -> {};
            packs.publishMap(MAP_URL, MAP_SHA1, 50L, Instant.now());
        };
        final UpdateRequest request = manualSwap(main.id(), SHA1);

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(RunStage.DONE, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("COUNTDOWN DONE", "INSTALL smp DONE"), steps(request.id()));
        assertEquals(List.of(), containers.calls);
        final Offer offer = PackOfferStore.using(database.dataSource())
                .offerForRun(request.id())
                .orElseThrow();
        assertEquals(SHA1, offer.mainSha1());
        assertEquals(MAP_SHA1, offer.mapSha1());
    }

    @Test
    void aMainPackChangeDuringCountdownStopsRunWithPackChangedAndSendsNothing() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        final Publication main = packs.publishMain(URL, SHA1, 100L, Instant.now(), "img:1", null, null);
        onCountdownSleep = () -> {
            onCountdownSleep = () -> {};
            packs.publishMain(OTHER_URL, OTHER_SHA1, 120L, Instant.now(), "img:2", null, null);
        };
        final UpdateRequest request = manualSwap(main.id(), SHA1);

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(RunStage.FAILED, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("COUNTDOWN DONE", "INSTALL smp FAILED PACK_CHANGED"), steps(request.id()));
        assertTrue(PackOfferStore.using(database.dataSource())
                .offerForRun(request.id())
                .isEmpty());
    }

    @Test
    void aSwapSmpLeavesUnansweredFailsAndProvesZeroOfferWhenStillQueued() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        final Publication main = packs.publishMain(URL, SHA1, 100L, Instant.now(), "img:1", null, null);
        smpAnswers = false;
        final UpdateRequest request = manualSwap(main.id(), SHA1);

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(RunStage.FAILED, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("COUNTDOWN DONE", "INSTALL smp FAILED NOT_HEALTHY"), steps(request.id()));
        final Offer offer = PackOfferStore.using(database.dataSource())
                .offerForRun(request.id())
                .orElseThrow();
        assertTrue(offer.zeroOfferProved());
    }

    @Test
    void aSwapWithoutAPackHasNothingToDo() {
        final UpdateRequest request = swap();

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(
                RunStage.NOTHING_TO_DO, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("SCOPE smp SKIPPED UNKNOWN"), steps(request.id()));
    }

    @Test
    void aSwapWhileSmpIsDownHasNothingToDo() {
        PackWriter.write(PublishedPackStore.using(database.dataSource()), URL, SHA1);
        containers.stop("smp-container");
        containers.calls.clear();
        final UpdateRequest request = swap();

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(
                RunStage.NOTHING_TO_DO, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("SCOPE smp SKIPPED NO_CONTAINER"), steps(request.id()));
    }

    @Test
    void anUpdateThatChangesThePackRecordsItsInstallAndKeepsThePackBefore() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        final Publication beforePub = packs.publishMain(URL, SHA1, 100L, Instant.now(), "img:1", null, null);
        final UpdateRequest request = update();

        final Optional<UpdatePack.Change> change = UpdatePack.build(
                runner.buildingPack(
                        runId -> packs.publishMain(OTHER_URL, OTHER_SHA1, 200L, Instant.now(), "img:2", null, runId)),
                request.id(),
                new Steps(directory.recorder(), request.id()));

        assertTrue(change.isPresent());
        assertEquals(beforePub.id(), change.get().previousPublicationId());
        assertEquals(OTHER_SHA1, change.get().newSha1());
        assertEquals(OTHER_SHA1, PackState.read(packs).sha1());
        assertEquals(List.of("INSTALL DONE"), steps(request.id()));
    }

    @Test
    void anUpdateWhosePackStaysRecordsNothing() {
        PackWriter.write(PublishedPackStore.using(database.dataSource()), URL, SHA1);
        final UpdateRequest request = update();

        final Optional<UpdatePack.Change> before = UpdatePack.build(
                runner.buildingPack(runId -> {}), request.id(), new Steps(directory.recorder(), request.id()));

        assertEquals(Optional.empty(), before);
        assertEquals(List.of(), steps(request.id()));
    }

    @Test
    void aCancelledUpdateRestoresOnlyWhenNoInterveningPublicationLanded() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        final Publication pub1 = packs.publishMain(URL, SHA1, 100L, Instant.now(), "img:1", null, null);
        final Publication pub2 = packs.publishMain(OTHER_URL, OTHER_SHA1, 200L, Instant.now(), "img:2", null, null);

        final UpdateRequest request = update();
        // Intervening publication with identical SHA survives rollback targeting pub2!
        final Publication pub3 = packs.publishMain(OTHER_URL, OTHER_SHA1, 200L, Instant.now(), "img:2", null, null);
        UpdatePack.restore(runner, request, new UpdatePack.Change(pub1.id(), SHA1, URL, pub2.id(), OTHER_SHA1));
        assertEquals(pub3.id(), packs.read(Kind.MAIN).orElseThrow().publicationId());

        // Rollback targeting active pub3 restores pub1 cleanly.
        UpdatePack.restore(runner, request, new UpdatePack.Change(pub1.id(), SHA1, URL, pub3.id(), OTHER_SHA1));
        assertEquals(pub1.id(), packs.read(Kind.MAIN).orElseThrow().publicationId());
    }

    private UpdateRequest update() {
        directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO, null);
        return directory.claimNext().orElseThrow();
    }

    private UpdateRequest swap() {
        directory.submit(UpdateKind.LIVE_SWAP, Actor.HOST, Duration.ZERO, null);
        return directory.claimNext().orElseThrow();
    }

    private UpdateRequest manualSwap(final long pubId, final String sha1) {
        directory.submit(StewardRequest.LiveSwap.manual(pubId, sha1), List.of(), Actor.HOST, Duration.ZERO);
        return directory.claimNext().orElseThrow();
    }

    private List<String> steps(final long run) {
        final List<String> steps = new ArrayList<>();
        try (java.sql.Connection connection = database.dataSource().getConnection();
                java.sql.PreparedStatement query = connection.prepareStatement(
                        "SELECT concat_ws(' ', step, service, outcome, reason) FROM run_step WHERE run = ? ORDER BY seq")) {
            query.setLong(1, run);
            try (java.sql.ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    steps.add(rows.getString(1));
                }
            }
        } catch (final java.sql.SQLException failure) {
            throw new IllegalStateException(failure);
        }
        return steps;
    }

    private static RunSpec defaults() {
        return new RunSpec() {};
    }

    private Waiting driven() {
        return new Waiting() {
            private Instant now = Instant.now();

            @Override
            public Instant now() {
                return now;
            }

            @Override
            public boolean sleep(final Duration duration) {
                onCountdownSleep.run();
                now = now.plus(duration);
                if (smpAnswers) {
                    final Inbox<SmpRequest> smp = Inbox.over(database.dataSource(), SmpRequest.TABLE);
                    smp.claim()
                            .ifPresent(request ->
                                    smp.settle(request.id(), eu.nordtal.season.database.inbox.Outcome.done(null)));
                }
                return true;
            }
        };
    }
}
