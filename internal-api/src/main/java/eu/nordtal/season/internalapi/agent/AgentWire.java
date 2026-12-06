package eu.nordtal.season.internalapi.agent;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import eu.nordtal.season.common.id.Actor;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The routes of steward-agent and their records.
 * A path with {@code {service}} takes a compose service name, one with {@code {id}} a container or job id.
 */
public final class AgentWire {

    /** The compose service name of the agent, which never recreates itself. */
    public static final String SERVICE = "steward-agent";

    public static final int PORT = 8081;

    /** What compose.yml says about every service in any profile: {@link Topology}. */
    public static final String TOPOLOGY = "/api/topology";

    public static final String CONTAINERS = "/api/containers";

    public static final String CONTAINER = CONTAINERS + "/{service}";

    /** Applied gate, routing and presence observations from running proxies: {@link ProxyStatusWire.ProxyStatuses}. */
    public static final String PROXY_STATUS = "/api/proxy-status";

    /** The longest that a run's stop may take: the {@code stop_grace_period}, the kill and its answer. */
    public static final Duration LONGEST_STOP = Duration.ofMinutes(4);

    public static final String IMAGES = "/api/images";

    /** Server-sent events: {@link LogEvent}s, first the backlog, then the live log. */
    public static final String LOGS = CONTAINER + "/logs";

    public static final String LOG_CAPACITY = CONTAINER + "/log-capacity";

    /** POST a {@link ConsoleLine}. The server's answer is in its log, not in the response. */
    public static final String CONSOLE = CONTAINER + "/console";

    /** The host's own numbers and Docker's disk use: {@link Host}. */
    public static final String HOST = "/api/host";

    /** The disk that the volume of one service uses: a {@link Disk}. Slow on purpose. */
    public static final String DISK = "/api/volumes/{service}/disk";

    public static final String BUNDLES = "/api/bundles";

    /**
     * One {@link MessageBundle} with its texts and documents.
     * {@code ?module=} names the plugin; without it the jar is standalone.
     */
    public static final String BUNDLE = BUNDLES + "/{service}";

    /** The descriptor of every jar of ours on the stack: a list of {@link Descriptor}. */
    public static final String DESCRIPTORS = "/api/descriptors";

    /** The sampler's rounds after {@code ?after=} (an ISO instant), oldest first: a list of {@link Round}. */
    public static final String SAMPLES = "/api/samples";

    public static final String BACKUPS = "/api/backups";

    public static final String BACKUP_SUMMARY = BACKUPS + "/summary";

    public static final String BACKUP = BACKUPS + "/{name}";

    /**
     * The newest version of every source against the installed one, flattened for the updates page.
     * Slow on purpose.
     */
    public static final String PLAN = "/api/plan";

    /** Read-only planner preview for stack scope or one {@code ?service=} without side effects. */
    public static final String PLAN_PREVIEW = "/api/plan/preview";

    /** Verifies and reserves an update precondition before Steward enqueues a Web UI update run. */
    public static final String PLAN_PRECONDITIONS = "/api/plan/preconditions";

    /** Binds a reserved update precondition to its queued run id. */
    public static final String PLAN_PRECONDITION_BIND = PLAN_PRECONDITIONS + "/{token}/bind/{runId}";

    /** Releases an unused update precondition reservation. */
    public static final String PLAN_PRECONDITION_RELEASE = PLAN_PRECONDITIONS + "/{token}/release";

    /** Clears a bound update precondition when its queued run is cancelled before execution. */
    public static final String PLAN_PRECONDITION_CLEAR_RUN = PLAN_PRECONDITIONS + "/runs/{runId}/clear";

    /** The plugins that an admin added to one server, and those the network gives. POST adds one. */
    public static final String PLUGINS = "/api/plugins/{name}";

    public static final String PLUGIN_SEARCH = PLUGINS + "/search";

    /** The config files of the plugins on one server that are not Nordtal's: a {@link PluginFiles}. */
    public static final String PLUGIN_FILES = PLUGINS + "/files";

    /** One of those files, named by {@code ?plugin=} and {@code ?path=}: GET reads it, POST saves it. */
    public static final String PLUGIN_FILE = PLUGINS + "/file";

    private AgentWire() {}

    public static String of(final String route, final String value) {
        return route.replaceFirst("\\{[a-z]+}", value);
    }

    /**
     * Every service of compose.yml in file order, as its labels describe it, and what a backup saves.
     *
     * @param backupVolumes the volumes mounted under the agent's backup sources, by the name a snapshot carries
     * @param mountedBy for each of those volumes, the services except the agent that mount the same source
     */
    public record Topology(List<Service> services, List<String> backupVolumes, Map<String, List<String>> mountedBy) {

        public Topology {
            services = List.copyOf(services);
            backupVolumes = List.copyOf(backupVolumes);
            mountedBy = mountedBy == null ? Map.of() : Map.copyOf(mountedBy);
        }

        public Topology(final List<Service> services, final List<String> backupVolumes) {
            this(services, backupVolumes, Map.of());
        }

        public List<String> usersOf(final String volume) {
            return List.copyOf(mountedBy.getOrDefault(volume, List.of()));
        }

        public List<String> stoppedForBackup() {
            return services.stream()
                    .filter(Service::stoppedForBackup)
                    .map(Service::name)
                    .toList();
        }

        /**
         * Returns the Minecraft servers in file order, the proxy first.
         * They are the services with a plugins folder.
         */
        public List<eu.nordtal.season.internalapi.agent.Topology.Service> servers() {
            return services.stream()
                    .map(Service::server)
                    .filter(java.util.Objects::nonNull)
                    .toList();
        }

        public boolean hasPlugins(final String service) {
            return servers().stream().anyMatch(server -> server.name().equals(service));
        }

        public java.util.Optional<String> standbyOf(final String service) {
            return services.stream()
                    .filter(one -> service.equals(one.standbyOf()))
                    .map(Service::name)
                    .findFirst();
        }

        /** Returns every standby in file order, which is the order a swap starts them in. */
        public List<String> standbys() {
            return services.stream()
                    .filter(one -> one.standbyOf() != null)
                    .map(Service::name)
                    .toList();
        }

        public List<String> oneShots() {
            return services.stream().filter(Service::oneShot).map(Service::name).toList();
        }

        public List<String> renewed(final Renewal when) {
            return services.stream()
                    .filter(one -> one.renewal() == when)
                    .map(Service::name)
                    .toList();
        }
    }

    /**
     * Where the network page draws a service and what it is wired to, from four labels of compose.yml.
     *
     * @param section the heading it is grouped under ({@code eu.nordtal.section})
     * @param entry whether players reach it from outside ({@code eu.nordtal.entry})
     * @param reaches the services it sends requests to ({@code eu.nordtal.reaches})
     * @param storesIn the services it keeps its data in ({@code eu.nordtal.stores-in})
     */
    public record Wiring(String section, boolean entry, List<String> reaches, List<String> storesIn) {

        public Wiring {
            reaches = List.copyOf(reaches);
            storesIn = List.copyOf(storesIn);
        }
    }

    /** When a run recreates the container of a service ({@code eu.nordtal.renew}). */
    public enum Renewal {
        /**
         * A run stops the container, recreates it from a newer image and starts it.
         * Applies to every image of ours that a run may stop.
         */
        RUN,
        /** Recreated once everything else is back, for an image that nobody here builds. */
        AFTER,
        /** Recreated last, because the run's report goes through it: postgres. */
        LAST
    }

    /** Which role a service plays in Steward's navigation and overview grouping ({@code eu.nordtal.group}). */
    public enum ServiceGroup {
        @SerializedName("game")
        GAME,
        @SerializedName("network")
        NETWORK,
        @SerializedName("infrastructure")
        INFRASTRUCTURE
    }

    /**
     * One service of compose.yml, as its labels describe it.
     *
     * @param image the image reference after interpolation, or {@code null} for a service that is only built
     * @param console whether a line can be typed into it ({@code eu.nordtal.console})
     * @param stoppedForBackup whether a backup stops it while it saves ({@code eu.nordtal.backup})
     * @param server the server it is ({@code eu.nordtal.server}, {@code eu.nordtal.plugins}), or none
     * @param standbyOf the service it stands in for ({@code eu.nordtal.standby-of}), or none
     * @param renewal when a run recreates it ({@code eu.nordtal.renew}), or never
     * @param wiring where the network page draws it, or none if the page leaves it out
     * @param oneShot whether it runs once and exits (compose's {@code restart} is {@code no})
     * @param secrets the names its own secrets file must hold ({@code eu.nordtal.secrets})
     * @param group the service's group ({@code eu.nordtal.group}), or {@code null} when unset
     */
    public record Service(
            String name,
            @Nullable String image,
            boolean console,
            boolean stoppedForBackup,
            eu.nordtal.season.internalapi.agent.Topology.@Nullable Service server,
            @Nullable String standbyOf,
            @Nullable Renewal renewal,
            @Nullable Wiring wiring,
            boolean oneShot,
            List<String> secrets,
            @Nullable ServiceGroup group) {

        /** A service without an explicit group label. */
        public Service(
                final String name,
                final @Nullable String image,
                final boolean console,
                final boolean stoppedForBackup,
                final eu.nordtal.season.internalapi.agent.Topology.@Nullable Service server,
                final @Nullable String standbyOf,
                final @Nullable Renewal renewal,
                final @Nullable Wiring wiring,
                final boolean oneShot,
                final List<String> secrets) {
            this(name, image, console, stoppedForBackup, server, standbyOf, renewal, wiring, oneShot, secrets, null);
        }

        /** A service whose own secrets file must hold nothing. */
        public Service(
                final String name,
                final @Nullable String image,
                final boolean console,
                final boolean stoppedForBackup,
                final eu.nordtal.season.internalapi.agent.Topology.@Nullable Service server,
                final @Nullable String standbyOf,
                final @Nullable Renewal renewal,
                final @Nullable Wiring wiring,
                final boolean oneShot) {
            this(name, image, console, stoppedForBackup, server, standbyOf, renewal, wiring, oneShot, List.of(), null);
        }

        /** A long-running service that the network page does not draw. */
        public Service(
                final String name,
                final @Nullable String image,
                final boolean console,
                final boolean stoppedForBackup,
                final eu.nordtal.season.internalapi.agent.Topology.@Nullable Service server,
                final @Nullable String standbyOf,
                final @Nullable Renewal renewal) {
            this(name, image, console, stoppedForBackup, server, standbyOf, renewal, null, false);
        }

        /** A service that is no server and no standby, and that no run makes again. */
        public Service(
                final String name,
                final @Nullable String image,
                final boolean console,
                final boolean stoppedForBackup) {
            this(name, image, console, stoppedForBackup, null, null, null);
        }
    }

    /** Whether Docker's healthcheck for a container was read, absent or unreadable during inspection. */
    public enum HealthCheckKind {
        @SerializedName("checked")
        CHECKED,
        @SerializedName("absent")
        ABSENT,
        @SerializedName("unreadable")
        UNREADABLE
    }

    /**
     * Typed health inspection outcome with source timestamps, probe identity and producer ordering.
     *
     * @param kind whether the container's healthcheck was read, absent or unreadable
     * @param status Docker's health word when checked, else {@code null}
     * @param listReadAt when Docker's container list was read
     * @param inspectedAt when container inspection succeeded, {@code null} when unreadable
     * @param probeCompletedAt when the latest completed probe finished, {@code null} if none completed
     * @param probeExitCode exit code of that probe, {@code null} if none completed
     * @param failingStreak consecutive failed probes reported by Docker
     * @param probeSequence monotonic probe completion sequence for this container start, {@code null} if none
     * @param intervalMillis configured healthcheck interval in milliseconds, {@code null} if unset
     * @param timeoutMillis configured healthcheck timeout in milliseconds, {@code null} if unset
     * @param producerGeneration agent process identity that resets on restart
     * @param readSequence monotonic read sequence within {@code producerGeneration}
     */
    public record HealthObservation(
            HealthCheckKind kind,
            @Nullable String status,
            Instant listReadAt,
            @Nullable Instant inspectedAt,
            @Nullable Instant probeCompletedAt,
            @Nullable Integer probeExitCode,
            int failingStreak,
            @Nullable Long probeSequence,
            @Nullable Long intervalMillis,
            @Nullable Long timeoutMillis,
            String producerGeneration,
            long readSequence) {}

    /**
     * One container.
     *
     * @param state Docker's state word, such as {@code running} or {@code exited}
     * @param health Docker's health word, or {@code null} without a healthcheck
     * @param sample the sampler's last reading, or {@code null} while the container is stopped or unread
     * @param digests the registry digests of its image, filled by {@link #CONTAINER} only
     * @param finishedAt when its process last ended, or {@code null} while it runs or if it never ran
     * @param exitCode the exit code of that process, or {@code null} if {@code finishedAt} is {@code null}
     * @param restarts how often the restart policy started it again since it was created
     * @param healthObservation typed health inspection outcome with timestamps and ordering, or {@code null} on older
     *     agents
     */
    public record Container(
            String service,
            String id,
            @Nullable String image,
            @Nullable String imageId,
            String state,
            @Nullable String status,
            @Nullable String health,
            @Nullable String startedAt,
            @Nullable Reading sample,
            @Nullable List<String> digests,
            @Nullable String finishedAt,
            @Nullable Integer exitCode,
            int restarts,
            @Nullable HealthObservation healthObservation) {

        /** Creates a container without a typed health observation. */
        public Container(
                final String service,
                final String id,
                final @Nullable String image,
                final @Nullable String imageId,
                final String state,
                final @Nullable String status,
                final @Nullable String health,
                final @Nullable String startedAt,
                final @Nullable Reading sample,
                final @Nullable List<String> digests,
                final @Nullable String finishedAt,
                final @Nullable Integer exitCode,
                final int restarts) {
            this(
                    service,
                    id,
                    image,
                    imageId,
                    state,
                    status,
                    health,
                    startedAt,
                    sample,
                    digests,
                    finishedAt,
                    exitCode,
                    restarts,
                    null);
        }

        public boolean isRunning() {
            return "running".equalsIgnoreCase(state);
        }
    }

    /** Every container of the project, or the reason that the daemon could not be read. */
    public record Containers(boolean reached, @Nullable String message, List<Container> containers) {}

    /** The memory and CPU of one container at one moment. The CPU is absent until there are two readings. */
    public record Reading(
            Instant at,
            long memoryBytes,
            long memoryLimitBytes,
            @Nullable Double cpuPercent) {}

    /**
     * One event of a log follow.
     *
     * @param event {@code line}, {@code run} (a label above the lines of an earlier run), {@code end} or {@code gone}
     */
    public record LogEvent(
            String event, String data, @Nullable String id) {

        public LogEvent(final String event, final String data) {
            this(event, data, null);
        }
    }

    public record LogCapacity(int lines) {}

    /** A line for a server's console, who typed it and an optional client idempotency id. */
    public record ConsoleLine(
            String command, Actor actor, @Nullable String commandId) {

        public ConsoleLine(final String command, final Actor actor) {
            this(command, actor, null);
        }
    }

    /** Whether tmux handoff of a console command was verified or left uncertain by a transport failure. */
    public enum ConsoleReceiptStatus {
        HANDED_OFF,
        UNCERTAIN
    }

    /** Receipt returned by {@link #CONSOLE} after {@code mc} hands off the line to tmux. */
    public record ConsoleReceipt(
            @Nullable String commandId,
            ConsoleReceiptStatus status,
            String service,
            String containerId,
            @Nullable String startedAt,
            Instant handedOffAt,
            boolean duplicate) {}

    /** The host's memory, CPU, load and disk, and the disk that Docker's images and volumes use. */
    public record Host(
            @Nullable HostNumbers numbers,
            @Nullable String unreadable,
            @Nullable Long imagesBytes,
            @Nullable Long volumesBytes,
            @Nullable String dockerDiskUnreadable) {}

    /** The values of {@code /proc} and the root filesystem. */
    public record HostNumbers(
            double load1,
            int cpus,
            @Nullable Double cpuPercent,
            long memoryTotalBytes,
            long memoryAvailableBytes,
            long diskTotalBytes,
            long diskUsedBytes) {}

    /**
     * One round of the sampler: the host and every running service, each summed over its containers.
     *
     * @param at when the round was taken. A reader asks for rounds after this instant.
     */
    public record Round(Instant at, @Nullable HostNumbers host, Map<String, Reading> services) {}

    /** The size of a volume by {@code du}, or {@code null} if it could not be measured. */
    public record Disk(@Nullable Long bytes) {}

    /**
     * A message bundle before its jar is opened.
     *
     * @param module the plugin's name as its jar is named, or the empty string for a standalone jar
     */
    public record BundleRef(String service, String module) {}

    /**
     * The {@code nordtal-plugin.json} of one jar on one service.
     *
     * @param id the service name under which its groups of settings are published, such as {@code smp}
     * @param editors optional group editor metadata from the plugin descriptor
     */
    public record Descriptor(String service, String id, Map<String, String> editors) {}

    /**
     * One file in the backup directory. A {@code partial} file is being written or was cut off.
     *
     * @param restoresInto the volume that a restore replaces, or the database's name for a dump, typed to confirm
     * @param offsite whether the offsite repository holds a copy
     * @param inBackup whether the volume is still in the backup set
     */
    public record Archive(
            String name,
            long bytes,
            String human,
            Instant modified,
            boolean partial,
            @Nullable String restoresInto,
            boolean offsite,
            boolean inBackup) {}

    /** Whether the archives of the latest complete backup run have been copied offsite. */
    public enum OffsiteStatus {
        @SerializedName("all")
        ALL,
        @SerializedName("partial")
        PARTIAL,
        @SerializedName("none")
        NONE
    }

    /**
     * Summary of the latest complete backup run and the backup volume's local filesystem space.
     *
     * @param latestAt when the newest archive in the latest complete run finished, or {@code null} when none exists
     * @param totalBytes sum of bytes across all archives in that run
     * @param archiveCount number of archives in that run
     * @param offsite whether all, some or none of that run's archives have an offsite copy
     * @param diskUsableBytes usable bytes on the backup filesystem, or {@code null} when unreadable
     * @param diskTotalBytes total bytes on the backup filesystem, or {@code null} when unreadable
     */
    public record BackupSummary(
            @Nullable Instant latestAt,
            long totalBytes,
            int archiveCount,
            OffsiteStatus offsite,
            @Nullable Long diskUsableBytes,
            @Nullable Long diskTotalBytes) {}

    /**
     * The plugins of one server, sorted by name. {@code mounted} is false if the agent cannot see the volume.
     *
     * @param loader {@code paper} or {@code velocity}
     */
    public record Plugins(String service, String loader, String gameVersion, boolean mounted, List<Plugin> plugins) {}

    /** The list a plugin belongs in: built here, given by the network or added by an admin. */
    public enum PluginGroup {
        @SerializedName("nordtal")
        NORDTAL,
        @SerializedName("preinstalled")
        PREINSTALLED,
        @SerializedName("added")
        ADDED
    }

    /**
     * One plugin of a server: a jar on disk, a given plugin that is missing, or an added plugin that is not installed.
     *
     * @param name the title of an added plugin and of any jar Modrinth published, otherwise the jar's filename prefix
     * @param rank the place in its list, before the alphabet
     * @param release the release whose run installed the jar, absent if no run noted it
     * @param dataFolder {@code plugins/<dataFolder>/} from the jar's descriptor, absent if unreadable
     * @param artifact the Modrinth slug of an added plugin, or the artefact id of a given plugin that is not on disk
     * @param addedBy who added an added plugin
     */
    public record Plugin(
            String name,
            PluginGroup group,
            @Nullable Integer rank,
            boolean running,
            boolean removable,
            @Nullable String filePrefix,
            @Nullable String fileName,
            @Nullable String version,
            @Nullable String release,
            @Nullable String dataFolder,
            @Nullable String artifact,
            @Nullable String projectId,
            @Nullable Instant added,
            @Nullable Actor addedBy,
            @Nullable String iconUrl,
            @Nullable String pageUrl,
            List<String> configFiles) {

        public Plugin {
            configFiles = configFiles == null ? List.of() : List.copyOf(configFiles);
        }

        public Plugin released(final @Nullable String installedBy) {
            return new Plugin(
                    name,
                    group,
                    rank,
                    running,
                    removable,
                    filePrefix,
                    fileName,
                    version,
                    installedBy,
                    dataFolder,
                    artifact,
                    projectId,
                    added,
                    addedBy,
                    iconUrl,
                    pageUrl,
                    configFiles);
        }

        public Plugin withConfigFiles(final List<String> files) {
            return new Plugin(
                    name,
                    group,
                    rank,
                    running,
                    removable,
                    filePrefix,
                    fileName,
                    version,
                    release,
                    dataFolder,
                    artifact,
                    projectId,
                    added,
                    addedBy,
                    iconUrl,
                    pageUrl,
                    files);
        }
    }

    /** The config files of one server's foreign plugins, by plugin then path. */
    public record PluginFiles(String service, boolean mounted, List<PluginFile> files) {}

    /**
     * One text config file in {@code plugins/<plugin>/}.
     *
     * @param plugin the data folder, which names the file together with {@code path}
     * @param name the plugin's name where a jar claims the folder, absent for a folder no jar claims
     * @param iconUrl the icon the plugins tab shows, absent without one
     * @param path the path inside the folder, with {@code /} between segments
     */
    public record PluginFile(
            String service,
            String plugin,
            @Nullable String name,
            @Nullable String iconUrl,
            String path,
            long size,
            boolean readable,
            boolean writable) {}

    /** @param revision the fingerprint of {@code text}, which a save names */
    public record PluginFileDocument(PluginFile file, String text, String revision) {}

    /** A save of a whole file, refused when {@code revision} is no longer the file's. */
    public record PluginFileSave(String text, String revision, Actor by) {}

    /** @param restartRequired always true: a save only writes the file, and the server reads it when it starts */
    public record PluginFileSaved(PluginFile file, String revision, boolean restartRequired) {}

    /** Modrinth's hits for one query, filtered to the server's loader and Minecraft version. */
    public record PluginSearch(String service, String loader, String gameVersion, String query, List<PluginHit> hits) {}

    /**
     * One search hit. {@code added} marks a plugin that an admin added to this server.
     * {@code fixed} marks one that the network gives.
     *
     * @param iconUrl a URL on {@code cdn.modrinth.com}, which the browser loads directly
     */
    public record PluginHit(
            String projectId,
            String slug,
            String title,
            @Nullable String description,
            @Nullable String iconUrl,
            String pageUrl,
            long downloads,
            boolean added,
            boolean fixed) {}

    /**
     * What a run would do now: every artefact with its status, and the resolve steps a run would write.
     *
     * @param resolvedAt when the agent asked the sources
     */
    public record Resolve(
            Instant resolvedAt,
            @Nullable String seasonTag,
            boolean seasonPrerelease,
            boolean hasWork,
            boolean hasFailures,
            List<ResolvedChange> changes,
            List<PlannedStep> steps) {}

    /**
     * A step a run of the plan would write, by the names of {@code RunStep}'s kinds, outcomes and reasons.
     *
     * @param service absent for a step of the whole run
     * @param lines the facts of the step in words, as a run's step reads
     */
    public record PlannedStep(
            String step,
            @Nullable String service,
            @Nullable String outcome,
            @Nullable String reason,
            List<Message> lines) {}

    /** A message as data: its key and each value with its kind. A value is the JSON it already is. */
    public record Message(String key, JsonObject args) {}

    /**
     * One artefact in a resolve. An unresolved artefact is unknown, never nothing to do.
     *
     * @param service absent for the resource pack
     * @param held work that a run would not do, because another row of the same service could not be checked
     * @param version the version as its publisher states it, for reading and not for comparing
     * @param fileName the file that would be installed, which is the value compared
     */
    public record ResolvedChange(
            @Nullable String service,
            String artifact,
            String status,
            boolean work,
            boolean failure,
            boolean held,
            @Nullable String installed,
            @Nullable String version,
            @Nullable String fileName,
            @Nullable Message reason) {}

    /**
     * A plugin added to one server, which the next run installs.
     *
     * @param fileName the file that would arrive
     */
    public record PluginAdded(String service, String artifact, String filePrefix, String fileName, String version) {}

    /** The Modrinth project that an admin chose to install, as the browser sends it. Nothing else of it is trusted. */
    public record PluginAsk(
            @Nullable String projectId,
            @Nullable String slug,
            @Nullable String title,
            @Nullable String iconUrl) {}

    /** A plugin to add and who asked. {@code steward} takes the actor from the session, never from the browser. */
    public record AddPlugin(PluginAsk plugin, Actor by) {}

    /** Read-only update planner preview covering artefacts, images, holds, findings, and canonical precondition. */
    public record UpdatePreview(
            List<String> scope,
            Instant evaluatedAt,
            Instant resolvedAt,
            String resolverRevision,
            @Nullable String previewRevision,
            @Nullable String seasonTag,
            boolean seasonPrerelease,
            UpdatePreviewWire.Coverage coverage,
            boolean hasWork,
            boolean hasFailures,
            String precondition,
            List<UpdatePreviewWire.PreviewItem> items,
            List<ResolvedChange> changes,
            List<UpdatePreviewWire.PreviewFinding> findings,
            List<PlannedStep> steps,
            List<UpdatePreviewWire.LocalReplacement> localReplacements) {

        public UpdatePreview {
            scope = scope == null ? List.of() : List.copyOf(scope);
            items = items == null ? List.of() : List.copyOf(items);
            changes = changes == null ? List.of() : List.copyOf(changes);
            findings = findings == null ? List.of() : List.copyOf(findings);
            steps = steps == null ? List.of() : List.copyOf(steps);
            localReplacements = localReplacements == null ? List.of() : List.copyOf(localReplacements);
        }
    }

    /** An answer other than the one asked for: the sentence to show and where it came from. */
    public record Refusal(String error, String where) {}
}
