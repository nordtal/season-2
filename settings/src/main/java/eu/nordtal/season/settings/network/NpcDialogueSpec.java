package eu.nordtal.season.settings.network;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code npc-dialogue} group holds how an NPC's dialogue types, sounds, zooms and ends on every Paper server. */
@ConfigSpec
public interface NpcDialogueSpec {

    @Order(1)
    @Name("Typing speed")
    @Key("typing-speed")
    @Positive
    @NoExplanationNeeded
    default int typingSpeed() {
        return 30;
    }

    @Order(2)
    @Name("Dialogue zoom")
    @Key("zoom")
    @Help("1 leaves the view unchanged. Lower values narrow it.")
    @Positive
    default double zoom() {
        return 0.8;
    }

    @Order(3)
    @Name("End dialogue after moving")
    @Key("end-distance")
    @Help("Dialogue ends once the player walks this far from where they stood when it began.")
    @Positive
    default double endDistance() {
        return 3.0;
    }

    @Order(4)
    @Name("End dialogue when turning away")
    @Key("end-angle")
    @Help("Dialogue ends when the player turns this far away from the NPC.")
    @Positive
    default double endAngle() {
        return 120.0;
    }

    @Order(5)
    @Name("Typing sound pitch")
    @Key("tick-pitch")
    @Help("1 keeps each NPC's voice pitch. Higher values raise it. From 0.5 to 2.")
    @Positive
    default double tickPitch() {
        return 1.0;
    }
}
