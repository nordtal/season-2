package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of a location's summary row and of the dialog that edits it. */
@Name("Location")
public interface LocationTexts {

    @Name("World label")
    MessageRef world();

    @Name("X label")
    MessageRef x();

    @Name("Y label")
    MessageRef y();

    @Name("Z label")
    MessageRef z();

    @Name("Yaw label")
    MessageRef yaw();

    @Name("Pitch label")
    MessageRef pitch();

    @Name("Edit")
    MessageRef edit();

    @Name("Edit a named location")
    MessageRef editNamed(@Arg("name") @Example("Spawn point") String name);

    @Name("Revert a named location")
    MessageRef revertNamed(@Arg("name") @Example("Spawn point") String name);

    @Name("Revert one field")
    MessageRef revertField(@Arg("field") @Example("X") String field, @Arg("value") @Example("3971.5") String value);

    @Name("Apply")
    MessageRef apply();

    @Name("Unset location")
    MessageRef unset();

    @Name("Position captured")
    MessageRef captured();

    @Name("Capture dropped after an edit")
    MessageRef captureDropped();

    @Name("Capture from another world")
    MessageRef captureOtherWorld(
            @Arg("world") @Example("nordtal_nether") String world, @Arg("pinned") @Example("nordtal") String pinned);

    @Name("World required")
    MessageRef worldRequired();

    @Name("Number required")
    MessageRef number();

    @Name("Whole number required")
    MessageRef whole();

    @Name("Value range")
    MessageRef range(@Arg("least") @Example("-180") int least, @Arg("most") @Example("180") int most);

    @Name("Outside world build height")
    MessageRef heightWarning(
            @Arg("world") @Example("nordtal") String world,
            @Arg("min") @Example("-64") int min,
            @Arg("max") @Example("319") int max);

    @Name("Set by the deployment")
    MessageRef pinned();

    @Name("Pinned location cannot be removed")
    MessageRef pinnedRemove();
}
