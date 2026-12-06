package eu.nordtal.season.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static eu.nordtal.season.architecture.Wiring.alwaysOnOneLine;
import static eu.nordtal.season.architecture.Wiring.callFrom;
import static eu.nordtal.season.architecture.Wiring.callInOrder;
import static eu.nordtal.season.architecture.Wiring.callOnOneLine;
import static eu.nordtal.season.architecture.Wiring.callOnceFrom;
import static eu.nordtal.season.architecture.Wiring.callOnlyFrom;
import static eu.nordtal.season.architecture.Wiring.isListed;
import static eu.nordtal.season.architecture.Wiring.neverCallFrom;
import static eu.nordtal.season.architecture.Wiring.reaches;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** How the SMP plugin reloads its track, settles duels and graves, guards its figure and stages its welcome. */
class SmpRulesTest {

    private static final String PLUGIN = "eu.nordtal.season.smp.SmpPlugin";
    private static final String COORDINATOR = "eu.nordtal.season.smp.TrackCoordinator";
    private static final String START = "eu.nordtal.season.smp.SmpStart";
    private static final String PLUGIN_BASE = "eu.nordtal.season.papercommon.plugin.NordtalPlugin";
    private static final String TRACK = "eu.nordtal.season.smp.milestone.MilestoneTrack";
    private static final String ENGINE = "eu.nordtal.season.smp.progress.ObjectiveEngine";
    private static final String POLLER = "eu.nordtal.season.smp.progress.StatisticPoller";
    private static final String DUELS = "eu.nordtal.season.smp.duel.Duels";
    private static final String DUEL_LISTENER = "eu.nordtal.season.smp.duel.DuelListener";
    private static final String NEGOTIATION = "eu.nordtal.season.smp.duel.Negotiation";
    private static final String GRAVES = "eu.nordtal.season.smp.grave.Graves";
    private static final String FIGURES = "eu.nordtal.season.papercommon.npc.Figures";
    private static final String FIGURE_GUARD = "eu.nordtal.season.papercommon.npc.FigureGuard";
    private static final String DIALOGUES = "eu.nordtal.season.papercommon.npc.NpcDialogues";
    private static final String PLATES = "eu.nordtal.season.smp.npc.NpcNamePlates";
    private static final String PORTAL_GATE = "eu.nordtal.season.smp.travel.PortalGate";
    private static final String PRESENCE = "eu.nordtal.season.smp.player.PlayerSurfacesListener";
    private static final String LANDING = "eu.nordtal.season.smp.world.LandingSite";

    private static final String SMP = "eu.nordtal.season.smp.";

    /**
     * The packages that are a feature of their own; the rest are shared or wire the features together.
     *
     * The shared ones are the track, aura, the surfaces, the settings, the world and the ports; the root and
     * {@code command} wire.
     */
    private static final List<String> FEATURES =
            List.of("duel", "grave", "npc", "progress", "protect", "rail", "travel", "welcome", "wheel");

    /** Everything that outlives a reload and reads the milestone track. */
    private static final List<String> TRACK_READERS = List.of(
            ENGINE, POLLER, "eu.nordtal.season.smp.progress.GateHolders", "eu.nordtal.season.smp.npc.ObjectivesMenu");

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = Codebase.classes();
    }

    /** A settings change replaces the field, so every long-lived reader is handed a way to read it, not a track. */
    @Test
    void everyReaderOfTheTrackSeesAReload() {
        for (final String reader : TRACK_READERS) {
            for (final JavaConstructor constructor : classes.get(reader).getConstructors()) {
                final List<String> parameters = constructor.getRawParameterTypes().stream()
                        .map(JavaClass::getName)
                        .toList();
                assertTrue(
                        parameters.contains("java.util.function.Supplier") && !parameters.contains(TRACK),
                        reader + " is handed a track rather than a way to read the current one, so a settings"
                                + " change would leave it on the definitions the server started with");
            }
        }
        classes()
                .that(isListed(START))
                .should(callFrom(
                        "wireProgressEngine",
                        "ObjectiveEngine#<init>",
                        "StatisticPoller#<init>",
                        "GateHolders#<init>",
                        "SmpPlugin#appliedSnapshot"))
                .andShould(callFrom("wireNpc", "ObjectivesMenu#<init>", "SmpPlugin#appliedSnapshot"))
                .check(classes);
        // A reload writes the field off the server thread, and every reader is on it.
        assertTrue(
                classes.get(PLUGIN).getField("track").getModifiers().contains(JavaModifier.VOLATILE),
                "SmpPlugin.track is not volatile");
    }

    /**
     * A start and a settings save check the track against the server through one coordinator.
     * A reload is checked against the server and the rows, written, applied, and only then swept.
     */
    @Test
    void aReloadIsCheckedWrittenAppliedThenSwept() {
        classes()
                .that(isListed(PLUGIN))
                .should(callFrom("loadMilestoneTrack", "TrackCoordinator#activateAtStart"))
                .andShould(callInOrder(
                        "reloadMilestoneTrack",
                        "TrackCoordinator#reloadPair",
                        "SmpPlugin#track",
                        "SmpPlugin#completeWhateverTheNewTargetsAlreadyReach"))
                .because("the sweep decides against the targets in the rows, and a refused reload must never be"
                        + " applied")
                .check(classes);
        classes()
                .that(isListed(COORDINATOR))
                .should(callInOrder("validateComposed", "TrackNames#validate", "TrackValidation#validate"))
                .andShould(callOnOneLine(
                        "reloadPairLocked",
                        "StoredProgress#<init>",
                        "TrackDao#storedMilestones",
                        "TrackDao#storedObjectives"))
                .because("the reload checks against stored progress and the live registry before writing rows")
                .check(classes);
    }

    /** A start writes the rows, then sweeps them with the engine it has wired, as a reload does. */
    @Test
    void aStartWritesTheRowsThenSweepsThemWithTheEngine() {
        classes()
                .that(isListed(PLUGIN))
                .should(callInOrder("enable", "SmpStart#wireProgressEngine", "SmpPlugin#loadSeasonStateAndSweep"))
                .andShould(neverCallFrom("enable", "SmpPlugin#loadSeasonState"))
                .andShould(callInOrder(
                        "loadSeasonStateAndSweep",
                        "SmpPlugin#loadSeasonState",
                        "SmpPlugin#completeWhateverTheNewTargetsAlreadyReach"))
                .because("an objective whose lowered target its amount already reaches stays open until something"
                        + " completes it, and the sweep needs the engine")
                .check(classes);
    }

    /** The rows carry the targets payouts are computed from, so a reload writes all of them or none. */
    @Test
    void theRowsAreWrittenInOneTransaction() {
        classes()
                .that(isListed(COORDINATOR))
                .should(callFrom("reloadPair", "Jdbi#inTransaction"))
                .andShould(callInOrder("ensureRows", "TrackDao#ensureMilestone", "TrackDao#ensureObjective"))
                .because("a reload that failed half way would leave the targets payouts are computed from mixed")
                .check(classes);
    }

    /** A credit with the finish and payout it causes is one write, and so is an unlock with the next activation. */
    @Test
    void everyStepOfTheTrackIsOneTransaction() {
        classes()
                .that(isListed(ENGINE))
                .should(callFrom("credit", "Jdbi#inTransaction"))
                .andShould(callFrom("creditAdvancement", "Jdbi#inTransaction"))
                .andShould(callFrom("finishObjective", "Jdbi#inTransaction"))
                .andShould(callFrom("unlockMilestone", "Jdbi#inTransaction"))
                .andShould(callInOrder("credit", "Jdbi#inTransaction", "ObjectiveEngine#afterCommit"))
                .andShould(callInOrder("finishObjective", "Jdbi#inTransaction", "ObjectiveEngine#afterCommit"))
                .because("a payout that fails half way must not leave a delivery credited and its items handed back,"
                        + " and nobody is told about a finish before it holds")
                .check(classes);
    }

    /** The features talk through the identity service, the hub and the ports, never through each other's classes. */
    @Test
    void noFeatureReachesIntoAnother() {
        for (final String feature : FEATURES) {
            noClasses()
                    .that()
                    .resideInAPackage(SMP + feature + "..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(FEATURES.stream()
                            .filter(other -> !other.equals(feature))
                            .map(other -> SMP + other + "..")
                            .toArray(String[]::new))
                    .because("a feature that knows another's classes cannot change without it; what one needs of"
                            + " another is a port in " + SMP + "port")
                    .check(classes);
        }
    }

    /** One unlock is built from one track, and a changed track starts the statistic baselines over. */
    @Test
    void aReaderTakesOneTrackAtATime() {
        classes()
                .that(isListed(ENGINE))
                .should(callOnceFrom("unlockMilestone", "Supplier#get"))
                .because("two reads can answer two tracks and name a milestone the state does not hold")
                .check(classes);
        classes()
                .that(isListed(POLLER))
                .should(callInOrder("poll", "Supplier#get", "StatisticPoller#sampledUnder", "Map#clear"))
                .because("a baseline read under the old definitions credits a widened objective with everything"
                        + " that was already there")
                .check(classes);
    }

    /** A dead fighter is respawned at once and gets their own life back behind the screen; a living one at once. */
    @Test
    void aFighterGetsTheirOwnLifeBackWithoutWaiting() {
        classes()
                .that(isListed(DUELS))
                .should(callInOrder("restore", "Player#isDead", "Map#put", "Spigot#respawn", "SavedState#restore"))
                .andShould(callOnOneLine("restore", "SavedState#restore", "Duels#exit"))
                .andShould(callFrom("restore", "Player#showTitle"))
                .andShould(callInOrder("respawned", "Map#remove", "PaperScheduler#onMain", "SavedState#restore"))
                .because("the parked state is process memory only, and the outcome is read off the screen")
                .check(classes);
        handled(DUEL_LISTENER, "org.bukkit.event.player.PlayerRespawnEvent");
        classes()
                .that(isListed(DUEL_LISTENER))
                .should(callFrom("onRespawn", "Duels#respawned"))
                .check(classes);
    }

    /** The two Discord ids are read at the start, since the base forgets an identity on quit before it is settled. */
    @Test
    void aQuitCostsTheSameAsALoss() {
        classes()
                .that(isListed(DUELS))
                .should(callOnlyFrom("begin", "Identities#discordIdOf"))
                .andShould(callFrom("book", "ActiveDuel#discordIds"))
                .check(classes);
    }

    /** A duel begins and ends a tick after the event, and its lethal blow is cancelled rather than shown. */
    @Test
    void aDuelMovesNobodyInsideTheEventThatDecidedIt() {
        handled(DUEL_LISTENER, "org.bukkit.event.entity.EntityDamageEvent");
        classes()
                .that(isListed(NEGOTIATION))
                .should(callOnlyFrom("start", "Duels#begin"))
                .andShould(callOnceFrom("start", "Duels#begin"))
                .andShould(callOnlyFrom("tick", "Negotiation#start"))
                .because("a teleport inside a move event is undone once its handlers return, and only the"
                        + " countdown's own task starts the duel")
                .check(classes);
        classes()
                .that(isListed(DUEL_LISTENER))
                .should(callOnOneLine("onDeath", "PaperScheduler#onMain", "Duels#decide"))
                .andShould(callOnceFrom("onDeath", "Duels#decide"))
                .andShould(callInOrder("onDamage", "EntityDamageEvent#setCancelled", "Duels#decide"))
                .andShould(callOnOneLine("onDamage", "PaperScheduler#onMain", "Duels#decide"))
                .andShould(callOnceFrom("onDamage", "Duels#decide"))
                .because("the grave listener asks about the arena after this one, and a death cannot be un-shown")
                .check(classes);
    }

    /** One grave is one window, settled by the last viewer, and its head comes back on close, not with the loot. */
    @Test
    void oneGraveIsOneWindowAndTheHeadIsNotLoot() {
        classes()
                .that(isListed(GRAVES))
                .should(callOnOneLine("open", "Map#computeIfAbsent", "Graves#window"))
                .andShould(callOnlyFrom("window", "GraveWindow#<init>"))
                .andShould(callOnceFrom("window", "GraveWindow#<init>"))
                .andShould(callOnOneLine("onClosed", "PaperScheduler#onMain", "Graves#settle"))
                .andShould(callOnceFrom("onClosed", "Graves#settle"))
                .andShould(callFrom("settle", "Inventory#getViewers", "Graves#returnHeadToPlayer"))
                .andShould(neverCallFrom("settle", "GravePanel#headSlot"))
                .andShould(neverCallFrom("takeAll", "GravePanel#headSlot"))
                .andShould(callInOrder(
                        "returnHeadToPlayer",
                        "GravePanel#headSlot",
                        "PlayerInventory#addItem",
                        "World#dropItemNaturally"))
                .because("a window per viewer paid the loot out twice, and Bukkit drops the viewer after the close")
                .check(classes);
    }

    /** A grave that settles sounds for everybody standing at it, in its own category. */
    @Test
    void aSettlingGraveSoundsAtTheGrave() {
        classes()
                .that(isListed(GRAVES))
                .should(callFrom("expire", "SmpSounds#playAt", "Feedback#RECLAIMED"))
                .andShould(callFrom("finishLooting", "SmpSounds#playAt", "Feedback#RECLAIMED"))
                .check(classes);
    }

    /** A figure's dialogue is the only way to hand in, so nothing may hurt, burn or shove it. */
    @Test
    void theFigureSurvivesAndIsTheOnlyOne() {
        final Map<String, String> guards = Map.of(
                "onDamage", "org.bukkit.event.entity.EntityDamageEvent",
                "onCombust", "org.bukkit.event.entity.EntityCombustEvent",
                "onKnockback", "io.papermc.paper.event.entity.EntityKnockbackEvent");
        guards.forEach((handler, event) -> {
            handled(FIGURE_GUARD, event);
            classes()
                    .that(isListed(FIGURE_GUARD))
                    .should(callFrom(
                            handler, "Figures#is", event.substring(event.lastIndexOf('.') + 1) + "#setCancelled"))
                    .check(classes);
        });
        assertFalse(
                classes.get(FIGURE_GUARD).getCodeUnits().stream()
                        .flatMap(unit -> unit.getInstanceofChecks().stream())
                        .anyMatch(check -> check.getRawType().getName().equals("org.bukkit.entity.Mannequin")),
                "the guard recognises the figure by type, which protects every mannequin on the server");
        classes()
                .that(isListed(DIALOGUES))
                .should(callOnOneLine("start", "FigureGuard#<init>", "PluginManager#registerEvents"))
                .check(classes);
        classes()
                .that(isListed(FIGURES))
                .should(callOnlyFrom("spawn", "World#spawn"))
                .andShould(callOnceFrom("spawn", "World#spawn"))
                .andShould(callFrom(
                        "dress",
                        "Mannequin#setImmovable",
                        "Mannequin#setInvulnerable",
                        "Mannequin#setSilent",
                        "Mannequin#setPersistent"))
                .because("a second way to the figure is where a flag is forgotten, and an unremembered one is"
                        + " defended by nobody")
                .check(classes);
        classes()
                .that(isListed(START))
                .should(callFrom("wireNpc", "NpcDialogues#<init>", "NpcDialogues#start", "NpcStore#follow"))
                .check(classes);
    }

    /** The name tag draws the figure's only label, and neither its own name nor the description under it is drawn. */
    @Test
    void theFigureCarriesOneLabel() {
        classes()
                .that(isListed(FIGURES))
                .should(callFrom("dress", "Mannequin#setDescription"))
                .andShould(neverCallFrom("dress", "Component#empty", "Mannequin#customName"))
                .because("a mannequin's own name is one text for all viewers, and left alone the description draws"
                        + " \"NPC\" under the name, and an empty one a blank strip")
                .check(classes);
        classes()
                .that(isListed(PLATES))
                .should(callFrom("attach", "NameTagManager#createEntityNameTag"))
                .andShould(callFrom("detach", "NameTagManager#removeEntityNameTag"))
                .check(classes);
        classes()
                .that(isListed(START))
                .should(callFrom("wireNpc", "NpcNamePlates#<init>"))
                .check(classes);
    }

    /** A refused portal ignition puts out the fire the flint and steel placed, a tick later. */
    @Test
    void aRefusedPortalLeavesNoFire() {
        classes()
                .that(isListed(PORTAL_GATE))
                .should(callInOrder("onPortalCreate", "PortalCreateEvent#setCancelled", "PortalGate#putOutTheFire"))
                .andShould(callInOrder("putOutTheFire", "PaperScheduler#onMain", "Block#setType"))
                .because("a block placed in the same call stack is placed again once the event returns")
                .check(classes);
    }

    /** The season's opening moment is built, registered, stopped at disable and run once the language is known. */
    @Test
    void theOpeningMomentRunsInThePlayersLanguage() {
        classes()
                .that(isListed(START))
                .should(callInOrder(
                        "wirePresenceInputs",
                        "BukkitCinematics#<init>",
                        "PluginManager#registerEvents",
                        "SeasonWelcome#<init>"))
                .andShould(callFrom(
                        "registerSurfaceListener", "PlayerSurfacesListener#<init>", "SeasonWelcome#onLanguageReady"))
                .check(classes);
        classes()
                .that(isListed(PLUGIN))
                .should(callFrom("languageKnown", "PlayerSurfacesListener#languageKnown"))
                .andShould(callFrom("disable", "BukkitCinematics#stop"))
                .because("Paper disables plugins before it saves players, so a running staging saves its blindness")
                .check(classes);
        classes()
                .that(isListed(PRESENCE))
                .should(callInOrder("languageKnown", "SystemLines#announceJoin", "Consumer#accept"))
                .andShould(neverCallFrom("onJoin", "Consumer#accept"))
                .because("the join line and the opening moment run once every join handler ran")
                .check(classes);
    }

    /** A wheel still turning at shutdown pays out through its one-shot latch, before the pool is gone. */
    @Test
    void aSpinStillRunningAtShutdownPaysOut() {
        classes()
                .that(isListed("eu.nordtal.season.smp.SmpPlugin"))
                .should(callFrom("disable", "Wheel#stop"))
                .because("Paper disables plugins before it disconnects players, and the spin is spent before the"
                        + " turn starts")
                .check(classes);
        classes()
                .that(isListed(PLUGIN_BASE))
                .should(callInOrder("onDisable", "Menus#stopAll", "NordtalPlugin#disable", "HikariDataSource#close"))
                .check(classes);
    }

    /** A world spawn is a coordinate, not a promise: a player only reaches one through {@code LandingSite}. */
    @Test
    void everyWorldSpawnIsLandingChecked() {
        classes()
                .that()
                .resideInAPackage("eu.nordtal.season.smp..")
                .and(DescribedPredicate.not(isListed(LANDING)))
                .should(alwaysOnOneLine(
                        reaches("org.bukkit.World", "getSpawnLocation"),
                        DescribedPredicate.describe(
                                "a landing check",
                                access -> access.getTargetOwner().getName().equals(LANDING)
                                        && Set.of("safeAt", "findSafeAt")
                                                .contains(access.getTarget().getName()))))
                .because("safeAt is free on a good spot and the difference between arriving and suffocating on a"
                        + " bad one")
                .check(classes);
    }

    /** Holds that the listener's method taking {@code event} is an event handler. */
    private static void handled(final String listener, final String event) {
        methods()
                .that()
                .areDeclaredIn(listener)
                .and()
                .haveRawParameterTypes(event)
                .should()
                .beAnnotatedWith("org.bukkit.event.EventHandler")
                .check(classes);
    }
}
