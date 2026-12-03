package eu.nordtal.season.database.setting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.notify.Channel;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

/** Stores settings against PostgreSQL and the real migrations. */
class SettingStoreIntegrationTest {

    private static final String SCHEMA = "{\"kind\":\"MAP\"}";

    private static final Actor ADMIN = Actor.person(DiscordId.of("123456789012345678"));

    @Test
    void aPublishedGroupReadsBackAndAPublishAgainReplacesItAndClearsTheProblem() {
        final SettingStore store = SettingStore.using(TestDatabase.fresh().dataSource());
        store.publish("smp", "distances", SCHEMA, "{\"view-distance\":32}", List.of(), true);
        store.problem("smp", "distances", "view-distance must be positive");
        store.publish("smp", "distances", SCHEMA, "{\"view-distance\":16}", List.of("view-distance"), false);

        final SettingStore.Group group = store.group("smp", "distances").orElseThrow();
        assertEquals("{\"view-distance\": 16}", group.defaults());
        assertEquals(List.of("view-distance"), group.environment());
        assertFalse(group.live());
        assertEquals(null, group.problem());
    }

    @Test
    void aChangeSetsAndRemovesValuesAndAStaleOneWritesNothing() {
        final SettingStore store = SettingStore.using(TestDatabase.fresh().dataSource());
        store.publish("network", "network", SCHEMA, "{}", List.of(), true);

        assertTrue(store.change(
                "network",
                "network",
                Map.of("max-players", "50", "motd.smp", "\"hi\""),
                ADMIN,
                held -> held.isEmpty()));
        final Map<String, @Nullable String> removal = new HashMap<>();
        removal.put("motd.smp", null);
        assertTrue(store.change("network", "network", removal, ADMIN, held -> held.size() == 2));
        assertFalse(
                store.change("network", "network", Map.of("max-players", "60"), ADMIN, held -> false),
                "the predicate saw the rows and said they had moved on");

        assertEquals(
                List.of(new SettingStore.Value("network", "network", "max-players", "50")),
                store.overrides(Set.of("network", "smp")));
    }

    @Test
    void aValueMayPrecedeItsGroupsFirstPublication() {
        final SettingStore store = SettingStore.using(TestDatabase.fresh().dataSource());

        // The update run sets the pack of the proxy before a proxy of this season has started.
        assertTrue(store.change("proxy", "pack", Map.of("sha1", "\"ab12\""), Actor.STEWARD, held -> true));
        store.publish("proxy", "pack", SCHEMA, "{}", List.of(), false);

        assertEquals(
                List.of(new SettingStore.Value("proxy", "pack", "sha1", "\"ab12\"")), store.overrides(Set.of("proxy")));
    }

    @Test
    void aServicePublishesButOnlyStewardChangesAValue() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore smp = SettingStore.using(database.dataSourceAs(DatabaseRole.SMP));
        smp.publish("smp", "milestones", SCHEMA, "{}", List.of(), true);

        assertThrows(
                UnableToExecuteStatementException.class,
                () -> smp.change("smp", "milestones", Map.of("track", "[1]"), Actor.HOST, held -> true));
        assertTrue(SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD))
                .change("smp", "milestones", Map.of("track", "[1]"), ADMIN, held -> true));
        assertEquals(
                List.of(new SettingStore.Value("smp", "milestones", "track", "[1]")),
                SettingStore.using(database.dataSourceAs(DatabaseRole.PROXY)).overrides(Set.of("smp")));
    }

    @Test
    void aListOfObjectsIsStoredAsOneRowPerValueAndReadsBackWhole() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore store = SettingStore.using(database.dataSource());
        final String languages = "[{\"tag\": \"en\", \"live\": true, \"items\": [], \"weight\": 1.50, \"note\": null},"
                + " {\"tag\": \"de\", \"live\": false, \"items\": [\"A\", \"B\"], \"weight\": 30, \"note\": {}}]";

        assertTrue(store.change("discord-bot", "access", Map.of("languages", languages), ADMIN, held -> true));

        assertEquals(
                List.of(new SettingStore.Value(
                        "discord-bot",
                        "access",
                        "languages",
                        "[{\"tag\": \"en\", \"live\": true, \"note\": null, \"items\": [], \"weight\": 1.50},"
                                + " {\"tag\": \"de\", \"live\": false, \"note\": {}, \"items\": [\"A\", \"B\"],"
                                + " \"weight\": 30}]")),
                store.overrides(Set.of("discord-bot")));
        // The list, two objects, ten fields and two entries of the second list.
        final int rows = Jdbi.create(database.dataSource())
                .withHandle(handle -> handle.createQuery("SELECT count(*) FROM setting_override_node")
                        .mapTo(Integer.class)
                        .one());
        assertEquals(15, rows);
    }

    @Test
    void eachServiceReportsItsOwnConsumerStateOnSharedGroupsAndCannotOverwriteAnother() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore steward = SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final SettingStore smp = SettingStore.using(database.dataSourceAs(DatabaseRole.SMP));
        final SettingStore proxy = SettingStore.using(database.dataSourceAs(DatabaseRole.PROXY));

        steward.publish(SettingStore.NETWORK, "season", SCHEMA, "{}", List.of(), true);
        smp.reportConsumer(SettingStore.NETWORK, "season", "smp", List.of("name"));
        proxy.reportConsumer(SettingStore.NETWORK, "season", "proxy", List.of("number"));
        proxy.consumerProblem(SettingStore.NETWORK, "season", "proxy", "bad number");

        assertThrows(
                UnableToExecuteStatementException.class,
                () -> smp.reportConsumer(SettingStore.NETWORK, "season", "proxy", List.of()));
        assertThrows(
                UnableToExecuteStatementException.class,
                () -> smp.consumerProblem(SettingStore.NETWORK, "season", "proxy", null));

        final SettingStore.Group group =
                steward.group(SettingStore.NETWORK, "season").orElseThrow();
        assertEquals(List.of("name", "number"), group.environment());
        assertEquals("proxy: bad number", group.problem());

        proxy.consumerProblem(SettingStore.NETWORK, "season", "proxy", null);
        assertEquals(
                null,
                steward.group(SettingStore.NETWORK, "season").orElseThrow().problem());
    }

    @Test
    void publisherDetailsFollowTheParentPathsAfterRollbackAndConsumerLocksStillApply() {
        final TestDatabase database = TestDatabase.fresh();
        final var dataSource = database.dataSourceAs(DatabaseRole.STEWARD);
        final SettingStore store = SettingStore.using(dataSource);
        final SettingStore smp = SettingStore.using(database.dataSourceAs(DatabaseRole.SMP));
        final SettingStore.EnvOverride retained = new SettingStore.EnvOverride("retained", "RETAINED", "42");
        store.publishDetailed(
                SettingStore.NETWORK,
                "season",
                SCHEMA,
                "{}",
                List.of(
                        retained,
                        new SettingStore.EnvOverride("removed", "REMOVED", "true"),
                        new SettingStore.EnvOverride("shared", "PUBLISHER", "1")),
                true);
        final SettingStore.EnvOverride consumer = new SettingStore.EnvOverride("shared", "CONSUMER", "2");
        smp.reportConsumerDetailed(SettingStore.NETWORK, "season", "smp", List.of(consumer));

        Jdbi.create(dataSource)
                .useHandle(
                        handle -> handle.execute(
                                "UPDATE setting_group SET environment = ARRAY['retained'] WHERE service = 'network' AND name = 'season'"));

        final SettingStore.Group group =
                store.group(SettingStore.NETWORK, "season").orElseThrow();
        assertEquals(List.of("retained", "shared"), group.environment());
        assertEquals(List.of(retained, consumer), group.environmentOverrides());
        assertEquals(
                group,
                store.groups().stream()
                        .filter(item -> item.name().equals("season"))
                        .findFirst()
                        .orElseThrow());
    }

    @Test
    void invalidEnvironmentJsonCannotBeStoredByPublishersOrConsumers() {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore store = SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final SettingStore smp = SettingStore.using(database.dataSourceAs(DatabaseRole.SMP));
        final List<SettingStore.EnvOverride> invalid = List.of(new SettingStore.EnvOverride("bad", "BAD", "{broken"));
        store.publish(SettingStore.NETWORK, "season", SCHEMA, "{}", List.of("old"), true);

        assertThrows(
                UnableToExecuteStatementException.class,
                () -> store.publishDetailed(SettingStore.NETWORK, "season", SCHEMA, "{}", invalid, true));
        assertThrows(
                UnableToExecuteStatementException.class,
                () -> smp.reportConsumerDetailed(SettingStore.NETWORK, "season", "smp", invalid));
        assertEquals(
                List.of("old"),
                store.group(SettingStore.NETWORK, "season").orElseThrow().environment());
    }

    @Test
    void metadataChangesSignalSettingMetaAndNotSettings() throws SQLException {
        final TestDatabase database = TestDatabase.fresh();
        final SettingStore steward = SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD));
        final SettingStore smp = SettingStore.using(database.dataSourceAs(DatabaseRole.SMP));
        final SettingStore proxy = SettingStore.using(database.dataSourceAs(DatabaseRole.PROXY));

        try (Connection listener = database.dataSourceAs(DatabaseRole.STEWARD).getConnection();
                Statement statement = listener.createStatement()) {
            statement.execute("LISTEN " + Channel.SETTINGS.sqlName());
            statement.execute("LISTEN " + Channel.SETTING_META.sqlName());
            final PGConnection pg = listener.unwrap(PGConnection.class);

            smp.publish("smp", "distances", SCHEMA, "{\"view-distance\":32}", List.of(), true);
            assertChannel(pg, Channel.SETTING_META, "smp");

            smp.problem("smp", "distances", "view-distance must be positive");
            assertChannel(pg, Channel.SETTING_META, "smp");

            proxy.reportConsumer("smp", "distances", "proxy", List.of("view-distance"));
            assertChannel(pg, Channel.SETTING_META, "smp");

            proxy.consumerProblem("smp", "distances", "proxy", "invalid view-distance");
            assertChannel(pg, Channel.SETTING_META, "smp");

            assertTrue(steward.change("smp", "distances", Map.of("view-distance", "16"), ADMIN, held -> true));
            assertChannel(pg, Channel.SETTINGS, "smp");
        }
    }

    private static void assertChannel(final PGConnection pg, final Channel expected, final String payload)
            throws SQLException {
        final PGNotification[] notes = pg.getNotifications(5000);
        assertTrue(notes != null && notes.length > 0, "expected notification on " + expected.sqlName());
        assertEquals(
                List.of(expected.sqlName() + ":" + payload),
                Arrays.stream(notes)
                        .map(note -> note.getName() + ":" + note.getParameter())
                        .toList());
    }
}
