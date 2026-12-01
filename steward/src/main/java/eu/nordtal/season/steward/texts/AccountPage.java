package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the Account page: signed-in identity, sign-in security and notifications. */
@Name("Account page")
public interface AccountPage {

    @Name("Signed in")
    MessageRef identity();

    @Name("Sign-in security")
    MessageRef security();

    @Name("Notifications")
    MessageRef notifications();

    @Name("Manage notification devices")
    MessageRef manageNotifications();

    @Name("Subscribed device summary")
    MessageRef devicesSummary(@Arg("count") @Example("2") int count);

    @Name("Open account settings")
    MessageRef open();
}
