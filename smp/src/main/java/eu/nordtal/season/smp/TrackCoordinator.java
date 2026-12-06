package eu.nordtal.season.smp;

import eu.nordtal.season.database.game.TrackLock;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.setting.SettingRevisions;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.Milestones;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.MilestoneState;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.smp.milestone.TrackDao;
import eu.nordtal.season.smp.milestone.TrackNames;
import eu.nordtal.season.smp.milestone.TrackValidation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/**
 * Coordinates the coupled Border and Milestones activation boundary, per-track locking and resets on Paper.
 * Every track mutation acquires the deterministic setting-group locks before {@link TrackLock} and attaches DAOs to
 * the active transaction handle.
 */
public final class TrackCoordinator {

    private static final String SERVICE = "smp";

    /** The committed Border and Track snapshot currently serving Paper consumers. */
    public record Applied(
            MilestoneTrack track,
            CustomBorderSpec border,
            String trackRevision,
            String borderRevision,
            long resetGeneration) {}

    /** Result of attempting to activate or reload the coupled Border and Track pair. */
    public record ActivationResult(
            boolean applied,
            List<String> problems,
            @Nullable Applied snapshot) {

        public ActivationResult {
            problems = List.copyOf(problems);
        }
    }

    /** Validated pair ready to persist and activate. */
    private record ValidPair(
            MilestoneTrack track,
            CustomBorderSpec border,
            String trackRevision,
            String borderRevision,
            List<SettingStore.Value> trackOverrides,
            List<SettingStore.Value> borderOverrides) {}

    private record ValidationOutcome(
            @Nullable ValidPair pair, @Nullable SettingRefused refusal, List<String> lines) {}

    private final Jdbi jdbi;
    private final SettingStore store;
    private final DatabaseSettings settings;
    private final Group<MilestonesSpec> milestonesGroup;
    private final Group<CustomBorderSpec> borderGroup;
    private final TrackNames.Server registry;
    private final Logger logger;
    private final String overworldName;
    private final java.util.function.Supplier<@Nullable String> registryIdentity;

    private volatile @Nullable Applied applied;

    public TrackCoordinator(
            final Jdbi jdbi,
            final SettingStore store,
            final DatabaseSettings settings,
            final Group<MilestonesSpec> milestonesGroup,
            final Group<CustomBorderSpec> borderGroup,
            final TrackNames.Server registry,
            final Logger logger) {
        this(jdbi, store, settings, milestonesGroup, borderGroup, registry, logger, "nordtal", () -> null);
    }

    public TrackCoordinator(
            final Jdbi jdbi,
            final SettingStore store,
            final DatabaseSettings settings,
            final Group<MilestonesSpec> milestonesGroup,
            final Group<CustomBorderSpec> borderGroup,
            final TrackNames.Server registry,
            final Logger logger,
            final String overworldName,
            final java.util.function.Supplier<@Nullable String> registryIdentity) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        this.store = Objects.requireNonNull(store, "store");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.milestonesGroup = Objects.requireNonNull(milestonesGroup, "milestonesGroup");
        this.borderGroup = Objects.requireNonNull(borderGroup, "borderGroup");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.logger = Objects.requireNonNull(logger, "logger");
        final String stripped =
                Objects.requireNonNull(overworldName, "overworldName").strip();
        this.overworldName = stripped.isEmpty() ? "nordtal" : stripped;
        this.registryIdentity = Objects.requireNonNull(registryIdentity, "registryIdentity");
    }

    /** Returns the currently committed Border and Track snapshot. */
    public Applied applied() {
        return Objects.requireNonNull(applied, "track coordinator has not activated yet");
    }

    /**
     * Activates the saved Border and Track pair at startup.
     * Falls back to the last bootable committed pair if the saved pair is invalid, or throws when neither can start.
     */
    public Applied activateAtStart() {
        final ActivationResult result = jdbi.inTransaction(this::activateAtStartLocked);
        updateGroupProblems(result);
        if (!result.applied() && result.snapshot() == null) {
            throw new IllegalStateException("milestones refused at start: " + String.join("; ", result.problems()));
        }
        final Applied active = Objects.requireNonNull(result.snapshot());
        this.applied = active;
        return active;
    }

    /** Reloads the saved Border and Track pair atomically, keeping the previous snapshot on any refusal. */
    public ActivationResult reloadPair() {
        final ActivationResult result = jdbi.inTransaction(this::reloadPairLocked);
        updateGroupProblems(result);
        if (result.applied() && result.snapshot() != null) {
            this.applied = result.snapshot();
        }
        return result;
    }

    /**
     * Applies a pending track reset in one locked transaction.
     * Clears progress, rebases retained objective rows, bumps {@code reset_generation} and activates the first row.
     */
    public Optional<Applied> startTrackOverIfDue() {
        final Optional<Applied> reset = jdbi.inTransaction(this::startTrackOverLocked);
        reset.ifPresent(next -> {
            this.applied = next;
            clearProblems();
        });
        return reset;
    }

    /**
     * Validates a candidate single or paired Border and Milestones change against live registries.
     * Checks locked stored progress without mutating any state.
     */
    public @Nullable SettingRefused trialPair(final SettingsChange primary, final List<SettingsChange> paired) {
        final SettingsChange milestoneChange = findChange(TrackStateStore.GROUP_MILESTONES, primary, paired);
        final SettingsChange borderChange = findChange(TrackStateStore.GROUP_CUSTOM_BORDER, primary, paired);
        return jdbi.inTransaction(handle -> {
            lockPairAndTrack(handle);
            final List<SettingStore.Value> milestoneRows = readOverrides(handle, TrackStateStore.GROUP_MILESTONES);
            final List<SettingStore.Value> borderRows = readOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
            final TrackDao dao = handle.attach(TrackDao.class);
            final StoredProgress stored = new StoredProgress(dao.storedMilestones(), dao.storedObjectives());
            final MilestonesSpec milestones;
            final CustomBorderSpec border;
            try {
                milestones = milestoneChange == null
                        ? settings.composeFromOverrides(milestonesGroup, milestoneRows)
                        : settings.trial(milestonesGroup, milestoneRows, milestoneChange);
            } catch (final SettingsException refused) {
                return SettingRefused.of(refused, TrackStateStore.GROUP_MILESTONES);
            }
            try {
                border = borderChange == null
                        ? settings.composeFromOverrides(borderGroup, borderRows)
                        : settings.trial(borderGroup, borderRows, borderChange);
            } catch (final SettingsException refused) {
                return SettingRefused.of(refused, TrackStateStore.GROUP_CUSTOM_BORDER);
            }
            final ValidationOutcome outcome =
                    validateComposed(primary.group(), milestones, border, milestoneRows, borderRows, stored);
            return outcome.refusal();
        });
    }

    private ActivationResult activateAtStartLocked(final Handle handle) {
        lockPairAndTrack(handle);
        final TrackDao dao = handle.attach(TrackDao.class);
        final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
        final List<SettingStore.Value> savedTrack = readOverrides(handle, TrackStateStore.GROUP_MILESTONES);
        final List<SettingStore.Value> savedBorder = readOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
        final StoredProgress stored = new StoredProgress(dao.storedMilestones(), dao.storedObjectives());
        final ValidationOutcome outcome = validateRaw(savedTrack, savedBorder, stored);
        if (outcome.pair() != null) {
            final Applied committed = commitPair(handle, dao, outcome.pair(), state.resetGeneration());
            return new ActivationResult(true, List.of(), committed);
        }
        final String reason = String.join("; ", outcome.lines());
        final String trackRev = SettingRevisions.of(savedTrack);
        final String borderRev = SettingRevisions.of(savedBorder);
        final Optional<Applied> recovered =
                recoverBootablePair(handle, dao, state, stored, trackRev, borderRev, reason);
        return recovered
                .map(snapshot -> new ActivationResult(false, outcome.lines(), snapshot))
                .orElseGet(() -> new ActivationResult(false, outcome.lines(), null));
    }

    private Optional<Applied> recoverBootablePair(
            final Handle handle,
            final TrackDao dao,
            final TrackStateStore.TrackState state,
            final StoredProgress stored,
            final String refusedTrackRev,
            final String refusedBorderRev,
            final String reason) {
        final Map<String, String> bootTrack =
                TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_MILESTONES);
        final Map<String, String> bootBorder =
                TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
        if (state.appliedRevision() == null && bootTrack.isEmpty() && bootBorder.isEmpty()) {
            return Optional.empty();
        }
        final List<SettingStore.Value> trackRows = toValues(TrackStateStore.GROUP_MILESTONES, bootTrack);
        final List<SettingStore.Value> borderRows = toValues(TrackStateStore.GROUP_CUSTOM_BORDER, bootBorder);
        final ValidationOutcome bootOutcome = validateRaw(trackRows, borderRows, stored);
        if (bootOutcome.pair() == null) {
            return Optional.empty();
        }
        TrackStateStore.recordRefused(handle, refusedTrackRev, refusedBorderRev, reason);
        ensureRows(dao, bootOutcome.pair().track());
        logger.severe("saved milestones or border refused at start, bootable pair kept: cause=" + reason);
        return Optional.of(new Applied(
                bootOutcome.pair().track(),
                bootOutcome.pair().border(),
                Objects.requireNonNullElse(
                        state.appliedRevision(), bootOutcome.pair().trackRevision()),
                Objects.requireNonNullElse(
                        state.appliedBorderRevision(), bootOutcome.pair().borderRevision()),
                state.resetGeneration()));
    }

    private ActivationResult reloadPairLocked(final Handle handle) {
        lockPairAndTrack(handle);
        final TrackDao dao = handle.attach(TrackDao.class);
        final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
        final List<SettingStore.Value> savedTrack = readOverrides(handle, TrackStateStore.GROUP_MILESTONES);
        final List<SettingStore.Value> savedBorder = readOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
        final StoredProgress stored = new StoredProgress(dao.storedMilestones(), dao.storedObjectives());
        final ValidationOutcome outcome = validateRaw(savedTrack, savedBorder, stored);
        if (outcome.pair() == null) {
            final String reason = String.join("; ", outcome.lines());
            TrackStateStore.recordRefused(
                    handle, SettingRevisions.of(savedTrack), SettingRevisions.of(savedBorder), reason);
            logger.severe("milestone and border reload refused, applied snapshot kept: cause=" + reason);
            return new ActivationResult(false, outcome.lines(), applied);
        }
        final Applied committed = commitPair(handle, dao, outcome.pair(), state.resetGeneration());
        return new ActivationResult(true, List.of(), committed);
    }

    private Optional<Applied> startTrackOverLocked(final Handle handle) {
        lockPairAndTrack(handle);
        final TrackDao dao = handle.attach(TrackDao.class);
        if (dao.startOverIfDue() == 0) {
            return Optional.empty();
        }
        final List<SettingStore.Value> savedTrack = readOverrides(handle, TrackStateStore.GROUP_MILESTONES);
        final List<SettingStore.Value> savedBorder = readOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
        final ValidationOutcome savedOutcome = validateRaw(savedTrack, savedBorder, StoredProgress.none());
        final Applied current = Objects.requireNonNull(applied);
        final ValidPair chosen;
        if (savedOutcome.pair() != null) {
            chosen = savedOutcome.pair();
        } else {
            final Map<String, String> bootTrack =
                    TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_MILESTONES);
            final Map<String, String> bootBorder =
                    TrackStateStore.readBootableOverrides(handle, TrackStateStore.GROUP_CUSTOM_BORDER);
            chosen = new ValidPair(
                    current.track(),
                    current.border(),
                    current.trackRevision(),
                    current.borderRevision(),
                    toValues(TrackStateStore.GROUP_MILESTONES, bootTrack),
                    toValues(TrackStateStore.GROUP_CUSTOM_BORDER, bootBorder));
        }
        // Rebase every retained objective row's type and target to the validated applied pair after reset.
        ensureRows(dao, chosen.track());
        chosen.track().first().ifPresent(first -> dao.activateMilestone(first.key()));
        final long generation = TrackStateStore.bumpResetGeneration(handle);
        TrackStateStore.setReconcilePending(handle, false, null);
        final Applied committed = commitPair(handle, dao, chosen, generation);
        return Optional.of(committed);
    }

    private Applied commitPair(final Handle handle, final TrackDao dao, final ValidPair pair, final long generation) {
        ensureRows(dao, pair.track());
        final List<String> completed = dao.completedMilestoneKeys();
        if (dao.activeMilestoneKey().isEmpty()) {
            pair.track().next(completed).ifPresent(next -> dao.activateAfter(next.key(), completed.size()));
        }
        TrackStateStore.recordApplied(
                handle,
                generation,
                pair.trackRevision(),
                pair.borderRevision(),
                toAppliedMilestones(pair.track()),
                SettingRevisions.asMap(pair.trackOverrides()),
                SettingRevisions.asMap(pair.borderOverrides()),
                registryIdentity.get());
        return new Applied(pair.track(), pair.border(), pair.trackRevision(), pair.borderRevision(), generation);
    }

    private void ensureRows(final TrackDao dao, final MilestoneTrack definition) {
        for (final Milestone milestone : definition.milestones()) {
            dao.ensureMilestone(milestone.key(), MilestoneState.LOCKED.name());
            for (final Objective objective : milestone.objectives()) {
                final String type = objective.type().name();
                if (dao.ensureObjective(milestone.key(), objective.key(), type, objective.target()) == 0) {
                    dao.objective(milestone.key(), objective.key())
                            .ifPresent(kept -> logger.warning("completed objective kept: milestone=" + milestone.key()
                                    + " key=" + objective.key() + " target=" + kept.target()
                                    + " declared_target=" + objective.target() + " declared_type=" + type));
                }
            }
        }
    }

    private ValidationOutcome validateRaw(
            final List<SettingStore.Value> trackRows,
            final List<SettingStore.Value> borderRows,
            final StoredProgress stored) {
        final MilestonesSpec milestones;
        try {
            milestones = settings.composeFromOverrides(milestonesGroup, trackRows);
        } catch (final SettingsException refused) {
            final SettingRefused sr = SettingRefused.of(refused, TrackStateStore.GROUP_MILESTONES);
            return new ValidationOutcome(null, sr, List.of(sr.getMessage()));
        }
        final CustomBorderSpec border;
        try {
            border = settings.composeFromOverrides(borderGroup, borderRows);
        } catch (final SettingsException refused) {
            final SettingRefused sr = SettingRefused.of(refused, TrackStateStore.GROUP_CUSTOM_BORDER);
            return new ValidationOutcome(null, sr, List.of(sr.getMessage()));
        }
        return validateComposed(TrackStateStore.GROUP_MILESTONES, milestones, border, trackRows, borderRows, stored);
    }

    private ValidationOutcome validateComposed(
            final String groupName,
            final MilestonesSpec milestones,
            final CustomBorderSpec border,
            final List<SettingStore.Value> trackRows,
            final List<SettingStore.Value> borderRows,
            final StoredProgress stored) {
        final Milestones.Result read = Milestones.read(milestones);
        final List<String> lines = new ArrayList<>();
        read.problems().forEach(problem -> lines.add(problem.toString()));
        final MilestoneTrack candidate = read.track();
        if (candidate == null || !read.problems().isEmpty()) {
            final SettingRefused refusal = new SettingRefused(
                    groupName, SettingRule.TRACK, "the milestone track is invalid: " + String.join("; ", lines));
            return new ValidationOutcome(null, refusal, lines);
        }
        final List<TrackValidation.Problem> unknown = TrackNames.validate(candidate, registry);
        if (!unknown.isEmpty()) {
            unknown.forEach(problem -> lines.add(problem.toString()));
            final TrackValidation.Problem first = unknown.getFirst();
            final String objective = first.objectiveKey() == null ? first.milestoneKey() : first.objectiveKey();
            final SettingRefused refusal =
                    new SettingRefused(groupName, SettingRule.OBJECTIVE_NAMES, objective, String.join("; ", lines));
            return new ValidationOutcome(null, refusal, lines);
        }
        final SettingRefused regionRefusal = regionsRefusal(groupName, milestones, border, overworldName);
        if (regionRefusal != null) {
            return new ValidationOutcome(null, regionRefusal, List.of(regionRefusal.getMessage()));
        }
        final List<TrackValidation.Problem> progressProblems = TrackValidation.validate(candidate, stored);
        if (!progressProblems.isEmpty()) {
            progressProblems.forEach(problem -> lines.add(problem.toString()));
            final SettingRefused refusal = new SettingRefused(
                    groupName,
                    SettingRule.TRACK,
                    "the milestones group conflicts with stored progress: " + String.join("; ", lines));
            return new ValidationOutcome(null, refusal, lines);
        }
        return new ValidationOutcome(
                new ValidPair(
                        candidate,
                        border,
                        SettingRevisions.of(trackRows),
                        SettingRevisions.of(borderRows),
                        trackRows,
                        borderRows),
                null,
                List.of());
    }

    /** Refuses milestones referencing a border polygon absent from {@code customBorder}'s Overworld. */
    public static @Nullable SettingRefused regionsRefusal(
            final String groupName, final MilestonesSpec milestones, final CustomBorderSpec customBorder) {
        return regionsRefusal(groupName, milestones, customBorder, "nordtal");
    }

    /** Refuses milestones referencing a border polygon absent from {@code overworldName} in {@code customBorder}. */
    public static @Nullable SettingRefused regionsRefusal(
            final String groupName,
            final MilestonesSpec milestones,
            final CustomBorderSpec customBorder,
            final String overworldName) {
        final String targetWorld = overworldName.strip().isEmpty() ? "nordtal" : overworldName.strip();
        final Set<String> polygons = new HashSet<>();
        for (final CustomBorderSpec.World world : customBorder.worlds()) {
            if (!world.world().strip().equals(targetWorld)) {
                continue;
            }
            for (final CustomBorderSpec.Polygon polygon : world.polygons()) {
                final String name = polygon.name().strip();
                if (!name.isEmpty()) {
                    polygons.add(name);
                }
            }
        }
        for (final MilestonesSpec.MilestoneEntry entry : milestones.milestones()) {
            if (!"BORDER".equals(entry.unlocks())) {
                continue;
            }
            for (final String raw : entry.borderRegions()) {
                final String region = raw.strip();
                if (!region.isEmpty() && !polygons.contains(region)) {
                    return new SettingRefused(
                            groupName,
                            SettingRule.TRACK,
                            entry.key(),
                            "milestone '" + entry.key() + "' references border region '" + region
                                    + "', which is not a polygon in smp/custom-border");
                }
            }
        }
        return null;
    }

    /** Acquires the deterministic setting-group locks in sorted order, then the per-track lock. */
    public static void lockPairAndTrack(final Handle handle) {
        TrackLock.acquireSettingGroup(handle, SERVICE, TrackStateStore.GROUP_CUSTOM_BORDER);
        TrackLock.acquireSettingGroup(handle, SERVICE, TrackStateStore.GROUP_MILESTONES);
        TrackLock.acquire(handle);
    }

    private static List<SettingStore.Value> readOverrides(final Handle handle, final String groupName) {
        return handle.createQuery("""
                        SELECT service, name, path, setting_override_value(service, name, path)::text AS value
                        FROM setting_override
                        WHERE service = :service AND name = :name
                        ORDER BY path""")
                .bind("service", SERVICE)
                .bind("name", groupName)
                .map((rs, ctx) -> new SettingStore.Value(
                        rs.getString("service"), rs.getString("name"), rs.getString("path"), rs.getString("value")))
                .list();
    }

    private static List<SettingStore.Value> toValues(final String groupName, final Map<String, String> overrides) {
        return overrides.entrySet().stream()
                .map(entry -> new SettingStore.Value(SERVICE, groupName, entry.getKey(), entry.getValue()))
                .toList();
    }

    private static @Nullable SettingsChange findChange(
            final String groupName, final SettingsChange primary, final List<SettingsChange> paired) {
        if (groupName.equals(primary.group())) {
            return primary;
        }
        for (final SettingsChange candidate : paired) {
            if (groupName.equals(candidate.group())) {
                return candidate;
            }
        }
        return null;
    }

    private static List<TrackStateStore.AppliedMilestone> toAppliedMilestones(final MilestoneTrack track) {
        final List<TrackStateStore.AppliedMilestone> out = new ArrayList<>(track.size());
        for (int i = 0; i < track.milestones().size(); i++) {
            final Milestone milestone = track.milestones().get(i);
            final List<TrackStateStore.AppliedObjective> objectives =
                    new ArrayList<>(milestone.objectives().size());
            for (int j = 0; j < milestone.objectives().size(); j++) {
                final Objective obj = milestone.objectives().get(j);
                objectives.add(new TrackStateStore.AppliedObjective(
                        j,
                        obj.key(),
                        obj.name(),
                        obj.nameDe(),
                        obj.type().name(),
                        obj.target(),
                        obj.auraBudget(),
                        obj.spinBudget()));
            }
            out.add(new TrackStateStore.AppliedMilestone(
                    i,
                    milestone.key(),
                    milestone.name(),
                    milestone.nameDe(),
                    milestone.unlock().name(),
                    milestone.adminUnlocked(),
                    milestone.borderRegions(),
                    objectives));
        }
        return out;
    }

    private void updateGroupProblems(final ActivationResult result) {
        if (result.applied()) {
            clearProblems();
        } else {
            store.problem(SERVICE, TrackStateStore.GROUP_MILESTONES, String.join("; ", result.problems()));
        }
    }

    private void clearProblems() {
        store.problem(SERVICE, TrackStateStore.GROUP_MILESTONES, null);
        store.problem(SERVICE, TrackStateStore.GROUP_CUSTOM_BORDER, null);
    }
}
