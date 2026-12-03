package eu.nordtal.season.steward;

import eu.nordtal.season.database.TestDatabase;
import java.sql.SQLException;
import java.time.Instant;

/** Seeds a fresh preview database with realistic operational fixtures across every Steward screen. */
final class StewardPreviewFixtures {

    private StewardPreviewFixtures() {}

    /** Populates users, inventories, payments, runs, NPCs, translations, game data, channels and settings. */
    static void seed(final TestDatabase postgres, final String adminId, final Instant now) throws SQLException {
        StewardPreviewPeople.seed(postgres, adminId, now);
        StewardPreviewRuns.seed(postgres, adminId, now);
        StewardPreviewRuns.seedMetrics(postgres, now);
        StewardPreviewContent.seed(postgres, adminId);
        StewardPreviewJars.seedAnnouncements(postgres, adminId);
        StewardPreviewSettings.seedOverrides(postgres, adminId);
    }
}
