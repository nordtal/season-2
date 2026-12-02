package eu.nordtal.season.steward.config;

import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;

/** Holds the {@code alerts} group: the thresholds of the measured alerts. */
@ConfigSpec
public interface AlertsSpec {

    @Order(1)
    @Name("Disk usage")
    @Key("disk-percent")
    @Between(least = 1, most = 100)
    @NoExplanationNeeded
    default int diskPercent() {
        return 85;
    }

    @Order(2)
    @Name("Memory usage")
    @Key("memory-percent")
    @Between(least = 1, most = 100)
    @NoExplanationNeeded
    default int memoryPercent() {
        return 90;
    }

    /** Applies to the age of the files on disk, not to runs that report success. */
    @Order(3)
    @Name("Backup age")
    @Key("backup-age-hours")
    @Positive
    @NoExplanationNeeded
    default int backupAgeHours() {
        return 36;
    }
}
