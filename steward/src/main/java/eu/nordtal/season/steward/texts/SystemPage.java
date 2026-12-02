package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Name;

/** The texts of the System page: infrastructure services and Steward settings. */
@Name("System page")
public interface SystemPage {

    @Name("Infrastructure tab")
    MessageRef services();

    @Name("Steward settings tab")
    MessageRef settings();

    @Name("Service column")
    MessageRef service();
}
