package eu.nordtal.season.steward;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.time.ProcessScheduler;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.access.Person;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.online.OnlineDirectory;
import eu.nordtal.season.database.online.OnlineRoster;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.steward.alert.Thresholds;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.SecondFactor;
import eu.nordtal.season.steward.auth.Sessions;
import eu.nordtal.season.steward.auth.TestAuthenticator;
import eu.nordtal.season.steward.config.ConnectionSpec;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.stack.StackApi;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.FakeHost;
import eu.nordtal.season.stewardagent.plan.Change;
import eu.nordtal.season.stewardagent.plan.PluginFiles;
import eu.nordtal.season.stewardagent.plan.UpdatePlan;
import eu.nordtal.season.stewardagent.run.PlanView;
import eu.nordtal.season.stewardagent.source.RemoteFile;
import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.LoggerFactory;

/**
 * Runs the real interface on this machine against a scratch database and stand-ins, signed in as an invented admin.
 *
 * Nothing reaches the live database, Discord, bunq or the Docker daemon.
 */
public final class StewardPreview {

    static final String ADMIN = "100000000000000001";

    /** The preview talks to its stand-in agent directly and reaches no bank, so these are never called. */
    private static final ConnectionSpec STAND_IN_ENDPOINTS = new ConnectionSpec() {
        @Override
        public String agentUrl() {
            return "http://127.0.0.1:9";
        }

        @Override
        public String bunqUrl() {
            return "http://127.0.0.1:9";
        }
    };

    private static final String ADMIN_NAME = "Preview";

    private static final String DUMP_OWNER = "nordtal";

    private static final String PREVIEW_TOTP_KEY = previewTotpKey();

    private StewardPreview() {}

    private static String previewTotpKey() {
        final byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        return java.util.HexFormat.of().formatHex(key);
    }

    /**
     * Runs {@code [--port N] [--dump FILE] [--state FILE] [--jars DIR]} until it is stopped.
     *
     * @param args the port to serve on, a dump to restore instead of the empty schema, where the cookie goes, and a
     *     directory of {@code <service>/<jar>} whose bundles the Translations page lists
     */
    public static void main(final String[] args) throws Exception {
        final Options options = Options.of(args);
        try (Running preview = start(options)) {
            System.out.println("Steward preview on " + preview.base() + ", signed in as " + ADMIN_NAME + " (" + ADMIN
                    + "). Cookie " + Sessions.COOKIE + "=" + preview.session() + ", Playwright state in "
                    + options.state().toAbsolutePath() + ". Stop it to throw everything away.");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> forget(options.state()), "preview-shutdown"));
            new CountDownLatch(1).await();
        }
    }

    /**
     * The preview while it serves; closing it stops everything it started and deletes its scratch directory.
     *
     * @param volumes the stand-in agent's volumes, one directory per service
     */
    record Running(String base, String session, Path volumes, Deque<AutoCloseable> started) implements AutoCloseable {

        @Override
        public void close() throws Exception {
            closeAll(started);
        }
    }

    /** Closes the newest first, then throws the first failure with the others suppressed. */
    private static void closeAll(final Deque<AutoCloseable> started) throws Exception {
        Exception failed = null;
        while (!started.isEmpty()) {
            try {
                started.pop().close();
            } catch (final Exception e) {
                if (failed == null) {
                    failed = e;
                } else {
                    failed.addSuppressed(e);
                }
            }
        }
        if (failed != null) {
            throw failed;
        }
    }

    /** Starts the preview, signed in, and writes the Playwright state; the caller closes what it returns. */
    static Running start(final Options options) throws Exception {
        // Deleted until this run is signed in, so a waiting reader never gets the cookie of the last run.
        Files.deleteIfExists(options.state());
        final Path scratch = Files.createTempDirectory("steward-preview");
        final Deque<AutoCloseable> started = new ArrayDeque<>();
        started.push(() -> deleteTree(scratch));
        try {
            final TestDatabase postgres =
                    options.dump() == null ? TestDatabase.fresh() : TestDatabase.restored(options.dump(), DUMP_OWNER);
            if (options.dump() == null) {
                publishServerGroups(postgres);
                seedAnnouncements(postgres);
            }
            final Database database = push(started, Database.open(asSteward(postgres), "steward-preview"));
            final ProcessScheduler scheduler = push(
                    started,
                    new ProcessScheduler(
                            "steward-preview", failure -> System.err.println("A task failed: " + failure)));
            final AgentStandIn agent = startAgent(started, scratch, options);
            final StandInDiscord discord = push(started, new StandInDiscord());
            furnish(agent);
            furnishWhatIsNeverListed(agent.volumes.resolve("smp/plugins"));
            copyJars(options.jars(), agent.configs);
            final Steward.Configs configs = java.util.Objects.requireNonNull(
                    Steward.configsOf(asSteward(postgres), STAND_IN_ENDPOINTS, database),
                    "the stored settings were refused");
            final Data data = new Data(database, Clock.systemUTC());
            final AgentClient client = new AgentClient(agent.client());
            final WebSpec config = config(options.port(), discord);
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnv =
                    StewardPreviewEnv.web(options.port(), PREVIEW_TOTP_KEY);
            final String discordBase = discord.start(0);
            final Web web = new Web(
                    config,
                    webEnv,
                    eu.nordtal.season.steward.settings.Settings.SystemEnvironment.of(
                            webEnv, StewardPreviewEnv.STEWARD, STAND_IN_ENDPOINTS),
                    () -> new Thresholds(85, 90, 36),
                    new DiscordAuth(config.discord(), webEnv.discord().clientSecret(), config.publicUrl(), discordBase),
                    stackOf(configs, client, database, data, scheduler),
                    client,
                    "preview-agent-token",
                    data,
                    configs.languages()::get,
                    Clock.systemUTC(),
                    scheduler);
            web.start(options.port());
            started.push(web::stop);
            final SignalHub signals = push(started, signalsOf(asSteward(postgres)));
            web.listen(signals);
            signals.start();
            keepAdminsOnline(postgres, scheduler);
            final String session = signInAdmin(data, discord, config.publicUrl(), scheduler);
            writeState(options.state(), session);
            return new Running(config.publicUrl(), session, agent.volumes, started);
        } catch (final Exception e) {
            throw closedAfter(started, e);
        }
    }

    /** Starts the stand-in agent over the live stack's host, containers, volumes and backups. */
    private static AgentStandIn startAgent(
            final Deque<AutoCloseable> started, final Path scratch, final Options options) throws IOException {
        final FakeHost host = push(started, new FakeHost(scratch.resolve("proc"), LiveStack.HOST));
        final AgentStandIn agent = push(
                started,
                new AgentStandIn(
                        scratch,
                        0,
                        cfg -> standInRoutes(cfg, scratch.resolve("volumes")),
                        servicesOf(options.jars(), scratch.resolve("sources")),
                        LiveStack.residents(),
                        host.metrics()));
        LiveStack.fillVolumes(agent.volumes);
        LiveStack.writeBackups(agent.backups, Clock.systemUTC().instant());
        return agent;
    }

    /** Closes what a failed start had started and returns its failure, with any failure to close added. */
    private static Exception closedAfter(final Deque<AutoCloseable> started, final Exception failure) {
        try {
            closeAll(started);
        } catch (final Exception alsoFailed) {
            failure.addSuppressed(alsoFailed);
        }
        return failure;
    }

    /**
     * Writes every admin with a linked Minecraft account as connected to smp.
     *
     * It writes as often as the proxy does, so the views of who is online fill from a dump. A fresh database has no
     * linked admin, and nobody is online there.
     */
    private static void keepAdminsOnline(final TestDatabase postgres, final ProcessScheduler scheduler) {
        final List<OnlineRoster.Presence> admins = new java.util.ArrayList<>();
        for (final Person person : AccessReader.using(postgres.dataSourceAs(DatabaseRole.STEWARD), Clock.systemUTC())
                .people(Integer.MAX_VALUE)) {
            final java.util.UUID uuid = person.minecraftUuid();
            final String name = person.mcName();
            if (person.admin() && uuid != null && name != null) {
                admins.add(new OnlineRoster.Presence(uuid, name, Topology.SMP));
            }
        }
        if (admins.isEmpty()) {
            return;
        }
        final javax.sql.DataSource proxy = postgres.dataSourceAs(DatabaseRole.PROXY);
        final OnlineDirectory counts = OnlineDirectory.using(proxy, Clock.systemUTC());
        final OnlineRoster roster = OnlineRoster.using(proxy, Clock.systemUTC());
        final java.util.Map<String, Integer> perSubject = java.util.Map.of(
                Topology.PROXY,
                admins.size(),
                Topology.SMP,
                admins.size(),
                Topology.LIMBO,
                0,
                "limbo-standby",
                0,
                Topology.HUNGER_GAMES,
                0);
        scheduler.every(Duration.ZERO, OnlineDirectory.WRITE_INTERVAL, () -> {
            roster.replace(admins);
            counts.write(perSubject);
        });
    }

    /** Admits the invented admin, signs in and returns the session, whose key counts as just held while this runs. */
    private static String signInAdmin(
            final Data data, final StandInDiscord discord, final String publicUrl, final ProcessScheduler scheduler)
            throws Exception {
        admit(data, discord);
        final String session = signIn(publicUrl);
        final Sessions sessions = new Sessions(data.dataSource(), Duration.ofDays(1));
        scheduler.every(
                Duration.ZERO,
                Duration.ofMinutes(1),
                () -> sessions.markVerified(session, SecondFactor.StepUpLength.DEFAULT.length()));
        return session;
    }

    private static <T extends AutoCloseable> T push(final Deque<AutoCloseable> started, final T resource) {
        started.push(resource);
        return resource;
    }

    private static void deleteTree(final Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (final Path path :
                    paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    /**
     * Publishes every setting group of the season as its process does at its start.
     *
     * Every settings page then shows its groups, the NPCs tab the dialogue settings, and the backup schedule dialog its
     * retention fields.
     */
    private static void publishServerGroups(final TestDatabase postgres) throws Exception {
        SettingRoots.publish(SettingStore.using(postgres.dataSource()));
    }

    /** Seeds sample drafts, a scheduled announcement, a sent announcement and a template for preview screenshots. */
    private static void seedAnnouncements(final TestDatabase postgres) {
        final eu.nordtal.season.database.announce.AnnouncementBook steward =
                eu.nordtal.season.database.announce.AnnouncementBook.using(postgres.dataSourceAs(DatabaseRole.STEWARD));
        final eu.nordtal.season.database.announce.AnnouncementBook bot =
                eu.nordtal.season.database.announce.AnnouncementBook.using(
                        postgres.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final eu.nordtal.season.messages.document.Document maintenance =
                eu.nordtal.season.messages.document.Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Scheduled maintenance","de":"Geplante Wartung"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"SMP restarts tonight at 22:00 CET for a short update.","de":"SMP startet heute um 22:00 Uhr MEZ für ein kurzes Update neu."}}]}]}]}""");
        final eu.nordtal.season.messages.document.Document weekend =
                eu.nordtal.season.messages.document.Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Weekend build event","de":"Wochenend-Bauevent"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"Join us on Saturday at 18:00 CET at spawn.","de":"Komm am Samstag um 18:00 Uhr MEZ zum Spawn."}}]}]}]}""");
        final eu.nordtal.season.messages.document.Document seasonOpen =
                eu.nordtal.season.messages.document.Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Season 2 is live","de":"Season 2 ist gestartet"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"Connect at play.nordtal.eu to start exploring.","de":"Verbinde dich unter play.nordtal.eu und leg los."}}]}]}]}""");
        steward.createTemplate("Maintenance notice", maintenance);
        final long scheduledId =
                steward.create(maintenance, java.util.Map.of("en", "100000000000000010", "de", "100000000000000011"));
        steward.schedule(
                scheduledId,
                Clock.systemUTC().instant().plus(Duration.ofHours(6)),
                eu.nordtal.season.common.id.Actor.person(eu.nordtal.season.common.id.DiscordId.of(ADMIN)));
        steward.create(weekend, java.util.Map.of("en", "100000000000000010", "de", "100000000000000011"));
        final long sentId =
                steward.create(seasonOpen, java.util.Map.of("en", "100000000000000010", "de", "100000000000000011"));
        steward.send(
                sentId,
                eu.nordtal.season.common.id.Actor.person(eu.nordtal.season.common.id.DiscordId.of(ADMIN)),
                eu.nordtal.season.database.inbox.Schedule.within(Duration.ofMinutes(5)));
        bot.posted(
                sentId,
                List.of(
                        new eu.nordtal.season.database.inbox.BotRequest.PostAnnouncement.Posted(
                                "en", true, "120000000000000001", null),
                        new eu.nordtal.season.database.inbox.BotRequest.PostAnnouncement.Posted(
                                "de", true, "120000000000000002", null)));
    }

    /** Gives the stand-in agent the jars and plugin files that the preview shows. */
    private static void furnish(final AgentStandIn agent) throws IOException {
        // smp's and discord-bot's descriptors sit where the agent reads them, with bilingual texts and a document.
        StewardPreviewJars.write(agent);
        final Path plugins = agent.volumes.resolve("smp/plugins");
        write(plugins.resolve("CoreProtect/config.yml"), """
                # CoreProtect Config

                # If enabled, CoreProtect stores its data in MySQL instead of SQLite.
                use-mysql: false
                # The prefix of every table CoreProtect creates.
                table-prefix: co_
                # How many days the data is kept. 0 keeps it forever.
                rollback-days: 30
                worlds-ignored: [world_the_end]
                """);
        write(plugins.resolve("LuckPerms/config.yml"), """
                # The name of this server, used in contexts.
                server: smp
                storage-method: h2
                data:
                  # The address of the database server.
                  address: localhost
                  pool-settings:
                    maximum-pool-size: 10
                    minimum-idle: 10
                """);
        write(
                plugins.resolve("LuckPerms/contexts.json"),
                "{\n  \"static-contexts\": {},\n  \"default-contexts\": {}\n}\n");
        write(plugins.resolve("LuckPerms/yaml-storage/groups/default.yml"), """
                name: default
                permissions:
                - luckperms.user.info:
                    value: true
                """);
        write(plugins.resolve("LuckPerms/yaml-storage/groups/admin.yml"), "name: admin\nweight: 100\n");
        write(plugins.resolve("Chunky/config.yml"), """
                version: 2
                continue-on-restart: false
                silent: false
                update-interval: 1
                """);
        write(plugins.resolve("bStats/config.yml"), """
                # bStats collects some basic information for plugin authors.
                enabled: true
                serverUuid: 6a9b1c3e-0000-4000-8000-000000000000
                logFailedRequests: false
                """);
        write(plugins.resolve("bStats/notes.txt"), "Opened as text: no form for a .txt file.\n");
    }

    /**
     * Writes what the settings tab never lists: Nordtal's own folders and each kind of file a plugin folder must hide.
     *
     * {@code SettingsPageEndToEndTest} holds the page to listing none of them.
     */
    private static void furnishWhatIsNeverListed(final Path plugins) throws IOException {
        write(plugins.resolve("smp/config.yml"), "spawn: world\n");
        write(plugins.resolve("smp/name-tags.yml"), "admin: red\n");
        write(plugins.resolve("smp/colours.yml"), "brand: blue\n");
        write(plugins.resolve("smp/translations/en.properties"), "greeting=Hello\n");
        write(plugins.resolve("DisplayTags/config.yml"), "tags: []\n");
        final Path coreProtect = plugins.resolve("CoreProtect");
        write(coreProtect.resolve("config.schema.json"), "{}\n");
        write(coreProtect.resolve("config.yml.bak"), "use-mysql: true\n");
        write(coreProtect.resolve("tmp/cache.yml"), "cached: true\n");
        write(coreProtect.resolve("logs/latest.txt"), "started\n");
        write(coreProtect.resolve("language.yml"), "rollback: Rollback\n");
        write(coreProtect.resolve("database.yml"), "binary\0data\n");
        write(coreProtect.resolve("big.yml"), "#".repeat(1024 * 1024) + "\n");
        write(coreProtect.resolve("addon.jar"), "not a config\n");
        Files.createSymbolicLink(coreProtect.resolve("link.yml"), coreProtect.resolve("config.yml"));
    }

    private static void write(final Path file, final String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * The third-party plugins on smp whose files the settings tab lists.
     *
     * CoreProtect is preinstalled; Chunky is added, with one file and no icon; LuckPerms is added and holds a tree.
     * bStats is a folder no jar claims.
     */
    private static final List<AgentWire.Plugin> PLUGINS = List.of(
            plugin(
                    "CoreProtect",
                    AgentWire.PluginGroup.PREINSTALLED,
                    "https://cdn.modrinth.com/data/Lu3KuzdV/b2c4b7b0033ab09cc166f2848003ef3a02c70a83.png"),
            plugin(
                    "LuckPerms",
                    AgentWire.PluginGroup.ADDED,
                    "https://cdn.modrinth.com/data/Vebnzrzj/90943902cc650e95b167265b8f2d7c893f82c8f4_96.webp"),
            plugin("Chunky", AgentWire.PluginGroup.ADDED, null),
            nordtal("smp", "0.80.0"));

    private static AgentWire.Plugin nordtal(final String name, final String version) {
        return new AgentWire.Plugin(
                name,
                AgentWire.PluginGroup.NORDTAL,
                null,
                true,
                false,
                name,
                name + "-" + version + ".jar",
                version,
                version,
                name,
                name,
                null,
                null,
                null,
                null,
                null,
                List.of());
    }

    /** smp's plugin list, and for any other server the one plugin of its own. */
    private static AgentWire.Plugins pluginsOf(final String service) {
        final List<AgentWire.Plugin> own = switch (service) {
            case Topology.SMP -> PLUGINS;
            case Topology.HUNGER_GAMES -> List.of(nordtal(service, "0.74.1"));
            default -> List.of(nordtal(service, "0.80.0"));
        };
        return new AgentWire.Plugins(service, service.equals(Topology.PROXY) ? "velocity" : "paper", "26.3", true, own);
    }

    private static AgentWire.Plugin plugin(
            final String name,
            final AgentWire.PluginGroup group,
            final @org.jspecify.annotations.Nullable String icon) {
        return new AgentWire.Plugin(
                name, group, null, true, true, null, null, "1.0.0", null, name, null, null, null, null, icon, null,
                List.of());
    }

    /** What the stand-in agent answers for the plan: every jar, the server builds and the pack on the live release. */
    private static final UpdatePlan PLAN = new UpdatePlan(
            Clock.systemUTC().instant(),
            "v0.80.0",
            false,
            List.of(
                    current(Topology.SMP, Topology.SMP, "0.80.0", "smp-0.80.0.jar"),
                    current(Topology.SMP, Topology.PAPER, "26.3-41", "paper-26.3-41.jar"),
                    current(Topology.SMP, Topology.PACKETEVENTS, "2.10.1", "packetevents-spigot-2.10.1.jar"),
                    current(Topology.LIMBO, Topology.LIMBO, "0.80.0", "limbo-0.80.0.jar"),
                    current(Topology.LIMBO, Topology.PAPER, "26.3-41", "paper-26.3-41.jar"),
                    current(Topology.HUNGER_GAMES, Topology.HUNGER_GAMES, "0.74.1", "hunger-games-0.74.1.jar"),
                    current(Topology.HUNGER_GAMES, Topology.PAPER, "26.3-41", "paper-26.3-41.jar"),
                    current(Topology.PROXY, Topology.PROXY, "0.80.0", "proxy-0.80.0.jar"),
                    current(Topology.PROXY, Topology.VELOCITY, "4.0.0-51", "velocity-4.0.0-51.jar"),
                    current(null, Topology.DISCORD_BOT, "0.80.0", "discord-bot-0.80.0.jar"),
                    current(null, Topology.RESOURCE_PACK, "v0.80.0", "nordtal-pack.zip")),
            List.of(),
            List.of());

    private static Change current(
            final @org.jspecify.annotations.Nullable String service,
            final String artifact,
            final String version,
            final String fileName) {
        return new Change(
                service, artifact, Change.Status.UP_TO_DATE, fileName, remote(artifact, version, fileName), null);
    }

    private static RemoteFile remote(final String artifact, final String version, final String fileName) {
        return new RemoteFile(artifact, version, fileName, URI.create("https://example.invalid/" + fileName), null);
    }

    /** Serves {@link #PLAN} and the plugin files of {@code volumes}, which {@link #furnish} fills. */
    private static void standInRoutes(final io.javalin.config.JavalinConfig cfg, final Path volumes) {
        cfg.routes.get(AgentWire.PLAN, ctx -> ctx.json(PlanView.of(PLAN)));
        cfg.routes.get(AgentWire.PLUGINS, ctx -> {
            final String service = ctx.pathParam("name");
            final AgentWire.Plugins base = pluginsOf(service);
            final java.util.Map<String, List<String>> byFolder =
                    PluginFiles.pathsByFolder(volumes.resolve(service).resolve("plugins"));
            final List<AgentWire.Plugin> enriched = base.plugins().stream()
                    .map(p -> p.group() == AgentWire.PluginGroup.NORDTAL || p.dataFolder() == null
                            ? p
                            : p.withConfigFiles(byFolder.getOrDefault(p.dataFolder(), List.of())))
                    .toList();
            ctx.json(
                    new AgentWire.Plugins(base.service(), base.loader(), base.gameVersion(), base.mounted(), enriched));
        });
        final PluginFiles files = new PluginFiles(
                () -> List.of(
                        new Topology.Service(Topology.SMP, Topology.Kind.PAPER, List.of()),
                        new Topology.Service(Topology.LIMBO, Topology.Kind.PAPER, List.of()),
                        new Topology.Service(Topology.HUNGER_GAMES, Topology.Kind.PAPER, List.of()),
                        new Topology.Service(Topology.PROXY, Topology.Kind.VELOCITY, List.of())),
                StewardPreview::pluginsOf,
                volumes);
        cfg.routes.get(AgentWire.PLUGIN_FILES, files::list);
        cfg.routes.get(AgentWire.PLUGIN_FILE, files::read);
        cfg.routes.post(AgentWire.PLUGIN_FILE, files::save);
    }

    /** {@link LiveStack#services}, and each service of {@code jars} that compose.yml lacks. */
    private static JsonObject servicesOf(final @org.jspecify.annotations.Nullable Path jars, final Path sources)
            throws IOException {
        final JsonObject services = LiveStack.services(sources);
        final JsonObject named = JsonParser.parseString(AgentStandIn.SERVICES).getAsJsonObject();
        if (jars == null) {
            return services;
        }
        try (Stream<Path> listed = Files.list(jars)) {
            for (final Path directory : listed.filter(Files::isDirectory).toList()) {
                final String service = directory.getFileName().toString();
                if (!named.has(service) && !services.has(service)) {
                    final JsonObject image = new JsonObject();
                    image.addProperty("image", "ghcr.io/nordtal/" + service + ":latest");
                    services.add(service, image);
                }
            }
        }
        return services;
    }

    /**
     * Copies each {@code <service>/<jar>} of {@code jars} to where the stand-in agent reads that service's jars.
     * The running Steward's jar goes there too unless {@code jars} holds one; live, the agent reads it from the image.
     */
    private static void copyJars(final @org.jspecify.annotations.Nullable Path jars, final Path configs)
            throws IOException {
        if (jars != null) {
            try (Stream<Path> listed = Files.walk(jars, 2)) {
                for (final Path jar :
                        listed.filter(path -> path.toString().endsWith(".jar")).toList()) {
                    final Path into = configs.resolve(jars.relativize(jar));
                    Files.createDirectories(into.getParent());
                    Files.copy(jar, into);
                }
            }
        }
        final String own = System.getProperty("steward.preview.jar");
        final Path steward = configs.resolve("steward");
        if (own != null && !Files.isDirectory(steward)) {
            Files.createDirectories(steward);
            // The agent reads bundles only from a jar named <service>-<version>.jar, as --jars holds them.
            final Path jar = Path.of(own);
            Files.copy(jar, steward.resolve(jar.getFileName().toString().replace("-thin.jar", ".jar")));
        }
    }

    private static SignalHub signalsOf(final DatabaseSpec steward) {
        return SignalHub.open(
                steward.jdbcUrl(),
                steward.username(),
                steward.password(),
                steward.queryTimeoutSeconds(),
                "steward-preview-signals",
                LoggerFactory.getLogger(StewardPreview.class));
    }

    private static void forget(final Path state) {
        try {
            Files.deleteIfExists(state);
        } catch (final IOException ignored) {
            // A cookie of a database that no longer exists opens nothing.
        }
    }

    private static StackApi stackOf(
            final Steward.Configs configs,
            final AgentClient client,
            final Database database,
            final Data data,
            final ProcessScheduler scheduler) {
        return Steward.buildStack(configs.handle(), client, database, data, configs.zone()::get, scheduler);
    }

    /** Makes the invented admin a member of the stand-in and an admin, the root of an empty tree or else below it. */
    private static void admit(final Data data, final StandInDiscord discord) throws Exception {
        discord.memberId.set(ADMIN);
        discord.memberNick.set(ADMIN_NAME);
        discord.rootId.set(ADMIN);
        final List<AdminTree.Admin> admins = AdminTree.using(data.dataSource()).admins();
        if (!admins.isEmpty()) {
            StandInDiscord.admitBelow(
                    data.dataSource(), ADMIN, admins.getFirst().discordId().value());
        }
    }

    /** Signs in and registers a software key like a browser, and returns the value of the session cookie. */
    private static String signIn(final String base) throws Exception {
        final CookieManager cookies = new CookieManager();
        final HttpClient browser =
                HttpClient.newBuilder().cookieHandler(cookies).build();
        final HttpResponse<String> login = send(browser, get(base + "/auth/login"));
        final Matcher state = Pattern.compile("[?&]state=([^&]+)")
                .matcher(login.headers().firstValue("Location").orElse(""));
        if (!state.find()) {
            throw new IllegalStateException("the sign-in did not send the browser to Discord: " + login.body());
        }
        expect(
                302,
                send(browser, get(base + "/auth/callback?code=" + StandInDiscord.CODE + "&state=" + state.group(1))));
        final TestAuthenticator key = new TestAuthenticator();
        final String options = expect(200, send(browser, post(browser, base, "/auth/webauthn/register/start", "")))
                .body();
        final JsonObject finish = new JsonObject();
        finish.addProperty("label", "Preview key");
        finish.addProperty("credential", key.register(options, base));
        expect(200, send(browser, post(browser, base, "/auth/webauthn/register/finish", finish.toString())));
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals(Sessions.COOKIE))
                .map(HttpCookie::getValue)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("the sign-in set no session cookie"));
    }

    private static HttpRequest get(final String url) {
        return HttpRequest.newBuilder(URI.create(url)).GET().build();
    }

    private static HttpRequest post(final HttpClient browser, final String base, final String path, final String body)
            throws Exception {
        final String csrf = JsonParser.parseString(
                        send(browser, get(base + "/api/me")).body())
                .getAsJsonObject()
                .get("csrf")
                .getAsString();
        return HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("X-Steward-CSRF", csrf)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private static HttpResponse<String> send(final HttpClient browser, final HttpRequest request) throws Exception {
        return browser.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> expect(final int status, final HttpResponse<String> response) {
        if (response.statusCode() != status) {
            throw new IllegalStateException(
                    response.request().uri() + " answered " + response.statusCode() + ": " + response.body());
        }
        return response;
    }

    private static void writeState(final Path state, final String session) throws IOException {
        final JsonObject cookie = new JsonObject();
        cookie.addProperty("name", Sessions.COOKIE);
        cookie.addProperty("value", session);
        cookie.addProperty("domain", "localhost");
        cookie.addProperty("path", "/");
        cookie.addProperty("expires", -1);
        cookie.addProperty("httpOnly", true);
        cookie.addProperty("secure", false);
        cookie.addProperty("sameSite", "Lax");
        final JsonArray cookies = new JsonArray();
        cookies.add(cookie);
        final JsonObject root = new JsonObject();
        root.add("cookies", cookies);
        root.add("origins", new JsonArray());
        Files.createDirectories(state.toAbsolutePath().getParent());
        Files.writeString(state, root.toString());
    }

    private static DatabaseSpec asSteward(final TestDatabase postgres) {
        return new DatabaseSpec() {
            @Override
            public String jdbcUrl() {
                return postgres.jdbcUrl();
            }

            @Override
            public String username() {
                return DatabaseRole.STEWARD.roleName();
            }

            @Override
            public String password() {
                return DatabaseRole.STEWARD.key();
            }
        };
    }

    private static WebSpec config(final int port, final StandInDiscord discord) {
        return new WebSpec() {
            @Override
            public String publicUrl() {
                return "http://localhost:" + port;
            }

            @Override
            public DiscordSpec discord() {
                return discord.spec();
            }

            @Override
            public WebAuthnSpec webauthn() {
                return new WebAuthnSpec() {
                    @Override
                    public String relyingPartyId() {
                        return "localhost";
                    }
                };
            }

            @Override
            public AvatarSpec avatars() {
                return new AvatarSpec() {};
            }

            @Override
            public WebPushSpec webPush() {
                return new WebPushSpec() {};
            }

            @Override
            public GoogleDriveSpec googleDrive() {
                return PREVIEW_DRIVE;
            }
        };
    }

    private static final WebSpec.GoogleDriveSpec PREVIEW_DRIVE = new WebSpec.GoogleDriveSpec() {
        @Override
        public String clientId() {
            return "preview.apps.googleusercontent.com";
        }
    };

    private static final String USAGE = "usage: [--port N] [--dump FILE] [--state FILE] [--jars DIR]";

    record Options(
            int port,
            @org.jspecify.annotations.Nullable Path dump,
            Path state,
            @org.jspecify.annotations.Nullable Path jars) {

        static Options of(final String[] args) {
            int port = 18180;
            Path dump = null;
            Path state = Path.of("build/preview/state.json");
            Path jars = null;
            for (int i = 0; i + 1 < args.length; i += 2) {
                switch (args[i]) {
                    case "--port" -> port = Integer.parseInt(args[i + 1]);
                    case "--dump" -> dump = Path.of(args[i + 1]);
                    case "--state" -> state = Path.of(args[i + 1]);
                    case "--jars" -> jars = Path.of(args[i + 1]);
                    default -> throw new IllegalArgumentException(USAGE);
                }
            }
            if (args.length % 2 != 0) {
                throw new IllegalArgumentException(USAGE);
            }
            return new Options(port, dump, state, jars);
        }
    }
}
