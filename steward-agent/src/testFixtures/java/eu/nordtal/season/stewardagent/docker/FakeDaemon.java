package eu.nordtal.season.stewardagent.docker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.URLDecoder;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A Docker daemon on a socket of its own, with one container: {@code smp} of {@code nordtal-s2}, running.
 *
 * It answers only what the routes under test ask; anything else is a 404, which every caller already handles.
 */
public final class FakeDaemon implements AutoCloseable {

    public static final String PROJECT = "nordtal-s2";
    private static final String CONTAINER = "c0ffee";

    private static final String LINE = "2026-10-01T10:00:00.000000000Z [12:00:00 INFO]: still running\n";

    /** Whether the daemon answers the container list with a 500, as one mid-restart does. */
    public final AtomicBoolean broken = new AtomicBoolean();

    /**
     * Whether a followed log keeps producing lines. A quiet one writes nothing, like a quiet server.
     */
    public final AtomicBoolean chatty = new AtomicBoolean(true);

    /** How many log follows are open at this end, counted until the reader hangs up. */
    public final AtomicInteger follows = new AtomicInteger();

    /** Every exec request body, so a test can see what reached the console. */
    public final List<String> execs = new CopyOnWriteArrayList<>();

    /**
     * Stopped containers beside smp, as a one-shot or a standby leaves them, listed and inspected, with no log.
     */
    public final List<Stopped> stopped = new CopyOnWriteArrayList<>();

    /**
     * One stopped container.
     *
     * @param finishedAt when it last ended, Docker's {@code 0001-01-01T00:00:00Z} for one that never ran
     */
    public record Stopped(String service, int exitCode, String finishedAt) {

        String id() {
            return "stopped-" + service;
        }
    }

    /**
     * The containers of a whole stack, listed and inspected with their own figures.
     *
     * Any here replace smp as the only container. The list has to be filled before the first request.
     */
    public final List<Resident> residents = new CopyOnWriteArrayList<>();

    private final Path socket;
    private final ServerSocketChannel server;
    private final Thread acceptor;
    private final Instant startedAt = Instant.now();

    public FakeDaemon(final Path directory) throws IOException {
        this.socket = directory.resolve("docker.sock");
        Files.deleteIfExists(socket);
        this.server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(socket));
        this.acceptor = Thread.ofPlatform().daemon().name("fake-daemon").start(this::accept);
    }

    /** Where the socket is, for {@code new DockerSocket(path, timeout)}. */
    public Path socket() {
        return socket;
    }

    private void accept() {
        while (server.isOpen()) {
            try {
                final SocketChannel client = server.accept();
                Thread.ofVirtual().name("fake-daemon-request").start(() -> answer(client));
            } catch (final IOException closed) {
                return;
            }
        }
    }

    private void answer(final SocketChannel client) {
        try (client) {
            final String head = readHead(client);
            final String[] requestLine = head.substring(0, head.indexOf('\r')).split(" ", -1);
            final String method = requestLine[0];
            final String path = requestLine[1];
            final int length = contentLength(head);
            final String body = length == 0 ? "" : readBody(client, length);
            route(client, method, path, body);
        } catch (final IOException gone) {
            // Every follow ends when the other end hangs up.
        }
    }

    private void route(final SocketChannel client, final String method, final String path, final String body)
            throws IOException {
        if (!residents.isEmpty() && routeResident(client, method, path, body)) {
            return;
        }
        if (path.startsWith("/containers/json")) {
            if (broken.get()) {
                json(client, 500, "{\"message\":\"the daemon is not answering\"}");
                return;
            }
            final StringBuilder list = new StringBuilder("""
                    [{"Id":"%s","Names":["/nordtal-s2-smp-1"],"Image":"ghcr.io/nordtal/minecraft:latest",
                      "ImageID":"sha256:5eed","State":"running","Status":"Up 2 hours",
                      "Labels":{"com.docker.compose.project":"%s","com.docker.compose.service":"smp"}}
                    """.formatted(CONTAINER, PROJECT));
            for (final Stopped one : stopped) {
                list.append(",{\"Id\":\"%s\",\"Names\":[\"/nordtal-s2-%s-1\"],\"Image\":\"ghcr.io/nordtal/x:latest\","
                                .formatted(one.id(), one.service()))
                        .append("\"ImageID\":\"sha256:5eed\",\"State\":\"exited\",\"Status\":\"Exited\",")
                        .append(
                                "\"Labels\":{\"com.docker.compose.project\":\"%s\",\"com.docker.compose.service\":\"%s\"}}"
                                        .formatted(PROJECT, one.service()));
            }
            json(client, 200, list.append(']').toString());
        } else if (path.equals("/containers/" + CONTAINER + "/json")) {
            json(client, 200, """
                    {"Id":"%s","Name":"/nordtal-s2-smp-1","Image":"sha256:5eed",
                     "Config":{"Image":"ghcr.io/nordtal/minecraft:latest","Tty":true},
                     "State":{"Status":"running","StartedAt":"2026-10-01T08:00:00Z","ExitCode":0}}
                    """.formatted(CONTAINER));
        } else if (stoppedAt(path).isPresent()) {
            final Stopped one = stoppedAt(path).orElseThrow();
            json(client, 200, """
                    {"Id":"%s","Name":"/nordtal-s2-%s-1","Image":"sha256:5eed",
                     "Config":{"Image":"ghcr.io/nordtal/x:latest","Tty":false},
                     "State":{"Status":"exited","StartedAt":"2026-10-06T01:00:00Z","ExitCode":%d,"FinishedAt":"%s"}}
                    """.formatted(one.id(), one.service(), one.exitCode(), one.finishedAt()));
        } else if (path.startsWith("/containers/" + CONTAINER + "/stats")) {
            json(client, 200, "{}");
        } else if (path.startsWith("/containers/" + CONTAINER + "/logs") && path.contains("follow=1")) {
            follow(client);
        } else if (path.startsWith("/containers/" + CONTAINER + "/logs")) {
            final byte[] lines = LINE.getBytes(StandardCharsets.UTF_8);
            write(
                    client,
                    "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " + lines.length + "\r\n\r\n");
            write(client, LINE);
        } else if (method.equals("POST") && path.equals("/containers/" + CONTAINER + "/exec")) {
            execs.add(body);
            json(client, 201, "{\"Id\":\"e1\"}");
        } else if (method.equals("POST") && path.equals("/exec/e1/start")) {
            write(client, "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");
        } else if (path.equals("/exec/e1/json")) {
            json(client, 200, "{\"ExitCode\":0,\"Running\":false}");
        } else {
            json(client, 404, "{\"message\":\"not in this stand-in: " + method + " " + path + "\"}");
        }
    }

    private Optional<Stopped> stoppedAt(final String path) {
        return stopped.stream()
                .filter(one -> path.equals("/containers/" + one.id() + "/json"))
                .findFirst();
    }

    /** Answers what a resident container's routes ask, or reports that the request is not about one. */
    private boolean routeResident(final SocketChannel client, final String method, final String path, final String body)
            throws IOException {
        if (path.startsWith("/containers/json")) {
            if (broken.get()) {
                json(client, 500, "{\"message\":\"the daemon is not answering\"}");
                return true;
            }
            final StringBuilder list = new StringBuilder("[");
            for (final Resident one : residents) {
                list.append(list.length() > 1 ? "," : "").append(listed(one));
            }
            json(client, 200, list.append(']').toString());
            return true;
        }
        if (path.equals("/system/df")) {
            json(client, 200, DISK_USAGE);
            return true;
        }
        final String[] parts = path.split("[/?]", -1);
        if (parts.length >= 4 && parts[1].equals("containers")) {
            final Optional<Resident> found =
                    residents.stream().filter(one -> one.id().equals(parts[2])).findFirst();
            if (found.isEmpty()) {
                return false;
            }
            return routeContainer(client, method, path, body, found.get(), parts[3]);
        }
        if (parts.length >= 4 && parts[1].equals("images") && parts[parts.length - 1].equals("json")) {
            return image(
                    client,
                    java.net.URLDecoder.decode(path.substring(8, path.indexOf("/json")), StandardCharsets.UTF_8));
        }
        if (parts.length >= 3 && parts[1].equals("distribution")) {
            final String reference = java.net.URLDecoder.decode(
                    path.substring("/distribution/".length(), path.lastIndexOf("/json")), StandardCharsets.UTF_8);
            final Optional<Resident> found = residents.stream()
                    .filter(one -> one.image().equals(reference))
                    .findFirst();
            json(
                    client,
                    200,
                    found.map(one -> "{\"Descriptor\":{\"digest\":\"sha256:" + one.digest() + "\"}}")
                            .orElse("{}"));
            return true;
        }
        return false;
    }

    private boolean routeContainer(
            final SocketChannel client,
            final String method,
            final String path,
            final String body,
            final Resident one,
            final String action)
            throws IOException {
        switch (action) {
            case "json" -> json(client, 200, inspected(one));
            case "stats" -> json(client, 200, stats(one));
            case "logs" -> {
                if (path.contains("follow=1")) {
                    follow(client, one, path);
                } else {
                    final byte[] lines = filterLogs(logOf(one), path).getBytes(StandardCharsets.UTF_8);
                    write(
                            client,
                            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " + lines.length
                                    + "\r\n\r\n");
                    client.write(ByteBuffer.wrap(lines));
                }
            }
            case "exec" -> {
                if (!method.equals("POST")) {
                    return false;
                }
                execs.add(body);
                json(client, 201, "{\"Id\":\"e1\"}");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean image(final SocketChannel client, final String reference) throws IOException {
        final Optional<Resident> found = residents.stream()
                .filter(one -> one.imageId().equals(reference) || one.image().equals(reference))
                .findFirst();
        if (found.isEmpty()) {
            return false;
        }
        json(
                client,
                200,
                "{\"RepoDigests\":[\"" + found.get().repository() + "@sha256:"
                        + found.get().digest() + "\"]}");
        return true;
    }

    private static String listed(final Resident one) {
        return """
                {"Id":"%s","Names":["/%s-%s-1"],"Image":"%s","ImageID":"%s","State":"%s","Status":"%s",
                 "Labels":{"com.docker.compose.project":"%s","com.docker.compose.service":"%s"}}
                """.formatted(
                        one.id(),
                        PROJECT,
                        one.service(),
                        one.image(),
                        one.imageId(),
                        one.running() ? "running" : "exited",
                        one.status(),
                        PROJECT,
                        one.service());
    }

    private String inspected(final Resident one) {
        // Anchored to daemon start so container StartedAt stays stable across inspect polls like real Docker.
        final Instant anchor = startedAt.truncatedTo(ChronoUnit.SECONDS);
        final Instant started = anchor.minus(one.startedAgo());
        final String finished = one.running()
                ? "0001-01-01T00:00:00Z"
                : anchor.minus(one.endedAgo()).toString();
        final String health = one.health().isEmpty() ? "" : ",\"Health\":{\"Status\":\"" + one.health() + "\"}";
        return """
                {"Id":"%s","Name":"/%s-%s-1","Image":"%s","RestartCount":0,
                 "Config":{"Image":"%s","Tty":true},
                 "State":{"Status":"%s","StartedAt":"%s","ExitCode":%d,"FinishedAt":"%s"%s}}
                """.formatted(
                        one.id(),
                        PROJECT,
                        one.service(),
                        one.imageId(),
                        one.image(),
                        one.running() ? "running" : "exited",
                        started,
                        one.running() ? 0 : one.exitCode(),
                        finished,
                        health);
    }

    /** Docker's formula needs a delta, so the previous sample is a fixed step behind by the share asked for. */
    private static String stats(final Resident one) {
        final long cpus = 6;
        final long system = 1_000_000_000L;
        final long used = Math.round(one.cpuPercent() / 100.0 / cpus * system);
        return """
                {"memory_stats":{"usage":%d,"limit":%d},
                 "cpu_stats":{"cpu_usage":{"total_usage":%d},"system_cpu_usage":%d,"online_cpus":%d},
                 "precpu_stats":{"cpu_usage":{"total_usage":0},"system_cpu_usage":0}}
                """.formatted(one.memoryBytes(), MEMORY_LIMIT, used, system, cpus);
    }

    /** What Docker holds on the host: about 9 GB of images, 19 GB of volumes and 0.2 GB written by containers. */
    private static final String DISK_USAGE = """
            {"Images":[{"Size":9200000000}],"Volumes":[{"UsageData":{"Size":18700000000}}],"Containers":[{"SizeRw":200000000}]}
            """;

    /** The host's memory, which Docker reports as the limit of a container without one. */
    private static final long MEMORY_LIMIT = 25_199_894_528L;

    /** The resident's log lines, stamped every few seconds back from when the daemon started. */
    private String logOf(final Resident one) {
        final StringBuilder text = new StringBuilder();
        final int count = one.log().size();
        for (int i = 0; i < count; i++) {
            text.append(startedAt.minusSeconds((count - i) * 9L))
                    .append(' ')
                    .append(one.log().get(i))
                    .append('\n');
        }
        return text.toString();
    }

    /** Honors {@code tail=0} and {@code since=} on stand-in log requests so reconnects never replay old lines. */
    private static String filterLogs(final String lines, final String path) {
        if ("0".equals(queryParam(path, "tail").orElse(null))) {
            return "";
        }
        final Optional<Instant> since = queryParam(path, "since").flatMap(FakeDaemon::parseSince);
        if (since.isEmpty()) {
            return lines;
        }
        final Instant cutoff = since.get();
        final StringBuilder kept = new StringBuilder();
        for (final String line : lines.split("\n", -1)) {
            if (line.isEmpty()) {
                continue;
            }
            final int space = line.indexOf(' ');
            if (space > 0) {
                try {
                    if (!Instant.parse(line.substring(0, space)).isAfter(cutoff)) {
                        continue;
                    }
                } catch (final DateTimeParseException ignored) {
                    // Unstamped line stays.
                }
            }
            kept.append(line).append('\n');
        }
        return kept.toString();
    }

    private static Optional<String> queryParam(final String path, final String key) {
        final int query = path.indexOf('?');
        if (query < 0) {
            return Optional.empty();
        }
        final String prefix = key + "=";
        for (final String pair : path.substring(query + 1).split("&", -1)) {
            if (pair.startsWith(prefix)) {
                return Optional.of(URLDecoder.decode(pair.substring(prefix.length()), StandardCharsets.UTF_8));
            }
        }
        return Optional.empty();
    }

    private static Optional<Instant> parseSince(final String raw) {
        if (raw.isBlank()) {
            return Optional.empty();
        }
        try {
            final int dot = raw.indexOf('.');
            if (dot < 0) {
                return Optional.of(Instant.ofEpochSecond(Long.parseLong(raw)));
            }
            final long seconds = Long.parseLong(raw.substring(0, dot));
            final String frac = raw.substring(dot + 1);
            final String padded = frac.length() >= 9 ? frac.substring(0, 9) : frac + "0".repeat(9 - frac.length());
            return Optional.of(Instant.ofEpochSecond(seconds, Long.parseLong(padded)));
        } catch (final NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    /** A resident's follow: its log, then a line every few seconds for as long as the reader stays. */
    private void follow(final SocketChannel client, final Resident one, final String path) throws IOException {
        follows.incrementAndGet();
        final AtomicBoolean hungUp = new AtomicBoolean();
        Thread.ofVirtual().name("fake-daemon-hangup").start(() -> {
            try {
                final ByteBuffer buffer = ByteBuffer.allocate(1);
                while (client.read(buffer) != -1) {
                    buffer.clear();
                }
            } catch (final IOException closed) {
                // Same thing.
            }
            hungUp.set(true);
        });
        try {
            write(client, "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\n");
            final String initial = filterLogs(logOf(one), path);
            if (!initial.isEmpty()) {
                write(client, initial);
            }
            int next = 0;
            while (!hungUp.get() && !one.log().isEmpty()) {
                Thread.sleep(3000);
                if (chatty.get()) {
                    write(
                            client,
                            Instant.now() + " "
                                    + one.log().get(next++ % one.log().size()) + "\n");
                }
            }
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            follows.decrementAndGet();
        }
    }

    /**
     * A follow: a line now, then one every 120 ms while chatty, until the reader closes its end.
     */
    private void follow(final SocketChannel client) throws IOException {
        follows.incrementAndGet();
        final AtomicBoolean hungUp = new AtomicBoolean();
        // Only a read sees a hangup while nothing is written.
        Thread.ofVirtual().name("fake-daemon-hangup").start(() -> {
            try {
                final ByteBuffer one = ByteBuffer.allocate(1);
                while (client.read(one) != -1) {
                    one.clear();
                }
            } catch (final IOException closed) {
                // Same thing.
            }
            hungUp.set(true);
        });
        try {
            write(client, "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n\r\n");
            write(client, LINE);
            while (!hungUp.get()) {
                Thread.sleep(120);
                if (chatty.get()) {
                    write(client, LINE);
                }
            }
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            follows.decrementAndGet();
        }
    }

    private static void json(final SocketChannel client, final int status, final String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        write(
                client,
                "HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + bytes.length
                        + "\r\n\r\n");
        client.write(ByteBuffer.wrap(bytes));
    }

    private static void write(final SocketChannel client, final String text) throws IOException {
        final ByteBuffer buffer = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
        while (buffer.hasRemaining()) {
            client.write(buffer);
        }
    }

    /** The request line and headers, read a byte at a time so the body stays in the channel. */
    private static String readHead(final SocketChannel client) throws IOException {
        final ByteArrayOutputStream head = new ByteArrayOutputStream();
        final ByteBuffer one = ByteBuffer.allocate(1);
        while (!head.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            one.clear();
            if (client.read(one) == -1) {
                throw new IOException("the request ended inside its headers");
            }
            head.write(one.get(0));
        }
        return head.toString(StandardCharsets.US_ASCII);
    }

    private static int contentLength(final String head) {
        for (final String line : head.split("\r\n", -1)) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                return Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
            }
        }
        return 0;
    }

    private static String readBody(final SocketChannel client, final int length) throws IOException {
        final ByteBuffer body = ByteBuffer.allocate(length);
        while (body.hasRemaining()) {
            if (client.read(body) == -1) {
                break;
            }
        }
        return new String(body.array(), 0, body.position(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException {
        server.close();
        acceptor.interrupt();
        Files.deleteIfExists(socket);
    }
}
