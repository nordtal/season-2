package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yubico.webauthn.data.ByteArray;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.command.CommandTree;
import eu.nordtal.season.database.command.CommandTreeStore;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.steward.auth.Credentials;
import eu.nordtal.season.steward.auth.Sessions;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Checks the one live stream: a write that somebody signals reaches a reader as a change of its topic. */
class LiveStreamTest extends WebTestSupport {

    private static SignalHub hub;

    @BeforeAll
    static void listen() {
        // The production hub runs under the steward role, so a channel steward cannot LISTEN on fails here.
        hub = SignalHub.open(
                postgres.jdbcUrl(),
                DatabaseRole.STEWARD.roleName(),
                DatabaseRole.STEWARD.key(),
                10,
                "live-stream-test",
                LoggerFactory.getLogger(LiveStreamTest.class));
        web.listen(hub);
        hub.start();
    }

    @AfterAll
    static void close() {
        if (hub != null) {
            hub.close();
        }
    }

    @Test
    void aRunSomebodyAskedForIsAnnouncedAsAChangeOfTheRuns() throws Exception {
        settleOpenRuns();
        try (Socket tab = openTheStream()) {
            final BufferedReader lines =
                    new BufferedReader(new InputStreamReader(tab.getInputStream(), StandardCharsets.UTF_8));
            assertTrue(readUntil(lines, "text/event-stream"), "the stream did not open");
            Thread.sleep(2_500);

            assertEquals(
                    202,
                    post("/api/updates", "{\"kind\":\"RECREATE\",\"services\":[\"smp\"]}")
                            .statusCode());

            assertTrue(readUntil(lines, "\"topic\":\"RUNS\""), "the run never reached the stream");
        } finally {
            settleOpenRuns();
        }
    }

    @Test
    void aServerPublishingAChangedCommandTreeIsAnnouncedAsAChangeOfTheCommands() throws Exception {
        final ScheduledExecutorService publishing = Executors.newSingleThreadScheduledExecutor();
        try (Socket tab = openTheStream()) {
            final BufferedReader lines =
                    new BufferedReader(new InputStreamReader(tab.getInputStream(), StandardCharsets.UTF_8));
            assertTrue(readUntil(lines, "text/event-stream"), "the stream did not open");
            // A tree published before the first pass read the topic is no change, so a new one follows each second.
            final AtomicInteger round = new AtomicInteger();
            final ScheduledFuture<?> publisher = publishing.scheduleWithFixedDelay(
                    () -> CommandTreeStore.using(postgres.dataSourceAs(DatabaseRole.SMP))
                            .publish(
                                    "smp",
                                    new CommandTree(List.of(
                                            new CommandTree.Node("", null, null, List.of(1), null),
                                            new CommandTree.Node(
                                                    "milestone" + round.incrementAndGet(), null, true, null, null)))),
                    2_500,
                    1_000,
                    TimeUnit.MILLISECONDS);

            final boolean announced = readUntil(lines, "\"topic\":\"COMMANDS\"");
            assertTrue(announced || publisher.isDone(), "the new tree never reached the stream");
            assertTrue(announced, "a tree could not be published: " + publisher);
        } finally {
            publishing.shutdownNow();
            publishing.awaitTermination(5, TimeUnit.SECONDS);
            try (var connection = postgres.dataSource().getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DELETE FROM command_tree");
            }
        }
    }

    @Test
    void aRevokedAdminIsDroppedFromTheLiveStream() throws Exception {
        final String junior = "900201";
        sql("INSERT INTO discord_user (discord_id, member_state) VALUES ('" + junior + "', 'MEMBER') "
                + "ON CONFLICT (discord_id) DO NOTHING");
        assertEquals(
                200,
                post("/api/admins/grant", "{\"discordId\":\"" + junior + "\"}").statusCode());
        final Credentials keys = new Credentials(postgres.dataSource());
        keys.add(
                DiscordId.of(junior),
                new ByteArray(new byte[] {9, 0, 0, 2, 0, 1}),
                new ByteArray(new byte[] {1, 2, 3, 4}),
                0L,
                "Junior key",
                Set.of(),
                false,
                false);
        final Sessions store = new Sessions(postgres.dataSource(), Duration.ofDays(1));
        final String sessionId = store.signIn(DiscordId.of(junior), "Junior");
        store.markVerified(sessionId, Duration.ofMinutes(15));
        try (Socket tab = openTheStream(Sessions.COOKIE + "=" + sessionId)) {
            final BufferedReader lines =
                    new BufferedReader(new InputStreamReader(tab.getInputStream(), StandardCharsets.UTF_8));
            assertTrue(readUntil(lines, "text/event-stream"), "the junior admin stream did not open");
            Thread.sleep(2_500);

            assertEquals(
                    200,
                    post("/api/admins/revoke", "{\"discordId\":\"" + junior + "\"}")
                            .statusCode());
            assertEquals(
                    0,
                    count("SELECT count(*) FROM steward_session WHERE discord_id = '" + junior + "'"),
                    "revoking an admin must end all of their sessions immediately");

            // Trigger a live event so the stream's signedIn check runs without waiting for a full heartbeat.
            post("/api/updates", "{\"kind\":\"RECREATE\",\"services\":[\"smp\"]}");
            assertTrue(
                    readUntil(lines, "Live updates stopped because your session ended"),
                    "the revoked admin was not dropped from the live stream");
        } finally {
            settleOpenRuns();
            sql("DELETE FROM steward_credential WHERE discord_id = '" + junior + "'");
            sql("DELETE FROM steward_session WHERE discord_id = '" + junior + "'");
            sql("DELETE FROM discord_user WHERE discord_id = '" + junior + "'");
        }
    }

    @Test
    void aConsumerEnvironmentLockChangeIsAnnouncedAsAChangeOfSettings() throws Exception {
        final SettingStore smp = SettingStore.using(postgres.dataSourceAs(DatabaseRole.SMP));
        final SettingStore proxy = SettingStore.using(postgres.dataSourceAs(DatabaseRole.PROXY));
        smp.publish("smp", "live-env-test", "{\"kind\":\"MAP\"}", "{\"max-players\":20}", List.of(), true);
        try (Socket tab = openTheStream()) {
            final BufferedReader lines =
                    new BufferedReader(new InputStreamReader(tab.getInputStream(), StandardCharsets.UTF_8));
            assertTrue(readUntil(lines, "text/event-stream"), "the stream did not open");
            Thread.sleep(2_500);

            proxy.reportConsumer("smp", "live-env-test", "proxy", List.of("max-players"));

            assertTrue(
                    readUntil(lines, "\"topic\":\"SETTINGS\""),
                    "the consumer environment lock never reached the stream");
        } finally {
            sql("DELETE FROM setting_group_consumer_env WHERE service = 'smp' AND name = 'live-env-test'");
            sql("DELETE FROM setting_group_consumer WHERE service = 'smp' AND name = 'live-env-test'");
            sql("DELETE FROM setting_group WHERE service = 'smp' AND name = 'live-env-test'");
        }
    }

    private static Socket openTheStream() throws Exception {
        final String cookies = ((CookieManager) http.cookieHandler().orElseThrow())
                .getCookieStore().getCookies().stream()
                        .map(cookie -> cookie.getName() + "=" + cookie.getValue())
                        .reduce((left, right) -> left + "; " + right)
                        .orElseThrow(() -> new AssertionError("this browser has no session cookie"));
        return openTheStream(cookies);
    }

    private static Socket openTheStream(final String cookies) throws Exception {
        final Socket tab = new Socket(InetAddress.getLoopbackAddress(), webPort);
        tab.getOutputStream()
                .write(("GET /api/live HTTP/1.1\r\n"
                                + "Host: 127.0.0.1:" + webPort + "\r\n"
                                + "Accept: text/event-stream\r\n"
                                + "Cookie: " + cookies + "\r\n"
                                + "\r\n")
                        .getBytes(StandardCharsets.UTF_8));
        tab.getOutputStream().flush();
        return tab;
    }

    /** Reads until a line says that, the stream ends, or twenty seconds pass, on its own thread so a hang fails. */
    private static boolean readUntil(final BufferedReader lines, final String text) throws Exception {
        final ExecutorService one = Executors.newSingleThreadExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "live-test-reader");
            thread.setDaemon(true);
            return thread;
        });
        try {
            return one.submit(() -> {
                        String line;
                        while ((line = lines.readLine()) != null) {
                            if (line.contains(text)) {
                                return true;
                            }
                        }
                        return false;
                    })
                    .get(20, TimeUnit.SECONDS);
        } catch (final TimeoutException never) {
            return false;
        } finally {
            one.shutdownNow();
        }
    }
}
