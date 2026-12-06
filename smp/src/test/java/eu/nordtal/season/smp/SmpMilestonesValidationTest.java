package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.Milestones;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.milestone.MilestoneState;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.StoredProgress;
import eu.nordtal.season.spec.Specs;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** Verifies {@link TrackCoordinator#regionsRefusal} and {@link TrackValidation}. */
class SmpMilestonesValidationTest {

    @Test
    void checkMilestonesProgressRefusesDeletingAnUnlockedMilestoneFromStoredProgress() {
        final MilestoneTrack track = Objects.requireNonNull(
                Milestones.read(Specs.createDefault(MilestonesSpec.class)).track());
        final StoredProgress stored = new StoredProgress(
                List.of(new StoredProgress.StoredMilestone("removed-milestone", MilestoneState.ACTIVE)), List.of());

        final var problems = eu.nordtal.season.smp.milestone.TrackValidation.validate(track, stored);

        assertTrue(!problems.isEmpty());
    }

    @Test
    void checkMilestonesProgressAcceptsDefaultTrackWithoutConflictingProgress() {
        final MilestoneTrack track = Objects.requireNonNull(
                Milestones.read(Specs.createDefault(MilestonesSpec.class)).track());

        final var problems = eu.nordtal.season.smp.milestone.TrackValidation.validate(track, StoredProgress.none());

        assertTrue(problems.isEmpty());
    }

    @Test
    void regionsRefusalRejectsBorderMilestoneWithUnknownPolygon() {
        final MilestonesSpec milestones = Specs.createUnsafe(
                MilestonesSpec.class,
                Map.of(
                        "milestones",
                        List.of(Specs.createUnsafe(
                                MilestonesSpec.MilestoneEntry.class,
                                Map.of(
                                        "key",
                                        "expand-north",
                                        "unlocks",
                                        "BORDER",
                                        "border-regions",
                                        List.of("missing-region"))))));
        final CustomBorderSpec border = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(Specs.createUnsafe(
                                CustomBorderSpec.World.class,
                                Map.of(
                                        "world",
                                        "nordtal",
                                        "polygons",
                                        List.of(Specs.createUnsafe(
                                                CustomBorderSpec.Polygon.class, Map.of("name", "known-region"))))))));

        final SettingRefused refused = TrackCoordinator.regionsRefusal("milestones", milestones, border);

        assertNotNull(refused);
        assertEquals(SettingRule.TRACK, refused.rule());
        assertEquals("expand-north", refused.value());
        assertTrue(String.valueOf(refused.getMessage()).contains("missing-region"), refused.getMessage());
    }

    @Test
    void regionsRefusalRejectsBorderPolygonDefinedOnlyOutsideOverworld() {
        final MilestonesSpec milestones = Specs.createUnsafe(
                MilestonesSpec.class,
                Map.of(
                        "milestones",
                        List.of(Specs.createUnsafe(
                                MilestonesSpec.MilestoneEntry.class,
                                Map.of(
                                        "key",
                                        "expand-north",
                                        "unlocks",
                                        "BORDER",
                                        "border-regions",
                                        List.of("ring-1"))))));
        final CustomBorderSpec border = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(Specs.createUnsafe(
                                CustomBorderSpec.World.class,
                                Map.of(
                                        "world",
                                        "world_nether",
                                        "polygons",
                                        List.of(Specs.createUnsafe(
                                                CustomBorderSpec.Polygon.class, Map.of("name", "ring-1"))))))));

        final SettingRefused refused = TrackCoordinator.regionsRefusal("milestones", milestones, border);

        assertNotNull(refused, "non-overworld polygon must not satisfy a border milestone");
        assertEquals(SettingRule.TRACK, refused.rule());
        assertEquals("expand-north", refused.value());
    }

    @Test
    void regionsRefusalAcceptsBorderMilestoneWhenAllPolygonsExist() {
        final MilestonesSpec milestones = Specs.createUnsafe(
                MilestonesSpec.class,
                Map.of(
                        "milestones",
                        List.of(Specs.createUnsafe(
                                MilestonesSpec.MilestoneEntry.class,
                                Map.of(
                                        "key",
                                        "expand-north",
                                        "unlocks",
                                        "BORDER",
                                        "border-regions",
                                        List.of("known-region"))))));
        final CustomBorderSpec border = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(Specs.createUnsafe(
                                CustomBorderSpec.World.class,
                                Map.of(
                                        "world",
                                        "nordtal",
                                        "polygons",
                                        List.of(Specs.createUnsafe(
                                                CustomBorderSpec.Polygon.class, Map.of("name", "known-region"))))))));

        final SettingRefused refused = TrackCoordinator.regionsRefusal("milestones", milestones, border);

        assertNull(refused);
    }

    @Test
    void regionsRefusalIgnoresNonBorderMilestones() {
        final MilestonesSpec milestones = Specs.createUnsafe(
                MilestonesSpec.class,
                Map.of(
                        "milestones",
                        List.of(Specs.createUnsafe(
                                MilestonesSpec.MilestoneEntry.class,
                                Map.of(
                                        "key",
                                        "nether-gate",
                                        "unlocks",
                                        "NETHER",
                                        "border-regions",
                                        List.of("missing-region"))))));
        final CustomBorderSpec border = Specs.createUnsafe(CustomBorderSpec.class, Map.of("worlds", List.of()));

        final SettingRefused refused = TrackCoordinator.regionsRefusal("milestones", milestones, border);

        assertNull(refused);
    }
}
