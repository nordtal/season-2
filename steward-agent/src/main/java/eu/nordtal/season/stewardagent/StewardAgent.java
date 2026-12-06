package eu.nordtal.season.stewardagent;

import eu.nordtal.season.common.Deployment;
import eu.nordtal.season.common.health.Readiness;
import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.common.time.ProcessScheduler;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxTable;
import eu.nordtal.season.database.inbox.Inboxes;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.pack.PackBuildStore;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.database.update.ServiceHold;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.internalapi.InternalServer;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.DatabaseWaiting;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.stewardagent.backup.LocalSnapshots;
import eu.nordtal.season.stewardagent.backup.OffsiteCopy;
import eu.nordtal.season.stewardagent.backup.StewardDestination;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.AgentSettings;
import eu.nordtal.season.stewardagent.config.RunSpec;
import eu.nordtal.season.stewardagent.descriptor.LocalJars;
import eu.nordtal.season.stewardagent.docker.Containers;
import eu.nordtal.season.stewardagent.docker.Docker;
import eu.nordtal.season.stewardagent.docker.DockerSocket;
import eu.nordtal.season.stewardagent.gamedata.GameAssets;
import eu.nordtal.season.stewardagent.map.BlueMapRenderer;
import eu.nordtal.season.stewardagent.map.TerrainStore;
import eu.nordtal.season.stewardagent.pack.MapPacks;
import eu.nordtal.season.stewardagent.pack.PackBuilds;
import eu.nordtal.season.stewardagent.plugin.PluginDirectory;
import eu.nordtal.season.stewardagent.run.Bootstrap;
import eu.nordtal.season.stewardagent.run.PluginRemoval;
import eu.nordtal.season.stewardagent.run.PreconditionStore;
import eu.nordtal.season.stewardagent.run.Runner;
import eu.nordtal.season.stewardagent.run.UpdateServer;
import eu.nordtal.season.stewardagent.schema.Schema;
import eu.nordtal.season.stewardagent.topology.ComposeTopology;
import io.javalin.Javalin;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The process that holds the Docker socket and the volumes, carries out every run and runs the migration.
 *
 * {@code serve} and {@code migrate} are services, {@code up} deploys for the setup script, the rest ask.
 */
public final class StewardAgent {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StewardAgent.class);

    private static final Duration REQUEST_RETENTION = Duration.ofDays(30);

    static final Duration REQUEST_PURGE_INTERVAL = Duration.ofDays(1);

    private static final Duration MIGRATION_QUERY_BOUND = Duration.ofMinutes(30);

    private StewardAgent() {}

    public static void main(final String[] args) throws Exception {
        final String mode = args.length == 0 ? "serve" : args[0];
        final InternalServer server = new InternalServer(Compose.SELF, System::getenv);
        final String project = System.getenv("COMPOSE_PROJECT_NAME");
        final Compose compose = new Compose(
                Path.of(server.setting("COMPOSE_FILE", Compose.IN_IMAGE)),
                Path.of(server.setting("ENV_FILE", "/app/env/.env")),
                Path.of(server.setting("PROJECT_DIRECTORY", "/app")),
                project == null || project.isBlank() ? Deployment.PROJECT : project);

        final ProcessScheduler scheduler =
                new ProcessScheduler(Compose.SELF, failure -> log.error("steward-agent task failed", failure));
        final Docker docker = new Docker(new DockerSocket(
                Path.of(server.setting("DOCKER_SOCKET", DockerSocket.DEFAULT_SOCKET.toString())),
                Duration.ofSeconds(30),
                scheduler));
        switch (mode) {
            case "up" -> System.exit(deploy(compose, List.of(), System.out::println, true, docker::hasImage));
            case "serve" -> System.exit(serve(server, compose, docker, scheduler));
            case Compose.MIGRATE -> System.exit(migrate());
            case "run" ->
                System.exit(
                        args.length == 2 ? runHanded(server, compose, docker, scheduler, Long.parseLong(args[1])) : 2);
            case "request", "status" -> System.exit(HostRequests.run(args));
            default -> {
                System.err.println(
                        "usage: steward-agent [serve|migrate|run ID|up|request KIND [SERVICES] [MINUTES]|status ID]");
                System.exit(2);
            }
        }
    }

    /**
     * Pulls every image, then starts the services, so a failed pull stops the deployment first.
     *
     * @param bootstrap {@code true} only for {@code agent up}
     * @param isHere asks the daemon whether an image is on this host
     */
    static int deploy(
            final Compose compose,
            final List<String> requested,
            final java.util.function.Consumer<String> output,
            final boolean bootstrap,
            final Predicate<String> isHere)
            throws Exception {
        final List<String> services = servicesToDeploy(compose.services().keySet(), requested, bootstrap);

        for (final String service : services) {
            final Compose.PullOutcome outcome = compose.pull(service, output, isHere);
            if (outcome == Compose.PullOutcome.FAILED) {
                output.accept("Deployment failed: no registry or local image for " + service
                        + ". Check the registry connection and image tag, then retry.");
                return 1;
            }
        }
        return bootstrap ? compose.bootstrap(services, output) : compose.up(services, output);
    }

    static int recreate(
            final Compose compose,
            final String service,
            final java.util.function.Consumer<String> output,
            final Predicate<String> isHere)
            throws Exception {
        if (!compose.hasLocalImage(service, isHere)) {
            output.accept("Service not recreated: no local image for " + service + ". Deploy " + service
                    + " to download its image.");
            return 1;
        }
        return compose.recreate(service, output);
    }

    /** Creates a standby from the local image and pulls the image only when this host has none. */
    static int standby(
            final Compose compose,
            final String service,
            final java.util.function.Consumer<String> output,
            final Predicate<String> isHere)
            throws Exception {
        if (!compose.hasLocalImage(service, isHere)
                && compose.pull(service, output, isHere) == Compose.PullOutcome.FAILED) {
            output.accept("Standby not started: no registry or local image for " + service
                    + ". Check the registry connection and image tag, then retry.");
            return 1;
        }
        return compose.recreate(service, output);
    }

    /**
     * Names each service one deployment touches, never an empty list.
     *
     * An empty list would deploy steward-agent, and a request that names it is refused.
     */
    static List<String> servicesToDeploy(
            final java.util.Collection<String> all, final List<String> requested, final boolean bootstrap) {
        final List<String> services = requested.isEmpty() ? new ArrayList<>(all) : new ArrayList<>(requested);
        if (!bootstrap) {
            requested.forEach(Compose::refuseSelf);
            services.remove(Compose.SELF);
        }
        return List.copyOf(services);
    }

    /**
     * Creates the roles, applies the pending migrations and exits.
     *
     * @return 0 only on a current schema
     */
    private static int migrate() {
        final DatabaseSpec databaseConfig;
        try {
            databaseConfig = AgentSettings.database().get();
        } catch (final SettingsException broken) {
            log.error("settings unreadable, database not touched: cause={}", broken.getMessage());
            return 1;
        }
        final Database opened = DatabaseWaiting.openDatabase(
                databaseConfig, Compose.MIGRATE, MIGRATION_QUERY_BOUND, Waiting.on(NetworkTime.clock()));
        if (opened == null) {
            return 1;
        }
        try (Database database = opened) {
            Schema.migrate(database, Schema.passwords(System.getenv()));
            return 0;
        } catch (final RuntimeException failure) {
            log.error("database schema not applied", failure);
            return 1;
        }
    }

    /**
     * Carries out the run the long-running steward-agent handed to this one-shot, then exits.
     *
     * @return 0 once the run is settled, 1 without such a run or without a database
     */
    private static int runHanded(
            final InternalServer server,
            final Compose compose,
            final Docker docker,
            final Scheduler scheduler,
            final long id) {
        final Path backups = Path.of(
                server.setting("BACKUPS", AgentApi.Paths.DEFAULTS.backups().toString()));
        // The container is removed on exit, so the file is the only record of a failed run.
        try (RunLog ignored = RunLog.keep(backups, id)) {
            return carryOutHanded(server, compose, docker, scheduler, id);
        }
    }

    private static int carryOutHanded(
            final InternalServer server,
            final Compose compose,
            final Docker docker,
            final Scheduler scheduler,
            final long id) {
        final Clock clock = NetworkTime.clock();
        final DatabaseSpec databaseConfig;
        final AgentEnvironmentSpec environment;
        try {
            databaseConfig = AgentSettings.database().get();
            environment = AgentSettings.environment();
            AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT);
        } catch (final SettingsException | IllegalArgumentException broken) {
            log.error("settings unreadable, database not touched: cause={}", broken.getMessage());
            return 1;
        }
        final Database opened = DatabaseWaiting.openDatabase(databaseConfig, compose.oneShotName(), Waiting.on(clock));
        if (opened == null) {
            return 1;
        }
        try (Database database = opened) {
            final DatabaseSettings settings = AgentSettings.readOnly(database.dataSource(), log);
            final Setting<RunSpec> runs;
            final Setting<eu.nordtal.season.settings.network.BackupSpec> backup;
            try {
                runs = AgentSettings.runs(settings);
                backup = settings.load(NetworkSettings.BACKUP);
            } catch (final SettingsException broken) {
                log.error("settings unreadable, run skipped: cause={}", broken.getMessage());
                return 1;
            }
            final BooleanSupplier schemaCurrent = Schema.current(database);
            final UpdateDirectory updates = Schema.updates(database, schemaCurrent);
            // Constructed lazily from this image's pack files so pending migrations run before pack tables are read.
            final AtomicReference<@Nullable PackBuilds> oneShotPack = new AtomicReference<>();
            final Runner.PackBuild deferredPack = deferredOneShotPack(server, database, scheduler, clock, oneShotPack);
            final PreconditionStore preconditions = preconditionStore(pathsOf(server, environment), clock);
            try {
                final Runner runner = runner(
                                server,
                                compose,
                                docker,
                                clock,
                                database,
                                runs,
                                backup,
                                environment,
                                updates,
                                PluginRemoval.NONE)
                        .asOneShot()
                        .buildingPack(deferredPack, schemaCurrent)
                        .withPreconditions(preconditions);
                final UpdateServer handed = new UpdateServer(updates, runner, docker::isRunning, clock);
                return handed.carryOutHanded(id, compose.oneShotName()) ? 0 : 1;
            } finally {
                final PackBuilds owned = oneShotPack.get();
                if (owned != null) {
                    owned.close();
                }
            }
        }
    }

    private static Runner.PackBuild deferredOneShotPack(
            final InternalServer server,
            final Database database,
            final Scheduler scheduler,
            final Clock clock,
            final AtomicReference<@Nullable PackBuilds> oneShotPack) {
        return lazyPack(() -> {
            final PackBuilds existing = oneShotPack.get();
            if (existing != null) {
                return existing::beforeRun;
            }
            final Optional<PackBuilds> pack =
                    packBuilds(server, database, scheduler, clock, PackBuildStore.OwnerKind.ONE_SHOT);
            pack.ifPresent(oneShotPack::set);
            return packBefore(pack);
        });
    }

    private static LocalStack localStack(
            final InternalServer server,
            final Compose compose,
            final Docker docker,
            final ComposeTopology topology,
            final AgentApi.Paths paths,
            final Clock clock) {
        final LocalJars localJars = new LocalJars(paths.volumesRoot());
        final Containers.Jars jarReader = new Containers.Jars() {
            @Override
            public List<String> localOf(final String service) {
                return localJars.of(service);
            }

            @Override
            public java.util.Map<String, String> digestsOf(final String service) {
                return localJars.digestsOf(service);
            }
        };
        return new LocalStack(
                docker,
                new Containers(docker, compose.projectName(), compose::hashes, jarReader, clock),
                topology,
                compose,
                Boolean.parseBoolean(server.setting("SHARED_DOCKER", "false")));
    }

    private static Runner runner(
            final InternalServer server,
            final Compose compose,
            final Docker docker,
            final Clock clock,
            final Database database,
            final Setting<RunSpec> runs,
            final Setting<eu.nordtal.season.settings.network.BackupSpec> backup,
            final AgentEnvironmentSpec environment,
            final UpdateDirectory updates,
            final PluginRemoval removal) {
        final AgentApi.Paths paths = pathsOf(server, environment);
        final ComposeTopology topology =
                new ComposeTopology(compose::definitions, paths.backupSources().toString(), clock);
        final LocalStack stack = localStack(server, compose, docker, topology, paths, clock);
        return new Runner(
                runs.get(),
                backup::get,
                environment,
                database,
                stack,
                snapshotsOf(server, docker, compose, paths, clock, backup, database),
                updates,
                Waiting.on(clock),
                PluginDirectory.using(database.dataSource()),
                removal);
    }

    /**
     * Serves the API, installs what is missing and carries out runs.
     *
     * @return 1 without the database or its settings
     */
    private static int serve(
            final InternalServer server, final Compose compose, final Docker docker, final Scheduler scheduler)
            throws IOException {
        compose.assertEnvFileFresh();
        final Clock clock = NetworkTime.clock();
        final DatabaseSpec databaseConfig;
        final AgentEnvironmentSpec environment;
        try {
            databaseConfig = AgentSettings.database().get();
            environment = AgentSettings.environment();
            AgentSettings.seasonRepository(AgentSettings.ENVIRONMENT);
        } catch (final SettingsException | IllegalArgumentException broken) {
            log.error("settings unreadable, database not touched: cause={}", broken.getMessage());
            return 1;
        }
        final Database opened = DatabaseWaiting.openDatabase(databaseConfig, Compose.SELF, Waiting.on(clock));
        if (opened == null) {
            return 1;
        }
        try (Database database = opened) {
            clearOldRequests(database);
            final DatabaseSettings settings = AgentSettings.stored(database.dataSource(), log);
            final Setting<RunSpec> runs;
            final Setting<eu.nordtal.season.settings.network.BackupSpec> backup;
            try {
                runs = AgentSettings.runs(settings);
                backup = settings.load(NetworkSettings.BACKUP);
            } catch (final SettingsException broken) {
                log.error("settings unreadable, runs skipped: cause={}", broken.getMessage());
                return 1;
            }
            return serveWithDatabase(new ServeContext(
                    server,
                    compose,
                    docker,
                    scheduler,
                    clock,
                    database,
                    databaseConfig,
                    settings,
                    runs,
                    backup,
                    environment));
        }
    }

    /**
     * Deletes the settled requests older than {@link #REQUEST_RETENTION} from every inbox except the run inbox.
     *
     * It runs at startup and daily as the owner, because no other role may delete from the inboxes.
     */
    private static void clearOldRequests(final Database database) {
        for (final InboxTable<?> table : Inboxes.ALL) {
            if (table == StewardRequest.TABLE) {
                continue;
            }
            try {
                final int gone = Inbox.over(database.dataSource(), table).purge(REQUEST_RETENTION);
                if (gone > 0) {
                    log.info(
                            "settled requests removed: count={} table={} retention={}", gone, table, REQUEST_RETENTION);
                }
            } catch (final RuntimeException failure) {
                log.warn("old requests not removed: table={}", table, failure);
            }
        }
    }

    /** Schedules daily pruning of settled ephemeral inbox requests. */
    static Scheduler.Task scheduleRequestPurge(final Scheduler scheduler, final Runnable purge) {
        return scheduler.every(REQUEST_PURGE_INTERVAL, REQUEST_PURGE_INTERVAL, purge);
    }

    /**
     * A replaced database: the pool's connections go, since they cached plans of dropped tables, then the schema.
     *
     * @throws IllegalStateException if the migrate service could not bring the dump up to this release
     */
    private static void afterDatabaseRestore(final Database database, final Compose compose) {
        if (database.dataSource().getHikariPoolMXBean() != null) {
            database.dataSource().getHikariPoolMXBean().softEvictConnections();
        }
        final int status;
        try {
            status = compose.migrate(log::info);
        } catch (final IOException failure) {
            throw new IllegalStateException("the migrate service did not run: " + failure.getMessage(), failure);
        }
        if (status != 0) {
            throw new IllegalStateException("the migrate service exited with " + status + "; its log says why");
        }
    }

    private static AgentApi.Paths pathsOf(final InternalServer server, final AgentEnvironmentSpec environment) {
        return new AgentApi.Paths(
                Path.of(environment.volumesRoot()),
                Path.of(server.setting(
                        "CONFIGS", AgentApi.Paths.DEFAULTS.configs().toString())),
                Path.of(server.setting(
                        "BACKUP_SOURCES",
                        AgentApi.Paths.DEFAULTS.backupSources().toString())),
                Path.of(server.setting(
                        "BACKUPS", AgentApi.Paths.DEFAULTS.backups().toString())));
    }

    private record ServeContext(
            InternalServer server,
            Compose compose,
            Docker docker,
            Scheduler scheduler,
            Clock clock,
            Database database,
            DatabaseSpec databaseConfig,
            DatabaseSettings settings,
            Setting<RunSpec> runs,
            Setting<eu.nordtal.season.settings.network.BackupSpec> backup,
            AgentEnvironmentSpec environment) {}

    private static PreconditionStore preconditionStore(final AgentApi.Paths paths, final Clock clock) {
        return PreconditionStore.inDirectory(
                paths.backups().resolve(RunLog.FOLDER).resolve("preconditions"), clock::instant);
    }

    private static int serveWithDatabase(final ServeContext ctx) {
        final AgentApi.Paths paths = pathsOf(ctx.server(), ctx.environment());
        final PluginDirectory plugins = PluginDirectory.using(ctx.database().dataSource());
        final AgentApi api = new AgentApi(
                ctx.docker(),
                ctx.compose().projectName(),
                ctx.compose()::definitions,
                ctx.compose()::hashes,
                paths,
                ctx.clock(),
                ctx.scheduler());
        final UpdateDirectory updates = Schema.updates(ctx.database());
        final PreconditionStore preconditions = preconditionStore(paths, ctx.clock());
        final AtomicReference<Supplier<List<String>>> resting = new AtomicReference<>(List::of);
        final RunRoutes runRoutes = runRoutesOf(ctx, plugins, api, paths, updates, resting, preconditions);
        if (!ctx.docker().isReachable()) {
            log.warn("docker socket not answering");
        }
        api.start();
        // The agent refuses to start without its secret.
        final Javalin app = ctx.server().start(AgentWire.PORT, config -> {
            api.register(config);
            runRoutes.register(config);
        });
        final Scheduler.Task dailyPurge = scheduleRequestPurge(ctx.scheduler(), () -> clearOldRequests(ctx.database()));
        try (api) {
            runServedAgent(ctx, paths, api, updates, preconditions, resting, runRoutes);
        } finally {
            dailyPurge.cancel();
            app.stop();
        }
        return 0;
    }

    private static void runServedAgent(
            final ServeContext ctx,
            final AgentApi.Paths paths,
            final AgentApi api,
            final UpdateDirectory updates,
            final PreconditionStore preconditions,
            final AtomicReference<Supplier<List<String>>> resting,
            final RunRoutes runRoutes) {
        final SettingStore settingStore = SettingStore.using(ctx.database().dataSource());
        // Before the bootstrap, so a fresh stack's proxy starts with a pack to offer.
        final Optional<PackBuilds> pack =
                packBuilds(ctx.server(), ctx.database(), ctx.scheduler(), ctx.clock(), PackBuildStore.OwnerKind.RESIDENT);
        pack.ifPresent(PackBuilds::start);
        final TerrainStore terrain = startTerrainAndMaps(
                ctx.server(),
                paths,
                ctx.compose().projectName(),
                ctx.database(),
                settingStore,
                ctx.scheduler(),
                ctx.clock());
        maybeBootstrap(ctx.runs().get(), ctx.environment(), ctx.database(), api, ctx.clock(), ctx.compose());
        if (!Readiness.onDefaultPath(ctx.clock(), log::warn).keepBeating(ctx.scheduler())) {
            log.error("readiness marker not written");
        }
        final Runner runner = runner(
                        ctx.server(),
                        ctx.compose(),
                        ctx.docker(),
                        ctx.clock(),
                        ctx.database(),
                        ctx.runs(),
                        ctx.backup(),
                        ctx.environment(),
                        updates,
                        runRoutes.removal())
                .buildingPack(packBefore(pack))
                .afterBackup(terrain::triggerAfterBackup)
                .withPreconditions(preconditions);
        resting.set(runner::resting);
        // Before the first run, so no run starts from two game servers.
        runner.restInactive();
        serveLoop(ctx, updates, runner, preconditions, pack);
    }

    private static RunRoutes runRoutesOf(
            final ServeContext ctx,
            final PluginDirectory plugins,
            final AgentApi api,
            final AgentApi.Paths paths,
            final UpdateDirectory updates,
            final AtomicReference<Supplier<List<String>>> resting,
            final PreconditionStore preconditions) {
        return new RunRoutes(
                ctx.runs()::get,
                ctx.environment(),
                plugins,
                ctx.clock(),
                api.topology()::read,
                localStack(ctx.server(), ctx.compose(), ctx.docker(), api.topology(), paths, ctx.clock()),
                () -> updates.holds().stream().map(ServiceHold::service).toList(),
                () -> {
                    final Supplier<List<String>> current = resting.get();
                    return current == null ? List.of() : current.get();
                },
                preconditions);
    }

    private static void serveLoop(
            final ServeContext ctx,
            final UpdateDirectory updates,
            final Runner runner,
            final PreconditionStore preconditions,
            final Optional<PackBuilds> pack) {
        try (SignalHub signals = SignalHub.open(
                        ctx.databaseConfig().jdbcUrl(),
                        ctx.databaseConfig().username(),
                        ctx.databaseConfig().password(),
                        ctx.databaseConfig().queryTimeoutSeconds(),
                        "steward-agent-signals",
                        log);
                UpdateServer loop =
                        new UpdateServer(updates, runner, ctx.docker()::isRunning, ctx.clock(), preconditions);
                GameAssets icons = gameAssets(ctx.database(), ctx.runs(), ctx.clock())) {
            loop.listen(signals);
            icons.listen(signals);
            ctx.settings().listen(signals, () -> reload(ctx.runs(), ctx.backup()));
            pack.ifPresent(builds -> builds.listen(signals));
            signals.start();
            pack.ifPresent(PackBuilds::catchUp);
            icons.start();
            Runtime.getRuntime().addShutdownHook(new Thread(loop::close, "steward-agent-shutdown"));
            loop.serve();
        }
    }

    /** Constructs a one-shot's pack builder only when the build runs, catching failures so stopped servers restart. */
    static Runner.PackBuild lazyPack(final Supplier<Runner.PackBuild> build) {
        return runId -> {
            try {
                build.get().build(runId);
            } catch (final RuntimeException failure) {
                log.warn("deferred pack build failed, active pack kept: cause={}", failure.getMessage());
            }
        };
    }

    /** The pack build an update runs before its countdown, none without pack builds. */
    private static Runner.PackBuild packBefore(final Optional<PackBuilds> pack) {
        return pack.<Runner.PackBuild>map(builds -> builds::beforeRun).orElse(Runner.PackBuild.NONE);
    }

    /**
     * Returns the pack builds, or empty when the image's pack folder or the shelf cannot be used.
     *
     * The agent then runs on with the pack the proxy has.
     */
    private static Optional<PackBuilds> packBuilds(
            final InternalServer server,
            final Database database,
            final Scheduler scheduler,
            final Clock clock,
            final PackBuildStore.OwnerKind ownerKind) {
        final Path image = Path.of(server.setting("PACK_IMAGE", "/app/pack"));
        final Path shelf = Path.of(server.setting("PACK_DIR", "/pack"));
        if (!Files.isDirectory(image)) {
            log.warn("pack inputs missing, build skipped: path={}", image);
            return Optional.empty();
        }
        try {
            return Optional.of(PackBuilds.fromImage(
                    database.dataSource(),
                    image,
                    shelf,
                    server.setting("PACK_BASE_URL", "https://pack.nordtal.eu"),
                    scheduler,
                    clock,
                    ownerKind));
        } catch (final IOException failure) {
            log.warn("pack storage unavailable, build skipped: path={} cause={}", shelf, failure.getMessage());
            return Optional.empty();
        }
    }

    private static void maybeBootstrap(
            final RunSpec runSpec,
            final AgentEnvironmentSpec environment,
            final Database database,
            final AgentApi api,
            final Clock clock,
            final Compose compose) {
        if (!runSpec.bootstrap()) {
            return;
        }
        Bootstrap.installMissing(
                runSpec, environment, database, api.topology()::read, clock, services -> handOver(compose, services));
    }

    private static TerrainStore startTerrainAndMaps(
            final InternalServer server,
            final AgentApi.Paths paths,
            final String project,
            final Database database,
            final SettingStore settingStore,
            final Scheduler scheduler,
            final Clock clock) {
        final TerrainStore terrain = terrainStore(server, paths, project, scheduler, clock);
        final Optional<MapPacks> maps = mapPacks(server, terrain, database, settingStore, scheduler, clock);
        maps.ifPresent(builds -> {
            terrain.onPublished(builds::build);
            builds.start();
        });
        terrain.start();
        return terrain;
    }

    private static TerrainStore terrainStore(
            final InternalServer server,
            final AgentApi.Paths paths,
            final String project,
            final Scheduler scheduler,
            final Clock clock) {
        final Path mapsDir = Path.of(server.setting("MAP_TILES", "/map-tiles"));
        final String cliJar = server.setting("BLUEMAP_CLI_JAR", "/app/bluemap-cli.jar");
        final String renderConf = server.setting("BLUEMAP_RENDER_CONF", "/app/bluemap/render.conf");
        final String configuredWorld = System.getenv("NORDTAL_SMP_WORLDS_WORLD_NORDTAL");
        final String overworld =
                configuredWorld == null || configuredWorld.isBlank() ? "nordtal" : configuredWorld.strip();
        return new TerrainStore(
                mapsDir,
                paths.backups(),
                project,
                () -> overworld,
                BlueMapRenderer.cli(Path.of(cliJar), Path.of(renderConf)),
                scheduler,
                clock);
    }

    /** Returns the nightly map builds, or empty when the shelf cannot be used. */
    private static Optional<MapPacks> mapPacks(
            final InternalServer server,
            final TerrainStore terrain,
            final Database database,
            final SettingStore settings,
            final Scheduler scheduler,
            final Clock clock) {
        final Path shelf = Path.of(server.setting("PACK_DIR", "/pack"));
        try {
            final ZoneId zone = NetworkSettings.zone(
                    DatabaseSettings.current(settings, AgentSettings.SERVICE, NetworkSettings.LANGUAGE_AND_TIME));
            return Optional.of(MapPacks.fromTerrain(
                    terrain,
                    PublishedPackStore.using(database.dataSource()),
                    PackOfferStore.using(database.dataSource()),
                    shelf,
                    server.setting("PACK_BASE_URL", "https://pack.nordtal.eu"),
                    scheduler,
                    zone,
                    clock));
        } catch (final IOException | SettingsException failure) {
            log.warn("map builds unavailable, map pack kept: path={} cause={}", shelf, failure.getMessage());
            return Optional.empty();
        }
    }

    private static GameAssets gameAssets(final Database database, final Setting<RunSpec> runs, final Clock clock) {
        return GameAssets.fromMojang(
                GameDataStore.using(database.dataSource()),
                Path.of(System.getProperty("java.io.tmpdir"), "game-assets"),
                Duration.ofSeconds(runs.get().httpTimeoutSeconds()),
                Duration.ofSeconds(runs.get().downloadTimeoutSeconds()),
                () -> runs.get().mojangAssets(),
                clock);
    }

    private static LocalSnapshots snapshotsOf(
            final InternalServer server,
            final Docker docker,
            final Compose compose,
            final AgentApi.Paths paths,
            final Clock clock,
            final Setting<eu.nordtal.season.settings.network.BackupSpec> backup,
            final Database database) {
        return new LocalSnapshots(
                docker,
                compose.projectName(),
                paths.backupSources(),
                paths.backups(),
                clock,
                backup::get,
                () -> afterDatabaseRestore(database, compose),
                offsiteDestination(server));
    }

    /** Steward names the Google Drive account of every copy, and the agent token proves the caller. */
    private static OffsiteCopy.Destination offsiteDestination(final InternalServer server) {
        return new StewardDestination(
                server.variable("STEWARD_URL"),
                server.setting("STEWARD_URL", "http://steward:8080"),
                server.setting("TOKEN", ""));
    }

    private static void reload(
            final Setting<RunSpec> runs, final Setting<eu.nordtal.season.settings.network.BackupSpec> backup) {
        try {
            runs.reload();
        } catch (final SettingsException broken) {
            log.warn("run settings rejected, current values kept: cause={}", broken.getMessage());
        }
        try {
            backup.reload();
        } catch (final SettingsException broken) {
            log.warn("backup settings rejected, current values kept: cause={}", broken.getMessage());
        }
    }

    private static void handOver(final Compose compose, final List<String> services) {
        try {
            compose.handOver(services, line -> log.info("volume ownership command output: line=\"{}\"", line));
        } catch (final IOException failure) {
            log.warn("volume ownership change failed: services={} cause={}", services, failure.getMessage());
        }
    }
}
