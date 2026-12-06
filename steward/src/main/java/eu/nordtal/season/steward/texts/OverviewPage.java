package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;
import java.time.Instant;

/** The texts of the start page: host figures, latest backup, active run and services. */
@Name("Status")
public interface OverviewPage {

    @Name("Cores")
    MessageRef cores(@Arg("count") @Example("8") int count);

    @Name("Memory")
    MessageRef memory();

    @Name("Used of")
    MessageRef usedOf(@Arg("used") @Example("9.3 GiB") String used, @Arg("total") @Example("16 GiB") String total);

    @Name("Latest backup")
    MessageRef latestBackup();

    @Name("None")
    MessageRef none();

    @Name("No finished backup")
    MessageRef noFinishedBackup();

    @Name("Host unavailable")
    MessageRef hostUnavailable();

    @Name("Backups unavailable")
    MessageRef backupsUnavailable();

    @Name("Alerts unavailable")
    MessageRef alertsUnavailable();

    @Name("Alerts unavailable cause")
    MessageRef alertsUnavailableCause(@Arg("cause") @Example("docker socket refused") String cause);

    @Name("Network state")
    MessageRef networkState(@Arg("state") Alert.Level state);

    @Name("Services down")
    MessageRef servicesDown(@Arg("count") @Example("1") int count);

    @Name("Outages")
    MessageRef outages(@Arg("count") @Example("1") int count);

    @Name("Open run")
    MessageRef openRun();

    @Name("Services")
    MessageRef services();

    @Name("Outdated count")
    MessageRef outdatedCount(@Arg("count") @Example("2") int count);

    @Name("Uptime")
    MessageRef uptime();

    @Name("Players unreported")
    MessageRef playersUnreported();

    @Name("Players transferring between proxies")
    MessageRef playersTransferring();

    @Name("Gate updating")
    MessageRef gateUpdating();

    @Name("Gate unavailable")
    MessageRef gateUnavailable();

    @Name("Game and community services")
    MessageRef gameAndCommunity();

    @Name("Infrastructure services")
    MessageRef infrastructure();

    @Name("Backup run size and archive count")
    MessageRef backupRun(@Arg("size") @Example("4.7 GiB") String size, @Arg("count") @Example("5") int count);

    @Name("Season live")
    MessageRef seasonLive();

    @Name("Healthy tip")
    MessageRef healthyTip(@Arg("at") @Example("2026-11-13T17:00:00Z") Instant at);

    @Name("Gate tip")
    MessageRef gateTip(@Arg("gate") GateWord gate, @Arg("at") @Example("2026-11-13T17:00:00Z") Instant at);

    /** The effective gate as Overview names it. */
    enum GateWord {
        CLOSED,
        COUNTDOWN,
        MAINTENANCE,
        WAITING,
        LIVE,
        UPDATING,
        UNAVAILABLE
    }
}
