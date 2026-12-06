package eu.nordtal.season.smp.milestone;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.bukkit.NamespacedKey;

/**
 * A milestone of the track as the milestone file defines it.
 *
 * @param key the YAML key and {@code smp_milestone.key}
 * @param name optional literal English display name, empty to fall back to legacy documents
 * @param nameDe optional literal German display name, empty to fall back to legacy German or English
 * @param unlock what the milestone does when it unlocks
 * @param borderRegions the names of the overworld regions it opens, read only with {@link Unlock#BORDER}
 * @param adminUnlocked whether an admin unlocks the milestone instead of its objectives
 * @param objectives the objectives in file order
 */
public record Milestone(
        String key,
        String name,
        String nameDe,
        Unlock unlock,
        List<String> borderRegions,
        boolean adminUnlocked,
        List<Objective> objectives) {

    public Milestone {
        Objects.requireNonNull(key, "key");
        name = name == null ? "" : name;
        nameDe = nameDe == null ? "" : nameDe;
        Objects.requireNonNull(unlock, "unlock");
        borderRegions = borderRegions == null ? List.of() : List.copyOf(borderRegions);
        objectives = objectives == null ? List.of() : List.copyOf(objectives);
    }

    public Milestone(
            final String key,
            final Unlock unlock,
            final List<String> borderRegions,
            final boolean adminUnlocked,
            final List<Objective> objectives) {
        this(key, "", "", unlock, borderRegions, adminUnlocked, objectives);
    }

    public Optional<Objective> objective(final String key) {
        return objectives.stream()
                .filter(objective -> objective.key().equals(key))
                .findFirst();
    }

    public Optional<Objective> gateFor(final NamespacedKey advancement) {
        return objectives.stream()
                .filter(Objective::isParticipationGate)
                .filter(objective ->
                        objective.advancementKey().filter(advancement::equals).isPresent())
                .findFirst();
    }

    public boolean hasNoObjectives() {
        return objectives.isEmpty();
    }
}
