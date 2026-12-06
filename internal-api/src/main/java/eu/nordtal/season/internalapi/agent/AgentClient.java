package eu.nordtal.season.internalapi.agent;

import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import eu.nordtal.season.common.http.WebClient;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentWire.Archive;
import eu.nordtal.season.internalapi.agent.AgentWire.Container;
import eu.nordtal.season.internalapi.agent.AgentWire.Containers;
import eu.nordtal.season.internalapi.agent.AgentWire.Host;
import eu.nordtal.season.internalapi.agent.AgentWire.Round;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;

/**
 * Every route of {@link AgentWire}, typed.
 * It is the only way that steward reaches Docker and the volumes.
 * It stops no container.
 */
public final class AgentClient {

    /** The time allowed for the registry comparison. */
    private static final Duration IMAGES_WITHIN = Duration.ofMinutes(2);

    /** A resolve asks every source once. */
    private static final Duration PLAN_WITHIN = Duration.ofMinutes(2);

    /** {@code du} on a large world. The agent stops it after half a minute. */
    private static final Duration DISK_WITHIN = Duration.ofSeconds(40);

    private final InternalClient http;

    public AgentClient(final InternalClient http) {
        this.http = http;
    }

    public boolean isReachable() {
        return http.isReachable();
    }

    public AgentWire.Topology topology() {
        return Json.decode(http.get(AgentWire.TOPOLOGY), AgentWire.Topology.class);
    }

    public Containers containers() {
        return Json.decode(http.get(AgentWire.CONTAINERS), Containers.class);
    }

    /** Returns proxy-applied gate, routing and scoped presence observations from steward-agent. */
    public ProxyStatusWire.ProxyStatuses proxyStatuses() {
        return Json.decode(http.get(AgentWire.PROXY_STATUS), ProxyStatusWire.ProxyStatuses.class);
    }

    public Optional<Container> container(final String service) {
        try {
            return Optional.of(Json.decode(http.get(AgentWire.of(AgentWire.CONTAINER, service)), Container.class));
        } catch (final InternalClient.Failure missing) {
            if (missing.status() == 404) {
                return Optional.empty();
            }
            throw missing;
        }
    }

    public Host host() {
        return Json.decode(http.get(AgentWire.HOST), Host.class);
    }

    public List<Round> samples(final @Nullable Instant after) {
        final String query = after == null ? "" : "?after=" + encode(after.toString());
        return Json.decode(http.get(AgentWire.SAMPLES + query), new TypeToken<List<Round>>() {});
    }

    /** Returns the size of the volume of a service by {@code du}, or empty if it has none or could not be measured. */
    public OptionalLong disk(final String service) {
        final Long bytes = Json.decode(
                        http.get(AgentWire.of(AgentWire.DISK, service), DISK_WITHIN), AgentWire.Disk.class)
                .bytes();
        return bytes == null ? OptionalLong.empty() : OptionalLong.of(bytes);
    }

    public List<AgentWire.BundleRef> bundles() {
        return Json.decode(http.get(AgentWire.BUNDLES), new TypeToken<List<AgentWire.BundleRef>>() {});
    }

    public List<AgentWire.Descriptor> descriptors() {
        return Json.decode(http.get(AgentWire.DESCRIPTORS), new TypeToken<List<AgentWire.Descriptor>>() {});
    }

    public MessageBundle bundle(final String service, final String module) {
        return Json.decode(http.get(bundlePath(service, module)), MessageBundle.class);
    }

    private static String bundlePath(final String service, final String module) {
        return AgentWire.of(AgentWire.BUNDLE, encode(service)) + (module.isEmpty() ? "" : "?module=" + encode(module));
    }

    public List<Archive> archives() {
        return Json.decode(http.get(AgentWire.BACKUPS), new TypeToken<List<Archive>>() {});
    }

    public AgentWire.BackupSummary backupSummary() {
        return Json.decode(http.get(AgentWire.BACKUP_SUMMARY), AgentWire.BackupSummary.class);
    }

    /** Opens one finished archive stream together with its upstream {@code Content-Length} if present. */
    public WebClient.Stream openArchive(final String name) {
        return http.openStream(AgentWire.of(AgentWire.BACKUP, encode(name)), "application/octet-stream");
    }

    public int logCapacity(final String service, final int max) {
        return Json.decode(
                        http.get(AgentWire.of(AgentWire.LOG_CAPACITY, service) + "?max=" + max),
                        AgentWire.LogCapacity.class)
                .lines();
    }

    /**
     * Opens the log of one service as events, the backlog first. The caller reads it on its own thread and closes it.
     *
     * @param tail how many lines of backlog, or {@code all}
     * @param since an instant or a Docker duration, or {@code null} for no lower bound
     */
    public LogFollow logs(final String service, final String tail, final @Nullable String since) {
        return logs(service, tail, since, null, null);
    }

    /** Opens the log of one service with optional stream generation and occurrence cursor for verified replay. */
    public LogFollow logs(
            final String service,
            final String tail,
            final @Nullable String since,
            final @Nullable String generation,
            final @Nullable String cursor) {
        final StringBuilder query = new StringBuilder("?tail=").append(encode(tail));
        if (since != null && !since.isBlank()) {
            query.append("&since=").append(encode(since));
        }
        if (generation != null && !generation.isBlank()) {
            query.append("&generation=").append(encode(generation));
        }
        if (cursor != null && !cursor.isBlank()) {
            query.append("&cursor=").append(encode(cursor));
        }
        return new LogFollow(http.stream(AgentWire.of(AgentWire.LOGS, service) + query, "text/event-stream"));
    }

    /**
     * Types one line into a server's console. The answer appears in that server's log.
     *
     * @param actor who typed it
     */
    public AgentWire.ConsoleReceipt console(final String service, final String command, final Actor actor) {
        return console(service, command, actor, null);
    }

    /** Types one line into a server's console with an optional idempotency {@code commandId}. */
    public AgentWire.ConsoleReceipt console(
            final String service, final String command, final Actor actor, final @Nullable String commandId) {
        final String answer = http.post(
                AgentWire.of(AgentWire.CONSOLE, service),
                Json.encode(new AgentWire.ConsoleLine(command, actor, commandId)));
        return Json.decode(answer, AgentWire.ConsoleReceipt.class);
    }

    public RuntimeResult runtime() {
        final Containers all;
        try {
            all = containers();
        } catch (final InternalClient.Failure unreachable) {
            return RuntimeResult.unreachable(sentence(unreachable));
        }
        if (!all.reached()) {
            return RuntimeResult.unreachable(String.valueOf(all.message()));
        }
        return RuntimeResult.of(all.containers().stream()
                .map(container -> new ServiceRuntime(
                        container.service(),
                        container.id(),
                        container.state(),
                        container.health(),
                        container.restarts()))
                .toList());
    }

    public ImageResult images() {
        try {
            return Json.decode(http.get(AgentWire.IMAGES, IMAGES_WITHIN), ImageResult.class);
        } catch (final InternalClient.Failure unreachable) {
            return ImageResult.unreachable(sentence(unreachable));
        }
    }

    public AgentWire.Resolve plan() {
        return Json.decode(http.get(AgentWire.PLAN, PLAN_WITHIN), AgentWire.Resolve.class);
    }

    /** Evaluates the read-only update preview for whole-stack scope or one validated service. */
    public AgentWire.UpdatePreview planPreview(final @Nullable String service) {
        final String query = service == null || service.isBlank() ? "" : "?service=" + encode(service);
        try {
            return Json.decode(http.get(AgentWire.PLAN_PREVIEW + query, PLAN_WITHIN), AgentWire.UpdatePreview.class);
        } catch (final InternalClient.Failure missing) {
            throw translateUnsupportedPlanner(missing);
        }
    }

    /** Evaluates the read-only update preview for a list of services, empty for whole-stack scope. */
    public AgentWire.UpdatePreview planPreview(final List<String> scope) {
        if (scope.isEmpty()) {
            return planPreview((String) null);
        }
        final StringBuilder query = new StringBuilder();
        for (int i = 0; i < scope.size(); i++) {
            query.append(i == 0 ? "?service=" : "&service=").append(encode(scope.get(i)));
        }
        try {
            return Json.decode(http.get(AgentWire.PLAN_PREVIEW + query, PLAN_WITHIN), AgentWire.UpdatePreview.class);
        } catch (final InternalClient.Failure missing) {
            throw translateUnsupportedPlanner(missing);
        }
    }

    /** Verifies a reviewed precondition against a fresh plan and reserves it before enqueue. */
    public UpdatePreviewWire.PreconditionResult reservePrecondition(final UpdatePreviewWire.PreconditionCheck check) {
        try {
            return Json.decode(
                    http.post(AgentWire.PLAN_PRECONDITIONS, Json.encode(check), PLAN_WITHIN),
                    UpdatePreviewWire.PreconditionResult.class);
        } catch (final InternalClient.Failure missing) {
            throw translateUnsupportedPlanner(missing);
        }
    }

    private static InternalClient.Failure translateUnsupportedPlanner(final InternalClient.Failure failure) {
        if (failure.status() == 404) {
            return InternalClient.Failure.ofStatus(
                    failure.where(),
                    503,
                    "steward-agent does not support update previews yet. Update steward-agent and try again.");
        }
        return failure;
    }

    /** Binds a previously reserved precondition token to its enqueued run id. */
    public void bindPrecondition(final String token, final long runId) {
        final String path = AgentWire.PLAN_PRECONDITION_BIND
                .replace("{token}", encode(token))
                .replace("{runId}", Long.toString(runId));
        http.post(path, "{}");
    }

    /** Releases a precondition reservation when enqueue failed before creating a run. */
    public void releasePrecondition(final String token) {
        http.post(AgentWire.of(AgentWire.PLAN_PRECONDITION_RELEASE, encode(token)), "{}");
    }

    /** Clears a bound precondition for a run cancelled before execution. */
    public void clearPreconditionRun(final long runId) {
        http.post(AgentWire.PLAN_PRECONDITION_CLEAR_RUN.replace("{runId}", Long.toString(runId)), "{}");
    }

    public AgentWire.Plugins plugins(final String service) {
        return Json.decode(http.get(AgentWire.of(AgentWire.PLUGINS, encode(service))), AgentWire.Plugins.class);
    }

    /** Modrinth's hits for {@code query} on one server. */
    public AgentWire.PluginSearch searchPlugins(final String service, final String query) {
        return Json.decode(
                http.get(AgentWire.of(AgentWire.PLUGIN_SEARCH, encode(service)) + "?q=" + encode(query)),
                AgentWire.PluginSearch.class);
    }

    /** Adds a plugin to one server. The next update run installs it. */
    public AgentWire.PluginAdded addPlugin(final String service, final AgentWire.AddPlugin plugin) {
        return Json.decode(
                http.post(AgentWire.of(AgentWire.PLUGINS, encode(service)), Json.encode(plugin)),
                AgentWire.PluginAdded.class);
    }

    public AgentWire.PluginFiles pluginFiles(final String service) {
        return Json.decode(
                http.get(AgentWire.of(AgentWire.PLUGIN_FILES, encode(service))), AgentWire.PluginFiles.class);
    }

    public AgentWire.PluginFileDocument pluginFile(final String service, final String plugin, final String path) {
        return Json.decode(http.get(pluginFileRoute(service, plugin, path)), AgentWire.PluginFileDocument.class);
    }

    /** Writes one plugin file. A revision that is no longer the file's fails with 409. */
    public AgentWire.PluginFileSaved savePluginFile(
            final String service, final String plugin, final String path, final AgentWire.PluginFileSave save) {
        return Json.decode(
                http.post(pluginFileRoute(service, plugin, path), Json.encode(save)), AgentWire.PluginFileSaved.class);
    }

    private static String pluginFileRoute(final String service, final String plugin, final String path) {
        return AgentWire.of(AgentWire.PLUGIN_FILE, encode(service)) + "?plugin=" + encode(plugin) + "&path="
                + encode(path);
    }

    /** Returns the sentence of the failure: the agent's own words, or else the client's. */
    public static String sentence(final InternalClient.Failure failure) {
        return refusal(failure).map(AgentWire.Refusal::error).orElseGet(() -> {
            final String body = failure.body();
            return body == null || body.isBlank()
                    ? String.valueOf(failure.getMessage())
                    : failure.getMessage() + ": " + body;
        });
    }

    public static Optional<AgentWire.Refusal> refusal(final InternalClient.Failure failure) {
        final String body = failure.body();
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            final AgentWire.Refusal refusal = Json.decode(body, AgentWire.Refusal.class);
            return refusal != null && refusal.error() != null && refusal.where() != null
                    ? Optional.of(refusal)
                    : Optional.empty();
        } catch (final JsonParseException notJson) {
            return Optional.empty();
        }
    }

    private static String encode(final String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
