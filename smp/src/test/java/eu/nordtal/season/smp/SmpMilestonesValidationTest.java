package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.smp.config.Milestones;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.milestone.MilestoneState;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.spec.Specs;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** Verifies that {@link MilestoneProgressCheck#check} validates candidate tracks against stored progress. */
class SmpMilestonesValidationTest {

    @Test
    void checkMilestonesProgressRefusesDeletingAnUnlockedMilestoneFromStoredProgress() {
        final MilestoneTrack track = Objects.requireNonNull(
                Milestones.read(Specs.createDefault(MilestonesSpec.class)).track());
        final StoredProgress stored = new StoredProgress(
                List.of(new StoredProgress.StoredMilestone("removed-milestone", MilestoneState.ACTIVE)), List.of());

        final SettingRefused refused = MilestoneProgressCheck.check("milestones", track, stored);

        assertNotNull(refused);
        assertEquals(SettingRule.TRACK, refused.rule());
    }

    @Test
    void checkMilestonesProgressAcceptsDefaultTrackWithoutConflictingProgress() {
        final MilestoneTrack track = Objects.requireNonNull(
                Milestones.read(Specs.createDefault(MilestonesSpec.class)).track());

        final SettingRefused refused = MilestoneProgressCheck.check("milestones", track, StoredProgress.none());

        assertNull(refused);
    }
}
