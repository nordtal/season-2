package eu.nordtal.season.settings.network;

import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.settings.rule.NotNegative;
import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.List;

/**
 * Holds the {@code network/backup} group shared by Steward (schedule) and steward-agent (retention and disk policy).
 */
@ConfigSpec
public interface BackupSpec {

    @Order(1)
    @Name("Scheduled backup time")
    @Key("at")
    @NoExplanationNeeded
    default String at() {
        return "04:45";
    }

    @Order(2)
    @Name("Backup days")
    @Key("days")
    @NoExplanationNeeded
    default List<String> days() {
        return List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");
    }

    /** The newest days in full, then one a week, then one a month, counted in days rather than files. */
    @Order(3)
    @Name("Retention")
    @Key("retention")
    @NoExplanationNeeded
    RetentionSpec retention();

    /** pg_dump runs inside this service, so its version matches. */
    @Order(4)
    @Name("Database service")
    @Key("database-service")
    @Explain("Empty turns off the database dump.")
    default String databaseService() {
        return "postgres";
    }

    /** Never a series' newest verified one. */
    @Order(5)
    @Name("Backup share of disk")
    @Key("budget-percent")
    @Between(least = 1, most = 100)
    @Explain("Above this limit, the oldest archive in the largest backup series is deleted.")
    default int budgetPercent() {
        return 30;
    }

    /** The refusal comes before anything stops, and the failed run alerts. */
    @Order(6)
    @Name("Minimum free space after backup")
    @Key("keep-free-percent")
    @Explain("A backup is refused if it would leave less free space than this.")
    @Between(least = 0, most = 100)
    default int keepFreePercent() {
        return 10;
    }

    /** A FAILED result alerts the admins. */
    @Order(7)
    @Name("Volume archive timeout")
    @Key("patience-minutes")
    @NoExplanationNeeded
    @Positive
    default int patienceMinutes() {
        return 30;
    }

    /** How long a backup is kept. {@code Retention} in steward-agent does the arithmetic. */
    @ConfigSpec
    interface RetentionSpec {

        /** Several runs on one day count as that day. */
        @Order(1)
        @Name("Daily history")
        @Key("daily")
        @Between(least = 1)
        @NoExplanationNeeded
        default int daily() {
            return 14;
        }

        /** Counted from this week, so the first weeks overlap the daily window. */
        @Order(2)
        @Name("Weekly history")
        @Key("weekly")
        @NotNegative
        @NoExplanationNeeded
        default int weekly() {
            return 8;
        }

        /** Six months of history take six archives per volume. */
        @Order(3)
        @Name("Monthly history")
        @Key("monthly")
        @NotNegative
        @NoExplanationNeeded
        default int monthly() {
            return 6;
        }

        /** Inside the window only the disk budget deletes. */
        @Order(4)
        @Name("Group backups by day after")
        @Key("collapse-after-days")
        @Help("After this many days, only the last backup of each day is eligible to stay.")
        default int collapseAfterDays() {
            return 3;
        }
    }
}
