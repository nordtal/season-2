package eu.nordtal.season.stewardagent.run;

import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.ServiceHold;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.RuntimeResult;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.settings.Database;
import eu.nordtal.season.stewardagent.config.AgentEnvironmentSpec;
import eu.nordtal.season.stewardagent.config.RunSpec;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Carries out one claimed {@link UpdateRequest} and answers with the stage it ended in, never throwing.
 *
 * The countdown starts only after resolving, so players are warned only when the plan has work.
 */
@Slf4j
public final class Runner implements RequestRunner {

    /** The interval at which the countdown re-reads the row, so a cancel ends the wait. */
    private static final Duration COUNTDOWN_TICK = Duration.ofSeconds(1);

    final RunSpec config;
    final java.util.function.Supplier<eu.nordtal.season.settings.network.BackupSpec> backupConfig;
    final AgentEnvironmentSpec environment;
    final Database database;
    final ContainerOps containers;
    final Snapshots backups;
    final UpdateDirectory directory;
    final Waiting waiting;

    /** The plugins an admin added, passed to every resolve. */
    final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins;

    final PluginRemoval removal;

    /**
     * Whether this is the one-shot a run was handed to, which recreates the long-running agent last.
     */
    final boolean oneShot;

    /** Builds the pack of this agent's release before an update's countdown. */
    final PackBuild pack;

    /** Whether the database already holds this release's migrations before a run's migrate step. */
    final BooleanSupplier schemaCurrent;

    /** Invoked after a verified backup finishes restarting servers, outside the stop window. */
    final Runnable afterBackup;

    /** Holds verified preconditions between enqueue and execution under the run lock. */
    final PreconditionStore preconditions;

    /** Builds the pack from this agent's image now, unless the active pack is already drawn from it. */
    @FunctionalInterface
    public interface PackBuild {

        /** For an agent without pack builds: there is nothing to build. */
        PackBuild NONE = runId -> {};

        /** Builds the pack for {@code runId}; it never throws, and a failed build keeps the active pack. */
        void build(long runId);
    }

    /** Built on first use, because a run that stops nothing never asks. */
    private volatile @Nullable Occupancy occupancy;

    Occupancy occupancy() {
        if (occupancy == null) {
            occupancy = Occupancy.over(database.dataSource(), waiting::now);
        }
        return occupancy;
    }

    /** Built on first use, on the run's own clock. */
    private volatile @Nullable SeasonDirectory season;

    SeasonDirectory season() {
        if (season == null) {
            final InstantSource clock = waiting::now;
            season = SeasonDirectory.using(database.dataSource(), clock.withZone(ZoneOffset.UTC));
        }
        return season;
    }

    /** {@code message()} is set whenever the runtime could not be reached, the only case this asks for it. */
    static String unreachableMessage(final RuntimeResult runtime) {
        return Objects.requireNonNull(runtime.message(), "unreachable result carries no message");
    }

    /** Package-visible so a test can drive a thirty-second countdown without waiting for one. */
    Runner(
            final RunSpec config,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting) {
        this(
                config,
                database,
                containers,
                backups,
                directory,
                waiting,
                eu.nordtal.season.stewardagent.plugin.PluginDirectory.NONE,
                PluginRemoval.NONE);
    }

    Runner(
            final RunSpec config,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting,
            final PluginRemoval removal) {
        this(
                config,
                database,
                containers,
                backups,
                directory,
                waiting,
                eu.nordtal.season.stewardagent.plugin.PluginDirectory.NONE,
                removal);
    }

    public Runner(
            final RunSpec config,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final PluginRemoval removal) {
        this(
                config,
                new AgentEnvironmentSpec() {},
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal);
    }

    Runner(
            final RunSpec config,
            final AgentEnvironmentSpec environment,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final PluginRemoval removal) {
        this(
                config,
                () -> eu.nordtal.season.spec.Specs.createDefault(eu.nordtal.season.settings.network.BackupSpec.class),
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal);
    }

    public Runner(
            final RunSpec config,
            final java.util.function.Supplier<eu.nordtal.season.settings.network.BackupSpec> backupConfig,
            final AgentEnvironmentSpec environment,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final PluginRemoval removal) {
        this(
                config,
                backupConfig,
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal,
                false,
                PackBuild.NONE,
                () -> true,
                () -> {},
                PreconditionStore.inMemory(waiting::now));
    }

    private Runner(
            final RunSpec config,
            final java.util.function.Supplier<eu.nordtal.season.settings.network.BackupSpec> backupConfig,
            final AgentEnvironmentSpec environment,
            final Database database,
            final ContainerOps containers,
            final Snapshots backups,
            final UpdateDirectory directory,
            final Waiting waiting,
            final eu.nordtal.season.stewardagent.plugin.PluginDirectory plugins,
            final PluginRemoval removal,
            final boolean oneShot,
            final PackBuild pack,
            final BooleanSupplier schemaCurrent,
            final Runnable afterBackup,
            final PreconditionStore preconditions) {
        this.oneShot = oneShot;
        this.pack = pack;
        this.schemaCurrent = Objects.requireNonNull(schemaCurrent, "schemaCurrent");
        this.afterBackup = Objects.requireNonNull(afterBackup, "afterBackup");
        this.preconditions = Objects.requireNonNull(preconditions, "preconditions");
        this.plugins = plugins;
        this.removal = removal;
        this.config = config;
        this.backupConfig = backupConfig;
        this.environment = environment;
        this.database = database;
        this.containers = containers;
        this.backups = backups;
        this.directory = directory;
        this.waiting = waiting;
    }

    public Runner asOneShot() {
        return new Runner(
                config,
                backupConfig,
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal,
                true,
                pack,
                schemaCurrent,
                afterBackup,
                preconditions);
    }

    /** Returns this runner building the pack with {@code builds} before an update's countdown. */
    public Runner buildingPack(final PackBuild builds) {
        return buildingPack(builds, () -> true);
    }

    /**
     * Returns this runner building the pack with {@code builds}, deferring it until after {@code migrate}
     * whenever {@code schemaCurrent} reports pending migrations.
     */
    public Runner buildingPack(final PackBuild builds, final BooleanSupplier schemaCurrent) {
        return new Runner(
                config,
                backupConfig,
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal,
                oneShot,
                builds,
                schemaCurrent,
                afterBackup,
                preconditions);
    }

    /** Returns this runner calling {@code hook} after a verified backup finishes restarting servers. */
    public Runner afterBackup(final Runnable hook) {
        return new Runner(
                config,
                backupConfig,
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal,
                oneShot,
                pack,
                schemaCurrent,
                hook,
                preconditions);
    }

    /** Returns this runner reading bound update preconditions from {@code store}. */
    public Runner withPreconditions(final PreconditionStore store) {
        return new Runner(
                config,
                backupConfig,
                environment,
                database,
                containers,
                backups,
                directory,
                waiting,
                plugins,
                removal,
                oneShot,
                pack,
                schemaCurrent,
                afterBackup,
                store);
    }

    @Override
    public Outcome run(final UpdateRequest request, final Consumer<RunStage> progress) {
        final Steps record = new Steps(directory.recorder(), request.id());
        // Before the first step, so every step is shown under a stage. Only an update has more to work out.
        final RunStage first = request.kind() == UpdateKind.UPDATE ? RunStage.RESOLVING : RunStage.PLANNED;
        progress.accept(first);
        try {
            final UpdateRun steps = new UpdateRun(request.id(), containers, backups, progress, record);
            // Read before anything is planned, so a run that cannot stop a server never moves a jar.
            final RuntimeResult runtime = steps.check();
            if (!runtime.reached()) {
                log.warn("runtime unreachable: request={} cause={}", request.id(), unreachableMessage(runtime));
                record.ended(RunStep.Kind.RUNTIME, null, RunStep.Outcome.FAILED, RunStep.Reason.UNREACHABLE);
                preconditions.clearRun(request.id());
                return Outcome.failed();
            }
            // The row is the lock: the inbox holds one open run at a time.
            final Kinds.Planned planned = plan(request, progress, record);
            if (planned.outcome() != null) {
                if (!planned.outcome().isHandedOver()) {
                    preconditions.clearRun(request.id());
                }
                return withSwapTarget(planned.outcome(), planned);
            }
            if (first != RunStage.PLANNED) {
                progress.accept(RunStage.PLANNED);
            }
            final Outcome carried =
                    new Run(this, steps, runtime, progress).carryOut(request, Objects.requireNonNull(planned.plan()));
            preconditions.clearRun(request.id());
            if (oneShot && carried.stage() == RunStage.CANCELLED && planned.packChange() != null) {
                // Nothing of the release went in, so its pack does not either. Intervening publications survive.
                UpdatePack.restore(this, request, planned.packChange());
            }
            return withSwapTarget(carried, planned);
        } catch (final RuntimeException failure) {
            preconditions.clearRun(request.id());
            log.error("request failed: request={} kind={}", request.id(), request.kind(), failure);
            record.endOpen(RunStep.Outcome.FAILED, RunStep.Reason.UNEXPECTED);
            return Outcome.failed();
        }
    }

    private static Outcome withSwapTarget(final Outcome outcome, final Kinds.Planned planned) {
        if (!planned.swapsPack()) {
            return outcome;
        }
        final UpdatePack.@Nullable Change change = planned.packChange();
        return outcome.swappingPack(
                change == null ? null : change.newPublicationId(), change == null ? null : change.newSha1());
    }

    private Kinds.Planned plan(final UpdateRequest request, final Consumer<RunStage> progress, final Steps record) {
        return switch (request.kind()) {
            case UPDATE -> Kinds.update(this, request, progress, record);
            case RESTART -> Kinds.restart(this, request, record);
            case BACKUP -> Kinds.backup(this, record);
            case DOWN -> Kinds.down(this, request, record);
            case START -> Kinds.start(this, request, record);
            case RECREATE -> Kinds.remake(this, request, false, record);
            case DEPLOY -> Kinds.remake(this, request, true, record);
            case REMOVE_PLUGIN -> Kinds.removePlugin(this, request, record);
            case RESTORE -> Restores.restore(this, request, record);
            case ROLLBACK -> Rollbacks.plan(this, request, record);
            case INSTALL -> throw new IllegalStateException("a start-up install is written settled and never claimed");
            case SWITCH_MODE -> ModeSwitch.plan(this, request, record);
            case LIVE_SWAP -> LiveSwap.carryOut(this, request, progress, record);
        };
    }

    /**
     * Counts down on this run's own row to the database's instant, so the proxy's countdown agrees with it.
     *
     * @return the step the players are moved in, begun as the countdown ran out; {@code null} when cancelled
     */
    Steps.@Nullable Step countDown(
            final long id,
            final Duration length,
            final List<String> moving,
            final Consumer<RunStage> progress,
            final Steps record) {
        final Steps.Step countdown = runOut(id, length, moving, progress, record);
        if (countdown == null) {
            return null;
        }
        countdown.done();
        // Before the commit, which is the proxy's signal: the proxy counts what it moves against this step.
        final Steps.Step players = record.begin(RunStep.Kind.PLAYERS_MOVED);
        // A cancel at zero either takes the row or is refused by SKIP LOCKED.
        if (!directory.commitCountdown(id)) {
            log.info("request cancelled at countdown end, nothing stopped: request={}", id);
            players.skipped(RunStep.Reason.CANCELLED);
            return null;
        }
        return players;
    }

    /**
     * Counts down as {@link #countDown} does, for a run that moves nobody and so begins no players' step.
     *
     * @return whether the countdown ran out uncancelled
     */
    boolean countDownInPlace(
            final long id, final Duration length, final Consumer<RunStage> progress, final Steps record) {
        final Steps.Step countdown = runOut(id, length, List.of(), progress, record);
        if (countdown == null) {
            return false;
        }
        if (!directory.commitCountdown(id)) {
            log.info("request cancelled at countdown end, nothing done: request={}", id);
            countdown.skipped(RunStep.Reason.CANCELLED);
            return false;
        }
        countdown.done();
        return true;
    }

    /**
     * Starts the countdown and waits until it runs out, ending its step only when it was cancelled or interrupted.
     *
     * @return the countdown's step, still open; {@code null} when cancelled or interrupted
     */
    private Steps.@Nullable Step runOut(
            final long id,
            final Duration length,
            final List<String> moving,
            final Consumer<RunStage> progress,
            final Steps record) {
        final Steps.Step countdown = record.begin(RunStep.Kind.COUNTDOWN);
        final Optional<UpdateRequest> counting = directory.startCountdown(id, length, moving);
        if (counting.isEmpty()) {
            // A run that is no longer RUNNING after the claim was cancelled.
            log.info("request no longer running, countdown not started: request={}", id);
            countdown.skipped(RunStep.Reason.CANCELLED);
            return null;
        }
        progress.accept(RunStage.COUNTDOWN);

        final Instant due = counting.get().due();
        while (waiting.now().isBefore(due)) {
            final Duration left = Duration.between(waiting.now(), due);
            if (!waiting.sleep(left.compareTo(COUNTDOWN_TICK) < 0 ? left : COUNTDOWN_TICK)) {
                log.warn("countdown interrupted, nothing stopped: request={}", id);
                countdown.skipped(RunStep.Reason.INTERRUPTED);
                return null;
            }
            // A cancel ends the wait.
            final boolean stillRunning = directory
                    .find(id)
                    .map(row -> row.status() == UpdateStatus.RUNNING)
                    .orElse(false);
            if (!stillRunning) {
                log.info("request cancelled during countdown, nothing stopped: request={}", id);
                countdown.skipped(RunStep.Reason.CANCELLED);
                return null;
            }
        }
        return countdown;
    }

    /** What an unverified stop costs when the run settles. */
    enum Doubt {

        /**
         * The run wrote an archive or jars while those servers were down, so it settles as FAILED.
         */
        FAILS_THE_RUN,

        /** The run wrote nothing meanwhile, so the run only notes the doubt. */
        IS_ONLY_SAID
    }

    /**
     * Returns the stage a run that stopped servers settles in.
     *
     * @param record the steps of the run, whose failure fails it
     * @param unverified {@link UpdateRun#unverifiedStops()}
     * @param alreadyFailed whether something else has already failed this run
     * @param doubt what an unverified stop costs here
     */
    static RunStage settle(
            final Steps record, final List<String> unverified, final boolean alreadyFailed, final Doubt doubt) {
        final boolean failed =
                (doubt == Doubt.FAILS_THE_RUN && !unverified.isEmpty()) || alreadyFailed || record.failed();
        return failed ? RunStage.FAILED : RunStage.DONE;
    }

    /** The answer to a run somebody stopped, usually discarded since the row is already {@code CANCELLED}. */
    static Outcome cancelled() {
        return Outcome.at(RunStage.CANCELLED);
    }

    /**
     * Which Minecraft services a restart takes round.
     *
     * @param servers the Minecraft servers, in compose.yml's order
     * @param scope what the request names, empty for the whole network
     * @param holds the services held down, which a restart skips
     */
    static List<String> restarted(final List<String> servers, final List<String> scope, final List<String> holds) {
        return servers.stream()
                .filter(service -> !holds.contains(service))
                .filter(service -> scope.isEmpty() || scope.contains(service))
                .toList();
    }

    /**
     * Returns the inactive mode's server while it is stopped, which no run wakes.
     *
     * An admin wakes it by hand with a start run, and a switch onto its mode does.
     */
    public List<String> resting() {
        return ModeServers.resting(ModeServers.active(season()), containers.runtime());
    }

    /** Lets only the active mode's server run, once at the agent's start; see {@link ModeServers#reconcile}. */
    public void restInactive() {
        ModeServers.reconcile(this);
    }

    List<String> held() {
        return directory.holds().stream().map(ServiceHold::service).toList();
    }

    AgentWire.Topology topology() {
        return containers.topology();
    }

    /** The Minecraft servers' names, in compose.yml's order: the proxy first. */
    List<String> servers() {
        return topology().servers().stream().map(Topology.Service::name).toList();
    }

    boolean isMinecraft(final String service) {
        return topology().hasPlugins(service);
    }
}
