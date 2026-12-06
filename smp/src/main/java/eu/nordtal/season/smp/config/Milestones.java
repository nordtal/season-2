package eu.nordtal.season.smp.config;

import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import eu.nordtal.season.smp.milestone.TrackShape;
import eu.nordtal.season.smp.milestone.TrackValidation;
import eu.nordtal.season.smp.milestone.Unlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Converts a {@link MilestonesSpec} into a {@link MilestoneTrack}. {@link TrackShape} reports structure problems. */
public final class Milestones {

    private Milestones() {}

    /** The result of {@link #read}. The {@code track} is {@code null} when a duplicate key made it unbuildable. */
    public record Result(@Nullable MilestoneTrack track, List<TrackValidation.Problem> problems) {

        public Result {
            problems = List.copyOf(Objects.requireNonNull(problems, "problems"));
        }

        public boolean ok() {
            return track != null && problems.isEmpty();
        }

        public String describe() {
            return String.join("\n", problems.stream().map(Object::toString).toList());
        }
    }

    public static Result read(final MilestonesSpec spec) {
        Objects.requireNonNull(spec, "spec");

        final List<TrackValidation.Problem> problems = new ArrayList<>();
        final List<Milestone> milestones = new ArrayList<>();

        final List<MilestonesSpec.MilestoneEntry> entries = spec.milestones() == null ? List.of() : spec.milestones();
        for (final MilestonesSpec.MilestoneEntry entry : entries) {
            readMilestone(entry, problems, milestones);
        }

        problems.addAll(TrackShape.validate(milestones));
        return new Result(buildTrack(milestones, problems), problems);
    }

    private static void readMilestone(
            final MilestonesSpec.MilestoneEntry entry,
            final List<TrackValidation.Problem> problems,
            final List<Milestone> milestones) {
        final String key = entry.key() == null ? "" : entry.key().trim();

        final Unlock unlock = Unlock.parse(entry.unlocks()).orElse(null);
        if (unlock == null) {
            problems.add(new TrackValidation.Problem(
                    key,
                    null,
                    "unlocks '" + entry.unlocks() + "', which is not one of BORDER, NETHER, END, " + "NOTHING."));
            return;
        }

        final List<Objective> objectives = new ArrayList<>();
        final List<MilestonesSpec.ObjectiveEntry> objectiveEntries =
                entry.objectives() == null ? List.of() : entry.objectives();
        for (final MilestonesSpec.ObjectiveEntry objectiveEntry : objectiveEntries) {
            readObjective(key, objectiveEntry, problems, objectives);
        }

        milestones.add(new Milestone(
                key,
                trimmed(entry.name()),
                trimmed(entry.nameDe()),
                unlock,
                trimmedList(entry.borderRegions()),
                entry.adminUnlocked(),
                objectives));
    }

    private static void readObjective(
            final String milestoneKey,
            final MilestonesSpec.ObjectiveEntry objectiveEntry,
            final List<TrackValidation.Problem> problems,
            final List<Objective> objectives) {
        final String objectiveKey =
                objectiveEntry.key() == null ? "" : objectiveEntry.key().trim();
        final ObjectiveType type = ObjectiveType.parse(objectiveEntry.type()).orElse(null);
        if (type == null) {
            problems.add(new TrackValidation.Problem(
                    milestoneKey,
                    objectiveKey,
                    "has type '" + objectiveEntry.type() + "', which is not one of HAND_IN, "
                            + "STATISTIC, ADVANCEMENT."));
            return;
        }
        final List<RewardItemSpec> rewards = objectiveEntry.rewardItem();
        final RewardItemSpec reward = rewards == null || rewards.isEmpty() ? null : rewards.getFirst();
        objectives.add(new Objective(
                objectiveKey,
                trimmed(objectiveEntry.name()),
                trimmed(objectiveEntry.nameDe()),
                type,
                "",
                objectiveEntry.target(),
                trimmedList(objectiveEntry.items()),
                trimmed(objectiveEntry.statistic()),
                trimmedList(objectiveEntry.subjects()),
                trimmed(objectiveEntry.advancement()),
                objectiveEntry.auraBudget(),
                objectiveEntry.spinBudget(),
                reward == null
                        ? null
                        : new Objective.ItemReward(reward.item(), reward.amount(), reward.data(), reward.structure())));
    }

    private static @Nullable MilestoneTrack buildTrack(
            final List<Milestone> milestones, final List<TrackValidation.Problem> problems) {
        try {
            return new MilestoneTrack(milestones);
        } catch (final IllegalArgumentException duplicateKey) {
            problems.add(new TrackValidation.Problem(
                    null,
                    null,
                    Objects.requireNonNullElse(duplicateKey.getMessage(), "a milestone key is declared twice.")));
            return null;
        }
    }

    private static String trimmed(final String value) {
        return value == null ? "" : value.trim();
    }

    private static List<String> trimmedList(final List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
    }
}
