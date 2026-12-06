package eu.nordtal.season.steward;

import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.pack.PackOfferStore;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.setting.SettingRevisions;
import eu.nordtal.season.database.setting.SettingStore;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Seeds a fresh preview database with realistic operational fixtures across every Steward screen. */
final class StewardPreviewFixtures {

    private static final String PREVIEW_PACK_SHA1 = "1234567890abcdef1234567890abcdef12345678";

    private StewardPreviewFixtures() {}

    /** Populates users, inventories, payments, runs, NPCs, translations, game data, channels, pack and track state. */
    static void seed(final TestDatabase postgres, final String adminId, final Instant now) throws SQLException {
        StewardPreviewPeople.seed(postgres, adminId, now);
        StewardPreviewRuns.seed(postgres, adminId, now);
        StewardPreviewRuns.seedMetrics(postgres, now);
        StewardPreviewContent.seed(postgres, adminId);
        StewardPreviewJars.seedAnnouncements(postgres, adminId);
        StewardPreviewSettings.seedOverrides(postgres, adminId);
        seedPackAndTrackState(postgres, now);
    }

    /** Seeds a published main pack, active SMP process generation and applied track/border state. */
    private static void seedPackAndTrackState(final TestDatabase postgres, final Instant now) {
        final PublishedPackStore packs = PublishedPackStore.using(postgres.dataSource());
        if (packs.read(PublishedPackStore.Kind.MAIN).isEmpty()) {
            packs.publishMain(
                    "https://pack.nordtal.eu/" + PREVIEW_PACK_SHA1 + ".zip",
                    PREVIEW_PACK_SHA1,
                    4_812_400L,
                    now.minus(Duration.ofHours(3)),
                    "ghcr.io/nordtal/pack-builder:0.80.0",
                    null,
                    null);
        }
        final PackOfferStore offers = PackOfferStore.using(postgres.dataSource());
        if (offers.activeGeneration().isEmpty()) {
            offers.registerGeneration(
                    UUID.fromString("00000000-0000-4000-8000-000000000080"),
                    PackOfferStore.CURRENT_EFFECT_VERSION,
                    now.minus(Duration.ofHours(4)));
        }
        final SettingStore settings = SettingStore.using(postgres.dataSource());
        final List<SettingStore.Value> smpOverrides = settings.overrides(List.of("smp"));
        final String milestonesRev = SettingRevisions.of(smpOverrides.stream()
                .filter(v -> "milestones".equals(v.group()))
                .toList());
        final String borderRev = SettingRevisions.of(smpOverrides.stream()
                .filter(v -> "custom-border".equals(v.group()))
                .toList());
        Jdbis.over(postgres.dataSource()).useTransaction(handle -> {
            if (TrackStateStore.readState(handle).appliedRevision() == null) {
                TrackStateStore.recordApplied(
                        handle, 0L, milestonesRev, borderRev, List.of(), Map.of(), Map.of(), "preview-registry-v1");
            }
        });
    }
}
