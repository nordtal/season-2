package eu.nordtal.season.discordbot;

import eu.nordtal.season.common.health.Readiness;
import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.common.time.ProcessScheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.access.AccessDirectory;
import eu.nordtal.season.database.access.AdminTree;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementEdit;
import eu.nordtal.season.database.announce.AnnouncementEdits;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.audit.AuditDirectory;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.guild.GuildChannels;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.DocumentPreview;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.MessagePreview;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.network.SnapshotDirectory;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.payment.Bookings;
import eu.nordtal.season.database.payment.PaymentGateway;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.database.registration.Game;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.discordbot.access.discord.AccessRoles;
import eu.nordtal.season.discordbot.access.discord.LinkFlow;
import eu.nordtal.season.discordbot.access.discord.LockedRoles;
import eu.nordtal.season.discordbot.access.discord.ManagedMessages;
import eu.nordtal.season.discordbot.access.discord.PurchaseFlow;
import eu.nordtal.season.discordbot.access.discord.RedemptionLimit;
import eu.nordtal.season.discordbot.access.payment.BookingReaction;
import eu.nordtal.season.discordbot.access.payment.Purchases;
import eu.nordtal.season.discordbot.announce.AdminAnnouncements;
import eu.nordtal.season.discordbot.announce.AnnouncementEditReconciler;
import eu.nordtal.season.discordbot.announce.AnnouncementReconciler;
import eu.nordtal.season.discordbot.config.AccessSpec;
import eu.nordtal.season.discordbot.config.BotSettings;
import eu.nordtal.season.discordbot.config.BotSpec;
import eu.nordtal.season.discordbot.config.Configured;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.discordbot.config.OnboardingSpec;
import eu.nordtal.season.discordbot.discord.AdminRole;
import eu.nordtal.season.discordbot.discord.BotAccessEffects;
import eu.nordtal.season.discordbot.discord.BotInbox;
import eu.nordtal.season.discordbot.discord.ChannelList;
import eu.nordtal.season.discordbot.discord.GuildState;
import eu.nordtal.season.discordbot.discord.RoleList;
import eu.nordtal.season.discordbot.discord.RunCards;
import eu.nordtal.season.discordbot.discord.UpdateFeed;
import eu.nordtal.season.discordbot.onboarding.Onboarding;
import eu.nordtal.season.discordbot.onboarding.OnboardingFlow;
import eu.nordtal.season.discordbot.registration.RegisterFlow;
import eu.nordtal.season.discordbot.registration.RegisterMessages;
import eu.nordtal.season.discordbot.registration.Teams;
import eu.nordtal.season.discordbot.roles.GuildRoles;
import eu.nordtal.season.discordbot.status.StatusChannels;
import eu.nordtal.season.discordrendering.DiscordRenderer;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Palette;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.PricesSpec;
import eu.nordtal.season.settings.network.SeasonSpec;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.ChunkingFilter;
import net.dv8tion.jda.api.utils.MemberCachePolicy;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import okhttp3.OkHttpClient;
import org.jspecify.annotations.Nullable;

@Slf4j
public class AccessBot implements AutoCloseable {

    private final Clock clock = NetworkTime.clock();
    private final PrivateReplies replies = new PrivateReplies(clock);

    private static final String SERVICE = "discord-bot";

    private final Database database;
    private final AccessDirectory access;
    private final JDA jda;

    /** {@code LISTEN} is session state, so the bot holds one connection for it. */
    private final SignalHub signals;

    /** Timeout of the liveness check and the reconnect. pgjdbc ignores it while waiting for notifications. */
    private static final int LISTENER_SOCKET_TIMEOUT_SECONDS = 30;

    /** Runs everything that blocks. A gateway thread must acknowledge an interaction within three seconds. */
    private final ProcessScheduler scheduler =
            new ProcessScheduler("access-bot", failure -> log.error("bot task failed", failure));

    private final Executor statusLane = scheduler.serial();
    private final Executor announceLane = scheduler.serial();
    private final Executor managedLane = scheduler.serial();
    private final UUID holder = UUID.randomUUID();

    /** Non-null volatile holder for live-reloaded derived settings. */
    static final class Live<T> {
        private volatile T value;

        Live(final T initial) {
            this.value = java.util.Objects.requireNonNull(initial);
        }

        T get() {
            return value;
        }

        void set(final T updated) {
            this.value = java.util.Objects.requireNonNull(updated);
        }
    }

    private record CoreServices(
            Live<Languages> network,
            Live<GuildLanguages> languages,
            DiscordRenderer messages,
            StoredDocuments documents,
            Live<Tiers> tiers,
            PaymentRequests requests,
            Purchases purchases,
            Setting<AccessSpec> access,
            Setting<eu.nordtal.season.settings.network.PricesSpec> prices,
            Setting<LanguageAndTimeSpec> languageAndTime,
            Setting<OnboardingSpec> onboarding) {

        DocumentRenderer renderer() {
            return new DocumentRenderer(messages, documents);
        }
    }

    private record DiscordWiring(
            AdminLog admin,
            AccessRoles roles,
            BookingReaction bookings,
            PurchaseFlow purchaseFlow,
            AdminRole adminRole,
            GuildState guildState,
            Onboarding onboarding,
            BotAccessEffects inboxEffects,
            eu.nordtal.season.discordbot.announce.Announcements announcements,
            ChannelList channels,
            RoleList roleList) {}

    public AccessBot() throws InterruptedException, SettingsException {
        final DatabaseSpec databaseConfig = BotSettings.database().get();

        this.database = Database.open(databaseConfig, "access-bot");

        boolean started = false;
        @Nullable JDA connectedJda = null;
        @Nullable SignalHub openedSignals = null;
        try {
            SchemaCheck.validate(database.dataSource());
            final DatabaseSettings settings = BotSettings.stored(database.dataSource());
            final eu.nordtal.season.discordbot.config.BotEnvironmentSpec botEnv = BotSettings.botEnvironment();
            final String guildId = BotSettings.accessEnvironment().guildId();
            final BotSpec botConfig = BotSettings.bot(settings).get();
            final Setting<LanguageAndTimeSpec> languageAndTime = settings.load(NetworkSettings.LANGUAGE_AND_TIME);
            final Live<Languages> network = new Live<>(NetworkSettings.languages(languageAndTime.get()));
            final Setting<AccessSpec> accessSetting = BotSettings.access(settings, network::get);
            final Setting<SeasonSpec> season = settings.load(NetworkSettings.SEASON);
            final Setting<eu.nordtal.season.settings.network.PricesSpec> pricesSetting =
                    settings.load(NetworkSettings.PRICES);
            final Setting<OnboardingSpec> onboarding = BotSettings.onboarding(settings, network::get);

            this.access = AccessDirectory.using(database.dataSource(), clock);
            final SeasonDirectory seasons = SeasonDirectory.using(database.dataSource(), clock);
            final UpdateDirectory updates = UpdateDirectory.using(database.dataSource());

            final CoreServices core =
                    loadCoreServices(accessSetting, network, season, languageAndTime, pricesSetting, onboarding);
            connectedJda = connectJda(botEnv.token(), season.get());
            this.jda = connectedJda;

            final DiscordWiring wiring = wireDiscord(jda, guildId, accessSetting, core, botConfig.stewardUrl());
            publishAndReconcile(
                    jda, core.languages().get(), core.tiers().get(), core.messages(), core.documents(), wiring);

            openedSignals = finishStartup(
                    databaseConfig,
                    settings,
                    guildId,
                    accessSetting,
                    season,
                    core,
                    wiring,
                    seasons,
                    updates,
                    botConfig.stewardUrl());
            this.signals = openedSignals;

            started = true;
            log.info("access-bot started");
        } finally {
            if (!started) {
                BotLifecycle.closeOnFailure(openedSignals, scheduler, connectedJda, database);
            }
        }
    }

    private SignalHub finishStartup(
            final DatabaseSpec databaseConfig,
            final DatabaseSettings settings,
            final String guildId,
            final Setting<AccessSpec> accessSetting,
            final Setting<SeasonSpec> season,
            final CoreServices core,
            final DiscordWiring wiring,
            final SeasonDirectory seasons,
            final UpdateDirectory updates,
            final String stewardUrl) {
        // After the discord server state reconcile, so the first tick renames against the reconciled state.
        final StatusChannels status = new StatusChannels(
                jda,
                core.languages()::get,
                core.renderer(),
                seasons,
                SnapshotDirectory.using(database.dataSource()),
                clock);

        final UpdateFeed updateFeed = new UpdateFeed(
                updates,
                UpdateFeed.Board.of(wiring.admin()),
                RunCards.stored(database.jdbi()),
                core.renderer(),
                stewardUrl,
                scheduler);
        updateFeed.start();

        schedule(accessSetting, wiring.roles(), wiring.onboarding());

        final AnnouncementPosts announcementPosts = takeOverAnnouncementPosts();
        final AnnouncementEdits announcementEdits = takeOverAnnouncementEdits();
        final Inbox<BotRequest> inbox = Inbox.takeOver(database.dataSource(), BotRequest.TABLE, "the bot");
        announcementPosts.settleRequests();
        announcementEdits.settleRequests();
        final BotInbox botInbox = openBotInbox(core, wiring, updateFeed, announcementPosts, announcementEdits, inbox);
        final AnnouncementReconciler reconciler = openReconciler(guildId, announcementPosts, announcementEdits);
        // Last, because it refreshes on connect and uses JDA.
        final SignalHub hub = listen(
                databaseConfig,
                settings,
                season,
                core,
                wiring.roles(),
                wiring.onboarding(),
                updateFeed,
                status,
                wiring.purchaseFlow(),
                () -> {
                    announcementPosts.settleRequests();
                    announcementEdits.settleRequests();
                    inbox.drain(botInbox);
                },
                () -> announceLane.execute(reconciler::reconcile),
                wiring.adminRole(),
                core.messages(),
                core.documents(),
                // An admin's save edits the managed messages at once.
                () -> managedLane.execute(() -> publishManaged(
                        jda, core.languages().get(), core.tiers().get(), core.messages(), core.documents())));

        // Last, so the marker file exists only after the constructor has finished.
        final var _ = Readiness.onDefaultPath(clock, log::warn).keepBeating(scheduler);

        return hub;
    }

    private AnnouncementReconciler openReconciler(
            final String guildId, final AnnouncementPosts posts, final AnnouncementEdits edits) {
        final AnnouncementReconciler.History history = AnnouncementReconciler.History.of(jda, guildId, log);
        final var editReconciler = new AnnouncementEditReconciler(edits, history, clock, log);
        return new AnnouncementReconciler(posts, editReconciler, history, clock, log);
    }

    private AnnouncementPosts takeOverAnnouncementPosts() {
        final AnnouncementPosts announcementPosts = AnnouncementPosts.using(database.dataSource());
        // Holder takeover runs before Inbox.takeOver so dead attempts become ORPHANED before inbox rows fail.
        final AnnouncementPost.TakeOver taken = announcementPosts.takeOverHolder(holder);
        if (taken.orphanedAttempts() > 0 || taken.legacyUnsettled() > 0 || taken.legacyCancelled() > 0) {
            log.warn(
                    "announcement posts taken over: orphaned={} unsettled={} legacy_unsettled={} legacy_cancelled={}",
                    taken.orphanedAttempts(),
                    taken.unsettledPosts(),
                    taken.legacyUnsettled(),
                    taken.legacyCancelled());
        }
        return announcementPosts;
    }

    private AnnouncementEdits takeOverAnnouncementEdits() {
        final AnnouncementEdits announcementEdits = AnnouncementEdits.using(database.dataSource());
        final AnnouncementEdit.TakeOver taken = announcementEdits.takeOverHolder(holder);
        if (taken.unsettledEdits() > 0 || taken.legacyCancelled() > 0) {
            log.warn(
                    "announcement edits taken over: unsettled={} legacy_cancelled={}",
                    taken.unsettledEdits(),
                    taken.legacyCancelled());
        }
        return announcementEdits;
    }

    private BotInbox openBotInbox(
            final CoreServices core,
            final DiscordWiring wiring,
            final UpdateFeed updateFeed,
            final AnnouncementPosts announcementPosts,
            final AnnouncementEdits announcementEdits,
            final Inbox<BotRequest> inbox) {
        final Bookings booked = new Bookings(database.dataSource());
        final AdminAnnouncements adminAnnouncements =
                adminAnnouncements(core, wiring.announcements(), announcementPosts, announcementEdits, inbox);
        return new BotInbox(
                wiring.inboxEffects(),
                adminAnnouncements::post,
                adminAnnouncements::postLanguage,
                adminAnnouncements::edit,
                alert -> wiring.admin().postAlert(alert, wiring.adminRole().id(), updateFeed::failedCard),
                payment -> wiring.bookings().tell(booked.told(payment)),
                previewed -> wiring.roles().dmAndWait(previewed.person(), previewed(core, previewed)),
                previewed -> wiring.roles().dmAndWait(previewed.person(), previewed(core, previewed)),
                previewed -> wiring.roles()
                        .dmAndWait(
                                previewed.person(), FrozenMessage.open(previewed.payload(), core.documents()::upload)));
    }

    /** Draws an admin's text as members receive it, the values not given filled from the key's schema. */
    private static MessageCreateData previewed(final CoreServices core, final BotRequest.PreviewMessage previewed) {
        final MessagePreview preview = previewed.preview();
        final DiscordRenderer messages = core.messages();
        return MessageCreateData.fromContent(messages.format(
                Locales.parse(preview.language()),
                messages.raw().example(preview.key(), preview.given()),
                preview.text()));
    }

    /** Posts and edits an admin's announcement in each of its channels from immutable approved revisions. */
    private AdminAnnouncements adminAnnouncements(
            final CoreServices core,
            final eu.nordtal.season.discordbot.announce.Announcements channels,
            final AnnouncementPosts announcementPosts,
            final AnnouncementEdits announcementEdits,
            final Inbox<BotRequest> inbox) {
        final AnnouncementBook book = AnnouncementBook.using(database.dataSource());
        return new AdminAnnouncements(
                channels,
                log,
                core.documents()::upload,
                AdminAnnouncements.PostStore.of(announcementPosts, book),
                AdminAnnouncements.EditStore.of(announcementEdits, book),
                holder,
                clock,
                AdminAnnouncements.SYNC_WAIT,
                announceLane,
                inbox::settle);
    }

    /** Draws an admin's drafted document as members receive it. */
    private static MessageCreateData previewed(final CoreServices core, final BotRequest.PreviewDocument previewed) {
        final DocumentPreview preview = previewed.preview();
        return core.renderer()
                .message(
                        core.documents().drafted(preview),
                        List.of(core.languages().get().locales()),
                        Locales.parse(preview.language()));
    }

    private CoreServices loadCoreServices(
            final Setting<AccessSpec> accessSetting,
            final Live<Languages> network,
            final Setting<SeasonSpec> season,
            final Setting<LanguageAndTimeSpec> languageAndTime,
            final Setting<eu.nordtal.season.settings.network.PricesSpec> pricesSetting,
            final Setting<OnboardingSpec> onboarding) {
        final Live<GuildLanguages> languages = new Live<>(GuildLanguages.of(accessSetting.get(), network.get()));
        final Live<Tiers> tiers = new Live<>(NetworkSettings.tiers(pricesSetting.get()));
        final DiscordRenderer messages = DiscordRenderer.of(Messages.load(
                        AccessBot.class.getClassLoader(),
                        DocumentRenderer.BUNDLES,
                        languages.get().locales())
                .within(() ->
                        NetworkSettings.environment(SERVICE, season.get(), languageAndTime.get(), Palette.DEFAULTS)));
        Configured.report(accessSetting.get(), tiers.get(), PaymentGateway.state(database.jdbi()));
        final PaymentRequests requests = new PaymentRequests(database.dataSource());
        final Purchases purchases = new Purchases(
                requests, tiers::get, accessSetting::get, SeasonDirectory.using(database.dataSource(), clock));

        return new CoreServices(
                network,
                languages,
                messages,
                new StoredDocuments(DocumentStore.using(database.dataSource())),
                tiers,
                requests,
                purchases,
                accessSetting,
                pricesSetting,
                languageAndTime,
                onboarding);
    }

    private JDA connectJda(final String token, final SeasonSpec season) throws InterruptedException {
        final JDA connected = JDABuilder.createLight(token)
                .setHttpClientBuilder(new OkHttpClient.Builder().callTimeout(AdminAnnouncements.CALL_DEADLINE))
                .enableIntents(GatewayIntent.GUILD_MEMBERS, GatewayIntent.GUILD_MODERATION)
                .setMemberCachePolicy(MemberCachePolicy.ALL)
                .setChunkingFilter(ChunkingFilter.ALL)
                .build()
                .awaitReady();
        setPresence(connected, season);
        return connected;
    }

    private static void setPresence(final JDA client, final SeasonSpec season) {
        client.getPresence()
                .setPresence(
                        Activity.of(Activity.ActivityType.CUSTOM_STATUS, "Join us on " + season.serverAddress()),
                        false);
    }

    private DiscordWiring wireDiscord(
            final JDA jda,
            final String guildId,
            final Setting<AccessSpec> accessSetting,
            final CoreServices core,
            final String stewardUrl) {
        final AdminLog admin = new AdminLog(
                jda,
                accessSetting::get,
                AuditDirectory.using(database.dataSource()),
                access::minecraftName,
                AlertBook.using(database.dataSource()),
                core.renderer(),
                stewardUrl);
        final GuildRoles guildRoles = GuildRoles.stored(database.jdbi(), admin::alert);
        final Executor onboardingLane = scheduler.serial();
        final Onboarding onboarding = onboarding(jda, guildId, core, guildRoles, admin, onboardingLane);
        final AccessRoles roles = new AccessRoles(
                jda,
                guildId,
                accessSetting::get,
                core.languages()::get,
                guildRoles,
                onboarding,
                access,
                core.renderer(),
                admin,
                database.jdbi(),
                clock);
        final BookingReaction bookings = new BookingReaction(roles, admin);
        final AdminTree adminTree = AdminTree.using(database.dataSource());
        final GuildState guildState = new GuildState(jda, guildId, access, adminTree, database.jdbi());
        final AdminRole adminRole = new AdminRole(jda, guildId, guildRoles, adminTree, admin);
        final OnboardingFlow onboardingFlow = new OnboardingFlow(
                onboarding, core.languages()::get, guildRoles, core.renderer(), replies, onboardingLane);

        final PurchaseFlow purchaseFlow = new PurchaseFlow(
                core.tiers()::get,
                core.purchases(),
                core.requests(),
                core.renderer(),
                roles,
                admin,
                scheduler,
                replies,
                clock);

        return finishWiring(
                jda,
                guildId,
                core,
                admin,
                roles,
                bookings,
                guildState,
                adminRole,
                new Teams(database.jdbi(), Game.HUNGER_GAMES),
                purchaseFlow,
                onboarding,
                onboardingFlow,
                new LockedRoles(guildId, guildRoles, roles, scheduler.serial()));
    }

    private Onboarding onboarding(
            final JDA jda,
            final String guildId,
            final CoreServices core,
            final GuildRoles guildRoles,
            final AdminLog admin,
            final Executor lane) {
        return new Onboarding(
                jda,
                guildId,
                core.languages()::get,
                () -> fixedRoles(core.access().get()),
                core.onboarding(),
                guildRoles,
                access,
                database.jdbi(),
                admin::alert,
                core.messages(),
                core.documents(),
                lane);
    }

    private static List<GuildRoles.Wanted> fixedRoles(final AccessSpec config) {
        return List.of(
                GuildRoles.Wanted.configured(
                        GuildRoles.ACCESS, config.roleNames().access()),
                GuildRoles.Wanted.configured(
                        GuildRoles.DONOR, config.roleNames().donor()),
                GuildRoles.Wanted.configured(
                        GuildRoles.ADMIN, config.roleNames().admin()));
    }

    private DiscordWiring finishWiring(
            final JDA jda,
            final String guildId,
            final CoreServices core,
            final AdminLog admin,
            final AccessRoles roles,
            final BookingReaction bookings,
            final GuildState guildState,
            final AdminRole adminRole,
            final Teams teams,
            final PurchaseFlow purchaseFlow,
            final Onboarding onboarding,
            final OnboardingFlow onboardingFlow,
            final LockedRoles lockedRoles) {
        final ChannelList channels =
                new ChannelList(jda, guildId, GuildChannels.using(database.dataSource()), scheduler.serial());
        final RoleList roleList = new RoleList(
                jda,
                guildId,
                eu.nordtal.season.database.guild.GuildRoles.using(database.dataSource()),
                scheduler.serial());
        // Resolve configured roles before gateway handlers can act on them.
        onboarding.resolveRoles();
        jda.addEventListener(
                channels,
                roleList,
                guildState,
                onboarding,
                onboardingFlow,
                lockedRoles,
                purchaseFlow,
                new LinkFlow(
                        access,
                        roles,
                        core.renderer(),
                        admin,
                        new RedemptionLimit(() -> core.access().get().linkCodeAttemptsPerHour(), clock),
                        replies,
                        scheduler),
                new RegisterFlow(jda, teams, access, core.renderer(), replies, scheduler));

        final BotAccessEffects inboxEffects = new BotAccessEffects(access, roles, admin);
        final eu.nordtal.season.discordbot.announce.Announcements announcements =
                new eu.nordtal.season.discordbot.announce.Announcements(jda, guildId, core.languages()::get, log);

        final List<CommandData> commands = new ArrayList<>();
        commands.addAll(LinkFlow.commands());
        jda.updateCommands().addCommands(commands).queue();

        return new DiscordWiring(
                admin,
                roles,
                bookings,
                purchaseFlow,
                adminRole,
                guildState,
                onboarding,
                inboxEffects,
                announcements,
                channels,
                roleList);
    }

    private void publishAndReconcile(
            final JDA jda,
            final GuildLanguages languages,
            final Tiers tiers,
            final DiscordRenderer messages,
            final StoredDocuments documents,
            final DiscordWiring wiring) {
        publishManaged(jda, languages, tiers, messages, documents);
        wiring.guildState().reconcile();
        wiring.channels().publish();
        wiring.roleList().publish();
        wiring.roles().reconcile();
        wiring.adminRole().reconcile();
        wiring.onboarding().start();
    }

    private void schedule(
            final Setting<AccessSpec> accessSetting, final AccessRoles roles, final Onboarding onboarding) {
        final Supplier<Duration> reconcileInterval =
                () -> Duration.ofMinutes(Math.max(1, accessSetting.get().roleReconcileIntervalMinutes()));
        BotLifecycle.scheduleDynamic(scheduler, reconcileInterval, roles::reconcile);
        BotLifecycle.scheduleDynamic(scheduler, reconcileInterval, onboarding::reconcile);

        final var _ = scheduler.every(Duration.ofHours(1), Duration.ofHours(1), () -> {
            roles.sweepExpiryNotices();
            roles.sweepLinkCodes();
        });
    }

    /** Posts or edits every managed message, as the documents currently held draw it. */
    private void publishManaged(
            final JDA jda,
            final GuildLanguages languages,
            final Tiers tiers,
            final DiscordRenderer messages,
            final StoredDocuments documents) {
        new ManagedMessages(jda, languages, tiers, messages, documents, database.jdbi()).publishAll();
        new RegisterMessages(jda, languages, messages, documents, database.jdbi()).publishAll();
    }

    private SignalHub listen(
            final DatabaseSpec databaseConfig,
            final DatabaseSettings settings,
            final Setting<SeasonSpec> season,
            final CoreServices core,
            final AccessRoles roles,
            final Onboarding onboarding,
            final UpdateFeed updateFeed,
            final StatusChannels status,
            final PurchaseFlow purchaseFlow,
            final Runnable drainInbox,
            final Runnable reconcileAnnouncements,
            final AdminRole adminRole,
            final DiscordRenderer messages,
            final StoredDocuments documents,
            final Runnable documentsChanged) {
        final SignalHub hub = SignalHub.open(
                databaseConfig.jdbcUrl(),
                databaseConfig.username(),
                databaseConfig.password(),
                LISTENER_SOCKET_TIMEOUT_SECONDS,
                "access-bot-signals",
                log);
        hub.on(Channel.PAYMENT, "waiting payment links", () -> scheduler.execute(purchaseFlow::fillIn));
        hub.on(Channel.BOT, "the bot inbox", () -> scheduler.execute(drainInbox));
        hub.on(Channel.ANNOUNCE, "announcement post reconciliation", reconcileAnnouncements);
        hub.on(Channel.ADMIN, "admin role", () -> scheduler.execute(adminRole::reconcile));
        hub.on(Channel.UPDATE, "the update feed", updateFeed::submit);
        status.follow(hub, scheduler, statusLane);
        if (!status.configured()) {
            log.info("status channels not set, sidebar status idle until configured");
        }
        MessageOverrideStore.using(database.dataSource()).follow(messages.raw(), hub);
        documents.follow(messages.raw(), hub, documentsChanged);
        settings.listen(hub, () -> reloadSettings(core, season, roles, onboarding, adminRole, status));
        hub.start();
        return hub;
    }

    /** Reloads every live group and reconciles managed panels, roles and status channels when values change. */
    private void reloadSettings(
            final CoreServices core,
            final Setting<SeasonSpec> season,
            final AccessRoles roles,
            final Onboarding onboarding,
            final AdminRole adminRole,
            final StatusChannels status) {
        final boolean changed = reloadCore(
                core.languageAndTime(), core.network(), core.access(), core.languages(), core.prices(), core.tiers());
        onboarding.settingsChanged(() -> {
            if (changed) {
                roles.reconcile();
                adminRole.reconcile();
            }
        });
        try {
            if (season.reload()) {
                setPresence(jda, season.get());
            }
        } catch (final SettingsException refused) {
            log.warn("season setting refused, running value kept: cause={}", refused.getMessage());
        }
        if (changed) {
            managedLane.execute(() -> {
                publishManaged(jda, core.languages().get(), core.tiers().get(), core.messages(), core.documents());
            });
            statusLane.execute(status::tick);
        }
    }

    /** Reloads the bot's live language, access and price groups into their live holders. */
    static boolean reloadCore(
            final Setting<LanguageAndTimeSpec> languageAndTime,
            final Live<Languages> network,
            final Setting<AccessSpec> accessSetting,
            final Live<GuildLanguages> languages,
            final Setting<PricesSpec> pricesSetting,
            final Live<Tiers> tiers) {
        boolean languageChanged = false;
        try {
            if (languageAndTime.reload()) {
                network.set(NetworkSettings.languages(languageAndTime.get()));
                languageChanged = true;
            }
        } catch (final SettingsException refused) {
            log.warn("language-and-time refused, running value kept: cause={}", refused.getMessage());
        }
        boolean accessChanged = false;
        try {
            accessChanged = accessSetting.reload();
        } catch (final SettingsException refused) {
            log.warn("access setting refused, running value kept: cause={}", refused.getMessage());
        }
        if (languageChanged || accessChanged) {
            languages.set(GuildLanguages.of(accessSetting.get(), network.get()));
        }
        boolean pricesChanged = false;
        try {
            if (pricesSetting.reload()) {
                tiers.set(NetworkSettings.tiers(pricesSetting.get()));
                pricesChanged = true;
            }
        } catch (final SettingsException refused) {
            log.warn("prices setting refused, running value kept: cause={}", refused.getMessage());
        }
        return languageChanged || accessChanged || pricesChanged;
    }

    /** Leaves the readiness marker to go stale, which signals the shutdown. */
    @Override
    public void close() {
        log.info("access-bot stopping");
        signals.close();
        scheduler.close();
        try {
            jda.shutdown();
        } finally {
            database.close();
        }
    }

    private static final java.time.Duration FATAL_BACKOFF = java.time.Duration.ofSeconds(60);

    public static void main(final String[] args) throws InterruptedException {
        final AccessBot bot;
        try {
            bot = new AccessBot();
        } catch (final SettingsException e) {
            log.error("access-bot not starting, settings unreadable: cause={}", e.getMessage());
            System.exit(1);
            return;
        } catch (final net.dv8tion.jda.api.exceptions.InvalidTokenException badToken) {
            log.error("access-bot not starting, bot token rejected");
            backOffThenExit();
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(bot::close, "access-bot-shutdown"));
    }

    private static void backOffThenExit() {
        log.error("exit delayed: seconds={}", FATAL_BACKOFF.toSeconds());
        final var _ = Waiting.on(NetworkTime.clock()).sleep(FATAL_BACKOFF);
        System.exit(1);
    }
}
