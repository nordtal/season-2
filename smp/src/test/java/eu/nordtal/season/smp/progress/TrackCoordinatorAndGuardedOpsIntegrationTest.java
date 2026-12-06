package eu.nordtal.season.smp.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.database.game.TrackResets;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.papercommon.command.Answer;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.smp.TrackCoordinator;
import eu.nordtal.season.smp.aura.AuraDao;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.config.SmpSettings;
import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import eu.nordtal.season.smp.milestone.TrackDao;
import eu.nordtal.season.smp.milestone.TrackNames;
import eu.nordtal.season.smp.milestone.TrackSnapshot;
import eu.nordtal.season.smp.milestone.Unlock;
import eu.nordtal.season.smp.port.Contributions;
import eu.nordtal.season.smp.port.ItemRewards;
import eu.nordtal.season.smp.state.SeasonState;
import eu.nordtal.season.smp.wheel.ExtraSpins;
import eu.nordtal.season.smp.wheel.SpinDao;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;

/**
 * Verifies guarded milestone operations and resumable follow-up reconciliation.
 * Also covers reset rebasing, coupled Border and Track reloads, and bootable pair recovery.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TrackCoordinatorAndGuardedOpsIntegrationTest {

    private static final DiscordId PLAYER = DiscordId.of("100000000000000099");
    private static final Logger LOGGER = Logger.getLogger(TrackCoordinatorAndGuardedOpsIntegrationTest.class.getName());
    private static final TrackNames.Server ALL_KNOWN = new TrackNames.Server() {
        @Override
        public boolean isItem(final Material material) {
            return true;
        }

        @Override
        public boolean isBlock(final Material material) {
            return true;
        }

        @Override
        public boolean hasAdvancement(final NamespacedKey key) {
            return true;
        }
    };

    private DataSource dataSource;
    private Jdbi jdbi;
    private @Nullable Server replaced;
    private final List<Runnable> asyncTasks = new ArrayList<>();

    @BeforeAll
    void startDatabaseAndServer() throws ReflectiveOperationException {
        dataSource = TestDatabase.fresh().dataSource();
        jdbi = Jdbis.over(dataSource);
        final Field server = bukkitServer();
        replaced = (Server) server.get(null);
        final BukkitScheduler scheduler = (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(),
                new Class<?>[] {BukkitScheduler.class},
                (proxy, method, args) -> {
                    if ("runTask".equals(method.getName()) && args != null && args.length >= 2) {
                        ((Runnable) args[1]).run();
                    } else if ("runTaskAsynchronously".equals(method.getName()) && args != null && args.length >= 2) {
                        asyncTasks.add((Runnable) args[1]);
                    }
                    return fake(BukkitTask.class, Map.of());
                });
        server.set(
                null,
                fake(
                        Server.class,
                        Map.of("getLogger", LOGGER, "getScheduler", scheduler, "getOnlinePlayers", List.of())));
    }

    @AfterAll
    void restoreServer() throws ReflectiveOperationException {
        bukkitServer().set(null, replaced);
    }

    @BeforeEach
    void resetTables() {
        asyncTasks.clear();
        jdbi.useHandle(handle -> handle.execute(
                "TRUNCATE TABLE smp_milestone, smp_track_state, smp_applied_milestone, smp_applied_setting_node,"
                        + " smp_reset, smp_reset_request, setting_override, discord_user CASCADE"));
        jdbi.useHandle(
                handle -> handle.execute("INSERT INTO discord_user (discord_id) VALUES ('" + PLAYER.value() + "')"));
    }

    @Test
    void advancementListenerDropsCreditWhenResetOccursBeforeAsyncTaskRuns() {
        final NamespacedKey advKey = NamespacedKey.minecraft("story/iron_tools");
        final MilestoneTrack track = advancementGateTrack(advKey);
        final SeasonState season = new SeasonState();
        season.refreshActive("settlement", List.of());
        final AtomicReference<TrackSnapshot> snapshot = new AtomicReference<>(new TrackSnapshot(track, 0L, "rev-1"));
        final ObjectiveEngine engine = newEngine(snapshot, season, new ArrayList<>());

        jdbi.useHandle(handle -> {
            handle.execute("INSERT INTO smp_track_state (id, reset_generation) VALUES (true, 0)");
            handle.execute("INSERT INTO smp_milestone (key, state) VALUES ('settlement', 'ACTIVE')");
            handle.execute("INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES"
                    + " ('settlement', 'gate', 'ADVANCEMENT', 0, 2)");
        });

        final UUID playerId = UUID.randomUUID();
        final var awards = eu.nordtal.season.spec.Specs.createUnsafe(
                eu.nordtal.season.smp.config.AdvancementAwardsSpec.class, Map.of("advancement-awards", List.of()));
        final var listener = new AdvancementListener(
                fake(Plugin.class, Map.of("getLogger", LOGGER)),
                jdbi,
                jdbi.onDemand(AuraDao.class),
                new ExtraSpins(jdbi.onDemand(SpinDao.class)),
                engine,
                singlePlayerIdentities(playerId),
                awards,
                null,
                null,
                snapshot::get,
                () -> java.util.Optional.ofNullable(season.active().key()));

        final var player = fake(org.bukkit.entity.Player.class, Map.of("getUniqueId", playerId, "isOnline", true));
        final var advancement = fake(org.bukkit.advancement.Advancement.class, Map.of("getKey", advKey));
        listener.onAdvancement(new org.bukkit.event.player.PlayerAdvancementDoneEvent(player, advancement, null));

        // Reset track before the queued async task executes.
        jdbi.useHandle(handle -> handle.execute("UPDATE smp_track_state SET reset_generation = 1"));
        snapshot.set(new TrackSnapshot(track, 1L, "rev-1"));

        assertFalse(asyncTasks.isEmpty(), "expected async advancement task to be queued");
        asyncTasks.forEach(Runnable::run);

        final ObjectiveRow after = jdbi.withHandle(handle ->
                handle.attach(TrackDao.class).objective("settlement", "gate").orElseThrow());
        assertEquals(0L, after.amount(), "stale advancement credit after reset must be dropped");
    }

    private static MilestoneTrack advancementGateTrack(final NamespacedKey advKey) {
        return new MilestoneTrack(List.of(new Milestone(
                "settlement",
                "Settlement",
                "Siedlung",
                Unlock.NOTHING,
                List.of(),
                false,
                List.of(new Objective(
                        "gate",
                        "Iron Tools",
                        "Eisenwerkzeug",
                        ObjectiveType.ADVANCEMENT,
                        "",
                        2L,
                        List.of(),
                        "",
                        List.of(),
                        advKey.toString(),
                        0,
                        0,
                        null)))));
    }

    private static eu.nordtal.season.papercommon.player.Identities singlePlayerIdentities(final UUID playerId) {
        final var identities = new eu.nordtal.season.papercommon.player.Identities(
                players -> List.of(new eu.nordtal.season.database.access.PlayerIdentity(
                        eu.nordtal.season.common.id.PlayerId.of(playerId),
                        PLAYER,
                        "Tester",
                        Locale.ENGLISH,
                        null,
                        null,
                        false,
                        false,
                        0,
                        0L)));
        identities.load(eu.nordtal.season.common.id.PlayerId.of(playerId));
        return identities;
    }

    @Test
    void sweepReachedTargetsRefusesStaleGenerationAndCompletesMatchingReachedObjectives() {
        final MilestoneTrack track = twoIronMilestonesTrack();
        final SeasonState season = new SeasonState();
        final List<List<String>> openedBorders = new ArrayList<>();
        final AtomicReference<TrackSnapshot> snapshot = new AtomicReference<>(new TrackSnapshot(track, 0L, "rev-1"));
        final ObjectiveEngine engine = newEngine(snapshot, season, openedBorders);

        jdbi.useHandle(handle -> {
            handle.execute("INSERT INTO smp_track_state (id, reset_generation) VALUES (true, 1)");
            handle.execute(
                    "INSERT INTO smp_milestone (key, state) VALUES ('settlement', 'ACTIVE'), ('expanse', 'LOCKED')");
            handle.execute("INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES"
                    + " ('settlement', 'iron', 'HAND_IN', 0, 64),"
                    + " ('expanse', 'iron', 'HAND_IN', 0, 128)");
        });

        // Stale reset generation (0 vs DB 1) does not complete anything.
        assertEquals(0, engine.sweepReachedTargets(0L, "rev-1"));
        assertFalse(jdbi.withHandle(h ->
                        h.attach(TrackDao.class).objective("settlement", "iron").orElseThrow())
                .completed());

        // Matching generation but below target (0 < 64) does not complete anything.
        snapshot.set(new TrackSnapshot(track, 1L, "rev-1"));
        assertEquals(0, engine.sweepReachedTargets(1L, "rev-1"));
        assertFalse(jdbi.withHandle(h ->
                        h.attach(TrackDao.class).objective("settlement", "iron").orElseThrow())
                .completed());

        // Stale revision does not complete even when amount reaches target.
        jdbi.useHandle(handle -> handle.execute(
                "UPDATE smp_objective SET amount = 64 WHERE milestone_key = 'settlement' AND key = 'iron'"));
        assertEquals(0, engine.sweepReachedTargets(1L, "rev-old"));
        assertFalse(jdbi.withHandle(h ->
                        h.attach(TrackDao.class).objective("settlement", "iron").orElseThrow())
                .completed());

        // Matching generation and revision completes the reached objective under TrackLock.
        assertEquals(1, engine.sweepReachedTargets(1L, "rev-1"));
        assertTrue(jdbi.withHandle(h ->
                        h.attach(TrackDao.class).objective("settlement", "iron").orElseThrow())
                .completed());
        assertEquals(List.of(List.of("ring-1")), openedBorders);
    }

    @Test
    void interruptedFollowUpAfterObjectivePayoutResumesOnceAndReconcilesBorder() {
        final MilestoneTrack track = twoIronMilestonesTrack();
        final SeasonState season = new SeasonState();
        final List<List<String>> openedBorders = new ArrayList<>();
        final AtomicReference<TrackSnapshot> snapshot = new AtomicReference<>(new TrackSnapshot(track, 0L, "rev-1"));
        final ObjectiveEngine engine = newEngine(snapshot, season, openedBorders);

        jdbi.useHandle(handle -> {
            handle.execute(
                    "INSERT INTO smp_milestone (key, state) VALUES ('settlement', 'ACTIVE'), ('expanse', 'LOCKED')");
            handle.execute("INSERT INTO smp_objective (milestone_key, key, type, amount, target) VALUES"
                    + " ('settlement', 'iron', 'HAND_IN', 64, 64),"
                    + " ('expanse', 'iron', 'HAND_IN', 0, 128)");
            handle.execute("INSERT INTO smp_contribution (objective_id, discord_id, amount)" + " SELECT id, '"
                    + PLAYER.value() + "', 64 FROM smp_objective WHERE milestone_key = 'settlement'");
        });

        final ObjectiveRow row = jdbi.withHandle(handle ->
                handle.attach(TrackDao.class).objective("settlement", "iron").orElseThrow());
        // Simulate interruption right after payout commit before milestone follow-up runs.
        engine.completeObjectiveOnlyForTest("settlement", row);

        assertEquals(60, (int)
                jdbi.withHandle(h -> h.attach(AuraDao.class).auraOf(PLAYER).orElseThrow()));
        assertTrue(jdbi.withHandle(TrackStateStore::readState).reconcilePending());
        assertEquals(
                "settlement",
                jdbi.withHandle(
                        h -> h.attach(TrackDao.class).activeMilestoneKey().orElseThrow()));

        // Resume follow-up work: unlocks settlement, activates expanse, reconciles border, pays no duplicate aura.
        assertTrue(engine.reconcileFollowUp(null));
        assertEquals(60, (int)
                jdbi.withHandle(h -> h.attach(AuraDao.class).auraOf(PLAYER).orElseThrow()));
        assertEquals(
                "expanse",
                jdbi.withHandle(
                        h -> h.attach(TrackDao.class).activeMilestoneKey().orElseThrow()));
        assertEquals(List.of(List.of("ring-1")), openedBorders);
        assertFalse(jdbi.withHandle(TrackStateStore::readState).reconcilePending());
    }

    @Test
    void guardedObjectiveCompletionRefusesUnboundWrongParentAlreadyDoneAndStaleGeneration() {
        final MilestoneTrack track = twoIronMilestonesTrack();
        final SeasonState season = new SeasonState();
        final AtomicReference<TrackSnapshot> snapshot = new AtomicReference<>(new TrackSnapshot(track, 2L, "rev-1"));
        final ObjectiveEngine engine = newEngine(snapshot, season, new ArrayList<>());

        jdbi.useHandle(handle -> {
            handle.execute("INSERT INTO smp_track_state (id, reset_generation) VALUES (true, 2)");
            handle.execute(
                    "INSERT INTO smp_milestone (key, state) VALUES ('settlement', 'UNLOCKED'), ('expanse', 'ACTIVE')");
            handle.execute("INSERT INTO smp_objective (milestone_key, key, type, amount, target, completed) VALUES"
                    + " ('settlement', 'iron', 'HAND_IN', 64, 64, now()),"
                    + " ('expanse', 'iron', 'HAND_IN', 0, 128, NULL)");
        });

        final Answer unbound = engine.finishObjectiveGuarded(null, "iron", null);
        assertEquals(
                ServerRefusal.UNBOUND_OBJECTIVE_REQUEST,
                assertInstanceOf(Answer.Refused.class, unbound).refusal().reason());

        final Answer wrongParent = engine.finishObjectiveGuarded("settlement", "iron", 2L);
        assertEquals(
                ServerRefusal.OBJECTIVE_PARENT_NOT_ACTIVE,
                assertInstanceOf(Answer.Refused.class, wrongParent).refusal().reason());
        assertFalse(jdbi.withHandle(h ->
                        h.attach(TrackDao.class).objective("expanse", "iron").orElseThrow())
                .completed());

        final Answer staleGen = engine.finishObjectiveGuarded("expanse", "iron", 1L);
        assertEquals(
                ServerRefusal.TRACK_RESET_CHANGED,
                assertInstanceOf(Answer.Refused.class, staleGen).refusal().reason());

        // Stale hand-in target returns 0 credited so items go back.
        final long staleCredit =
                engine.creditGuarded(new Contributions.Target("expanse", "iron", 1L, "rev-1"), PLAYER, 16L, null);
        assertEquals(0L, staleCredit);

        // Matching generation and parent succeeds once, then refuses retry as already complete.
        assertInstanceOf(Answer.Done.class, engine.finishObjectiveGuarded("expanse", "iron", 2L));
        // Re-activate expanse? No, completing the only objective unlocked expanse; verify retry on open milestone too.
        jdbi.useHandle(handle -> {
            handle.execute("UPDATE smp_milestone SET state = 'ACTIVE', unlocked = NULL WHERE key = 'expanse'");
        });
        final Answer alreadyDone = engine.finishObjectiveGuarded("expanse", "iron", 2L);
        assertEquals(
                ServerRefusal.OBJECTIVE_ALREADY_COMPLETE,
                assertInstanceOf(Answer.Refused.class, alreadyDone).refusal().reason());
    }

    @Test
    void resetRebasesRetainedObjectiveTypeAndTargetAndBootRecoversLastBootablePair() {
        final SettingStore store = SettingStore.using(dataSource);
        final DatabaseSettings settings = DatabaseSettings.readOnly(
                store, "smp", new Environment("NORDTAL_SMP", "milestones", k -> null), LoggerFactory.getLogger("test"));
        final Group<MilestonesSpec> milestonesGroup = Group.of("milestones", MilestonesSpec.class)
                .checkedBy(SmpSettings::checkMilestones)
                .whileRunning();
        final Group<CustomBorderSpec> borderGroup = SmpSettings.customBorderGroup("world");
        final TrackCoordinator coordinator =
                new TrackCoordinator(jdbi, store, settings, milestonesGroup, borderGroup, ALL_KNOWN, LOGGER);

        final TrackCoordinator.Applied initial = coordinator.activateAtStart();
        assertTrue(initial.track().size() > 0);
        // Simulate a completed objective row with an older type and target before reset.
        jdbi.useHandle(handle -> handle.execute(
                "UPDATE smp_objective SET type = 'STATISTIC', target = 9999, amount = 9999, completed = now()"
                        + " WHERE milestone_key = 'foothold' AND key = 'logs'"));

        new TrackResets(dataSource).request(Actor.HOST, "fresh season test");
        final TrackCoordinator.Applied afterReset =
                coordinator.startTrackOverIfDue().orElseThrow();
        assertEquals(1L, afterReset.resetGeneration());

        final TrackStateStore.StoredObjectiveRow rebased =
                jdbi.withHandle(TrackStateStore::readStoredObjectives).stream()
                        .filter(row -> "foothold".equals(row.milestoneKey()) && "logs".equals(row.key()))
                        .findFirst()
                        .orElseThrow();
        assertEquals("HAND_IN", rebased.type());
        assertEquals(2048L, rebased.target());
        assertEquals(0L, rebased.amount());

        // Invalid override keeps the applied pair on reload and recovers the bootable pair on restart.
        store.change("smp", "milestones", Map.of("milestones", "[]"), Actor.HOST, rows -> true);
        final TrackCoordinator.ActivationResult refusedReload = coordinator.reloadPair();
        assertFalse(refusedReload.applied());
        assertTrue(jdbi.withHandle(TrackStateStore::readState).refusedReason() != null);

        final TrackCoordinator restarted =
                new TrackCoordinator(jdbi, store, settings, milestonesGroup, borderGroup, ALL_KNOWN, LOGGER);
        final TrackCoordinator.Applied recovered = restarted.activateAtStart();
        assertEquals(initial.track().size(), recovered.track().size());
        assertEquals(1L, recovered.resetGeneration());
    }

    private ObjectiveEngine newEngine(
            final AtomicReference<TrackSnapshot> snapshot,
            final SeasonState season,
            final List<List<String>> openedBorders) {
        final Messages messages = Messages.load(getClass().getClassLoader(), "messages/smp", Locale.ENGLISH);
        return new ObjectiveEngine(
                fake(Plugin.class, Map.of("getLogger", LOGGER)),
                jdbi,
                snapshot::get,
                season,
                openedBorders::add,
                null,
                MessageRenderer.of(messages)
                        .reading(new AppliedDocuments(getClass().getClassLoader(), Set.of("smp"))),
                new ExtraSpins(jdbi.onDemand(SpinDao.class)),
                null,
                null,
                new ItemRewards() {
                    @Override
                    public void queue(final DiscordId recipient, final Objective.ItemReward reward) {}

                    @Override
                    public void handOutIfOnline(final DiscordId recipient) {}

                    @Override
                    public void handOutTo(final UUID player) {}
                },
                true);
    }

    private static MilestoneTrack twoIronMilestonesTrack() {
        return new MilestoneTrack(List.of(
                new Milestone(
                        "settlement",
                        "Settlement",
                        "Siedlung",
                        Unlock.BORDER,
                        List.of("ring-1"),
                        false,
                        List.of(new Objective(
                                "iron",
                                "Collect Iron",
                                "Eisen sammeln",
                                ObjectiveType.HAND_IN,
                                "",
                                64L,
                                List.of("minecraft:iron_ingot"),
                                "",
                                List.of(),
                                "",
                                60,
                                0,
                                null))),
                new Milestone(
                        "expanse",
                        "Expanse",
                        "Weite",
                        Unlock.NOTHING,
                        List.of(),
                        false,
                        List.of(new Objective(
                                "iron",
                                "More Iron",
                                "Mehr Eisen",
                                ObjectiveType.HAND_IN,
                                "",
                                128L,
                                List.of("minecraft:iron_ingot"),
                                "",
                                List.of(),
                                "",
                                100,
                                0,
                                null)))));
    }

    private static Field bukkitServer() throws NoSuchFieldException {
        final Field server = Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        return server;
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(final Class<T> type, final Map<String, Object> answers) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> answers.get(method.getName()));
    }
}
