package eu.nordtal.season.database.notify;

import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.common.time.Waiting;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The {@code LISTEN} connection of a process. A refresh runs on connect, on its channel's signals and every minute.
 * A refresh runs on the hub's thread and must be quick. A long one rings a {@link Doorbell} or uses its own executor.
 */
public final class SignalHub implements AutoCloseable {

    /** The wait of a quiet connection before every refresh runs anyway. It covers a lost signal. */
    public static final Duration RECONCILIATION = Duration.ofMinutes(1);

    private static final Duration RECONNECT_BACKOFF = Duration.ofSeconds(5);

    private record Refresh(Channel channel, String what, Runnable task) {}

    private final Notifications.Connector connector;
    private final String name;
    private final Logger logger;
    private final Duration reconciliation;
    private final Duration reconnectBackoff;
    private final Clock clock;
    private final Waiting waiting;

    private final List<Refresh> refreshes = new ArrayList<>();
    private final AtomicReference<Notifications> current = new AtomicReference<>();
    private volatile boolean running = true;
    private volatile @Nullable Thread thread;

    /**
     * Creates a hub that listens after {@link #start()}.
     *
     * @param name the name of the thread and the log lines
     */
    public SignalHub(final Notifications.Connector connector, final String name, final Logger logger) {
        this(connector, name, logger, RECONCILIATION, RECONNECT_BACKOFF);
    }

    /**
     * Creates a hub on its own unpooled connection.
     *
     * @param socketTimeoutSeconds the time after which a peer that vanished without closing fails
     * @param name the name of the thread, the connection and the log lines
     */
    public static SignalHub open(
            final String jdbcUrl,
            final String username,
            final String password,
            final int socketTimeoutSeconds,
            final String name,
            final Logger logger) {
        return new SignalHub(
                PostgresNotifications.connector(jdbcUrl, username, password, socketTimeoutSeconds, name), name, logger);
    }

    SignalHub(
            final Notifications.Connector connector,
            final String name,
            final Logger logger,
            final Duration reconciliation,
            final Duration reconnectBackoff) {
        this.connector = Objects.requireNonNull(connector, "connector");
        this.name = Objects.requireNonNull(name, "name");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.reconciliation = Objects.requireNonNull(reconciliation, "reconciliation");
        this.reconnectBackoff = Objects.requireNonNull(reconnectBackoff, "reconnectBackoff");
        this.clock = NetworkTime.clock();
        this.waiting = Waiting.on(this.clock);
    }

    /**
     * Registers a re-read that waits for {@code channel}. It is refused after the hub started.
     *
     * @param what a name for the log line on failure, such as "the season state"
     * @param task the re-read, which runs repeatedly on the hub's thread
     */
    public synchronized void on(final Channel channel, final String what, final Runnable task) {
        if (thread != null) {
            throw new IllegalStateException("A refresh registered after start would miss the connection's LISTEN");
        }
        refreshes.add(new Refresh(
                Objects.requireNonNull(channel, "channel"),
                Objects.requireNonNull(what, "what"),
                Objects.requireNonNull(task, "task")));
    }

    /**
     * Registers a re-read of rows that passes them on only when they differ from the rows last passed on or seen.
     *
     * @param seen what the process runs with, or null to pass on the first read
     * @param read the rows in full. A read that throws leaves {@code seen} as it was
     * @param apply takes changed rows on the hub's thread
     */
    public <T> void watch(
            final Channel channel,
            final String what,
            final @Nullable T seen,
            final Supplier<T> read,
            final Consumer<T> apply) {
        Objects.requireNonNull(read, "read");
        Objects.requireNonNull(apply, "apply");
        final AtomicReference<@Nullable T> last = new AtomicReference<>(seen);
        on(channel, what, () -> {
            final T now = read.get();
            if (!now.equals(last.get())) {
                apply.accept(now);
                last.set(now);
            }
        });
    }

    /** Returns the channels of every registration. */
    public synchronized Set<Channel> channels() {
        final Set<Channel> channels = EnumSet.noneOf(Channel.class);
        refreshes.forEach(refresh -> channels.add(refresh.channel()));
        return channels;
    }

    /** Starts listening on a daemon thread. A second call and a start with nothing registered are refused. */
    public synchronized void start() {
        if (thread != null) {
            throw new IllegalStateException("This hub has already been started");
        }
        if (refreshes.isEmpty()) {
            throw new IllegalStateException("A hub with nothing to refresh would wake up and do nothing");
        }
        final Thread hubThread = new Thread(this::run, name);
        hubThread.setDaemon(true);
        this.thread = hubThread;
        hubThread.start();
    }

    void run() {
        final Set<Channel> channels = channels();
        final List<Refresh> registered = registered();
        while (running) {
            try (Notifications notifications = connector.listen(channels)) {
                current.set(notifications);
                logger.info("signal hub listening: hub={} listen_channels=\"{}\"", name, channels);
                // A change made while disconnected is never announced again.
                Set<Channel> due = channels;
                Instant lastFull = clock.instant();
                while (running) {
                    refresh(registered, due);
                    final Set<Channel> arrived = notifications.awaitNotification(reconciliation);
                    final Instant now = clock.instant();
                    if (arrived.isEmpty() || !now.isBefore(lastFull.plus(reconciliation))) {
                        due = channels;
                        lastFull = now;
                    } else {
                        due = arrived;
                    }
                }
            } catch (final SQLException exception) {
                if (!running) {
                    break;
                }
                logger.warn(
                        "signal hub connection lost, retry scheduled: hub={} seconds={}",
                        name,
                        reconnectBackoff.toSeconds(),
                        exception);
                if (!sleepBeforeRetry()) {
                    break;
                }
            } catch (final RuntimeException exception) {
                if (!running) {
                    break;
                }
                logger.error(
                        "signal hub failed, retry scheduled: hub={} seconds={}",
                        name,
                        reconnectBackoff.toSeconds(),
                        exception);
                if (!sleepBeforeRetry()) {
                    break;
                }
            } finally {
                current.set(null);
            }
        }
        logger.info("signal hub stopped: hub={}", name);
    }

    private synchronized List<Refresh> registered() {
        return List.copyOf(refreshes);
    }

    private void refresh(final List<Refresh> registered, final Set<Channel> due) {
        for (final Refresh refresh : registered) {
            if (!due.contains(refresh.channel())) {
                continue;
            }
            try {
                refresh.task().run();
            } catch (final RuntimeException failure) {
                logger.warn("signal hub refresh failed: refresh=\"{}\"", refresh.what(), failure);
            }
        }
    }

    /** Returns {@code false} when the wait was interrupted, which means stop. */
    private boolean sleepBeforeRetry() {
        return waiting.sleep(reconnectBackoff) && running;
    }

    /** Stops the loop, closes the connection under the blocking wait and waits for a running refresh to end. */
    @Override
    public void close() {
        running = false;

        final Notifications open = current.getAndSet(null);
        if (open != null) {
            open.close();
        }

        final Thread hubThread = this.thread;
        if (hubThread != null) {
            hubThread.interrupt();
            if (!hubThread.equals(Thread.currentThread())) {
                try {
                    hubThread.join();
                } catch (final InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
