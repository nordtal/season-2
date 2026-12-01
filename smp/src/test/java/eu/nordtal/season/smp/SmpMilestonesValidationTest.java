package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.milestone.MilestoneState;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.smp.milestone.TrackNames;
import eu.nordtal.season.spec.Specs;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

/** Verifies that {@link SmpPlugin#checkMilestones} validates candidate tracks against stored progress. */
class SmpMilestonesValidationTest {

    private static final TrackNames.Server ALL_KNOWN = new TrackNames.Server() {
        @Override
        public boolean isItem(final Material material) {
            return true;
        }

        @Override
        public boolean isBlock(final Material material) {
            return true;
        }

        @Override
        public boolean hasAdvancement(final NamespacedKey key) {
            return true;
        }
    };

    @Test
    void checkMilestonesRefusesDeletingAnUnlockedMilestoneFromStoredProgress() {
        final MilestonesSpec spec = Specs.createDefault(MilestonesSpec.class);
        final StoredProgress stored = new StoredProgress(
                List.of(new StoredProgress.StoredMilestone("removed-milestone", MilestoneState.ACTIVE)), List.of());

        final SettingRefused refused = SmpPlugin.checkMilestones("milestones", spec, stored, ALL_KNOWN);

        assertNotNull(refused);
        assertEquals(SettingRule.TRACK, refused.rule());
    }

    @Test
    void checkMilestonesAcceptsDefaultTrackWithoutConflictingProgress() {
        final MilestonesSpec spec = Specs.createDefault(MilestonesSpec.class);

        final SettingRefused refused = SmpPlugin.checkMilestones("milestones", spec, StoredProgress.none(), ALL_KNOWN);

        assertNull(refused);
    }
}
