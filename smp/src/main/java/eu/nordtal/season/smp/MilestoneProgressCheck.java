package eu.nordtal.season.smp;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.smp.milestone.TrackValidation;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Validates a candidate milestone track against stored season progress and border polygons. */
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

    /** Refuses milestones referencing a border polygon absent from {@code customBorder}. */
    static @Nullable SettingRefused regionsRefusal(
            final String groupName, final MilestonesSpec milestones, final CustomBorderSpec customBorder) {
        final Set<String> polygons = new HashSet<>();
        for (final CustomBorderSpec.World world : customBorder.worlds()) {
            for (final CustomBorderSpec.Polygon polygon : world.polygons()) {
                final String name = polygon.name().strip();
                if (!name.isEmpty()) {
                    polygons.add(name);
                }
            }
        }
        for (final MilestonesSpec.MilestoneEntry entry : milestones.milestones()) {
            if (!"BORDER".equals(entry.unlocks())) {
                continue;
            }
            for (final String raw : entry.borderRegions()) {
                final String region = raw.strip();
                if (!region.isEmpty() && !polygons.contains(region)) {
                    return new SettingRefused(
                            groupName,
                            SettingRule.TRACK,
                            entry.key(),
                            "milestone '" + entry.key() + "' references border region '" + region
                                    + "', which is not a polygon in smp/custom-border");
                }
            }
        }
        return null;
    }
}
