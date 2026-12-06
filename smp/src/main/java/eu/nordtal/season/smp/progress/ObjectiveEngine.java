package eu.nordtal.season.smp.progress;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.game.TrackLock;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.context.MilestoneContext;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.feedback.Feedback;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.papercommon.command.Answer;
import eu.nordtal.season.papercommon.player.Identities;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import eu.nordtal.season.smp.aura.AuraCause;
import eu.nordtal.season.smp.aura.AuraDao;
import eu.nordtal.season.smp.command.SmpAdmin;
import eu.nordtal.season.smp.feedback.SmpSounds;
import eu.nordtal.season.smp.feedback.WorldEffects;
import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.MilestoneNames;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveProgress;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.milestone.Payout;
import eu.nordtal.season.smp.milestone.TrackDao;
import eu.nordtal.season.smp.milestone.TrackSnapshot;
import eu.nordtal.season.smp.milestone.Unlock;
import eu.nordtal.season.smp.port.Contributions;
import eu.nordtal.season.smp.port.ItemRewards;
import eu.nordtal.season.smp.port.OwnContributionRow;
import eu.nordtal.season.smp.port.PrizeSource;
import eu.nordtal.season.smp.state.SeasonState;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/**
 * Credits objectives, completes them, pays their aura and spins and unlocks milestones under {@link TrackLock}.
 * Every database mutation attaches DAOs to the transaction handle and records resumable milestone reconciliation.
 */
public final class ObjectiveEngine implements Contributions {

    record Completed(@Example("Mine 64 diamonds") String objective) {}

    record Reached(MilestoneContext milestone) {}

    static final DocumentSpec<Completed> OBJECTIVE_COMPLETED = DocumentSpec.game(
                    "smp", "objective-completed", "Objectives", DocumentSpec.Shape.CHAT, Completed.class)
            .titled("Objective finished");
    static final DocumentSpec<Reached> MILESTONE_COMPLETED = DocumentSpec.game(
                    "smp", "milestone-completed", "Milestones", DocumentSpec.Shape.CHAT, Reached.class)
            .titled("Milestone finished in chat");
    static final DocumentSpec<Reached> MILESTONE_CEREMONY = DocumentSpec.game(
                    "smp", "milestone-ceremony", "Milestones", DocumentSpec.Shape.TITLE, Reached.class)
            .titled("Milestone finished title");

    private final Plugin plugin;
    private final Jdbi jdbi;
    private final Supplier<TrackSnapshot> applied;
    private final SeasonState season;
    private final Consumer<List<String>> borderOpened;
    private final Identities identities;
    private final MessageRenderer renderer;
    private final PrizeSource prizes;
    private final SmpSounds sounds;
    private final WorldEffects effects;
    private final ItemRewards itemRewards;

    /** The fade in, stay and fade out of the milestone title. */
    private static final Title.Times CEREMONY =
            Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofSeconds(1));

    /** The result of one transaction: the amount credited and the objective it completed, if any. */
    private record Settled(long credited, @Nullable Finished finished) {

        static final Settled NOTHING = new Settled(0L, null);
    }

    /** An objective completed in a transaction, announced after the commit. */
    private record Finished(String milestoneKey, String objectiveKey, List<DiscordId> itemRecipients) {}

    /** Result of a locked milestone unlock or follow-up reconciliation. */
    private record UnlockOutcome(@Nullable String unlockedKey, List<String> completedKeys, MilestoneTrack track) {}

    private record AdminObjectiveResult(
            Answer answer, @Nullable Finished finished) {}

    /** Creates an engine reading track snapshots from {@code track} at generation 0. */
    public ObjectiveEngine(
            final Plugin plugin,
            final Jdbi jdbi,
            final Supplier<MilestoneTrack> track,
            final SeasonState season,
            final Consumer<List<String>> borderOpened,
            final Identities identities,
            final MessageRenderer renderer,
            final PrizeSource prizes,
            final SmpSounds sounds,
            final WorldEffects effects,
            final ItemRewards itemRewards) {
        this(
                plugin,
                jdbi,
                () -> new TrackSnapshot(track.get(), 0L, ""),
                season,
                borderOpened,
                identities,
                renderer,
                prizes,
                sounds,
                effects,
                itemRewards,
                true);
    }

    /** Creates an engine bound to {@code applied} snapshots with full generation and revision guards. */
    public ObjectiveEngine(
            final Plugin plugin,
            final Jdbi jdbi,
            final Supplier<TrackSnapshot> applied,
            final SeasonState season,
            final Consumer<List<String>> borderOpened,
            final Identities identities,
            final MessageRenderer renderer,
            final PrizeSource prizes,
            final SmpSounds sounds,
            final WorldEffects effects,
            final ItemRewards itemRewards,
            final boolean guarded) {
        this.plugin = plugin;
        this.jdbi = jdbi;
        this.applied = applied;
        this.season = season;
        this.borderOpened = borderOpened;
        this.identities = identities;
        this.renderer = renderer;
        this.prizes = prizes;
        this.sounds = sounds;
        this.effects = effects;
        this.itemRewards = itemRewards;
    }

    @Override
    public long credit(
            final DiscordId discordId, final String objectiveKey, final long delta, final @Nullable UUID completedBy) {
        if (delta <= 0) {
            return 0L;
        }
        final Settled settled = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackDao rows = handle.attach(TrackDao.class);
            final TrackSnapshot now = applied.get();
            return rows.activeMilestoneKey()
                    .map(milestoneKey -> creditUnder(handle, now.track(), milestoneKey, discordId, objectiveKey, delta))
                    .orElse(Settled.NOTHING);
        });
        afterCommit(settled, completedBy);
        return settled.credited();
    }

    @Override
    public long creditGuarded(
            final Target target, final DiscordId discordId, final long delta, final @Nullable UUID completedBy) {
        if (delta <= 0) {
            return 0L;
        }
        final Settled settled = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackSnapshot now = applied.get();
            if (!matchesTarget(handle, now, target)) {
                return Settled.NOTHING;
            }
            final TrackDao rows = handle.attach(TrackDao.class);
            final Optional<String> active = rows.activeMilestoneKey();
            if (active.isEmpty() || !active.get().equals(target.milestoneKey())) {
                return Settled.NOTHING;
            }
            return creditUnder(handle, now.track(), target.milestoneKey(), discordId, target.objectiveKey(), delta);
        });
        afterCommit(settled, completedBy);
        return settled.credited();
    }

    /** Computes the spin share of each row with {@link Payout#shareOf}: what completing the objective now pays. */
    @Override
    public List<OwnContributionRow> ownContributions(final String milestoneKey, final DiscordId discordId) {
        final Optional<Milestone> milestone = applied.get().track().milestone(milestoneKey);
        return jdbi.withHandle(handle -> {
            final ProgressDao progress = handle.attach(ProgressDao.class);
            final Map<String, Map<String, Long>> everybody = new LinkedHashMap<>();
            for (final KeyedContributionRow row : progress.contributionsUnder(milestoneKey)) {
                everybody
                        .computeIfAbsent(row.key(), key -> new LinkedHashMap<>())
                        .put(row.discordId().value(), row.amount());
            }
            return progress.ownContributions(milestoneKey, discordId).stream()
                    .map(row -> {
                        final int budget = milestone
                                .flatMap(found -> found.objective(row.key()))
                                .map(Objective::spinBudget)
                                .orElse(0);
                        final Map<String, Long> contributions = everybody.getOrDefault(row.key(), Map.of());
                        return new OwnContributionRow(
                                row.key(),
                                row.mine(),
                                row.target(),
                                Payout.shareOf(budget, row.reached(), row.target(), contributions, discordId.value()),
                                budget);
                    })
                    .toList();
        });
    }

    /**
     * Adds 1 to the participation gate of the active milestone that names {@code advancement}.
     * It blocks on the database.
     */
    public long creditAdvancement(
            final DiscordId discordId, final NamespacedKey advancement, final @Nullable UUID completedBy) {
        final Settled settled = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackDao rows = handle.attach(TrackDao.class);
            final TrackSnapshot now = applied.get();
            return rows.activeMilestoneKey()
                    .map(milestoneKey -> countUnder(handle, now.track(), milestoneKey, discordId, advancement))
                    .orElse(Settled.NOTHING);
        });
        afterCommit(settled, completedBy);
        return settled.credited();
    }

    /** Adds 1 to the participation gate only when {@code milestoneKey}, generation and revision still match. */
    public long creditAdvancementGuarded(
            final String milestoneKey,
            final long resetGeneration,
            final String appliedRevision,
            final DiscordId discordId,
            final NamespacedKey advancement,
            final @Nullable UUID completedBy) {
        final Settled settled = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackSnapshot now = applied.get();
            final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
            if (now.resetGeneration() != resetGeneration
                    || !now.appliedRevision().equals(appliedRevision)
                    || state.resetGeneration() != resetGeneration) {
                return Settled.NOTHING;
            }
            final TrackDao rows = handle.attach(TrackDao.class);
            if (!rows.activeMilestoneKey().filter(milestoneKey::equals).isPresent()) {
                return Settled.NOTHING;
            }
            return countUnder(handle, now.track(), milestoneKey, discordId, advancement);
        });
        afterCommit(settled, completedBy);
        return settled.credited();
    }

    /** Completes the objective and pays its budgets in one locked transaction. */
    public void finishObjective(
            final String milestoneKey, final ObjectiveRow objective, final @Nullable UUID completedBy) {
        final Settled settled = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            return new Settled(0L, complete(handle, applied.get().track(), milestoneKey, objective));
        });
        afterCommit(settled, completedBy);
    }

    /**
     * Completes every open objective of the active milestone whose stored amount already reaches its target.
     * Re-checks {@code resetGeneration}, {@code appliedRevision} and the locked row threshold under {@link TrackLock}.
     */
    public int sweepReachedTargets(final long resetGeneration, final String appliedRevision) {
        int completedCount = 0;
        while (true) {
            final record SweepStep(
                    @Nullable ObjectiveRow row, @Nullable Finished finished) {}
            final SweepStep step = jdbi.inTransaction(handle -> {
                TrackLock.acquire(handle);
                final TrackSnapshot now = applied.get();
                final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
                if (now.resetGeneration() != resetGeneration
                        || !now.appliedRevision().equals(appliedRevision)
                        || state.resetGeneration() != resetGeneration) {
                    return new SweepStep(null, null);
                }
                final TrackDao rows = handle.attach(TrackDao.class);
                final Optional<String> active = rows.activeMilestoneKey();
                if (active.isEmpty()) {
                    return new SweepStep(null, null);
                }
                final String milestoneKey = active.get();
                final Optional<ObjectiveRow> reached = rows.objectivesOf(milestoneKey).stream()
                        .filter(row -> !row.completed())
                        .filter(row -> row.amount() >= row.target())
                        .findFirst();
                if (reached.isEmpty()) {
                    return new SweepStep(null, null);
                }
                final ObjectiveRow target = reached.get();
                return new SweepStep(target, complete(handle, now.track(), milestoneKey, target));
            });
            if (step.finished() == null || step.row() == null) {
                return completedCount;
            }
            plugin.getLogger()
                    .info("objective completed at updated target: key="
                            + step.row().key() + " amount=" + step.row().amount() + " target="
                            + step.row().target());
            afterCommit(new Settled(0L, step.finished()), null);
            completedCount++;
        }
    }

    /** Completes and pays {@code objective} in one locked transaction without running follow-up reconciliation. */
    void completeObjectiveOnlyForTest(final String milestoneKey, final ObjectiveRow objective) {
        jdbi.useTransaction(handle -> {
            TrackLock.acquire(handle);
            complete(handle, applied.get().track(), milestoneKey, objective);
        });
    }

    /**
     * Completes an admin-requested objective guarded by milestone key and reset generation under {@link TrackLock}.
     * Refuses legacy unbound requests lacking milestone key or reset generation.
     */
    public Answer finishObjectiveGuarded(
            final @Nullable String milestoneKey, final String objectiveKey, final @Nullable Long resetGeneration) {
        if (milestoneKey == null || milestoneKey.isBlank() || resetGeneration == null) {
            return Answer.refused(ServerRefusal.UNBOUND_OBJECTIVE_REQUEST.with());
        }
        final AdminObjectiveResult result = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
            if (state.resetGeneration() != resetGeneration) {
                return new AdminObjectiveResult(Answer.refused(ServerRefusal.TRACK_RESET_CHANGED.with()), null);
            }
            final TrackDao rows = handle.attach(TrackDao.class);
            final Optional<String> active = rows.activeMilestoneKey();
            if (active.isEmpty()) {
                return new AdminObjectiveResult(Answer.refused(ServerRefusal.NO_ACTIVE_MILESTONE.with()), null);
            }
            if (!active.get().equals(milestoneKey)) {
                return new AdminObjectiveResult(Answer.refused(ServerRefusal.OBJECTIVE_PARENT_NOT_ACTIVE.with()), null);
            }
            final Optional<ObjectiveRow> found = rows.objective(milestoneKey, objectiveKey);
            if (found.isEmpty()) {
                return new AdminObjectiveResult(
                        Answer.refused(ServerRefusal.NO_SUCH_OBJECTIVE.with(objectiveKey)), null);
            }
            if (found.get().completed()) {
                return new AdminObjectiveResult(Answer.refused(ServerRefusal.OBJECTIVE_ALREADY_COMPLETE.with()), null);
            }
            final Finished finished = complete(handle, applied.get().track(), milestoneKey, found.get());
            final Answer done = Answer.done(SmpAdmin.OBJECTIVE_COMPLETED.with(
                    new SmpAdmin.Objective(objectiveKey, new MilestoneContext(milestoneKey))));
            return new AdminObjectiveResult(done, finished);
        });
        if (result.finished() != null) {
            afterCommit(new Settled(0L, result.finished()), null);
        }
        return result.answer();
    }

    /** Unlocks an admin-requested milestone guarded by reset generation under {@link TrackLock}. */
    public Answer unlockMilestoneGuarded(final String milestoneKey, final @Nullable Long resetGeneration) {
        final TrackSnapshot now = applied.get();
        final record UnlockResult(Answer answer, @Nullable UnlockOutcome outcome) {}
        final UnlockResult result = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
            if (resetGeneration != null && state.resetGeneration() != resetGeneration) {
                return new UnlockResult(Answer.refused(ServerRefusal.TRACK_RESET_CHANGED.with()), null);
            }
            final TrackDao rows = handle.attach(TrackDao.class);
            final Optional<String> active = rows.activeMilestoneKey();
            if (active.isEmpty()) {
                return new UnlockResult(Answer.refused(ServerRefusal.NO_ACTIVE_MILESTONE.with()), null);
            }
            if (!active.get().equals(milestoneKey)) {
                return new UnlockResult(
                        Answer.refused(ServerRefusal.MILESTONE_NOT_ACTIVE.with(milestoneKey, active.get())), null);
            }
            final UnlockOutcome outcome = unlockLocked(handle, rows, now.track(), milestoneKey);
            return new UnlockResult(
                    Answer.done(SmpAdmin.MILESTONE_UNLOCKED.with(new SmpAdmin.Milestone(milestoneKey))), outcome);
        });
        if (result.outcome() != null) {
            applyUnlockedEffects(result.outcome(), null);
        }
        return result.answer();
    }

    /** Unlocks the milestone when it has objectives and all of them are completed. */
    public void checkMilestone(final String milestoneKey, final @Nullable UUID completedBy) {
        reconcileFollowUp(completedBy);
    }

    /**
     * Resumes any pending or ready milestone completion under {@link TrackLock}.
     * Reconciles border unlocks and announcements after commit independently of incomplete-objective sweeps.
     */
    public boolean reconcileFollowUp(final @Nullable UUID completedBy) {
        final UnlockOutcome outcome = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackDao rows = handle.attach(TrackDao.class);
            final TrackStateStore.TrackState state = TrackStateStore.readState(handle);
            final MilestoneTrack now = applied.get().track();
            final Optional<String> active = rows.activeMilestoneKey();
            final String candidate = active.orElse(state.reconcileMilestoneKey());
            if (candidate != null && active.filter(candidate::equals).isPresent()) {
                final List<ObjectiveRow> objectives = rows.objectivesOf(candidate);
                if (!objectives.isEmpty() && objectives.stream().allMatch(ObjectiveRow::completed)) {
                    return unlockLocked(handle, rows, now, candidate);
                }
            }
            if (state.reconcilePending()) {
                TrackStateStore.setReconcilePending(handle, false, null);
            }
            return new UnlockOutcome(null, rows.completedMilestoneKeys(), now);
        });
        if (outcome.unlockedKey() != null) {
            applyUnlockedEffects(outcome, completedBy);
            return true;
        }
        return false;
    }

    /**
     * Completes the milestone, activates the next one and applies the unlock of the milestone.
     * It does nothing when the milestone is not {@code ACTIVE}.
     */
    public void unlockMilestone(final String milestoneKey, final @Nullable UUID completedBy) {
        final MilestoneTrack now = applied.get().track();
        final UnlockOutcome outcome = jdbi.inTransaction(handle -> {
            TrackLock.acquire(handle);
            return unlockLocked(handle, handle.attach(TrackDao.class), now, milestoneKey);
        });
        if (outcome.unlockedKey() != null) {
            applyUnlockedEffects(outcome, completedBy);
        }
    }

    private UnlockOutcome unlockLocked(
            final Handle handle, final TrackDao rows, final MilestoneTrack now, final String milestoneKey) {
        if (rows.completeMilestone(milestoneKey).isEmpty()) {
            TrackStateStore.setReconcilePending(handle, false, null);
            return new UnlockOutcome(null, rows.completedMilestoneKeys(), now);
        }
        now.after(milestoneKey).ifPresent(next -> rows.activateMilestone(next.key()));
        TrackStateStore.setReconcilePending(handle, false, null);
        return new UnlockOutcome(milestoneKey, rows.completedMilestoneKeys(), now);
    }

    private void applyUnlockedEffects(final UnlockOutcome outcome, final @Nullable UUID completedBy) {
        final String milestoneKey = outcome.unlockedKey();
        if (milestoneKey == null) {
            return;
        }
        season.refresh(outcome.completedKeys(), outcome.track());
        final Milestone milestone = outcome.track().milestone(milestoneKey).orElse(null);
        PaperScheduler.of(plugin).onMain(() -> {
            if (milestone != null && milestone.unlock() == Unlock.BORDER) {
                borderOpened.accept(milestone.borderRegions());
            }
            announceMilestone(outcome.track(), milestoneKey, completedBy);
        });
    }

    private static boolean matchesTarget(final Handle handle, final TrackSnapshot now, final Target target) {
        if (now.resetGeneration() != target.resetGeneration()) {
            return false;
        }
        if (!now.appliedRevision().equals(target.appliedRevision())) {
            return false;
        }
        return TrackStateStore.readState(handle).resetGeneration() == target.resetGeneration();
    }

    private Settled countUnder(
            final Handle handle,
            final MilestoneTrack now,
            final String milestoneKey,
            final DiscordId discordId,
            final NamespacedKey advancement) {
        final TrackDao rows = handle.attach(TrackDao.class);
        final ProgressDao progress = handle.attach(ProgressDao.class);
        final Optional<ObjectiveRow> gate = now.milestone(milestoneKey)
                .flatMap(milestone -> milestone.gateFor(advancement))
                .flatMap(objective -> rows.objective(milestoneKey, objective.key()));
        if (gate.isEmpty() || gate.get().completed()) {
            return Settled.NOTHING;
        }
        final ObjectiveRow before = gate.get();
        final Optional<Long> amount = progress.countOnce(before.id(), discordId);
        if (amount.isEmpty()) {
            return Settled.NOTHING;
        }
        if (ObjectiveProgress.advance(amount.get() - 1L, before.target(), 1L).completes()) {
            return new Settled(1L, complete(handle, now, milestoneKey, before.withAmount(amount.get())));
        }
        return new Settled(1L, null);
    }

    private Settled creditUnder(
            final Handle handle,
            final MilestoneTrack now,
            final String milestoneKey,
            final DiscordId discordId,
            final String objectiveKey,
            final long delta) {
        final TrackDao rows = handle.attach(TrackDao.class);
        final ProgressDao progress = handle.attach(ProgressDao.class);
        final Optional<ObjectiveRow> row = rows.objective(milestoneKey, objectiveKey);
        if (row.isEmpty() || row.get().completed()) {
            return Settled.NOTHING;
        }
        final ObjectiveRow objective = row.get();
        final ObjectiveProgress.Advance advance =
                ObjectiveProgress.advance(objective.amount(), objective.target(), delta);
        if (advance.credited() <= 0) {
            return Settled.NOTHING;
        }
        progress.addObjectiveProgress(objective.id(), advance.credited());
        progress.addContribution(objective.id(), discordId, advance.credited());
        if (advance.completes()) {
            return new Settled(
                    advance.credited(), complete(handle, now, milestoneKey, objective.withAmount(advance.amount())));
        }
        return new Settled(advance.credited(), null);
    }

    private @Nullable Finished complete(
            final Handle handle, final MilestoneTrack now, final String milestoneKey, final ObjectiveRow objective) {
        final ProgressDao progress = handle.attach(ProgressDao.class);
        if (progress.completeObjective(objective.id()) == 0) {
            return null;
        }
        TrackStateStore.setReconcilePending(handle, true, milestoneKey);
        final Milestone milestone = now.milestone(milestoneKey).orElse(null);
        if (milestone == null) {
            plugin.getLogger()
                    .warning("objective completed under undeclared milestone, no aura paid: milestone=" + milestoneKey
                            + " key=" + objective.key());
            return null;
        }
        final Objective definition = milestone.objective(objective.key()).orElse(null);
        final List<DiscordId> itemRecipients =
                definition == null ? List.of() : payOut(handle, progress, objective, definition, milestoneKey);
        return new Finished(milestoneKey, objective.key(), itemRecipients);
    }

    private void afterCommit(final Settled settled, final @Nullable UUID completedBy) {
        final Finished finished = settled.finished();
        if (finished == null) {
            return;
        }
        try {
            finished.itemRecipients().forEach(itemRewards::handOutIfOnline);
            announceObjective(applied.get().track(), finished.milestoneKey(), finished.objectiveKey());
            reconcileFollowUp(completedBy);
        } catch (final RuntimeException failure) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            "objective paid, milestone reconciliation deferred: milestone=" + finished.milestoneKey()
                                    + " key=" + finished.objectiveKey(),
                            failure);
        }
    }

    private List<DiscordId> payOut(
            final Handle handle,
            final ProgressDao progress,
            final ObjectiveRow objective,
            final Objective definition,
            final String milestoneKey) {
        final List<ContributionRow> contributors = progress.contributionsOf(objective.id());
        if (contributors.isEmpty()) {
            return List.of();
        }
        final Map<String, Long> contributions = new LinkedHashMap<>();
        for (final ContributionRow row : contributors) {
            contributions.put(row.discordId().value(), row.amount());
        }
        final List<Payout.Share> auraShares =
                byPlayer(Payout.paid(definition.auraBudget(), objective.amount(), objective.target(), contributions));
        final List<Payout.Share> spinShares =
                byPlayer(Payout.paid(definition.spinBudget(), objective.amount(), objective.target(), contributions));
        final AuraDao aura = handle.attach(AuraDao.class);
        for (final Payout.Share share : auraShares) {
            aura.addAura(
                    DiscordId.of(share.contributorId()), share.total(), new AuraCause.Contribution(objective.id()));
        }
        for (final Payout.Share share : spinShares) {
            prizes.grant(handle, DiscordId.of(share.contributorId()), share.total());
        }
        plugin.getLogger()
                .info("objective paid: milestone=" + milestoneKey + " key=" + objective.key() + " count="
                        + contributions.size() + " aura=" + sum(auraShares) + " spins=" + sum(spinShares));
        final Objective.ItemReward reward = definition.itemReward();
        if (reward == null) {
            return List.of();
        }
        final List<DiscordId> recipients = Payout.itemRecipients(auraShares, spinShares).stream()
                .map(DiscordId::of)
                .toList();
        recipients.forEach(id -> itemRewards.queue(handle, id, reward));
        return recipients;
    }

    private static int sum(final List<Payout.Share> shares) {
        return shares.stream().mapToInt(Payout.Share::total).sum();
    }

    private static List<Payout.Share> byPlayer(final List<Payout.Share> shares) {
        return shares.stream()
                .filter(share -> share.total() > 0)
                .sorted(Comparator.comparing(Payout.Share::contributorId))
                .toList();
    }

    private void announceObjective(final MilestoneTrack now, final String milestoneKey, final String objectiveKey) {
        PaperScheduler.of(plugin).onMain(() -> {
            for (final Player player : Bukkit.getOnlinePlayers()) {
                final var locale = identities.languageOf(player.getUniqueId());
                final String name = MilestoneNames.objective(renderer, locale, now, milestoneKey, objectiveKey);
                player.sendMessage(renderer.format(locale, OBJECTIVE_COMPLETED.with(new Completed(name))));
            }
        });
    }

    private void announceMilestone(
            final MilestoneTrack now, final String milestoneKey, final @Nullable UUID completedBy) {
        for (final Player player : Bukkit.getOnlinePlayers()) {
            final var locale = identities.languageOf(player.getUniqueId());
            final Reached reached =
                    new Reached(new MilestoneContext(MilestoneNames.of(renderer, locale, now, milestoneKey)));
            player.sendMessage(renderer.format(locale, MILESTONE_COMPLETED.with(reached)));
            player.showTitle(renderer.title(locale, MILESTONE_CEREMONY.with(reached), CEREMONY));
            sounds.play(
                    player, player.getUniqueId().equals(completedBy) ? Feedback.BIG_SUCCESS : Feedback.NETWORK_EVENT);
            effects.celebrate(player);
        }
    }
}
