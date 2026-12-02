package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.DayOfWeek;

/** The words that all settings dialogs share. */
@Name("Forms")
public interface Forms {

    @Name("Save")
    MessageRef save();

    @Name("Save all")
    MessageRef saveAll();

    @Name("Changed")
    MessageRef changed(@Arg("count") @Example("3") int count);

    @Name("Changed across topics")
    MessageRef changedAcross(
            @Arg("count") @Example("3") int count, @Arg("topics") @Example("Worlds, Spawn") String topics);

    @Name("Days")
    MessageRef days();

    @Name("Weekday")
    MessageRef weekday(@Arg("day") DayOfWeek day);

    @Name("Cancel")
    MessageRef cancel();

    @Name("Close")
    MessageRef close();

    @Name("Remove")
    MessageRef remove();

    @Name("Remove one by name")
    MessageRef removeNamed(@Arg("name") @Example("Chunky") String name);

    @Name("Saving")
    MessageRef saving();

    @Name("Discard")
    MessageRef discard();

    @Name("Discard all")
    MessageRef discardAll();

    @Name("Done")
    MessageRef done();

    @Name("Waiting")
    MessageRef waiting();
}
