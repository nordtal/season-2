package eu.nordtal.season.smp;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.smp.milestone.TrackValidation;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Validates a candidate milestone track against stored season progress. */
final class MilestoneProgressCheck {

    private MilestoneProgressCheck() {}

    static @Nullable SettingRefused check(
            final String groupName, final MilestoneTrack loadedTrack, final StoredProgress stored) {
        final List<TrackValidation.Problem> progressProblems = TrackValidation.validate(loadedTrack, stored);
        if (progressProblems.isEmpty()) {
            return null;
        }
        final String sentence = "the milestones group conflicts with stored progress: "
                + String.join(
                        "; ", progressProblems.stream().map(Object::toString).toList());
        return new SettingRefused(groupName, SettingRule.TRACK, sentence);
    }
}
