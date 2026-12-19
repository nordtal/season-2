package eu.nordtal.season.database.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.notify.Channel;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

/** Stores and clears service restart marks against PostgreSQL and the real migrations. */
class RestartMarkStoreIntegrationTest {

    private static final Actor ADMIN = Actor.person(DiscordId.of("123456789012345678"));

    @Test
    void aMarkUpsertsAndNotifiesSettingsChannel() throws SQLException {
        final TestDatabase database = TestDatabase.fresh();
        final RestartMarkStore store = RestartMarkStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Instant firstStart = Instant.parse("2026-12-02T10:00:00.123456789Z");
        final Instant secondStart = Instant.parse("2026-12-02T11:00:00.000000Z");

        try (Connection listener = database.dataSource().getConnection();
                Statement listen = listener.createStatement()) {
            listen.execute("LISTEN " + Channel.SETTINGS.sqlName());

            store.mark("smp", RestartMarkStore.SourceKind.SETTING, "smp/worlds", firstStart, ADMIN);
            store.mark("smp", RestartMarkStore.SourceKind.PLUGIN_FILE, "WorldEdit/config.yml", firstStart, Actor.HOST);
            store.mark("smp", RestartMarkStore.SourceKind.SETTING, "smp/worlds", secondStart, Actor.STEWARD);

            final List<RestartMarkStore.RestartMark> marks = store.listFor("smp");
            assertEquals(2, marks.size());
            final RestartMarkStore.RestartMark pluginMark = marks.stream()
                    .filter(mark -> mark.kind() == RestartMarkStore.SourceKind.PLUGIN_FILE)
                    .findFirst()
                    .orElseThrow();
            final RestartMarkStore.RestartMark settingMark = marks.stream()
                    .filter(mark -> mark.kind() == RestartMarkStore.SourceKind.SETTING)
                    .findFirst()
                    .orElseThrow();

            assertEquals("WorldEdit/config.yml", pluginMark.key());
            assertEquals(Instant.parse("2026-12-02T10:00:00.123456Z"), pluginMark.containerStartedAt());
            assertTrue(RestartMarkStore.isActive(pluginMark, firstStart));
            assertEquals(Actor.HOST, pluginMark.actor());

            assertEquals("smp/worlds", settingMark.key());
            assertEquals(secondStart, settingMark.containerStartedAt());
            assertEquals(Actor.STEWARD, settingMark.actor());

            final PGNotification[] notifications =
                    listener.unwrap(PGConnection.class).getNotifications(2_000);
            assertTrue(
                    notifications != null
                            && Arrays.stream(notifications)
                                    .anyMatch(note -> Channel.SETTINGS.sqlName().equals(note.getName())
                                            && "smp".equals(note.getParameter())),
                    "marking a restart notifies nordtal_settings with the service name");
        }
    }

    @Test
    void clearAppliedHandlesSameDifferentAndNullContainerStartTimes() {
        final TestDatabase database = TestDatabase.fresh();
        final RestartMarkStore store = RestartMarkStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Instant started = Instant.parse("2026-12-02T10:00:00.654321987Z");

        store.mark("smp", RestartMarkStore.SourceKind.SETTING, "smp/worlds", started, ADMIN);
        store.mark("proxy", RestartMarkStore.SourceKind.SETTING, "proxy/gate", null, ADMIN);

        // Same start time (even with sub-microsecond nanos) keeps the mark active.
        assertEquals(0, store.clearApplied("smp", started));
        assertEquals(1, store.listFor("smp").size());

        // Null current start keeps every mark active.
        assertEquals(0, store.clearApplied("smp", null));
        assertEquals(0, store.clearApplied("proxy", null));

        // Different start time (even earlier, simulating clock skew) clears the mark with recorded containerStartedAt.
        final Instant skewedStart = Instant.parse("2026-12-02T09:55:00Z");
        assertFalse(RestartMarkStore.isActive(store.listFor("smp").getFirst(), skewedStart));
        assertEquals(1, store.clearApplied("smp", skewedStart));
        assertEquals(List.of(), store.listFor("smp"));

        // For a mark created while the container was stopped, a start before markedAt stays active, after clears it.
        final RestartMarkStore.RestartMark stoppedMark = store.listFor("proxy").getFirst();
        assertNull(stoppedMark.containerStartedAt());
        final Instant beforeMarked = stoppedMark.markedAt().minusSeconds(10);
        assertTrue(RestartMarkStore.isActive(stoppedMark, beforeMarked));
        assertEquals(0, store.clearApplied("proxy", beforeMarked));

        final Instant afterMarked = stoppedMark.markedAt().plusSeconds(1);
        assertFalse(RestartMarkStore.isActive(stoppedMark, afterMarked));
        assertEquals(1, store.clearApplied("proxy", afterMarked));
        assertEquals(List.of(), store.listFor("proxy"));
    }

    @Test
    void clearServiceDeletesOnlyThatServicesMarks() {
        final TestDatabase database = TestDatabase.fresh();
        final RestartMarkStore store = RestartMarkStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final Instant started = Instant.parse("2026-12-02T10:00:00Z");

        store.mark("smp", RestartMarkStore.SourceKind.SETTING, "smp/worlds", started, ADMIN);
        store.mark("smp", RestartMarkStore.SourceKind.PLUGIN_FILE, "Chunky/config.yml", started, ADMIN);
        store.mark("limbo", RestartMarkStore.SourceKind.SETTING, "limbo/worlds", started, ADMIN);

        assertEquals(3, store.listAll().size());
        assertEquals(2, store.clearService("smp"));
        assertEquals(List.of(), store.listFor("smp"));
        assertEquals(1, store.listAll().size());
        assertEquals("limbo", store.listAll().getFirst().service());
    }

    @Test
    void consumersListsReportedConsumersSorted() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore settings = SettingStore.using(database.dataSource());
        settings.publish("network", "season", "{\"kind\":\"MAP\"}", "{}", List.of(), false);
        settings.reportConsumer("network", "season", "smp", List.of());
        settings.reportConsumer("network", "season", "discord-bot", List.of());
        settings.reportConsumer("network", "season", "proxy", List.of());

        assertEquals(List.of("discord-bot", "proxy", "smp"), settings.consumers("network", "season"));
        assertEquals(List.of(), settings.consumers("network", "unknown"));
    }
}
