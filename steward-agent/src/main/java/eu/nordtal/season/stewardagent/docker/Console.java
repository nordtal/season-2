package eu.nordtal.season.stewardagent.docker;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.internalapi.agent.AgentWire;
import io.javalin.http.ConflictResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends one line to the console of a server through {@code mc} and verifies handoff before logging or confirming.
 *
 * Only a service compose.yml marks as having a console is typed into; every other one is refused by name.
 */
public final class Console {

    private static final Logger log = LoggerFactory.getLogger(Console.class);

    /** Maximum number of recent command receipts retained for lost-reply deduplication. */
    private static final int MAX_RECEIPTS = 256;

    private enum State {
        IN_FLIGHT,
        HANDED_OFF,
        UNCERTAIN
    }

    private record ReceiptRecord(
            State state, String service, String command, AgentWire.@Nullable ConsoleReceipt receipt) {}

    private final Docker docker;
    private final String project;
    private final Supplier<Set<String>> withConsole;
    private final Clock clock;
    private final Object receiptLock = new Object();
    private final Map<String, ReceiptRecord> receipts = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, ReceiptRecord> eldest) {
            return size() > MAX_RECEIPTS;
        }
    };

    public Console(final Docker docker, final String project, final Supplier<Set<String>> withConsole) {
        this(docker, project, withConsole, NetworkTime.clock());
    }

    public Console(
            final Docker docker, final String project, final Supplier<Set<String>> withConsole, final Clock clock) {
        this.docker = docker;
        this.project = project;
        this.withConsole = withConsole;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Sends one line without an idempotency key and returns its handoff receipt. */
    public AgentWire.ConsoleReceipt send(final String service, final String command, final Actor actor) {
        return send(service, command, actor, null);
    }

    /**
     * Sends one line to the console as an argument, never through a shell, deduplicating replays by {@code commandId}.
     *
     * @param command the line as typed, without a leading slash
     * @param actor who typed it, logged only after verified handoff
     * @param commandId optional client idempotency key bound to one container generation
     */
    public AgentWire.ConsoleReceipt send(
            final String service, final String command, final Actor actor, final @Nullable String commandId) {
        validate(service, command);
        final @Nullable String key = commandId == null || commandId.isBlank() ? null : commandId.trim();
        if (key != null) {
            final AgentWire.@Nullable ConsoleReceipt replay = claimOrReplay(key, service, command);
            if (replay != null) {
                return replay;
            }
        }

        final String containerId;
        final @Nullable String startedAt;
        try {
            containerId = docker.running(project, service)
                    .orElseThrow(() -> new DockerException(
                            "no running container for " + service + ", so there is no console to type into"));
            startedAt = readStartedAt(containerId);
        } catch (final RuntimeException beforeExec) {
            clearInFlight(key);
            throw beforeExec;
        }

        final Docker.ExecResult answer;
        try {
            // `mc` exits 0 once tmux has the line; any transport or parse failure leaves delivery uncertain.
            answer = docker.exec(containerId, List.of("mc", command));
        } catch (final RuntimeException execFailure) {
            markUncertain(key, service, command);
            throw execFailure;
        }

        if (answer.exitCode() < 0) {
            // A missing ExitCode from Docker leaves delivery unverified, so retries must not double-execute.
            markUncertain(key, service, command);
            throw new DockerException("`mc " + command + "` in " + service + " returned no exit code: "
                    + answer.output().strip());
        }

        if (!answer.ok()) {
            // Confirmed non-zero exit from `mc` proves tmux did not accept the line.
            clearInFlight(key);
            throw new DockerException("`mc " + command + "` in " + service + " exited " + answer.exitCode() + ": "
                    + answer.output().strip());
        }

        final Instant handedOffAt = clock.instant();
        logHandoff(service, containerId, actor, command, answer.output());
        final AgentWire.ConsoleReceipt receipt = new AgentWire.ConsoleReceipt(
                key, AgentWire.ConsoleReceiptStatus.HANDED_OFF, service, containerId, startedAt, handedOffAt, false);
        recordHandedOff(key, service, command, receipt);
        return receipt;
    }

    private static void logHandoff(
            final String service,
            final String containerId,
            final Actor actor,
            final String command,
            final String output) {
        log.info(
                "console command handed off: service={} container={} actor={} actor_id={} command=\"{}\"",
                service,
                containerId,
                actor.kind(),
                Objects.requireNonNullElse(actor.id(), ""),
                command);
        if (!output.isBlank()) {
            log.info("console answered: service={} output=\"{}\"", service, output.strip());
        }
    }

    private void validate(final String service, final String command) {
        final Set<String> consoles = withConsole.get();
        if (!consoles.contains(service)) {
            throw new IllegalArgumentException(service + " has no console. The services with one are "
                    + String.join(", ", consoles.stream().sorted().toList()) + ".");
        }
        if (command.isBlank()) {
            throw new IllegalArgumentException("an empty line is not a command");
        }
        // tmux types a control character as a key, so a line break would run two lines and U+0003 stop the server.
        if (command.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            throw new IllegalArgumentException("a command holds no control character, such as a line break");
        }
    }

    private AgentWire.@Nullable ConsoleReceipt claimOrReplay(
            final String key, final String service, final String command) {
        synchronized (receiptLock) {
            final @Nullable ReceiptRecord existing = receipts.get(key);
            if (existing != null) {
                if (!existing.service().equals(service) || !existing.command().equals(command)) {
                    throw new IllegalArgumentException("commandId already used for a different console command");
                }
                if (existing.state() == State.HANDED_OFF && existing.receipt() != null) {
                    final AgentWire.ConsoleReceipt r = existing.receipt();
                    return new AgentWire.ConsoleReceipt(
                            r.commandId(),
                            r.status(),
                            r.service(),
                            r.containerId(),
                            r.startedAt(),
                            r.handedOffAt(),
                            true);
                }
                throw new ConflictResponse(
                        "Console command delivery is already in progress or uncertain. Check the log before sending again.");
            }
            receipts.put(key, new ReceiptRecord(State.IN_FLIGHT, service, command, null));
            return null;
        }
    }

    private void clearInFlight(final @Nullable String key) {
        if (key == null) {
            return;
        }
        synchronized (receiptLock) {
            final @Nullable ReceiptRecord existing = receipts.get(key);
            if (existing != null && existing.state() == State.IN_FLIGHT) {
                receipts.remove(key);
            }
        }
    }

    private void markUncertain(final @Nullable String key, final String service, final String command) {
        if (key == null) {
            return;
        }
        synchronized (receiptLock) {
            receipts.put(key, new ReceiptRecord(State.UNCERTAIN, service, command, null));
        }
    }

    private void recordHandedOff(
            final @Nullable String key,
            final String service,
            final String command,
            final AgentWire.ConsoleReceipt receipt) {
        if (key == null) {
            return;
        }
        synchronized (receiptLock) {
            receipts.put(key, new ReceiptRecord(State.HANDED_OFF, service, command, receipt));
        }
    }

    private @Nullable String readStartedAt(final String containerId) {
        try {
            return docker.inspect(containerId).startedAt();
        } catch (final DockerException ignored) {
            return null;
        }
    }
}
