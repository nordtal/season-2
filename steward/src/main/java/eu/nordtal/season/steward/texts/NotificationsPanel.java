package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.Instant;

/** The texts of the notifications dialog: this device, alert types, devices and alert thresholds link. */
@Name("Notifications")
public interface NotificationsPanel {

    @Name("Title")
    MessageRef title();

    @Name("No push")
    MessageRef noPush();

    @Name("Not configured")
    MessageRef notConfigured();

    @Name("This device")
    MessageRef thisDevice();

    @Name("On")
    MessageRef on();

    @Name("Off")
    MessageRef off();

    @Name("Turn on")
    MessageRef turnOn();

    @Name("Turn off")
    MessageRef turnOff();

    @Name("Notify about")
    MessageRef notifyAbout();

    @Name("Alert type")
    MessageRef type(@Arg("type") AlertType type);

    @Name("Sample")
    MessageRef sample(@Arg("type") AlertType type);

    @Name("Push")
    MessageRef push();

    @Name("Discord")
    MessageRef discord();

    @Name("By channel")
    MessageRef byChannel(
            @Arg("type") @Example("Payments") String type, @Arg("channel") @Example("Push") String channel);

    @Name("Open alert thresholds")
    MessageRef openThresholds();

    @Name("Devices")
    MessageRef devices();

    @Name("No device")
    MessageRef noDevice();

    @Name("Unnamed")
    MessageRef unnamed();

    @Name("This one")
    MessageRef thisOne();

    @Name("Last notified")
    MessageRef lastNotified(@Arg("at") @Example("2026-10-23T17:10:00Z") Instant at);

    @Name("Added")
    MessageRef added(@Arg("at") @Example("2026-10-01T12:00:00Z") Instant at);

    @Name("Send test")
    MessageRef sendTest(@Arg("name") @Example("Firefox on Android") String name);

    @Name("Test notifications")
    MessageRef testNotifications();

    @Name("Remove device")
    MessageRef removeDevice(@Arg("name") @Example("Firefox on Android") String name);
}
