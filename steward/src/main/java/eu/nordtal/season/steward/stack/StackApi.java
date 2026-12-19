package eu.nordtal.season.steward.stack;

import eu.nordtal.season.common.http.WebClient;
import eu.nordtal.season.common.season.SeasonMode;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.inbox.DocumentPreview;
import eu.nordtal.season.database.inbox.MessagePreview;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.ImageResult;
import eu.nordtal.season.settings.PackState;
import eu.nordtal.season.steward.EditorialWrites;
import eu.nordtal.season.steward.PackagedCatalog;
import eu.nordtal.season.steward.alert.StackReading;
import eu.nordtal.season.steward.backup.NightlyClock;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.live.LiveFeed;
import eu.nordtal.season.steward.live.Topic;
import eu.nordtal.season.steward.messages.DocumentsApi;
import eu.nordtal.season.steward.messages.MessagesApi;
import eu.nordtal.season.steward.messages.TranslationBlocksApi;
import eu.nordtal.season.steward.messages.TranslationSearch;
import eu.nordtal.season.steward.settings.ServerTrial;
import eu.nordtal.season.steward.settings.SettingsApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The routes for services, logs, the console, settings, messages, the host, backups and plugins. */
public final class StackApi implements AutoCloseable {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final Logger log = LoggerFactory.getLogger(StackApi.class);

    final AgentClient agent;

    /**
     * The values of {@code backup.at} and {@code update.at} with their zone.
     *
     * @param at {@code HH:mm}, or blank for no nightly backup
     * @param updateAt {@code HH:mm}, or blank for no scheduled update
     * @param zone the network's default zone
     */
    public record Nightly(String at, List<String> days, String updateAt, List<String> updateDays, ZoneId zone) {

        /** Creates a schedule without a scheduled update. */
        public Nightly(final String at, final List<String> days, final ZoneId zone) {
            this(at, days, "", List.of(), zone);
        }
    }

    private final Supplier<Nightly> nightly;

    final PluginsForward plugins;

    final SettingsApi settings;

    final LogFollows logFollows;

    private final ServiceRows serviceRows;

    private static final Duration DRIFT_TTL = Duration.ofMinutes(1);
    /** How long the answer of the proxy's pack URL stays cached. */
    private static final Duration PACK_TTL = Duration.ofMinutes(10);
    /** How long the agent's compose topology stays cached before a background refresh. */
    private static final Duration TOPOLOGY_TTL = Duration.ofMinutes(5);

    /** The largest console step in lines. */
    static final int LOG_CAPACITY_MAX = 10_000;

    private static final Duration LOG_CAPACITY_TTL = Duration.ofMinutes(5);

    /** One image comparison with its time. */
    private record Drift(ImageResult result, Instant checkedAt) {}

    /** Runs background refreshes for drift, topology and deadPack one at a time. */
    private final Executor driftRefresh;

    private final Refreshed<Drift> drift;

    private final Refreshed<AgentWire.Topology> topology;

    /** The pack URL of the proxy when it does not answer. */
    private final Refreshed<Optional<String>> deadPack;

    private final PackProbe packProbe;

    private static final Duration AVAILABLE_TTL = Duration.ofHours(6);

    /** The resolve, or {@code null} without sources, which makes the endpoint answer 503. */
    final @Nullable Refreshed<AgentWire.Resolve> available;

    /** Shared update preview cache and check attempts, or {@code null} without sources. */
    final @Nullable UpdateChecks updateChecks;

    private volatile Runnable updateCheckListener = () -> {};

    private static final Duration PACKAGED_CATALOG_TTL = Duration.ofSeconds(30);

    final MessagesApi messages;
    final DocumentsApi documents;
    final TranslationBlocksApi translationBlocks;
    final TranslationSearch translationSearch;
    private final DiskUsage disk;
    /** The console line count per service, capped at {@code LOG_CAPACITY_MAX}. */
    private final Map<String, Refreshed<Integer>> logCapacity = new ConcurrentHashMap<>();

    private final Clock clock;
    private final Scheduler scheduler;

    private final UpdateDirectory updates;

    /**
     * Creates the whole API.
     *
     * @param updates the run inbox
     * @param online the player counts and the player list
     * @param resolve steward-agent's resolve, or {@code null}, which makes the endpoint answer 503
     * @param messageOverrides the message overrides
     * @param documentStore the admins' documents and images
     * @param nightly the current schedule
     * @param settings every process's settings
     * @param trial asks a server whether it takes a settings change before it is saved
     * @param mode the active game mode, empty while it cannot be read, whose other server rests
     */
    public StackApi(
            final AgentClient agent,
            final UpdateDirectory updates,
            final Supplier<Nightly> nightly,
            final ServicesApi online,
            final @Nullable Supplier<AgentWire.Resolve> resolve,
            final PluginsForward plugins,
            final MessageOverrideStore messageOverrides,
            final AdminBlockStore adminBlocks,
            final DocumentStore documentStore,
            final AnnouncementBook announcements,
            final SettingStore settings,
            final ServerTrial trial,
            final Supplier<Optional<SeasonMode>> mode,
            final Clock clock,
            final Scheduler scheduler) {
        this(
                agent,
                updates,
                nightly,
                online,
                resolve,
                plugins,
                messageOverrides,
                adminBlocks,
                documentStore,
                announcements,
                settings,
                RestartMarkStore.noop(),
                null,
                List::of,
                trial,
                mode,
                clock,
                scheduler);
    }

    public StackApi(
            final AgentClient agent,
            final UpdateDirectory updates,
            final Supplier<Nightly> nightly,
            final ServicesApi online,
            final @Nullable Supplier<AgentWire.Resolve> resolve,
            final PluginsForward plugins,
            final MessageOverrideStore messageOverrides,
            final AdminBlockStore adminBlocks,
            final DocumentStore documentStore,
            final AnnouncementBook announcements,
            final SettingStore settings,
            final RestartMarkStore restartMarkStore,
            final eu.nordtal.season.database.pack.@Nullable PublishedPackStore publishedPacks,
            final Supplier<List<Npc>> npcs,
            final ServerTrial trial,
            final Supplier<Optional<SeasonMode>> mode,
            final Clock clock,
            final Scheduler scheduler) {
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        this.scheduler = scheduler;
        this.driftRefresh = scheduler.serial();
        this.updates = updates;
        this.plugins = plugins;
        this.agent = agent;
        this.nightly = nightly;
        this.topology = new Refreshed<>(agent::topology, TOPOLOGY_TTL, driftRefresh, clock::instant);
        final RestartMarks restartMarks = new RestartMarks(restartMarkStore, agent, this.topology::get);
        this.plugins.bindRestartMarker(restartMarks);
        final PackagedCatalog catalog = PackagedCatalog.cached(agent, clock, PACKAGED_CATALOG_TTL);
        this.settings = new SettingsApi(settings, catalog, messageOverrides, trial, null, restartMarks);
        this.documents = new DocumentsApi(catalog, documentStore, settings, messageOverrides, adminBlocks);
        this.messages = new MessagesApi(
                catalog, messageOverrides, settings, documents, announcements::all, announcements::templates, npcs);
        this.translationBlocks = new TranslationBlocksApi(adminBlocks, messages, documents);
        this.translationSearch = new TranslationSearch(messages, documents);
        this.disk = new DiskUsage(agent, scheduler, clock::instant);
        this.logFollows = new LogFollows(agent, scheduler);
        this.serviceRows = new ServiceRows(agent, this.topology::get, updates, online, mode, restartMarks, clock);
        this.drift = new Refreshed<>(
                () -> new Drift(agent.images(), clock.instant()), DRIFT_TTL, driftRefresh, clock::instant);
        final Executor availableRefresh = scheduler.serial();
        this.available =
                resolve == null ? null : new Refreshed<>(resolve, AVAILABLE_TTL, availableRefresh, clock::instant);
        this.updateChecks = resolve == null
                ? null
                : new UpdateChecks(agent::planPreview, AVAILABLE_TTL, availableRefresh, clock::instant, () -> {
                    final Refreshed<AgentWire.Resolve> current = this.available;
                    if (current != null) {
                        current.invalidate();
                    }
                    this.updateCheckListener.run();
                });
        this.packProbe = PackProbe.web(Waiting.on(clock));
        this.deadPack = new Refreshed<>(() -> deadPack(publishedPacks), PACK_TTL, driftRefresh, clock::instant);
    }

    /** Marks the cached agent topology and update previews stale after a run changes stack state. */
    public void invalidateTopology() {
        topology.invalidate();
        if (updateChecks != null) {
            updateChecks.invalidateAll();
        }
    }

    /** Returns the monotonic update preview version for live stream notifications. */
    public long updatePreviewVersion() {
        return updateChecks == null ? 0L : updateChecks.version();
    }

    /** Records a freshly evaluated preview from a precondition conflict and wakes live update subscribers. */
    public AgentWire.UpdatePreview recordFreshPreview(
            final @Nullable String service, final AgentWire.UpdatePreview preview) {
        return updateChecks == null ? preview : updateChecks.recordFresh(service, preview);
    }

    /** Validates an optional service query parameter against syntax and compose topology. */
    @Nullable
    String validatePreviewService(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        final String trimmed = raw.strip();
        if (!trimmed.matches("[a-z0-9][a-z0-9-]{0,62}")) {
            throw new io.javalin.http.BadRequestResponse("\"" + trimmed + "\" is not a service name");
        }
        final List<String> known =
                topology.get().services().stream().map(AgentWire.Service::name).toList();
        if (!known.isEmpty() && !known.contains(trimmed)) {
            throw new RequestRefused(404, ANSWER.noService(trimmed));
        }
        return trimmed;
    }

    /** Returns the players online by service, read fresh. */
    public ServicesApi.Online online() {
        return serviceRows.online();
    }

    public void register(final JavalinConfig config, final Caller caller, final EditorialWrites editorial) {
        Routes.register(this, config, caller, editorial);
    }

    /** Returns the preview of {@code POST /api/message-preview}. */
    public MessagePreview messagePreview(final Context ctx) {
        return messages.preview(ctx);
    }

    /** Returns the admins' documents, which also check an announcement against the document it starts from. */
    public DocumentsApi documents() {
        return documents;
    }

    /** Returns the default Discord announcement channel per language tag from {@code discord-bot/access}. */
    public Map<String, String> announcementChannels() {
        return settings.announcementChannels();
    }

    /** Returns a drawer of a game document as one plain line, as {@link DocumentsApi#plainLine} describes. */
    public Function<Map<String, Object>, String> plainLine(final String namespace, final String name) {
        return documents.plainLine(namespace, name);
    }

    /** Returns a drawer of a game document for exact {@code locale} without English fallback. */
    public Function<Map<String, Object>, String> plainLineExact(
            final String namespace, final String name, final java.util.Locale locale) {
        return documents.plainLineExact(namespace, name, locale);
    }

    /** Binds the database used for coupled milestone and border validation against stored progress. */
    public void bindTrackDataSource(final javax.sql.DataSource dataSource) {
        settings.bindTrackDataSource(dataSource);
    }

    /** Returns the settings API used to read published setting groups. */
    public SettingsApi settingsApi() {
        return settings;
    }

    /** Resolves building blocks and environment values in a plain-text template for {@code locale}. */
    public String plainText(final java.util.Locale locale, final String text) {
        return documents.plainText(locale, text);
    }

    /** Returns the preview of {@code POST /api/document-preview}. */
    public DocumentPreview documentPreview(final Context ctx) {
        return documents.preview(ctx);
    }

    /** Registers the topics for the service table, the host, the topology, updates and the settings. */
    public void watch(final LiveFeed live) {
        live.watch(Topic.SERVICES, this::serviceTable);
        live.watch(Topic.HOST, this::hostNumbers);
        live.watch(Topic.TOPOLOGY, this::network);
        live.watch(Topic.SETTINGS, settings::liveVersions);
        live.watch(Topic.UPDATES, this::updatePreviewVersion);
        this.updateCheckListener = () -> live.ring(Topic.UPDATES);
    }

    public boolean agentReachable() {
        return agent.isReachable();
    }

    /** Returns fresh SMP container running and hold evidence from steward-agent and {@code service_hold}. */
    public eu.nordtal.season.steward.pack.PackEligibility.SmpRuntime smpRuntime() {
        try {
            final Optional<AgentWire.Container> container = agent.container("smp");
            final boolean held = updates.isHeld("smp");
            return new eu.nordtal.season.steward.pack.PackEligibility.SmpRuntime(
                    true, container.map(AgentWire.Container::isRunning).orElse(false), held);
        } catch (final InternalClient.Failure unreachable) {
            return new eu.nordtal.season.steward.pack.PackEligibility.SmpRuntime(false, false, false);
        }
    }

    /** Runs the first image comparison in the background. */
    public void warm() {
        driftRefresh.execute(() -> {
            try {
                drift.get();
            } catch (RuntimeException failed) {
                log.warn("first image comparison failed: cause={}", failed.toString());
            }
        });
    }

    /** The answer to {@code GET /api/services}: every row and the age of the image comparison. */
    public record ServiceTable(List<ServiceRows.Service> services, DriftReading drift) {}

    /**
     * The comparison of the running images with the registry.
     *
     * @param message the reason the images could not be read, absent when they could
     */
    public record DriftReading(
            Instant checkedAt,
            boolean reached,
            List<String> unverifiable,
            @Nullable String message) {}

    /** Returns the services of the network page from the labels of compose.yml, in file order. */
    NetworkMap network() {
        final List<NetworkBox> boxes = new ArrayList<>();
        for (final AgentWire.Service service : topology.get().services()) {
            final AgentWire.Wiring wiring = service.wiring();
            if (wiring != null) {
                boxes.add(new NetworkBox(
                        service.name(), wiring.section(), wiring.entry(), wiring.reaches(), wiring.storesIn()));
            }
        }
        return new NetworkMap(boxes);
    }

    /** The answer to {@code GET /api/topology}. */
    public record NetworkMap(List<NetworkBox> services) {}

    /**
     * One service of the network page.
     *
     * @param section the heading of its group
     * @param entry whether players reach it from outside
     * @param reaches the services it sends requests to
     * @param storesIn the services that store its data
     */
    public record NetworkBox(String name, String section, boolean entry, List<String> reaches, List<String> storesIn) {}

    ServiceTable serviceTable() {
        final Drift drift = drift();
        final ImageResult images = drift.result();
        return new ServiceTable(
                serviceRows.rows(images),
                new DriftReading(
                        drift.checkedAt(),
                        images.reached(),
                        images.unverifiable().stream().sorted().toList(),
                        images.message()));
    }

    private Drift drift() {
        return drift.get();
    }

    Optional<ServiceRows.Service> service(final String name) {
        final ImageResult drift = drift().result();
        return agent.container(name).map(container -> {
            final AgentWire.Topology topology = serviceRows.topology();
            final boolean hasPlugins = topology.hasPlugins(name);
            final Optional<DiskUsage.Measured> measured = hasPlugins ? disk.of(name) : Optional.empty();
            return ServiceRows.describe(
                            container,
                            drift,
                            serviceRows.online(),
                            serviceRows.holds(),
                            serviceRows.moving(),
                            topology,
                            serviceRows.inactiveServer(),
                            serviceRows.observeHealth(container),
                            serviceRows.restartPending(container))
                    .detailed(
                            container.digests() == null ? List.of() : container.digests(),
                            hasPlugins,
                            logCapacity(name),
                            measured.map(each -> each.bytes().getAsLong()).orElse(null),
                            measured.map(DiskUsage.Measured::at).orElse(null));
        });
    }

    /** Returns the console line count, which the agent is asked for at most every five minutes. */
    private int logCapacity(final String name) {
        return logCapacity
                .computeIfAbsent(
                        name,
                        key -> new Refreshed<>(
                                () -> agent.logCapacity(key, LOG_CAPACITY_MAX),
                                LOG_CAPACITY_TTL,
                                scheduler,
                                clock::instant))
                .get();
    }

    /**
     * The answer to {@code GET /api/schedule}.
     * A blank time leaves {@code backupAt} or {@code updateAt} and its next moment absent.
     */
    public record Schedule(
            @Nullable String backupAt,
            List<String> backupDays,
            String zone,
            @Nullable String nextBackupAt,
            @Nullable String updateAt,
            List<String> updateDays,
            @Nullable String nextUpdateAt) {}

    Schedule schedule() {
        final Nightly nightly = this.nightly.get();
        final ZonedDateTime now = ZonedDateTime.now(clock.withZone(nightly.zone()));
        return new Schedule(
                nightly.at().isBlank() ? null : nightly.at(),
                nightly.days(),
                nightly.zone().getId(),
                NightlyClock.next(nightly.at(), nightly.days(), nightly.zone(), now)
                        .map(next -> next.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                        .orElse(null),
                nightly.updateAt().isBlank() ? null : nightly.updateAt(),
                nightly.updateDays(),
                nightly.updateAt().isBlank()
                        ? null
                        : NightlyClock.next(
                                        NightlyClock.Job.UPDATE,
                                        nightly.updateAt(),
                                        nightly.updateDays(),
                                        nightly.zone(),
                                        now)
                                .map(next -> next.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                                .orElse(null));
    }

    /**
     * The answer to {@code GET /api/host}.
     * A part that could not be read is absent, and {@code unreadable} or {@code dockerDiskUnreadable} says why.
     */
    public record Host(
            @Nullable Double load1,
            @Nullable Integer cpus,
            @Nullable Double cpuPercent,
            @Nullable Long memoryTotalBytes,
            @Nullable Long memoryAvailableBytes,
            @Nullable Long diskTotalBytes,
            @Nullable Long diskUsedBytes,
            @Nullable Long imagesBytes,
            @Nullable Long volumesBytes,
            @Nullable String unreadable,
            @Nullable String dockerDiskUnreadable) {}

    Host hostNumbers() {
        final AgentWire.Host host;
        try {
            host = agent.host();
        } catch (final InternalClient.Failure unreachable) {
            return new Host(
                    null, null, null, null, null, null, null, null, null, AgentClient.sentence(unreachable), null);
        }
        final AgentWire.HostNumbers numbers = host.numbers();
        final boolean docker = host.dockerDiskUnreadable() == null;
        return new Host(
                numbers == null ? null : numbers.load1(),
                numbers == null ? null : numbers.cpus(),
                numbers == null ? null : numbers.cpuPercent(),
                numbers == null ? null : numbers.memoryTotalBytes(),
                numbers == null ? null : numbers.memoryAvailableBytes(),
                numbers == null ? null : numbers.diskTotalBytes(),
                numbers == null ? null : numbers.diskUsedBytes(),
                docker ? host.imagesBytes() : null,
                docker ? host.volumesBytes() : null,
                numbers == null ? String.valueOf(host.unreadable()) : null,
                host.dockerDiskUnreadable());
    }

    /**
     * One backup archive on disk enriched with its {@code backup_archive} catalogue row when present.
     *
     * @param runId the run that saved this archive, or {@code null} if uncatalogued
     * @param volume the logical volume name or {@code database}, or {@code null} if uncatalogued
     * @param stopVerified whether the service stop before saving was verified, or {@code null} if uncatalogued
     * @param tookMillis how long saving the archive took in milliseconds, or {@code null} if uncatalogued
     */
    public record BackupArchive(
            String name,
            long bytes,
            String human,
            Instant modified,
            boolean partial,
            @Nullable String restoresInto,
            boolean offsite,
            boolean inBackup,
            @Nullable Long runId,
            @Nullable String volume,
            @Nullable Boolean stopVerified,
            @Nullable Long tookMillis,
            @Nullable String restoreName,
            @Nullable List<String> restoreStops) {}

    List<AgentWire.Archive> archives() {
        return agent.archives();
    }

    /** Returns every archive on disk joined with its database catalogue metadata in one batch query. */
    List<BackupArchive> backupCatalogue() {
        final List<AgentWire.Archive> disk = agent.archives();
        if (disk.isEmpty()) {
            return List.of();
        }
        final Map<String, UpdateDirectory.CataloguedArchive> catalogue = updates.cataloguedArchives(
                disk.stream().map(AgentWire.Archive::name).toList());
        final AgentWire.Topology currentTopology = serviceRows.topology();
        return disk.stream()
                .map(archive -> {
                    final UpdateDirectory.CataloguedArchive row = catalogue.get(archive.name());
                    return new BackupArchive(
                            archive.name(),
                            archive.bytes(),
                            archive.human(),
                            archive.modified(),
                            archive.partial(),
                            archive.restoresInto(),
                            archive.offsite(),
                            archive.inBackup(),
                            row == null ? null : row.runId(),
                            row == null ? null : row.volume(),
                            row == null ? null : row.stopVerified(),
                            row == null ? null : row.tookMillis(),
                            archive.restoresInto() == null ? null : restoreName(archive.restoresInto()),
                            restoreStops(currentTopology, archive.restoresInto()));
                })
                .toList();
    }

    AgentWire.BackupSummary backupSummary() {
        return agent.backupSummary();
    }

    /**
     * Streams one finished archive from the agent to the browser as a download.
     *
     * @return the upstream {@code Content-Length} in bytes, or {@code null} when absent
     */
    @Nullable
    Long download(final Context ctx, final String name) {
        final WebClient.Stream archive = agent.openArchive(name);
        ctx.contentType("application/octet-stream");
        ctx.header("Content-Disposition", "attachment; filename=\"" + name + "\"");
        if (archive.contentLength() != null) {
            ctx.header("Content-Length", String.valueOf(archive.contentLength()));
        }
        ctx.result(archive.body());
        return archive.contentLength();
    }

    /** Writes the restore request for one finished archive after the caller has typed what it replaces. */
    void restore(final Context ctx, final eu.nordtal.season.common.id.Actor actor) {
        final String name = ctx.pathParam("name");
        final AgentWire.Archive archive = archives().stream()
                .filter(each -> each.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noBackup(name)));
        final String replaces = archive.restoresInto();
        if (replaces == null) {
            throw new RequestRefused(400, ANSWER.backupUnfinished(name));
        }
        final Confirmation body = ctx.bodyAsClass(Confirmation.class);
        final String display = restoreName(replaces);
        if (body == null || !(display.equals(body.confirm()) || replaces.equals(body.confirm()))) {
            throw new RequestRefused(400, ANSWER.confirmRestore(display));
        }
        final boolean backupFirst = "nordtal".equals(replaces) || !Boolean.FALSE.equals(body.backupFirst());
        final eu.nordtal.season.database.update.UpdateRequest written = updates.submit(
                new eu.nordtal.season.database.inbox.StewardRequest.Restore(name, backupFirst ? null : false),
                List.of(),
                actor,
                Duration.ZERO);
        log.info("restore submitted: archive={} request={}", name, written.id());
        Journaling.line(ctx, new JournalDetail.RestoreAsked(written.id(), name));
        ctx.status(202).json(new RestoreAsked(written.id(), written.kind(), name));
    }

    private static final eu.nordtal.season.messages.Messages RESTORE_TEXTS =
            eu.nordtal.season.messages.Messages.load("messages/steward");

    private static @Nullable List<String> restoreStops(
            final AgentWire.Topology topology, final @Nullable String target) {
        if (target == null) {
            return null;
        }
        return "nordtal".equals(target) ? topology.renewed(AgentWire.Renewal.RUN) : topology.usersOf(target);
    }

    private static String restoreName(final String target) {
        if ("nordtal".equals(target)) {
            return target;
        }
        final var texts = StewardTexts.TEXTS.steward();
        final String volume = target.replaceFirst("^(?:[a-z0-9-]+_)?(?:mc-)?", "");
        final boolean plugins = volume.endsWith("-plugins");
        final String service = plugins ? volume.substring(0, volume.length() - "-plugins".length()) : volume;
        final String label = RESTORE_TEXTS.format(
                java.util.Locale.ENGLISH,
                new eu.nordtal.season.messages.MessageRef("steward.service.name", Map.of("service", service)));
        return plugins
                ? RESTORE_TEXTS.format(java.util.Locale.ENGLISH, texts.backups().volumePlugins(label))
                : label;
    }

    /** The answer to {@code POST /api/backups/{name}/restore}. */
    public record RestoreAsked(long id, eu.nordtal.season.database.update.UpdateKind kind, String archive) {}

    /** The body of {@code POST /api/backups/{name}/restore}. */
    public record Confirmation(
            @Nullable String confirm, @Nullable Boolean backupFirst) {}

    /** Returns the service table, the archives and the host numbers that the alerts read. */
    public StackReading stackReading() {
        final ImageResult images = drift().result();
        final List<StackReading.Service> services = serviceRows.readings(images);
        final String registryProblem = images.reached()
                ? null
                : java.util.Objects.requireNonNullElse(images.message(), "the registry did not answer");
        final AgentWire.Topology topology = serviceRows.topology();
        return new StackReading(
                services,
                registryProblem,
                readingArchives(),
                host(),
                topology.backupVolumes(),
                topology.mountedBy(),
                deadPack.get().orElse(null));
    }

    /** Returns the backup archives on disk for alerts, or {@code null} when backup storage cannot be read. */
    private @Nullable List<StackReading.Archive> readingArchives() {
        final List<AgentWire.Archive> disk;
        try {
            disk = agent.archives();
        } catch (final InternalClient.Failure unreachable) {
            log.warn("backup archives unreadable for alerts: cause={}", unreachable.getMessage());
            return null;
        }
        return disk.stream()
                .map(archive -> new StackReading.Archive(
                        archive.name(), archive.modified(), archive.partial(), archive.offsite()))
                .toList();
    }

    /** Returns the pack URL when it has not answered 200 for a minute, else empty. */
    private Optional<String> deadPack(final eu.nordtal.season.database.pack.@Nullable PublishedPackStore packs) {
        if (packs == null) {
            return Optional.empty();
        }
        final String url = PackState.read(packs).url();
        return url == null ? Optional.empty() : packProbe.dead(url);
    }

    /** Returns the disk and memory numbers, or {@code null} when the agent cannot read them. */
    private StackReading.@Nullable Host host() {
        final AgentWire.HostNumbers numbers;
        try {
            numbers = agent.host().numbers();
        } catch (final InternalClient.Failure unreachable) {
            return null;
        }
        return numbers == null
                ? null
                : new StackReading.Host(
                        numbers.diskUsedBytes(),
                        numbers.diskTotalBytes(),
                        numbers.memoryAvailableBytes(),
                        numbers.memoryTotalBytes());
    }

    /** The body of {@code POST /api/services/{name}/console}. */
    public record ConsoleLine(
            @Nullable String command, @Nullable String commandId) {

        public ConsoleLine(final @Nullable String command) {
            this(command, null);
        }
    }

    /** Types one line into a server's console through the agent and returns its handoff receipt. */
    AgentWire.ConsoleReceipt console(
            final String service,
            final String command,
            final eu.nordtal.season.common.id.Actor actor,
            final @Nullable String commandId) {
        return agent.console(service, command, actor, commandId);
    }

    @Override
    public void close() {
        logFollows.close();
    }
}
