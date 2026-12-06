package eu.nordtal.season.steward.live;

import eu.nordtal.season.common.Sha256;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.notify.Doorbell;
import eu.nordtal.season.internalapi.sse.Follows;
import io.javalin.http.sse.SseClient;
import java.io.Closeable;
import java.time.Duration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The live stream of the browser. It reads affected topics after a hub signal and announces changed answers. */
public final class LiveFeed implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LiveFeed.class);

    /** The interval at which timed topics are read while a subscriber listens. */
    static final Duration TIMED = Duration.ofSeconds(10);

    /** The shortest gap between two passes. */
    static final Duration GAP = Duration.ofSeconds(1);

    public static final String SIGNED_OUT = "Live updates stopped because your session ended. Sign in again.";

    private final Map<Topic, Supplier<?>> readings = new EnumMap<>(Topic.class);
    private final Map<Topic, String> versions = new ConcurrentHashMap<>();
    private final Set<Topic> dirty = EnumSet.noneOf(Topic.class);

    /** The topics whose last read failed. */
    private final Set<Topic> failing = ConcurrentHashMap.newKeySet();

    private final Set<Subscription> subscribers = ConcurrentHashMap.newKeySet();
    private final Doorbell bell = new Doorbell();
    private final Follows follows;
    private final Waiting waiting;
    private volatile boolean running = true;
    private @Nullable Thread loop;

    public LiveFeed(final Waiting waiting, final Scheduler scheduler) {
        this.waiting = waiting;
        this.follows = new Follows("Steward", scheduler);
    }

    /** Registers the reading of one topic. It is called once per topic and before {@link #start()}. */
    public synchronized void watch(final Topic topic, final Supplier<?> reading) {
        if (loop != null) {
            throw new IllegalStateException("a topic watched after the start would never be read");
        }
        if (readings.putIfAbsent(topic, reading) != null) {
            throw new IllegalStateException(topic + " is watched twice");
        }
    }

    /** Starts the passes on a daemon thread. */
    public synchronized void start() {
        if (loop != null) {
            throw new IllegalStateException("the live feed has already been started");
        }
        final Thread thread = new Thread(this::run, "steward-live");
        thread.setDaemon(true);
        loop = thread;
        thread.start();
    }

    /** Requests a pass over every watched topic. Several requests make one pass. */
    public void ring() {
        synchronized (this) {
            dirty.addAll(readings.keySet());
        }
        bell.ring();
    }

    /** Requests a pass over the named topics only. */
    public void ring(final Topic... topics) {
        if (topics.length == 0) {
            return;
        }
        ring(Arrays.asList(topics));
    }

    /** Requests a pass over {@code topics} only. */
    public void ring(final Iterable<Topic> topics) {
        boolean any = false;
        synchronized (this) {
            for (final Topic topic : topics) {
                if (readings.containsKey(topic)) {
                    dirty.add(topic);
                    any = true;
                }
            }
        }
        if (any) {
            bell.ring();
        }
    }

    /**
     * Writes every change to {@code client} until it leaves or {@code signedIn} returns false.
     *
     * @param signedIn checked on every heartbeat and at most once a second while changes flow
     */
    public void serve(final SseClient client, final BooleanSupplier signedIn) {
        if (!signedIn.getAsBoolean()) {
            client.sendEvent("session-ended", SIGNED_OUT);
            client.close();
            return;
        }
        final Subscription subscription = subscribe();
        follows.serve(client, "live", subscription, new Follows.Wanted(signedIn, SIGNED_OUT), sink -> {
            for (Optional<LiveEvent> next = subscription.next(); next.isPresent(); next = subscription.next()) {
                sink.send("change", Json.encode(next.get()));
            }
        });
    }

    /** Adds a subscription and requests a baseline pass when no versions are cached yet. */
    Subscription subscribe() {
        final Subscription subscription = new Subscription();
        subscribers.add(subscription);
        if (versions.isEmpty()) {
            ring();
        }
        return subscription;
    }

    /**
     * Reads the due topics of one pass and announces the ones whose answer changed.
     *
     * @param signalled whether the hub signalled. Reads dirty topics (or all if none marked), else timed topics.
     */
    void pass(final boolean signalled) {
        if (subscribers.isEmpty()) {
            versions.clear();
            synchronized (this) {
                dirty.clear();
            }
            return;
        }
        final Map<Topic, Supplier<?>> due = new EnumMap<>(Topic.class);
        synchronized (this) {
            if (signalled) {
                if (dirty.isEmpty()) {
                    due.putAll(readings);
                } else {
                    for (final Topic topic : dirty) {
                        final Supplier<?> reading = readings.get(topic);
                        if (reading != null) {
                            due.put(topic, reading);
                        }
                    }
                    dirty.clear();
                }
            } else {
                readings.forEach((topic, reading) -> {
                    if (topic.timed() || dirty.contains(topic)) {
                        due.put(topic, reading);
                    }
                });
                dirty.clear();
            }
        }
        due.forEach(this::read);
    }

    private void read(final Topic topic, final Supplier<?> reading) {
        final String version;
        try {
            version = versionOf(reading.get());
        } catch (final RuntimeException unreadable) {
            if (!running) {
                return;
            }
            if (failing.add(topic)) {
                log.warn("live topic unreadable: topic={}", topic, unreadable);
            } else {
                log.debug("live topic still unreadable: topic={}", topic, unreadable);
            }
            return;
        }
        failing.remove(topic);
        final @Nullable String before = versions.put(topic, version);
        if (before != null && !before.equals(version)) {
            final LiveEvent event = new LiveEvent(topic, version);
            subscribers.forEach(subscriber -> subscriber.offer(event));
        }
    }

    /** Returns the first twelve hex digits of the SHA-256 of the answer. */
    static String versionOf(final @Nullable Object answer) {
        return Sha256.hex(Json.encode(answer == null ? Map.of() : answer)).substring(0, 12);
    }

    private void run() {
        while (running) {
            final boolean rang;
            try {
                rang = bell.await(TIMED);
            } catch (final InterruptedException stopping) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                pass(rang);
            } catch (final RuntimeException failed) {
                log.warn("live feed poll failed", failed);
            }
            if (!waiting.sleep(GAP)) {
                return;
            }
        }
    }

    /** Ends every stream and then the passes. */
    @Override
    public void close() {
        running = false;
        follows.close();
        final Thread thread = loop;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** The coalescing queue of changes of one subscriber, bounded to at most one pending event per {@link Topic}. */
    final class Subscription implements Closeable {

        private final ReentrantLock lock = new ReentrantLock();
        private final Condition available = lock.newCondition();
        private final LinkedHashMap<Topic, LiveEvent> pending = new LinkedHashMap<>();
        private boolean closed;

        private void offer(final LiveEvent event) {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                pending.put(event.topic(), event);
                available.signal();
            } finally {
                lock.unlock();
            }
        }

        /** Waits for the next change and returns empty after a close or an interrupt. */
        Optional<LiveEvent> next() {
            lock.lock();
            try {
                while (pending.isEmpty() && !closed) {
                    available.await();
                }
                if (closed) {
                    return Optional.empty();
                }
                return Optional.of(removeFirst());
            } catch (final InterruptedException ended) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } finally {
                lock.unlock();
            }
        }

        /** Returns the next change without waiting, or {@code null}. */
        @Nullable
        LiveEvent poll() {
            lock.lock();
            try {
                return pending.isEmpty() ? null : removeFirst();
            } finally {
                lock.unlock();
            }
        }

        private LiveEvent removeFirst() {
            final Iterator<LiveEvent> iterator = pending.values().iterator();
            final LiveEvent first = iterator.next();
            iterator.remove();
            return first;
        }

        @Override
        public void close() {
            subscribers.remove(this);
            lock.lock();
            try {
                closed = true;
                pending.clear();
                available.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }
}
