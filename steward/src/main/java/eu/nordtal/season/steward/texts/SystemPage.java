package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the System page: infrastructure services, Steward settings and the settings index. */
@Name("System page")
public interface SystemPage {

    @Name("Infrastructure tab")
    MessageRef services();

    @Name("Steward settings tab")
    MessageRef settings();

    @Name("All settings tab")
    MessageRef settingsIndex();

    @Name("Service column")
    MessageRef service();

    @Name("Group column")
    MessageRef group();

    @Name("Home column")
    MessageRef home();

    @Name("No settings")
    MessageRef none();

    @Name("Changed column")
    MessageRef changed();

    @Name("Changed only filter")
    MessageRef changedOnly();

    @Name("Environment-locked filter")
    MessageRef envLocked();

    @Name("Setting column")
    MessageRef setting();

    @Name("Value column")
    MessageRef value();

    @Name("Embedded operational home")
    MessageRef embeddedIn(@Arg("page") @Example("Backups") String page);

    @Name("Search field")
    MessageRef search();
}
