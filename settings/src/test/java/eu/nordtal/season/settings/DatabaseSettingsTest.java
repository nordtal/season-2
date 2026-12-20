package eu.nordtal.season.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.database.setting.SettingStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Checks that a group takes the spec's defaults, then the admin's values, then the environment, and is published. */
class DatabaseSettingsTest {

    private static final Group<ExampleSpec> EXAMPLE = Group.of("example", ExampleSpec.class)
            .checkedBy(values -> {
                if (values.viewDistance() > 32) {
                    throw new IllegalArgumentException("view-distance is above 32");
                }
            })
            .whileRunning();

    private final MemorySettingStore store = new MemorySettingStore();

    @Test
    void nothingStoredIsTheSpecsDefaultsAndTheGroupIsPublished() throws Exception {
        final ExampleSpec values = store.settings("smp").load(EXAMPLE).get();

        assertEquals(0, values.viewDistance());
        assertEquals("nordtal", values.name());
        final SettingStore.Group published = store.group("smp", "example").orElseThrow();
        assertTrue(published.schema().contains("\"view-distance\""), published.schema());
        assertTrue(published.live());
        assertEquals(List.of(), published.environment());
        assertNull(published.problem());
    }

    @Test
    void aStoredValueIsTakenAndListsAndNestedGroupsToo() throws Exception {
        store.set("smp", "example", "view-distance", 12).set("smp", "example", "nested.words", List.of("x", "y"));

        final ExampleSpec values = store.settings("smp").load(EXAMPLE).get();

        assertEquals(12, values.viewDistance());
        assertEquals(List.of("x", "y"), values.nested().words());
    }

    @Test
    void aProcessDefaultIsWhatItRunsWithAndWhatStewardIsShown() throws Exception {
        final Group<ExampleSpec> distances = EXAMPLE.defaulting("view-distance", 32);

        assertEquals(32, store.settings("smp").load(distances).get().viewDistance());
        assertTrue(store.group("smp", "example").orElseThrow().defaults().contains("\"view-distance\":32"));
        store.set("smp", "example", "view-distance", 12);
        assertEquals(12, store.settings("smp").load(distances).get().viewDistance());
    }

    @Test
    void theEnvironmentWinsAndOnlyItsPathIsPublished() throws Exception {
        final Map<String, String> variables = Map.of("NORDTAL_TEST_EXAMPLE_NAME", "from-the-host");
        store.set("smp", "example", "name", "from-steward");

        final ExampleSpec values = store.settings(
                        "smp", Environment.of("NORDTAL_TEST").reading(variables::get))
                .load(EXAMPLE)
                .get();

        assertEquals("from-the-host", values.name());
        final SettingStore.Group published = store.group("smp", "example").orElseThrow();
        assertEquals(List.of("name"), published.environment());
        assertFalse(published.defaults().contains("from-the-host"), "an environment value is never published");
    }

    @Test
    void aTrialReadsTheChangeOverTheStoredRowsAndTheCheckRefusesItWithoutSavingIt() throws Exception {
        store.set("smp", "example", "view-distance", 12).set("smp", "example", "name", "stored");
        final DatabaseSettings settings = store.settings("smp");

        final ExampleSpec tried =
                settings.trial(EXAMPLE, new SettingsChange("example", Map.of("view-distance", "20"), List.of("name")));

        assertEquals(20, tried.viewDistance());
        assertEquals("nordtal", tried.name(), "a reset path is back at its default");
        final SettingsException refused = assertThrows(
                SettingsException.class,
                () -> settings.trial(EXAMPLE, new SettingsChange("example", Map.of("view-distance", "99"), List.of())));
        assertTrue(refused.getMessage().contains("view-distance is above 32"), refused.getMessage());
        assertEquals(12, settings.load(EXAMPLE).get().viewDistance(), "a trial stores nothing");
    }

    @Test
    void aRefusedTrialNamesTheSettingAndTheRuleOrElseTheWholeGroup() {
        final Group<ExampleSpec> bounded = Group.of("example", ExampleSpec.class)
                .checkedBy(values -> Checks.requireBetween("view-distance", values.viewDistance(), 2, 32));
        final SettingsChange far = new SettingsChange("example", Map.of("view-distance", "99"), List.of());

        final SettingRefused named = SettingRefused.of(
                assertThrows(
                        SettingsException.class, () -> store.settings("smp").trial(bounded, far)),
                "example");
        final SettingRefused unnamed = SettingRefused.of(
                assertThrows(
                        SettingsException.class, () -> store.settings("smp").trial(EXAMPLE, far)),
                "example");

        assertEquals(
                List.of("view-distance", SettingRule.AT_MOST, "32", "view-distance must be at most 32, was 99"),
                List.of(
                        named.setting(),
                        named.rule(),
                        String.valueOf(named.value()),
                        String.valueOf(named.getMessage())));
        assertEquals(
                List.of("example", SettingRule.VALID, "example: view-distance is above 32"),
                List.of(unnamed.setting(), unnamed.rule(), String.valueOf(unnamed.getMessage())),
                "a check that names no setting refuses its group, and only the log says why");
    }

    @Test
    void aStoredValueTheCheckRefusesLeavesTheDefaultsAndSaysWhy() throws Exception {
        store.set("smp", "example", "view-distance", 99).set("smp", "example", "name", "kept-out-too");

        final ExampleSpec values = store.settings("smp").load(EXAMPLE).get();

        assertEquals(0, values.viewDistance());
        assertEquals("nordtal", values.name(), "a refused group is refused as a whole");
        final String problem = store.group("smp", "example").orElseThrow().problem();
        assertTrue(problem != null && problem.contains("view-distance"), String.valueOf(problem));
    }

    @Test
    void aRefusedReloadKeepsTheValuesInUseAndTheNextGoodOneClearsTheProblem() throws Exception {
        final Setting<ExampleSpec> example = store.settings("smp").load(EXAMPLE);
        store.set("smp", "example", "view-distance", 99);

        assertThrows(SettingsException.class, example::reload);
        assertEquals(0, example.get().viewDistance());
        assertTrue(store.group("smp", "example").orElseThrow().problem() != null);

        store.set("smp", "example", "view-distance", 16);
        example.reload();
        assertEquals(16, example.get().viewDistance());
        assertNull(store.group("smp", "example").orElseThrow().problem());
    }

    @Test
    void theInstanceHandedOutReadsThroughToEveryReload() throws Exception {
        final Setting<ExampleSpec> example = store.settings("smp").load(EXAMPLE);
        final ExampleSpec held = example.get();
        store.set("smp", "example", "view-distance", 12);

        example.reload();

        assertEquals(12, held.viewDistance());
    }

    @Test
    void aReloadSaysWhetherTheValuesChanged() throws Exception {
        final Setting<ExampleSpec> example = store.settings("smp").load(EXAMPLE);

        assertFalse(example.reload(), "nothing stored changed");
        store.set("smp", "example", "view-distance", 12);
        assertTrue(example.reload());
        assertFalse(example.reload(), "the same row again is no change");
    }

    @Test
    void aStoredSecretOrAPathTheSpecLacksIsIgnored() throws Exception {
        store.set("smp", "example", "token", "leaked").set("smp", "example", "retired", 5);

        final ExampleSpec values = store.settings("smp").load(EXAMPLE).get();

        assertEquals("", values.token());
    }

    @Test
    void aGroupThatAppliesAtTheNextStartIsNeverReloaded() throws Exception {
        final Setting<ExampleSpec> atStart = store.settings("smp").load(Group.of("example", ExampleSpec.class));

        assertThrows(IllegalStateException.class, atStart::reload);
        assertFalse(store.group("smp", "example").orElseThrow().live());
    }

    @Test
    void aNetworkWideGroupIsPublishedOnlyByStewardAndConsumersReportTheirOwnState() throws Exception {
        final Map<String, String> variables = Map.of("NORDTAL_TEST_EXAMPLE_NAME", "from-the-host");
        store.set(SettingStore.NETWORK, "example", "name", "everywhere");

        final ExampleSpec smpValues = store.settings(
                        "smp", Environment.of("NORDTAL_TEST").reading(variables::get))
                .load(EXAMPLE.networkWide())
                .get();

        assertEquals("everywhere", smpValues.name());
        assertTrue(store.group(SettingStore.NETWORK, "example").isEmpty(), "non-steward services do not publish");
        assertTrue(store.group("smp", "example").isEmpty());

        store.settings(SettingStore.STEWARD).load(EXAMPLE.networkWide());
        final SettingStore.Group published =
                store.group(SettingStore.NETWORK, "example").orElseThrow();
        assertEquals(List.of(), published.environment());
        assertNull(published.problem());

        store.set(SettingStore.NETWORK, "example", "view-distance", 99);
        store.settings("smp").load(EXAMPLE.networkWide());
        final SettingStore.Group afterRefusal =
                store.group(SettingStore.NETWORK, "example").orElseThrow();
        assertTrue(
                afterRefusal.problem() != null && afterRefusal.problem().contains("smp:"),
                String.valueOf(afterRefusal.problem()));
    }

    @Test
    void theEnvironmentAloneServesTheBootstrap() throws Exception {
        final Map<String, String> variables = Map.of("NORDTAL_TEST_EXAMPLE_VIEW_DISTANCE", "7");

        final ExampleSpec values = EnvironmentSettings.of(
                        Environment.of("NORDTAL_TEST").reading(variables::get))
                .load(EXAMPLE.defaulting("name", "bootstrap"))
                .get();

        assertEquals(7, values.viewDistance());
        assertEquals("bootstrap", values.name());
    }

    @Test
    void readOnlyLoadsServiceAndNetworkGroupsWithoutWritingMetadataTables() throws Exception {
        store.set("steward-agent", "example", "view-distance", 12);
        store.set(SettingStore.NETWORK, "example", "name", "from-network");
        final SettingStore preMigration = (SettingStore) java.lang.reflect.Proxy.newProxyInstance(
                SettingStore.class.getClassLoader(), new Class<?>[] {SettingStore.class}, (proxy, method, args) -> {
                    if (List.of(
                                    "publish",
                                    "publishDetailed",
                                    "problem",
                                    "reportConsumer",
                                    "reportConsumerDetailed",
                                    "consumerProblem")
                            .contains(method.getName())) {
                        throw new IllegalStateException("relation \"setting_group_env\" does not exist");
                    }
                    return method.invoke(store, args);
                });
        final Environment environment = Environment.of("NORDTAL_TEST")
                .reading(key -> "NORDTAL_TEST_EXAMPLE_NAME".equals(key) ? "from-env" : null);
        final DatabaseSettings settings = DatabaseSettings.readOnly(
                preMigration,
                "steward-agent",
                environment,
                org.slf4j.LoggerFactory.getLogger(DatabaseSettingsTest.class));

        final ExampleSpec owned = settings.load(EXAMPLE).get();
        final ExampleSpec network = settings.load(EXAMPLE.networkWide()).get();

        assertEquals(12, owned.viewDistance());
        assertEquals("from-env", owned.name());
        assertEquals("from-network", network.name());

        store.set("steward-agent", "example", "view-distance", 99);
        store.set(SettingStore.NETWORK, "example", "view-distance", 99);
        assertEquals(0, settings.load(EXAMPLE).get().viewDistance());
        assertEquals(0, settings.load(EXAMPLE.networkWide()).get().viewDistance());
    }

    @Test
    void concurrentReloadsAreSerializedAndReportAChangeOnce() throws Exception {
        final AtomicInteger reloads = new AtomicInteger();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxConcurrent = new AtomicInteger();
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final CountDownLatch bothEntered = new CountDownLatch(2);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final SettingStore gated = (SettingStore) java.lang.reflect.Proxy.newProxyInstance(
                SettingStore.class.getClassLoader(), new Class<?>[] {SettingStore.class}, (proxy, method, args) -> {
                    if ("overrides".equals(method.getName()) && reloads.get() > 0) {
                        final int now = inFlight.incrementAndGet();
                        maxConcurrent.accumulateAndGet(now, Math::max);
                        try {
                            firstEntered.countDown();
                            bothEntered.countDown();
                            if (reloads.getAndIncrement() == 1) {
                                final var _ = releaseFirst.await(2, TimeUnit.SECONDS);
                            }
                            return method.invoke(store, args);
                        } finally {
                            inFlight.decrementAndGet();
                        }
                    }
                    return method.invoke(store, args);
                });
        final DatabaseSettings settings = DatabaseSettings.over(
                gated,
                "smp",
                Environment.of("NORDTAL_TEST").reading(key -> null),
                org.slf4j.LoggerFactory.getLogger(DatabaseSettingsTest.class));
        final Setting<ExampleSpec> example = settings.load(EXAMPLE);
        store.set("smp", "example", "view-distance", 12);
        reloads.set(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final Future<Boolean> first = pool.submit(example::reload);
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS));
            final Future<Boolean> second = pool.submit(example::reload);
            final boolean overlapped = bothEntered.await(150, TimeUnit.MILLISECONDS);
            releaseFirst.countDown();
            final boolean firstChanged = first.get(5, TimeUnit.SECONDS);
            final boolean secondChanged = second.get(5, TimeUnit.SECONDS);
            assertFalse(overlapped, "two reloads must not read overrides concurrently");
            assertEquals(1, maxConcurrent.get());
            assertTrue(firstChanged ^ secondChanged, "exactly one reload reports the change");
            assertEquals(12, example.get().viewDistance());
        }
    }
}
