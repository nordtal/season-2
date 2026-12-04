package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The shared network texts for online players and empty service lists. */
@Name("Network")
public interface NetworkPanel {

    @Name("No service")
    MessageRef noService();

    @Name("Players")
    MessageRef players();

    @Name("Players online")
    MessageRef playersOnline(@Arg("count") @Example("12") int count);

    @Name("No name")
    MessageRef noName();

    @Name("No roster")
    MessageRef noRoster();

    @Name("More")
    MessageRef more(@Arg("count") @Example("4") int count);
}
