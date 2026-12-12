package eu.nordtal.season.smp.npc;

import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import eu.nordtal.season.smp.milestone.Unlock;
import java.util.List;
import java.util.UUID;

/** Read-only fixture data for {@link ObjectiveDialog}'s Steward preview and probe captures. */
final class ObjectiveExamples {

    private ObjectiveExamples() {}

    static Milestone milestone() {
        return new Milestone("example", Unlock.NOTHING, List.of(), false, objectives());
    }

    static List<Objective> objectives() {
        return List.of(
                new Objective("iron", ObjectiveType.HAND_IN, "", 256, List.of("IRON_INGOT"), "", List.of(), "", 0, 8),
                new Objective(
                        "end",
                        ObjectiveType.ADVANCEMENT,
                        "",
                        10,
                        List.of(),
                        "",
                        List.of(),
                        "minecraft:story/enter_the_end",
                        0,
                        4),
                new Objective(
                        "zombies",
                        ObjectiveType.STATISTIC,
                        "",
                        50,
                        List.of(),
                        "KILL_ENTITY",
                        List.of("ZOMBIE"),
                        "",
                        0,
                        4),
                new Objective("wood", ObjectiveType.HAND_IN, "", 64, List.of("OAK_LOG"), "", List.of(), "", 0, 4),
                new Objective(
                        "stone",
                        ObjectiveType.STATISTIC,
                        "",
                        9000,
                        List.of(),
                        "MINE_BLOCK",
                        List.of("STONE"),
                        "",
                        0,
                        0),
                new Objective("diamonds", ObjectiveType.HAND_IN, "", 32, List.of("DIAMOND"), "", List.of(), "", 0, 0));
    }

    static List<ObjectiveRow> rows() {
        return List.of(
                new ObjectiveRow(new UUID(0, 1), "iron", 120, 256, false),
                new ObjectiveRow(new UUID(0, 2), "end", 3, 10, false),
                new ObjectiveRow(new UUID(0, 3), "zombies", 31, 50, false),
                new ObjectiveRow(new UUID(0, 4), "wood", 64, 64, true),
                new ObjectiveRow(new UUID(0, 5), "stone", 5210, 9000, false),
                new ObjectiveRow(new UUID(0, 6), "diamonds", 6, 32, false));
    }

    static OwnShare.Summary share() {
        return new OwnShare.Summary(
                List.of(
                        new OwnShare.Line("iron", 41, 16.0, 1, 8),
                        new OwnShare.Line("end", 1, 10.0, 1, 4),
                        new OwnShare.Line("zombies", 4, 8.0, 0, 4),
                        new OwnShare.Line("wood", 9, 14.0, 0, 4),
                        new OwnShare.Line("stone", 388, 4.3, 0, 0),
                        new OwnShare.Line("diamonds", 2, 6.25, 0, 0)),
                10.0,
                2,
                20,
                true);
    }

    static String objectiveName(final String key, final boolean german) {
        return switch (key) {
            case "iron" -> german ? "Eisen" : "Iron";
            case "end" -> german ? "Das Ende betreten" : "Enter the End";
            case "zombies" -> german ? "Zombies töten" : "Kill zombies";
            case "wood" -> german ? "Holz" : "Wood";
            case "stone" -> german ? "Stein abbauen" : "Mine stone";
            default -> german ? "Diamanten" : "Diamonds";
        };
    }
}
