package eu.nordtal.season.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.messages.Tone;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks that a Paper process publishes its group under its own role and takes an admin's change from Steward. */
class DatabaseSettingsIntegrationTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseSettingsIntegrationTest.class);

    @Test
    void aChangeStewardMakesReachesTheProcessOnTheSignal() throws Exception {
        final TestDatabase database = TestDatabase.fresh();
        final DatabaseSettings settings = DatabaseSettings.over(
                SettingStore.using(database.dataSourceAs(DatabaseRole.SMP)),
                "smp",
                Environment.of("NORDTAL_TEST").reading(variable -> null),
                LOGGER);
        final Setting<ExampleSpec> example =
                settings.load(Group.of("example", ExampleSpec.class).whileRunning());
        assertEquals("nordtal", example.get().name());

        final Semaphore changed = new Semaphore(0);
        try (SignalHub hub = SignalHub.open(
                database.jdbcUrl(), database.username(), database.password(), 5, "settings-test", LOGGER)) {
            settings.listen(hub, () -> {
                try {
                    example.reload();
                } catch (final SettingsException refused) {
                    throw new IllegalStateException(refused);
                }
                changed.release();
            });
            hub.start();
            SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD))
                    .change("smp", "example", Map.of("name", "\"from-steward\""), Actor.STEWARD, current -> true);

            assertTrue(changed.tryAcquire(30, TimeUnit.SECONDS), "the change never reached the process");
        }
        assertEquals("from-steward", example.get().name());
    }

    @Test
    void aServiceReadsTheNetworkColours() throws Exception {
        final TestDatabase database = TestDatabase.fresh();
        SettingStore.using(database.dataSourceAs(DatabaseRole.STEWARD))
                .change(
                        SettingStore.NETWORK,
                        Colours.GROUP.name(),
                        Map.of("good", "\"#123456\""),
                        Actor.STEWARD,
                        current -> true);

        final Map<Tone, String> colours =
                Colours.current(SettingStore.using(database.dataSourceAs(DatabaseRole.HUNGER_GAMES)), "smp");

        assertEquals("#123456", colours.get(Tone.GOOD));
        assertEquals(Tone.BAD.hex(), colours.get(Tone.BAD));
    }
}
