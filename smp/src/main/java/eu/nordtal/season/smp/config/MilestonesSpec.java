package eu.nordtal.season.smp.config;

import eu.nordtal.season.settings.AppliesWhen;
import eu.nordtal.season.settings.ChoiceNames;
import eu.nordtal.season.settings.Refers;
import eu.nordtal.season.settings.rule.Entries;
import eu.nordtal.season.settings.rule.Longest;
import eu.nordtal.season.spec.annotation.AllowedValues;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.List;

/** The {@code milestones} group. It holds the track, and the database holds the progress. */
@ConfigSpec
public interface MilestonesSpec {

    @Order(1)
    @Name("Milestones")
    @Key("milestones")
    @NoExplanationNeeded
    default List<MilestoneEntry> milestones() {
        return DefaultTrack.LIST;
    }

    @ConfigSpec
    interface MilestoneEntry {

        /** The key is the primary key in {@code smp_milestone}. */
        @Order(1)
        @Name("Milestone ID")
        @Key("key")
        @NoExplanationNeeded
        default String key() {
            return "";
        }

        @Order(2)
        @Name("English name")
        @Key("name")
        @Longest(64)
        @NoExplanationNeeded
        default String name() {
            return "";
        }

        @Order(3)
        @Name("German name")
        @Key("name-de")
        @Longest(64)
        @Explain("Optional German display name. Leave blank to fall back to the German translation or English name.")
        default String nameDe() {
            return "";
        }

        @Order(4)
        @Name("Feature unlocked")
        @Key("unlocks")
        @NoExplanationNeeded
        @AllowedValues({"BORDER", "NETHER", "END", "NOTHING"})
        @ChoiceNames(
                value = "smp.settings.unlock",
                icons = {"minecraft:map", "minecraft:netherrack", "minecraft:ender_eye", "minecraft:barrier"})
        default String unlocks() {
            return "NOTHING";
        }

        @Order(5)
        @Name("Border areas unlocked")
        @Key("border-regions")
        @NoExplanationNeeded
        @AppliesWhen(key = "unlocks", values = "BORDER")
        default List<String> borderRegions() {
            return List.of();
        }

        @Order(6)
        @Name("Admin unlock")
        @Key("admin-unlocked")
        @NoExplanationNeeded
        default boolean adminUnlocked() {
            return false;
        }

        /** A milestone finishes when all its objectives finish. Exactly one is an ADVANCEMENT objective, the gate. */
        @Order(7)
        @Name("Objectives")
        @Key("objectives")
        @NoExplanationNeeded
        default List<ObjectiveEntry> objectives() {
            return List.of();
        }
    }

    @ConfigSpec
    interface ObjectiveEntry {

        /** The key is unique within its milestone. A key with progress must not be renamed. */
        @Order(1)
        @Name("Objective ID")
        @Key("key")
        @NoExplanationNeeded
        default String key() {
            return "";
        }

        @Order(2)
        @Name("English name")
        @Key("name")
        @Longest(64)
        @NoExplanationNeeded
        default String name() {
            return "";
        }

        @Order(3)
        @Name("German name")
        @Key("name-de")
        @Longest(64)
        @Explain("Optional German display name. Leave blank to fall back to the German translation or English name.")
        default String nameDe() {
            return "";
        }

        @Order(4)
        @Name("Type")
        @Key("type")
        @NoExplanationNeeded
        @AllowedValues({"HAND_IN", "STATISTIC", "ADVANCEMENT"})
        @ChoiceNames(
                value = "smp.settings.objective-type",
                icons = {"minecraft:chest", "minecraft:writable_book", "minecraft:knowledge_book"})
        default String type() {
            return "HAND_IN";
        }

        /** The target of a live objective may be lowered. The target of a completed objective is refused. */
        @Order(5)
        @Name("Target count")
        @Key("target")
        @NoExplanationNeeded
        default long target() {
            return 1L;
        }

        @Order(6)
        @Name("Aura budget")
        @Key("aura-budget")
        @NoExplanationNeeded
        default int auraBudget() {
            return 0;
        }

        @Order(7)
        @Name("Spin budget")
        @Key("spin-budget")
        @NoExplanationNeeded
        default int spinBudget() {
            return 0;
        }

        /** An unknown item stops the plugin. */
        @Order(8)
        @Name("Items to hand in")
        @Key("items")
        @NoExplanationNeeded
        @Refers(Refers.To.ITEM)
        @AppliesWhen(key = "type", values = "HAND_IN")
        default List<String> items() {
            return List.of();
        }

        @Order(9)
        @Name("Statistic")
        @Key("statistic")
        @NoExplanationNeeded
        @Refers(
                value = Refers.To.STATISTIC,
                except = {
                    "minecraft:play_one_minute",
                    "minecraft:total_world_time",
                    "minecraft:time_since_death",
                    "minecraft:time_since_rest"
                })
        @AppliesWhen(key = "type", values = "STATISTIC")
        default String statistic() {
            return "";
        }

        @Order(10)
        @Name("Subjects")
        @Key("subjects")
        @NoExplanationNeeded
        @Refers(value = Refers.To.SUBJECT, dependsOn = "statistic")
        @AppliesWhen(key = "type", values = "STATISTIC")
        default List<String> subjects() {
            return List.of();
        }

        @Order(11)
        @Name("Advancement")
        @Key("advancement")
        @NoExplanationNeeded
        @Refers(Refers.To.ADVANCEMENT)
        @AppliesWhen(key = "type", values = "ADVANCEMENT")
        default String advancement() {
            return "";
        }

        @Order(12)
        @Name("Item reward")
        @Key("reward-item")
        @Entries(most = 1)
        @NoExplanationNeeded
        default List<RewardItemSpec> rewardItem() {
            return List.of();
        }
    }
}
