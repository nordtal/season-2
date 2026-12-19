package eu.nordtal.season.stewardagent.docker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.json.Json;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Docker Engine API, as far as Steward needs it.
 *
 * Only {@link #stop}, {@link #start} and {@link #exec} write; creating a container is {@code steward-agent}'s alone.
 */
public final class Docker {

    private static final Logger log = LoggerFactory.getLogger(Docker.class);

    /** Compose writes these labels on every container it creates. */
    private static final String LABEL_PROJECT = "com.docker.compose.project";

    private static final String LABEL_SERVICE = "com.docker.compose.service";

    /** {@code True} on a container {@code compose run} made, which is no service's container. */
    private static final String LABEL_ONEOFF = "com.docker.compose.oneoff";

    /** The hash of the service definition when compose made this container. */
    private static final String LABEL_CONFIG_HASH = "com.docker.compose.config-hash";

    /** How long past the grace a stop is waited for: the kill and its answer. */
    static final Duration KILL_MARGIN = Duration.ofSeconds(15);

    /** Docker's grace for a container created without {@code stop_grace_period}. */
    static final int DEFAULT_STOP_TIMEOUT = 10;

    /** The default time an exec may take before the connection closes, so a hang becomes a {@link DockerException}. */
    static final Duration EXEC_DEADLINE = Duration.ofSeconds(15);

    /** The daemon answers a prune only when done. */
    private static final Duration PRUNE_DEADLINE = Duration.ofMinutes(10);

    /**
     * {@code {"dangling":["false"]}} URL-encoded: unused tagged images too, as {@code docker image prune -a}.
     */
    private static final String PRUNE_ALL_UNUSED = "%7B%22dangling%22%3A%5B%22false%22%5D%7D";

    private final DockerSocket socket;

    public Docker(final DockerSocket socket) {
        this.socket = socket;
    }

    public boolean isReachable() {
        return socket.isReachable();
    }

    /**
     * Returns every container of one compose project, running or not, without {@code compose run} one-offs.
     */
    public List<Container> containers(final String project) {
        final JsonArray array = Json.decode(socket.send("GET", "/containers/json?all=1", null), JsonArray.class);
        final List<Container> containers = new ArrayList<>();
        for (final JsonElement element : array) {
            final JsonObject json = element.getAsJsonObject();
            final JsonObject labels = json.has("Labels") && json.get("Labels").isJsonObject()
                    ? json.getAsJsonObject("Labels")
                    : new JsonObject();
            if (!project.equals(string(labels, LABEL_PROJECT)) || "True".equals(string(labels, LABEL_ONEOFF))) {
                continue;
            }
            containers.add(new Container(
                    id(json),
                    string(labels, LABEL_SERVICE),
                    firstName(json),
                    string(json, "Image"),
                    string(json, "ImageID"),
                    string(json, "State"),
                    string(json, "Status"),
                    string(labels, LABEL_CONFIG_HASH)));
        }
        return containers;
    }

    public Optional<String> running(final String project, final String service) {
        return containers(project).stream()
                .filter(container -> service.equals(container.service()) && container.isRunning())
                .map(Container::id)
                .findFirst();
    }

    /** Returns the latest container for {@code service} regardless of running state, preferring a running one. */
    public Optional<Container> latest(final String project, final String service) {
        Container fallback = null;
        for (final Container container : containers(project)) {
            if (!service.equals(container.service())) {
                continue;
            }
            if (container.isRunning()) {
                return Optional.of(container);
            }
            if (fallback == null) {
                fallback = container;
            }
        }
        return Optional.ofNullable(fallback);
    }

    /** Returns whether a container of this name runs. Unknown to the daemon gives {@code false}. */
    public boolean isRunning(final String name) {
        try {
            final JsonObject json =
                    Json.decode(socket.send("GET", "/containers/" + name + "/json", null), JsonObject.class);
            final JsonObject state = json.getAsJsonObject("State");
            return state != null && state.has("Running") && state.get("Running").getAsBoolean();
        } catch (final DockerException failure) {
            if (failure.status() == 404) {
                return false;
            }
            throw failure;
        }
    }

    /** Returns health, start time and TTY of one container. The TTY decides the log framing. */
    public Inspection inspect(final String id) {
        final JsonObject json = Json.decode(socket.send("GET", "/containers/" + id + "/json", null), JsonObject.class);
        final JsonObject state = json.getAsJsonObject("State");
        final JsonObject config = json.getAsJsonObject("Config");
        final JsonObject healthObj =
                state != null && state.has("Health") && state.get("Health").isJsonObject()
                        ? state.getAsJsonObject("Health")
                        : null;
        final String health = healthObj == null ? null : string(healthObj, "Status");
        final JsonObject healthConfig = config != null
                        && config.has("Healthcheck")
                        && config.get("Healthcheck").isJsonObject()
                ? config.getAsJsonObject("Healthcheck")
                : null;
        final boolean hasHealthcheck = hasHealthcheck(healthConfig, health);
        final int failingStreak = healthObj != null
                        && healthObj.has("FailingStreak")
                        && !healthObj.get("FailingStreak").isJsonNull()
                ? healthObj.get("FailingStreak").getAsInt()
                : 0;
        final @Nullable ProbeResult lastProbe = lastProbe(healthObj);
        final @Nullable Long intervalMillis = nanosToMillis(healthConfig, "Interval");
        final @Nullable Long timeoutMillis = nanosToMillis(healthConfig, "Timeout");
        final String name = string(json, "Name");
        return new Inspection(
                id(json),
                name == null ? null : name.replaceFirst("^/", ""),
                config == null ? null : string(config, "Image"),
                string(json, "Image"),
                state == null ? null : string(state, "Status"),
                health,
                state == null ? null : string(state, "StartedAt"),
                state == null ? null : ended(string(state, "FinishedAt")),
                config != null && config.has("Tty") && config.get("Tty").getAsBoolean(),
                config != null
                                && config.has("StopTimeout")
                                && !config.get("StopTimeout").isJsonNull()
                        ? config.get("StopTimeout").getAsInt()
                        : DEFAULT_STOP_TIMEOUT,
                state != null && state.has("ExitCode") && !state.get("ExitCode").isJsonNull()
                        ? state.get("ExitCode").getAsInt()
                        : -1,
                repoDigests(string(json, "Image")),
                json.has("RestartCount") && !json.get("RestartCount").isJsonNull()
                        ? json.get("RestartCount").getAsInt()
                        : 0,
                hasHealthcheck,
                failingStreak,
                lastProbe,
                intervalMillis,
                timeoutMillis);
    }

    private static boolean hasHealthcheck(
            final @Nullable JsonObject healthConfig, final @Nullable String healthStatus) {
        if (healthConfig != null
                && healthConfig.has("Test")
                && healthConfig.get("Test").isJsonArray()) {
            final JsonArray test = healthConfig.getAsJsonArray("Test");
            if (!test.isEmpty() && !"NONE".equalsIgnoreCase(test.get(0).getAsString())) {
                return true;
            }
        }
        return healthStatus != null && !healthStatus.isBlank() && !"none".equalsIgnoreCase(healthStatus);
    }

    private static @Nullable ProbeResult lastProbe(final @Nullable JsonObject healthObj) {
        if (healthObj == null || !healthObj.has("Log") || !healthObj.get("Log").isJsonArray()) {
            return null;
        }
        final JsonArray entries = healthObj.getAsJsonArray("Log");
        for (int i = entries.size() - 1; i >= 0; i--) {
            final JsonElement element = entries.get(i);
            if (!element.isJsonObject()) {
                continue;
            }
            final JsonObject entry = element.getAsJsonObject();
            final java.time.@Nullable Instant endedAt = parseInstant(ended(string(entry, "End")));
            if (endedAt == null) {
                continue;
            }
            final java.time.@Nullable Instant startedAt = parseInstant(ended(string(entry, "Start")));
            final int exitCode = entry.has("ExitCode") && !entry.get("ExitCode").isJsonNull()
                    ? entry.get("ExitCode").getAsInt()
                    : -1;
            return new ProbeResult(startedAt, endedAt, exitCode);
        }
        return null;
    }

    private static @Nullable Long nanosToMillis(final @Nullable JsonObject json, final String key) {
        final long nanos = number(json, key);
        return nanos > 0 ? nanos / 1_000_000L : null;
    }

    private static java.time.@Nullable Instant parseInstant(final @Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return java.time.Instant.parse(value.trim());
        } catch (final java.time.format.DateTimeParseException ignored) {
            return null;
        }
    }

    /**
     * One sample of CPU and memory, which takes about a second since the daemon measures a real delta.
     *
     * Memory excludes {@code inactive_file}, as {@code docker stats} does, and its limit is the whole host's.
     */
    public Stats stats(final String id) {
        final JsonObject json =
                Json.decode(socket.send("GET", "/containers/" + id + "/stats?stream=false", null), JsonObject.class);

        final JsonObject memory = json.getAsJsonObject("memory_stats");
        long usage = 0;
        long limit = 0;
        if (memory != null) {
            usage = number(memory, "usage");
            limit = number(memory, "limit");
            final JsonObject detail =
                    memory.has("stats") && memory.get("stats").isJsonObject() ? memory.getAsJsonObject("stats") : null;
            if (detail != null && detail.has("inactive_file")) {
                usage = Math.max(0, usage - number(detail, "inactive_file"));
            }
        }
        return new Stats(usage, limit, cpuPercent(json));
    }

    /** CPU as a share of the whole machine, Docker's formula, so it exceeds 100 % on several cores. */
    private static OptionalDouble cpuPercent(final JsonObject json) {
        final JsonObject cpu = json.getAsJsonObject("cpu_stats");
        final JsonObject previous = json.getAsJsonObject("precpu_stats");
        if (cpu == null || previous == null) {
            return OptionalDouble.empty();
        }
        final JsonObject usage = cpu.getAsJsonObject("cpu_usage");
        final JsonObject previousUsage = previous.getAsJsonObject("cpu_usage");
        if (usage == null || previousUsage == null) {
            return OptionalDouble.empty();
        }
        final long containerDelta = number(usage, "total_usage") - number(previousUsage, "total_usage");
        final long systemDelta = number(cpu, "system_cpu_usage") - number(previous, "system_cpu_usage");
        if (systemDelta <= 0 || containerDelta < 0) {
            // A first reading, or a counter that went backwards; empty draws as a gap, zero would be a lie.
            return OptionalDouble.empty();
        }
        final long cpus = Math.max(1, number(cpu, "online_cpus"));
        return OptionalDouble.of(containerDelta * 100.0 / systemDelta * cpus);
    }

    /**
     * Returns the log stream. The caller closes it, which ends a follow.
     *
     * @param since Unix timestamp in seconds (optional fractional nanoseconds) or RFC3339 instant converted to Unix
     *     seconds; empty for everything Docker still has
     * @param tail how many lines to start with, or {@code "all"}
     */
    public DockerSocket.Stream logs(
            final String id, final boolean follow, final String tail, final @Nullable String since) {
        final StringBuilder path = new StringBuilder("/containers/")
                .append(id)
                .append("/logs?stdout=1&stderr=1&timestamps=1")
                .append("&follow=")
                .append(follow ? "1" : "0")
                .append("&tail=")
                .append(encode(tail));
        final @Nullable String unixSince = toUnixSeconds(since);
        if (unixSince != null) {
            path.append("&since=").append(encode(unixSince));
        }
        return socket.stream("GET", path.toString(), null);
    }

    /**
     * Converts an RFC3339 instant or Unix seconds string to Docker's Unix seconds format.
     * Returns {@code null} for null or blank input.
     */
    public static @Nullable String toUnixSeconds(final @Nullable String since) {
        if (since == null || since.isBlank()) {
            return null;
        }
        final String trimmed = since.trim();
        try {
            final java.time.Instant parsed = java.time.Instant.parse(trimmed);
            final int nanos = parsed.getNano();
            return nanos == 0
                    ? String.valueOf(parsed.getEpochSecond())
                    : String.format(java.util.Locale.ROOT, "%d.%09d", parsed.getEpochSecond(), nanos);
        } catch (final java.time.format.DateTimeParseException notIso) {
            return trimmed;
        }
    }

    /** Returns the last {@code tail} lines and never follows. */
    public List<String> recentLines(final String id, final int tail, final boolean multiplexed) {
        if (tail <= 0) {
            return List.of();
        }
        final List<String> lines = new ArrayList<>();
        collect(id, tail, multiplexed, lines::add);
        return lines;
    }

    private void collect(final String id, final int tail, final boolean multiplexed, final Consumer<String> line) {
        try (DockerSocket.Stream stream = logs(id, false, String.valueOf(tail), null)) {
            LogFrames.read(stream.body(), multiplexed, line);
        } catch (IOException e) {
            throw new DockerException("reading the log of " + id, e);
        }
    }

    /**
     * The digest the registry has for this exact reference, resolved remotely by the daemon.
     *
     * Empty when that cannot be answered, which never counts as current.
     */
    public Optional<String> registryDigest(final String imageRef) {
        try {
            final JsonObject json = Json.decode(
                    socket.send("GET", "/distribution/" + encodePath(imageRef) + "/json", null), JsonObject.class);
            final JsonObject descriptor = json.getAsJsonObject("Descriptor");
            return Optional.ofNullable(descriptor == null ? null : string(descriptor, "digest"));
        } catch (DockerException e) {
            log.debug("registry digest missing: image={}", imageRef, e);
            return Optional.empty();
        }
    }

    /** The digests a local image carries, as {@code repo@sha256:...}. */
    public List<String> repoDigests(final @Nullable String imageId) {
        if (imageId == null || imageId.isBlank()) {
            return List.of();
        }
        try {
            final JsonObject json =
                    Json.decode(socket.send("GET", "/images/" + encodePath(imageId) + "/json", null), JsonObject.class);
            final JsonArray digests = json.getAsJsonArray("RepoDigests");
            if (digests == null) {
                return List.of();
            }
            final List<String> all = new ArrayList<>();
            digests.forEach(element -> all.add(element.getAsString()));
            return all;
        } catch (DockerException e) {
            log.debug("repo digests missing: image={}", imageId, e);
            return List.of();
        }
    }

    /** Whether the daemon's store holds {@code imageRef}, by name or id, without asking any registry. */
    public boolean hasImage(final String imageRef) {
        return imageIdentity(imageRef).isPresent();
    }

    /**
     * Returns the record of the daemon about one local image: its digests and whether it was built here.
     *
     * @return empty when the image is gone from the store, as after a rebuild of its tag
     */
    public Optional<ImageIdentity> imageIdentity(final @Nullable String imageRef) {
        if (imageRef == null || imageRef.isBlank()) {
            return Optional.empty();
        }
        try {
            final JsonObject json = Json.decode(
                    socket.send("GET", "/images/" + encodePath(imageRef) + "/json", null), JsonObject.class);
            final JsonArray digests = json.getAsJsonArray("RepoDigests");
            final List<String> all = new ArrayList<>();
            if (digests != null) {
                digests.forEach(element -> all.add(element.getAsString()));
            }
            final JsonObject identity = json.getAsJsonObject("Identity");
            final boolean builtLocally = identity != null
                    && identity.has("Build")
                    && identity.get("Build").isJsonArray()
                    && !identity.getAsJsonArray("Build").isEmpty();
            return Optional.of(new ImageIdentity(all, builtLocally));
        } catch (DockerException e) {
            log.debug("image record missing: image={}", imageRef, e);
            return Optional.empty();
        }
    }

    /**
     * Stops a container and returns once it is down. Docker answers only after a kill, so the wait is longer.
     */
    public void stop(final String id, final int secondsBeforeKill) {
        socket.send(
                "POST",
                "/containers/" + id + "/stop?t=" + secondsBeforeKill,
                null,
                java.time.Duration.ofSeconds(secondsBeforeKill).plus(KILL_MARGIN));
    }

    public void start(final String id) {
        socket.send("POST", "/containers/" + id + "/start", null);
    }

    /**
     * Copies one regular file out of a container into {@code target}, which the daemon sends as a one-entry tar.
     *
     * @throws IOException if the stream ends early or the entry is not a regular file
     */
    public void copyOut(final String id, final String path, final java.nio.file.Path target) throws IOException {
        final String query = URLEncoder.encode(path, StandardCharsets.UTF_8);
        try (DockerSocket.Stream stream = socket.stream("GET", "/containers/" + id + "/archive?path=" + query, null)) {
            Tar.firstFile(stream.body(), target);
        }
    }

    /**
     * Copies one regular file out of an image on this host, through a container made for it and removed again.
     *
     * @throws IOException if the file is not in the image or the copy breaks off
     */
    public void copyOutOfImage(final String imageRef, final String path, final java.nio.file.Path target)
            throws IOException {
        final JsonObject request = new JsonObject();
        request.addProperty("Image", imageRef);
        final JsonObject created =
                Json.decode(socket.send("POST", "/containers/create", Json.encode(request)), JsonObject.class);
        final String id = string(created, "Id");
        if (id == null) {
            throw new IOException("the daemon made no container from " + imageRef);
        }
        try {
            copyOut(id, path, target);
        } finally {
            socket.send("DELETE", "/containers/" + id + "?force=1", null);
        }
    }

    /** Runs a command from an argument list, never a shell, in a container and collects its output. */
    public ExecResult exec(final String id, final List<String> command) {
        return exec(id, command, null, EXEC_DEADLINE);
    }

    /** Runs the command as the named user with the default exec deadline. */
    public ExecResult exec(final String id, final List<String> command, final @Nullable String user) {
        return exec(id, command, user, EXEC_DEADLINE);
    }

    /** Runs the command as the named user, failing if it does not finish within {@code deadline}. */
    public ExecResult exec(
            final String id, final List<String> command, final @Nullable String user, final Duration deadline) {
        Objects.requireNonNull(deadline, "deadline");
        if (!deadline.isPositive()) {
            throw new IllegalArgumentException("exec deadline must be positive: " + deadline);
        }
        final String execId = createExec(id, command, user);
        final JsonObject start = new JsonObject();
        start.addProperty("Detach", false);
        start.addProperty("Tty", false);

        final StringBuilder output = new StringBuilder();
        try (DockerSocket.Stream stream =
                socket.stream("POST", "/exec/" + execId + "/start", Json.encode(start), deadline)) {
            // Always multiplexed: Tty was false above.
            LogFrames.read(stream.body(), true, line -> output.append(line).append('\n'));
        } catch (final IOException | DockerException failure) {
            throw execFailure(id, execId, deadline, failure);
        }

        // The exit code is a second request; without it a failed command looks like a quiet one.
        final JsonObject finished =
                Json.decode(socket.send("GET", "/exec/" + execId + "/json", null), JsonObject.class);
        final int exitCode =
                finished.has("ExitCode") && !finished.get("ExitCode").isJsonNull()
                        ? finished.get("ExitCode").getAsInt()
                        : -1;
        return new ExecResult(exitCode, output.toString());
    }

    private String createExec(final String id, final List<String> command, final @Nullable String user) {
        final JsonObject request = new JsonObject();
        request.addProperty("AttachStdout", true);
        request.addProperty("AttachStderr", true);
        request.addProperty("Tty", false);
        if (user != null && !user.isBlank()) {
            request.addProperty("User", user);
        }
        final JsonArray argv = new JsonArray();
        command.forEach(argv::add);
        request.add("Cmd", argv);
        final JsonObject created =
                Json.decode(socket.send("POST", "/containers/" + id + "/exec", Json.encode(request)), JsonObject.class);
        final String execId = string(created, "Id");
        if (execId == null) {
            throw new DockerException("docker created no exec for " + id);
        }
        return execId;
    }

    private DockerException execFailure(
            final String containerId, final String execId, final Duration deadline, final Exception failure) {
        try {
            final JsonObject state =
                    Json.decode(socket.send("GET", "/exec/" + execId + "/json", null), JsonObject.class);
            if (state.has("Running") && state.get("Running").getAsBoolean()) {
                final long pid = number(state, "Pid");
                log.warn(
                        "docker exec still running after failure: container={} exec={} pid={} deadline={}",
                        containerId,
                        execId,
                        pid,
                        deadline);
                return new DockerException(
                        "exec in " + containerId + " did not finish within " + deadline + " (pid " + pid + ")",
                        failure);
            }
        } catch (final RuntimeException ignored) {
            // Inspecting after a socket failure is best effort and must not hide the original cause.
        }
        return failure instanceof DockerException dockerFailure
                ? dockerFailure
                : new DockerException("reading the answer of exec in " + containerId, failure);
    }

    /** The result of a command. An empty {@code output} with code 0 is success. */
    public record ExecResult(int exitCode, String output) {

        public boolean ok() {
            return exitCode == 0;
        }
    }

    /**
     * Deletes every image no container uses, then the unreferenced build cache.
     *
     * @return the number of deleted images, each listed before by id and size, and the bytes both freed
     */
    public Pruned prune() {
        final Map<String, Long> sizes = new HashMap<>();
        for (final JsonElement listed : Json.decode(socket.send("GET", "/images/json", null), JsonArray.class)) {
            final JsonObject image = listed.getAsJsonObject();
            sizes.put(image.get("Id").getAsString(), image.get("Size").getAsLong());
        }
        final JsonObject images = Json.decode(
                socket.send("POST", "/images/prune?filters=" + PRUNE_ALL_UNUSED, null, PRUNE_DEADLINE),
                JsonObject.class);
        final JsonObject cache =
                Json.decode(socket.send("POST", "/build/prune", null, PRUNE_DEADLINE), JsonObject.class);
        int deleted = 0;
        final Map<String, Long> removed = new LinkedHashMap<>();
        final JsonArray gone = images.getAsJsonArray("ImagesDeleted");
        if (gone != null) {
            for (final JsonElement entry : gone) {
                if (entry.isJsonObject() && entry.getAsJsonObject().has("Deleted")) {
                    deleted++;
                    final String id = entry.getAsJsonObject().get("Deleted").getAsString();
                    // Layers of an image are deleted too, but only an image from the list has a size of its own.
                    if (sizes.containsKey(id)) {
                        removed.put(id, sizes.get(id));
                    }
                }
            }
        }
        final long cacheBytes = reclaimed(cache);
        return new Pruned(deleted, removed, reclaimed(images) + cacheBytes, cacheBytes);
    }

    /**
     * What {@link #prune} removed.
     *
     * @param removed the listed images by id with their size
     * @param cacheBytes the part of {@code freedBytes} the build cache freed
     */
    public record Pruned(int images, Map<String, Long> removed, long freedBytes, long cacheBytes) {}

    private static long reclaimed(final JsonObject answer) {
        final JsonElement bytes = answer.get("SpaceReclaimed");
        return bytes == null || bytes.isJsonNull() ? 0 : bytes.getAsLong();
    }

    public DiskUsage diskUsage() {
        final JsonObject json = Json.decode(socket.send("GET", "/system/df", null), JsonObject.class);
        return new DiskUsage(
                sum(json, "Images", "Size"),
                sum(json, "Volumes", "UsageData", "Size"),
                sum(json, "Containers", "SizeRw"));
    }

    /**
     * One container as the list shows it. {@code service} is null for anything not from compose.
     *
     * @param configHash compose's hash of the definition the container was made from, null for anything else
     */
    public record Container(
            String id,
            @Nullable String service,
            @Nullable String name,
            @Nullable String image,
            @Nullable String imageId,
            @Nullable String state,
            @Nullable String status,
            @Nullable String configHash) {

        public boolean isRunning() {
            return "running".equalsIgnoreCase(state);
        }
    }

    /** One completed health probe from Docker's {@code State.Health.Log}. */
    public record ProbeResult(
            java.time.@Nullable Instant startedAt, java.time.@Nullable Instant endedAt, int exitCode) {}

    /**
     * One container in full. The drift check compares {@code repoDigests}.
     *
     * @param finishedAt when its process last ended, {@code null} when it never did
     * @param stopTimeout the seconds Docker waits before a kill, which compose sets from {@code stop_grace_period}
     * @param exitCode what the process exited with, or {@code -1}; {@code 137} is SIGKILL after a stop timed out
     * @param restartCount how often the restart policy started it again since it was created
     */
    public record Inspection(
            String id,
            @Nullable String name,
            @Nullable String image,
            @Nullable String imageId,
            @Nullable String state,
            @Nullable String health,
            @Nullable String startedAt,
            @Nullable String finishedAt,
            boolean tty,
            int stopTimeout,
            int exitCode,
            List<String> repoDigests,
            int restartCount,
            boolean hasHealthcheck,
            int failingStreak,
            @Nullable ProbeResult lastProbe,
            @Nullable Long healthIntervalMillis,
            @Nullable Long healthTimeoutMillis) {

        /** Creates an inspection without detailed health probe fields. */
        public Inspection(
                final String id,
                final @Nullable String name,
                final @Nullable String image,
                final @Nullable String imageId,
                final @Nullable String state,
                final @Nullable String health,
                final @Nullable String startedAt,
                final @Nullable String finishedAt,
                final boolean tty,
                final int stopTimeout,
                final int exitCode,
                final List<String> repoDigests,
                final int restartCount) {
            this(
                    id,
                    name,
                    image,
                    imageId,
                    state,
                    health,
                    startedAt,
                    finishedAt,
                    tty,
                    stopTimeout,
                    exitCode,
                    repoDigests,
                    restartCount,
                    health != null && !health.isBlank() && !"none".equalsIgnoreCase(health),
                    0,
                    null,
                    null,
                    null);
        }

        /** Returns whether SIGKILL ended the process, as a stop that ran out of time does. */
        public boolean wasKilled() {
            return exitCode == 137;
        }

        /** Running, and healthy if it says anything about its health at all. */
        public boolean isBack() {
            if (!"running".equalsIgnoreCase(state)) {
                return false;
            }
            return health == null || health.isBlank() || "healthy".equalsIgnoreCase(health);
        }
    }

    /**
     * What the daemon's local image store knows about one image.
     *
     * @param repoDigests the {@code repo@sha256:...} entries recorded, non-empty for a local build too under containerd
     * @param builtLocally whether {@code Identity.Build} names at least one local build
     */
    public record ImageIdentity(List<String> repoDigests, boolean builtLocally) {}

    public record Stats(long memoryBytes, long memoryLimitBytes, OptionalDouble cpuPercent) {}

    public record DiskUsage(long imagesBytes, long volumesBytes, long containersBytes) {}

    /** Docker's {@code FinishedAt} reads as the year 1 for a process that never ended. */
    private static @Nullable String ended(final @Nullable String finishedAt) {
        return finishedAt == null || finishedAt.startsWith("0001-") ? null : finishedAt;
    }

    private static @Nullable String firstName(final JsonObject json) {
        final JsonArray names = json.getAsJsonArray("Names");
        if (names == null || names.isEmpty()) {
            return null;
        }
        return names.get(0).getAsString().replaceFirst("^/", "");
    }

    private static String id(final JsonObject json) {
        return Objects.requireNonNull(string(json, "Id"), "container has no Id");
    }

    private static @Nullable String string(final @Nullable JsonObject json, final String key) {
        if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
            return null;
        }
        return json.get(key).getAsString();
    }

    private static long number(final @Nullable JsonObject json, final String key) {
        if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
            return 0;
        }
        return json.get(key).getAsLong();
    }

    private static long sum(final JsonObject root, final String array, final String... path) {
        final JsonArray entries = root.getAsJsonArray(array);
        if (entries == null) {
            return 0;
        }
        long total = 0;
        for (final JsonElement element : entries) {
            JsonObject cursor = element.getAsJsonObject();
            for (int i = 0; i < path.length - 1 && cursor != null; i++) {
                cursor = cursor.has(path[i]) && cursor.get(path[i]).isJsonObject()
                        ? cursor.getAsJsonObject(path[i])
                        : null;
            }
            total += number(cursor, path[path.length - 1]);
        }
        return total;
    }

    private static String encode(final String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** Encodes an image reference for a path segment, leaving the slashes and the colon the daemon parses. */
    private static String encodePath(final String reference) {
        return reference.replace(" ", "%20");
    }
}
