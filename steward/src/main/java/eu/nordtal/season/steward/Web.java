package eu.nordtal.season.steward;

import eu.nordtal.season.common.SecretBox;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.access.PackExemptions;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.command.CommandTreeStore;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.guild.GuildChannels;
import eu.nordtal.season.database.guild.GuildRoles;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.metric.Metric;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.npc.NpcMenuStore;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.backup.BackupDestinationWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.spec.MessageSchema;
import eu.nordtal.season.steward.access.AccessApi;
import eu.nordtal.season.steward.access.AccessRoutes;
import eu.nordtal.season.steward.access.PackExemptionApi;
import eu.nordtal.season.steward.access.RosterRoutes;
import eu.nordtal.season.steward.alert.AlertMonitor;
import eu.nordtal.season.steward.alert.AlertPreferences;
import eu.nordtal.season.steward.alert.AlertRouter;
import eu.nordtal.season.steward.alert.AlertRoutes;
import eu.nordtal.season.steward.alert.PushEndpoints;
import eu.nordtal.season.steward.alert.Thresholds;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.AdminApi;
import eu.nordtal.season.steward.auth.AuthFlow;
import eu.nordtal.season.steward.auth.AuthRoutes;
import eu.nordtal.season.steward.auth.AuthenticatorApp;
import eu.nordtal.season.steward.auth.Authenticators;
import eu.nordtal.season.steward.auth.Credentials;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.auth.Gatekeeper;
import eu.nordtal.season.steward.auth.Profile;
import eu.nordtal.season.steward.auth.SecondFactor;
import eu.nordtal.season.steward.auth.Sessions;
import eu.nordtal.season.steward.auth.WebAuthn;
import eu.nordtal.season.steward.backup.DestinationRoutes;
import eu.nordtal.season.steward.backup.Destinations;
import eu.nordtal.season.steward.backup.GoogleDrive;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.data.ExampleValues;
import eu.nordtal.season.steward.discord.DiscordApi;
import eu.nordtal.season.steward.game.Announcements;
import eu.nordtal.season.steward.game.CommandApi;
import eu.nordtal.season.steward.game.ConsoleCommands;
import eu.nordtal.season.steward.game.GameActions;
import eu.nordtal.season.steward.game.GameDataRoutes;
import eu.nordtal.season.steward.game.GameRoutes;
import eu.nordtal.season.steward.game.Inventories;
import eu.nordtal.season.steward.game.TrackNames;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.live.LaunchBell;
import eu.nordtal.season.steward.live.LiveFeed;
import eu.nordtal.season.steward.live.LiveVersions;
import eu.nordtal.season.steward.live.Topic;
import eu.nordtal.season.steward.map.WorldMapApi;
import eu.nordtal.season.steward.messages.DocumentsApi;
import eu.nordtal.season.steward.metric.Metrics;
import eu.nordtal.season.steward.npc.NpcApi;
import eu.nordtal.season.steward.npc.NpcSkins;
import eu.nordtal.season.steward.pack.PackApi;
import eu.nordtal.season.steward.pack.PackEligibility;
import eu.nordtal.season.steward.push.PushSubscriptions;
import eu.nordtal.season.steward.push.WebPushSender;
import eu.nordtal.season.steward.season.SeasonRoutes;
import eu.nordtal.season.steward.settings.Settings;
import eu.nordtal.season.steward.stack.AgentApi;
import eu.nordtal.season.steward.stack.Caller;
import eu.nordtal.season.steward.stack.StackApi;
import eu.nordtal.season.steward.texts.WebTexts;
import eu.nordtal.season.steward.update.Updates;
import io.javalin.Javalin;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.UnauthorizedResponse;
import io.javalin.http.staticfiles.Location;
import io.javalin.json.JavalinGson;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The web interface: every route the browser calls, behind one gate.
 *
 * This class creates no container. Only steward-agent does.
 */
public final class Web {

    private static final Logger log = LoggerFactory.getLogger(Web.class);

    /** The request attribute that holds the session once it is read. */
    private static final String PARKED = "steward.session";

    /** The command that prints a new VAPID keypair for the {@code web} group, named in a refusal. */
    public static final String GENERATE_VAPID_KEYS = "generate-vapid-keys";

    private final WebSpec config;
    private final Data data;
    private final StackApi stack;
    private final Sessions sessions;
    private final SecondFactor secondFactor;
    private final AuthenticatorApp authenticatorApp;
    private final PushEndpoints push;

    /** Measures the stack and raises what changed. */
    private final AlertMonitor alertMonitor;

    /** Sends every raised alert. */
    private final AlertRouter alertRouter;

    private final AlertRoutes alerts;

    /** The names of the guild's channels as discord-bot published them. */
    private final DiscordApi guild;

    private final CommandApi commands;

    private final GameActions games;
    private final Inventories inventories;
    private final Announcements announcements;

    private final NpcApi npcs;

    private final AccessApi access;

    private final RosterRoutes roster;

    private final Settings settings;
    /** Decides who may sign in. */
    private final AdminTree admins;

    private final AdminApi adminApi;

    private final PackExemptionApi packExemptionApi;
    private final AuthFlow authFlow;

    private final AgentApi deployments;

    private final DestinationRoutes backupDestinations;

    private final Updates updates;
    private final PackApi pack;

    private final SeasonRoutes season;

    private final Profile profile;

    private final Gatekeeper gatekeeper;

    private final Journaling journal;

    private final Metrics metrics;

    /** The game data of the servers, which the pickers draw from. */
    private final GameDataRoutes gameData;

    /** Shared terrain metadata and tiles published by steward-agent. */
    private final WorldMapApi worldMap;

    /** The servers' command trees, which the console suggests from. */
    private final ConsoleCommands consoleCommands;

    /** The one live stream that every page follows. */
    private final LiveFeed live;

    /** The page's own texts. An admin's override changes them at once. */
    private final WebTexts texts = WebTexts.load();

    /** The database bundle in the network's languages. It words a refused write and a server's refusal. */
    private final Supplier<Languages> languages;

    private volatile Languages databaseLanguages;
    private volatile Messages database;

    private final MessageOverrideStore overrides;

    /** How often {@link AlertMonitor#poll} reads the stack. */
    private static final Duration ALERT_POLL = Duration.ofSeconds(30);

    private final Scheduler scheduler;

    /**
     * The lane that runs the alert routing, the failed runs and the alert poll one at a time, since they share state.
     */
    private final Executor alertLane;

    /** The session sweep and the alert poll, which {@link #stop()} cancels. */
    private final List<Scheduler.Task> timed = new ArrayList<>();

    private Javalin app;

    /** Returns the live names of milestones and objectives without startup caching. */
    private static Supplier<TrackNames> trackNames(final StackApi stack) {
        return () -> TrackNames.readOrIds(() -> TrackNames.withLiterals(
                stack.plainLineExact("smp", "milestone-name", eu.nordtal.season.common.language.Locales.DEFAULT),
                stack.plainLineExact("smp", "objective-name", eu.nordtal.season.common.language.Locales.DEFAULT),
                stack.plainLineExact("smp", "milestone-name", java.util.Locale.GERMAN),
                stack.plainLineExact("smp", "objective-name", java.util.Locale.GERMAN),
                stack.settingsApi()
                        .readGroup("smp", "milestones")
                        .map(eu.nordtal.season.steward.settings.SettingsDocument.Document::values)
                        .orElse(null)));
    }

    private static Authenticators authenticatorsOf(final String totpKey, final Data data, final Clock clock) {
        return new Authenticators(data.dataSource(), SecretBox.of(totpKey).orElse(null), clock);
    }

    /**
     * @param agentToken the token steward-agent and steward share. Without one the page draws no recreate button
     * @param languages the network's languages, which the database bundle is loaded in
     */
    public Web(
            final WebSpec config,
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnvironment,
            final Settings.SystemEnvironment systemEnvironment,
            final Supplier<Thresholds> thresholds,
            final DiscordAuth discord,
            final StackApi stack,
            final AgentClient agent,
            final String agentToken,
            final Data data,
            final Supplier<Languages> languages,
            final Clock clock,
            final Scheduler scheduler) {
        this(
                config,
                webEnvironment,
                systemEnvironment,
                thresholds,
                discord,
                stack,
                agent,
                agentToken,
                data,
                languages,
                WorldMapApi.defaultDir(),
                clock,
                scheduler);
    }

    public Web(
            final WebSpec config,
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnvironment,
            final Settings.SystemEnvironment systemEnvironment,
            final Supplier<Thresholds> thresholds,
            final DiscordAuth discord,
            final StackApi stack,
            final AgentClient agent,
            final String agentToken,
            final Data data,
            final Supplier<Languages> languages,
            final java.nio.file.Path mapTilesDir,
            final Clock clock,
            final Scheduler scheduler) {
        this.config = config;
        this.scheduler = scheduler;
        this.alertLane = scheduler.serial();
        this.languages = languages;
        this.databaseLanguages = languages.get();
        this.database = databaseMessages(this.databaseLanguages);
        this.stack = stack;
        this.data = data;
        this.live = new LiveFeed(Waiting.on(clock), scheduler);
        this.sessions = new Sessions(data.dataSource(), Duration.ofDays(config.sessionDays()));
        final ActorRef.Resolver actors = new ActorRef.Resolver(this.sessions, data.access());
        final Credentials localCredentials = new Credentials(data.dataSource());
        final WebAuthn localWebauthn = webAuthnOf(config, localCredentials);
        final Authenticators localApps = authenticatorsOf(webEnvironment.totpKey(), data, clock);
        this.secondFactor = new SecondFactor(
                this::requireSession, localCredentials, this.sessions, localWebauthn, localApps, clock);
        this.authenticatorApp = new AuthenticatorApp(this::requireSession, secondFactor, localApps, this.sessions);
        this.gatekeeper = new Gatekeeper(this::session, this.secondFactor);
        this.journal = new Journaling(data.audit(), ctx -> account(ctx).map(DiscordAuth.Account::actor));
        this.metrics = new Metrics(data, clock);
        this.guild = new DiscordApi(
                config.discord(), GuildChannels.using(data.dataSource()), GuildRoles.using(data.dataSource()));
        final Function<Context, DiscordAuth.Account> signedIn =
                ctx -> account(ctx).orElseThrow();
        this.commands = new CommandApi(data, signedIn, this::database);
        stack.bindTrackDataSource(data.dataSource());
        this.games = new GameActions(data.dataSource(), commands, trackNames(stack), stack.settingsApi());
        this.inventories = new Inventories(data, games, signedIn, Waiting.on(clock));
        this.admins = AdminTree.using(data.dataSource());
        this.announcements = announcementsOf(config, data, stack, clock);
        this.gameData = new GameDataRoutes(GameDataStore.using(data.dataSource()));
        this.worldMap = worldMapOf(mapTilesDir, data, gameData, clock);
        this.npcs = npcsOf(data, actors, stack, commands, signedIn, texts.messages(), gameData);
        this.access = new AccessApi(data, signedIn);
        this.roster = new RosterRoutes(data, admins, texts.messages(), signedIn, actors);
        this.consoleCommands = new ConsoleCommands(CommandTreeStore.using(data.dataSource()));
        this.settings = new Settings(config, systemEnvironment);
        this.adminApi = new AdminApi(admins, this.sessions, signedIn);
        this.packExemptionApi = new PackExemptionApi(PackExemptions.using(data.dataSource()), signedIn);
        this.authFlow = new AuthFlow(
                config, webEnvironment.discord().clientSecret(), discord, data, this.sessions, admins, clock);
        final PackEligibility packEligibility = packEligibilityOf(data, stack);
        this.updates = updatesOf(data, signedIn, secondFactor, actors, clock, packEligibility, agent, stack);
        this.pack = new PackApi(data.packBuilds(), data.packOffers(), packEligibility, clock);
        this.season = seasonRoutesOf(data, stack, agent, secondFactor, clock);
        this.deployments = new AgentApi(agent, !agentToken.isBlank());
        this.backupDestinations = backupDestinationsOf(config, webEnvironment, agentToken, data, clock);
        final PushSubscriptions localPushSubscriptions = new PushSubscriptions(data.dataSource());
        this.profile = profileOf(localCredentials, localApps, data, localWebauthn);
        final AlertWiring wiring =
                wireAlerts(config, webEnvironment, thresholds, stack, data, localPushSubscriptions, clock);
        this.alertMonitor = wiring.monitor();
        this.alertRouter = wiring.router();
        this.alerts = new AlertRoutes(
                this::requireSession, wiring.monitor(), wiring.preferences(), actors, worldMap::failedRenderReason);
        this.push = pushEndpointsOf(config, webEnvironment, localPushSubscriptions, wiring);
        watchLive(this.live, data, clock);
        this.overrides = MessageOverrideStore.using(data.dataSource());
    }

    private static PackEligibility packEligibilityOf(final Data data, final StackApi stack) {
        return new PackEligibility(
                data.publishedPacks(), data.packBuilds(), data.packOffers(), data.updates(), stack::smpRuntime);
    }

    private static Updates updatesOf(
            final Data data,
            final Function<Context, DiscordAuth.Account> signedIn,
            final SecondFactor secondFactor,
            final ActorRef.Resolver actors,
            final Clock clock,
            final PackEligibility packEligibility,
            final AgentClient agent,
            final StackApi stack) {
        return Updates.forWeb(
                data,
                signedIn,
                secondFactor::requireStepUp,
                actors,
                clock,
                packEligibility,
                agent,
                stack::recordFreshPreview);
    }

    private static WorldMapApi worldMapOf(
            final java.nio.file.Path mapTilesDir, final Data data, final GameDataRoutes gameData, final Clock clock) {
        final eu.nordtal.season.database.setting.SettingStore settingStore =
                eu.nordtal.season.database.setting.SettingStore.using(data.dataSource());
        return new WorldMapApi(
                mapTilesDir,
                () -> WorldMapApi.readConfiguredWorlds(settingStore),
                () -> gameData.read().worlds().getOrDefault("smp", List.of()),
                clock);
    }

    private SeasonRoutes seasonRoutesOf(
            final Data data,
            final StackApi stack,
            final AgentClient agent,
            final SecondFactor secondFactor,
            final Clock clock) {
        return new SeasonRoutes(
                data,
                ctx -> account(ctx).orElseThrow(),
                stack::online,
                agent::proxyStatuses,
                secondFactor::requireStepUp,
                clock);
    }

    private static WebAuthn webAuthnOf(final WebSpec config, final Credentials credentials) {
        return new WebAuthn(config.webauthn().relyingPartyId(), config.publicUrl(), credentials);
    }

    private PushEndpoints pushEndpointsOf(
            final WebSpec config,
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnvironment,
            final PushSubscriptions subscriptions,
            final AlertWiring wiring) {
        return new PushEndpoints(
                this::requireSession,
                subscriptions,
                wiring.router(),
                WebPushSender.keysOf(config.webPush(), webEnvironment.webPush().privateKey()));
    }

    private Profile profileOf(
            final Credentials credentials, final Authenticators apps, final Data data, final WebAuthn webauthn) {
        return new Profile(
                this::requireSession,
                this::session,
                credentials,
                apps,
                data,
                authFlow::whatIsMissing,
                webauthn,
                new ExampleValues(data.dataSource()));
    }

    /** The routes that connect Google accounts for remote backup copies. Without a backup key they offer nothing. */
    private DestinationRoutes backupDestinationsOf(
            final WebSpec config,
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnvironment,
            final String agentToken,
            final Data data,
            final Clock clock) {
        final @Nullable SecretBox box = SecretBox.of(webEnvironment.backupKey()).orElse(null);
        return new DestinationRoutes(
                box == null ? null : new Destinations(data.dataSource(), box),
                new GoogleDrive(
                        config.googleDrive().clientId(),
                        webEnvironment.googleDrive().clientSecret(),
                        GoogleDrive.Endpoints.GOOGLE),
                config.publicUrl(),
                Map.of(
                        BackupDestinationWire.STACK,
                        agentToken,
                        BackupDestinationWire.PLANE,
                        webEnvironment.planeBackupToken()),
                data.audit(),
                ctx -> account(ctx).orElseThrow(),
                clock,
                () -> live.ring(Topic.BACKUP_DESTINATIONS, Topic.JOURNAL));
    }

    /** The NPC editor's routes, which preview a draft through the SMP's inbox. */
    private static NpcApi npcsOf(
            final Data data,
            final ActorRef.Resolver actors,
            final StackApi stack,
            final CommandApi commands,
            final Function<Context, DiscordAuth.Account> accounts,
            final Messages texts,
            final GameDataRoutes gameData) {
        return new NpcApi(
                NpcStore.using(data.dataSource()),
                NpcMenuStore.using(data.dataSource()),
                NpcSkins.mojang(),
                accounts,
                (ctx, npc, language) -> GameActions.answer(ctx, commands.previewNpc(ctx, npc, language)),
                texts,
                stack::plainText,
                discordId -> actors.name(eu.nordtal.season.common.id.DiscordId.of(discordId))
                        .orElse(null),
                gameData::smpItems);
    }

    /** The announcement routes, which check a draft against the bot's announcement document. */
    private Announcements announcementsOf(
            final WebSpec config, final Data data, final StackApi stack, final Clock clock) {
        return new Announcements(
                AnnouncementBook.using(data.dataSource()),
                ctx -> account(ctx).orElseThrow(),
                admins::isAdmin,
                document -> stack.documents()
                        .check(Announcements.TEMPLATE_NAMESPACE, Announcements.TEMPLATE_NAME, document),
                () -> stack.documents().findDocument(Announcements.TEMPLATE_NAMESPACE, Announcements.TEMPLATE_NAME),
                () -> stack.documents().globals(),
                () -> stack.documents().networkLanguages(),
                stack::announcementChannels,
                () -> config.discord().guildId(),
                clock,
                () -> live.ring(Topic.ANNOUNCEMENTS),
                stack.documents()::freezeAnnouncement,
                stack.documents()::announcementSource);
    }

    /** Maps each topic of the live stream to the lightweight version or read that backs it. */
    private void watchLive(final LiveFeed live, final Data data, final Clock clock) {
        final LiveVersions versions = new LiveVersions(data.dataSource());
        stack.watch(live);
        live.watch(Topic.RUNS, versions::runs);
        live.watch(
                Topic.REQUESTS,
                () -> List.of(
                        data.smp().version(),
                        data.hungerGames().version(),
                        data.bot().version()));
        live.watch(Topic.JOURNAL, () -> data.journal().page(List.of(), null, 1));
        final LaunchBell accessBoundary = new LaunchBell(scheduler, clock, () -> live.ring(Topic.PEOPLE));
        live.watch(Topic.PEOPLE, () -> {
            final var next = versions.nextAccessBoundary();
            accessBoundary.arm(next);
            return Arrays.asList(versions.people(), next);
        });
        final LaunchBell launch = new LaunchBell(scheduler, clock, () -> live.ring(Topic.SEASON, Topic.GATE));
        live.watch(Topic.SEASON, () -> {
            final SeasonRoutes.Router router = season.read();
            launch.arm(router.launch());
            return router;
        });
        live.watch(Topic.GATE, season::readGate);
        live.watch(Topic.GAMES, () -> List.of(games.readTrack(), games.readRound()));
        live.watch(
                Topic.METRICS,
                () -> data.metrics()
                        .range(
                                "host",
                                Metric.LOAD1.key(),
                                clock.instant().minus(Duration.ofMinutes(5)),
                                clock.instant()));
        live.watch(Topic.ALERTS, alerts::read);
        live.watch(Topic.GAME_DATA, gameData::changes);
        live.watch(Topic.COMMANDS, consoleCommands::published);
        live.watch(Topic.PACK, pack::read);
        live.watch(Topic.NPCS, versions::npcs);
        live.watch(Topic.CONTENT, versions::content);
        live.watch(Topic.ANNOUNCEMENTS, versions::announcements);
        live.watch(Topic.BACKUP_DESTINATIONS, backupDestinations::version);
    }

    private record AlertWiring(AlertMonitor monitor, AlertRouter router, AlertPreferences preferences) {}

    /** Measures the stack, raises alerts as rows and routes them to push and the admin channel. */
    private AlertWiring wireAlerts(
            final WebSpec config,
            final eu.nordtal.season.steward.config.WebEnvironmentSpec webEnvironment,
            final Supplier<Thresholds> thresholds,
            final StackApi stack,
            final Data data,
            final PushSubscriptions localPushSubscriptions,
            final Clock clock) {
        final com.interaso.webpush.@Nullable VapidKeys localVapidKeys =
                WebPushSender.keysOf(config.webPush(), webEnvironment.webPush().privateKey());
        final AlertBook book = AlertBook.using(data.dataSource());
        final AdminTree tree = admins;
        final AlertPreferences preferences = new AlertPreferences(data.dataSource());
        final AlertRouter router = new AlertRouter(
                book,
                preferences,
                () -> tree.admins().stream().map(AdminTree.Admin::discordId).toList(),
                data.bot(),
                localPushSubscriptions,
                localVapidKeys == null
                        ? null
                        : new WebPushSender(config.webPush().subject(), localVapidKeys),
                texts.messages());
        final AlertMonitor monitor = new AlertMonitor(stack::stackReading, thresholds, book, data.updates(), clock);
        return new AlertWiring(monitor, router, preferences);
    }

    /**
     * Routes alerts and raises failed runs in the alert lane whenever the hub rings, before the hub's start.
     *
     * Each pass reads everything again, so a missed or doubled signal changes nothing.
     */
    public void listen(final SignalHub hub) {
        overrides.follow(texts.messages(), hub);
        overrides.follow(database(), hub);
        hub.on(Channel.ALERT, "alert routing", () -> alertLane.execute(alertRouter::route));
        hub.on(Channel.UPDATE, "failed runs", () -> alertLane.execute(alertMonitor::runs));
        hub.on(Channel.UPDATE, "agent topology cache", stack::invalidateTopology);
        Topic.byChannel()
                .forEach((channel, topics) ->
                        hub.on(channel, "live topics for " + channel.sqlName(), () -> live.ring(topics)));
    }

    public Javalin start(final int port) {
        return start(null, port);
    }

    /** Starts the web interface on {@code host} (or every interface when {@code null}) and {@code port}. */
    public Javalin start(final @Nullable String host, final int port) {
        final EditorialWrites editorial = new EditorialWrites(data.dataSource());
        final Javalin created = Javalin.create(cfg -> {
            // Javalin's default refuses a body above a megabyte, and a document's image may be larger.
            cfg.http.maxRequestSize = DocumentsApi.IMAGE_BYTES;
            configureFrontend(cfg);
            registerOpenRoutes(cfg);
            AuthRoutes.register(cfg, authFlow, secondFactor, authenticatorApp, profile, adminApi);
            registerLiveRoute(cfg);
            alerts.register(cfg, push);
            // Registers before the update routes: /api/updates/available must precede /api/updates/{id}.
            stack.register(cfg, caller(), editorial);
            deployments.register(cfg);
            backupDestinations.register(cfg);
            metrics.register(cfg);
            updates.register(cfg);
            pack.register(cfg);
            GameRoutes.register(cfg, commands, games, inventories, announcements, gameData, consoleCommands, editorial);
            worldMap.register(cfg);
            npcs.register(cfg, editorial);
            registerPreviewRoutes(cfg);
            guild.register(cfg);
            settings.register(cfg);
            AccessRoutes.register(cfg, roster, access, packExemptionApi);
            season.register(cfg);
            registerFallbackRoutes(cfg);
            ErrorHandlers.install(cfg, texts.messages(), this::database);
        });
        app = host == null ? created.start(port) : created.start(host, port);

        timed.add(scheduler.every(Duration.ZERO, AuthFlow.SWEEP, authFlow::sweepSessions));
        timed.add(scheduler.every(Duration.ZERO, ALERT_POLL, () -> alertLane.execute(alertMonitor::poll)));
        timed.add(scheduler.every(Duration.ofSeconds(15), Duration.ofSeconds(15), announcements::dispatchScheduled));
        live.start();
        authFlow.whatIsMissing()
                .ifPresent(missing -> log.warn("sign-in unavailable, setting empty: key=\"{}\"", missing));
        log.info("steward listening: port={} url={}", port, config.publicUrl());
        return app;
    }

    private void configureFrontend(final JavalinConfig cfg) {
        cfg.jsonMapper(new JavalinGson(WireJson.gson(), true));
        cfg.startup.showJavalinBanner = false;

        // Gradle packs the built frontend into the jar under /web.
        cfg.staticFiles.add(staticFiles -> {
            staticFiles.hostedPath = "/";
            staticFiles.directory = "/web";
            staticFiles.location = Location.CLASSPATH;
            // `guard` reads no Gate off static files, so this sets the roles.
            staticFiles.roles = Set.of(Gate.ANYONE);
        });
        // Unmatched paths serve index.html, which the client-side router handles.
        cfg.spaRoot.addFile("/", "/web/index.html", Location.CLASSPATH);

        // This hook sees both static files and the single-page fallback.
        cfg.routes.after(Gatekeeper::cacheHeaders);
    }

    /** Returns the database bundle in the network's current languages, reloading it when they change. */
    private Messages database() {
        final Languages current = languages.get();
        if (!current.equals(databaseLanguages)) {
            synchronized (this) {
                if (!current.equals(databaseLanguages)) {
                    final Messages reloaded = databaseMessages(current);
                    reloaded.override(overrides.overrides(reloaded.bundles()));
                    database = reloaded;
                    databaseLanguages = current;
                }
            }
        }
        return database;
    }

    /** Loads the database's message bundle in every language the network offers. */
    private static Messages databaseMessages(final Languages languages) {
        return Messages.load(
                Web.class.getClassLoader(),
                "messages/" + MessageSchema.bundle(DatabaseMessages.class),
                languages.locales());
    }

    /** Registers the routes open before sign-in and the filters that guard and journal every matched route. */
    private void registerOpenRoutes(final JavalinConfig cfg) {
        cfg.routes.get("/api/health", this::health, Gate.ANYONE);
        // `guard` reads `ctx.routeRoles()` per HTTP method, so HEAD needs its own registration.
        cfg.routes.head("/api/health", this::health, Gate.ANYONE);
        // Open before sign-in, because the sign-in page reads its words from it.
        cfg.routes.get("/api/texts", texts::serve, Gate.ANYONE);

        // Checks the Gate of every matched endpoint before it runs; see Gate.
        cfg.routes.beforeMatched(gatekeeper::guard);
        // Writes the journal line of a route marked Journaled after every matched endpoint; see Journaling.
        cfg.routes.afterMatched(journal::write);
    }

    /** Registers the live stream: a topic and its new version whenever the answer of a route changes. */
    private void registerLiveRoute(final JavalinConfig cfg) {
        cfg.routes.sse(
                "/api/live",
                client -> {
                    final Caller caller = caller();
                    live.serve(client, () -> caller.stillSignedIn(client.ctx()));
                },
                Gate.KEY_HELD);
    }

    /** Sends a drafted text or document to the admin alone: stack drafts it, a game server or the bot shows it. */
    private void registerPreviewRoutes(final JavalinConfig cfg) {
        cfg.routes.post(
                "/api/message-preview",
                ctx -> GameActions.answer(ctx, commands.preview(ctx, stack.messagePreview(ctx))),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.post(
                "/api/document-preview",
                ctx -> GameActions.answer(ctx, commands.preview(ctx, stack.documentPreview(ctx))),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_TO_ONESELF);
    }

    private void registerFallbackRoutes(final JavalinConfig cfg) {
        // These routes register last. Without them an unmatched call returns 500 or HTML instead of JSON 404.
        for (final String path : List.of("/api/<path>", "/auth/<path>")) {
            cfg.routes.get(path, Web::notFoundJson, Gate.ANYONE);
            cfg.routes.head(path, Web::notFoundJson, Gate.ANYONE);
            cfg.routes.post(path, Web::notFoundJson, Gate.ANYONE, Unjournaled.FALLBACK);
            cfg.routes.put(path, Web::notFoundJson, Gate.ANYONE, Unjournaled.FALLBACK);
            cfg.routes.patch(path, Web::notFoundJson, Gate.ANYONE, Unjournaled.FALLBACK);
            cfg.routes.delete(path, Web::notFoundJson, Gate.ANYONE, Unjournaled.FALLBACK);
        }
    }

    private static void notFoundJson(final Context ctx) {
        ctx.status(404).json(Map.of("error", "no such endpoint: " + ctx.path()));
    }

    /** Answers 200 when the database and steward-agent answer and 503 otherwise. Anyone may call it. */
    private void health(final Context ctx) {
        final Health health = new Health(data.answers(), stack.agentReachable());
        ctx.status(health.database() && health.agent() ? 200 : 503).json(health);
    }

    /** The body of {@code GET /api/health}, which anyone may call. It holds these two booleans only. */
    public record Health(boolean database, boolean agent) {}

    /** Returns who is asking: the actor a row records, and whether the session still holds. */
    private Caller caller() {
        return new Caller() {
            @Override
            public Actor actor(final Context ctx) {
                return account(ctx)
                        .orElseThrow(() -> new UnauthorizedResponse("sign in first"))
                        .actor();
            }

            @Override
            public void requireFreshKey(final Context ctx) {
                secondFactor.requireStepUp(ctx);
            }

            @Override
            public boolean stillSignedIn(final Context ctx) {
                return readSession(ctx).isPresent();
            }
        };
    }

    /** Returns the session of the request, or throws the 401 that the filter would give. */
    private Sessions.Session requireSession(final Context ctx) {
        return session(ctx).orElseThrow(() -> new UnauthorizedResponse("sign in first"));
    }

    private Optional<DiscordAuth.Account> account(final Context ctx) {
        return session(ctx).map(Sessions.Session::account);
    }

    /** Returns the session of this request, read once and kept in the request attribute {@link #PARKED}. */
    private Optional<Sessions.Session> session(final Context ctx) {
        final Optional<Sessions.Session> parked = Optional.ofNullable(ctx.attribute(PARKED));
        if (parked.isPresent()) {
            return parked;
        }
        final Optional<Sessions.Session> found = readSession(ctx);
        found.ifPresent(session -> ctx.attribute(PARKED, session));
        return found;
    }

    /** Reads the current session from PostgreSQL and ends it when the account is no longer an admin. */
    private Optional<Sessions.Session> readSession(final Context ctx) {
        Optional<Sessions.Session> found = sessions.find(ctx.cookie(Sessions.COOKIE));
        // The admin check runs on every request and SSE check, so a revocation ends the session immediately.
        if (found.isPresent()
                && found.get().signedIn()
                && !admins.isAdmin(found.get().signedInDiscordId())) {
            final int ended = sessions.endAllOf(found.get().signedInDiscordId());
            log.info(
                    "sessions ended, no longer an admin: count={} member={}",
                    ended,
                    found.get().signedInDiscordId());
            found = Optional.empty();
        }
        return found;
    }

    /** Ends every log follow before Jetty stops, because a follow closed afterwards loops in its error handling. */
    public void stop() {
        timed.forEach(Scheduler.Task::cancel);
        live.close();
        stack.close();
        if (app != null) {
            app.stop();
        }
    }
}
