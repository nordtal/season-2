package eu.nordtal.season.steward.config;

import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.Order;

/** Holds the {@code alerts} group: the thresholds of the measured alerts. */
@ConfigSpec
public interface AlertsSpec {

    @Order(1)
    @Name("Disk usage alert threshold")
    @Key("disk-percent")
    @Help("An alert is raised when disk usage reaches this percentage.")
    @Between(least = 1, most = 100)
    default int diskPercent() {
        return 85;
    }

    @Order(2)
    @Name("Memory usage alert threshold")
    @Key("memory-percent")
    @Help("An alert is raised when memory usage reaches this percentage.")
    @Between(least = 1, most = 100)
    default int memoryPercent() {
        return 90;
    }

    /** Applies to the age of the files on disk, not to runs that report success. */
    @Order(3)
    @Name("Maximum backup age before alert")
    @Key("backup-age-hours")
    @Help("An alert is raised when the newest backup is older than this limit.")
    @Positive
    default int backupAgeHours() {
        return 36;
    }
}
