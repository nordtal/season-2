package eu.nordtal.season.stewardagent.run;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.pack.PublishedPackStore;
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
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Drives a live swap and the pack build of an update against a real database.
 *
 * The smp is a stand-in that answers or stays silent.
 */
class LiveSwapTest {

    private static final String URL = "https://pack.nordtal.eu/packs/abc.zip";
    private static final String SHA1 = "6f1ed002ab5595859014ebf0951522d9d0f2ee34";
    private static final String OTHER_URL = "https://pack.nordtal.eu/packs/def.zip";
    private static final String OTHER_SHA1 = "0b2f9c4a6e8d1f3a5c7e9b1d3f5a7c9e1b3d5f7a";

    private final FakeContainers containers = new FakeContainers().running("proxy", "limbo", "smp");
    private final List<RunStage> progress = new ArrayList<>();

    /** Whether the stand-in smp settles the pack request it finds. */
    private boolean smpAnswers = true;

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
    void aSwapCountsDownThenHasSmpSendThePackAndStopsNothing() {
        PackWriter.write(PublishedPackStore.using(database.dataSource()), URL, SHA1);
        final UpdateRequest request = swap();

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(RunStage.DONE, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("COUNTDOWN DONE", "INSTALL smp DONE"), steps(request.id()));
        assertEquals(List.of(), containers.calls, "a swap stops and starts no container");
    }

    @Test
    void aSwapSmpLeavesUnansweredFails() {
        PackWriter.write(PublishedPackStore.using(database.dataSource()), URL, SHA1);
        smpAnswers = false;
        final UpdateRequest request = swap();

        final Outcome outcome = runner.run(request, progress::add);

        assertEquals(RunStage.FAILED, outcome.stage(), steps(request.id()).toString());
        assertEquals(List.of("COUNTDOWN DONE", "INSTALL smp FAILED NOT_HEALTHY"), steps(request.id()));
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
        PackWriter.write(packs, URL, SHA1);
        final UpdateRequest request = update();

        final Optional<PackState> before = UpdatePack.build(
                runner.buildingPack(() -> PackWriter.write(packs, OTHER_URL, OTHER_SHA1)),
                new Steps(directory.recorder(), request.id()));

        assertEquals(Optional.of(new PackState(URL, SHA1)), before);
        assertEquals(OTHER_SHA1, PackState.read(packs).sha1());
        assertEquals(List.of("INSTALL DONE"), steps(request.id()));
    }

    @Test
    void anUpdateWhosePackStaysRecordsNothing() {
        PackWriter.write(PublishedPackStore.using(database.dataSource()), URL, SHA1);
        final UpdateRequest request = update();

        final Optional<PackState> before =
                UpdatePack.build(runner.buildingPack(() -> {}), new Steps(directory.recorder(), request.id()));

        assertEquals(Optional.empty(), before);
        assertEquals(List.of(), steps(request.id()));
    }

    @Test
    void aCancelledUpdateOffersThePackBeforeItAgain() {
        final PublishedPackStore packs = PublishedPackStore.using(database.dataSource());
        PackWriter.write(packs, OTHER_URL, OTHER_SHA1);

        UpdatePack.restore(runner, update(), new PackState(URL, SHA1));

        assertEquals(new PackState(URL, SHA1), PackState.read(packs));
    }

    private UpdateRequest update() {
        directory.submit(UpdateKind.UPDATE, Actor.HOST, Duration.ZERO, null);
        return directory.claimNext().orElseThrow();
    }

    private UpdateRequest swap() {
        directory.submit(UpdateKind.LIVE_SWAP, Actor.HOST, Duration.ZERO, null);
        return directory.claimNext().orElseThrow();
    }

    /** The steps of the run as rows: step, subject, outcome and reason. */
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
        return new RunSpec() {

            @Override
            public RunSpec.BackupSpec backup() {
                return new RunSpec.BackupSpec() {

                    @Override
                    public RetentionSpec retention() {
                        return new RetentionSpec() {};
                    }
                };
            }
        };
    }

    /** A clock that moves only when the run sleeps, and a stand-in smp that settles each pack request it sees. */
    private Waiting driven() {
        return new Waiting() {
            private Instant now = Instant.now();

            @Override
            public Instant now() {
                return now;
            }

            @Override
            public boolean sleep(final Duration duration) {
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

    @Test
    void theSwapSendsTheMapPackWhenANightlyBuildMadeOne() {
        final String language = "6f1ed002ab5595859014ebf0951522d9d0f2ee34";
        final String map = "0123456789abcdef0123456789abcdef01234567";

        assertEquals(
                new SmpRequest.SendPack(URL, language, "https://pack.nordtal.eu/" + map + ".zip", map),
                LiveSwap.sendPack(URL, language, new PackState("https://pack.nordtal.eu/" + map + ".zip", map)));
        assertEquals(
                new SmpRequest.SendPack(URL, language, null, null),
                LiveSwap.sendPack(URL, language, new PackState(null, null)));
    }
}
