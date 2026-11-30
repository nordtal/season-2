package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Name;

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

    @Name("Open account settings")
    MessageRef open();
}
