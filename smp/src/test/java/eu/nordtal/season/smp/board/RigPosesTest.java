package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class RigPosesTest {

    private static final RigPoses POSES = RigPoses.load();

    @Test
    void aMarkerNamesItsCellOfTheGridAndLiesLowerOnEveryOtherCell() {
        assertEquals(new Vector3f(-384f, -328f, -384f), POSES.marker(0));
        assertEquals(new Vector3f(-384f, -456f, -256f), POSES.marker(1));
        assertEquals(new Vector3f(-256f, -456f, -384f), POSES.marker(7));
        assertEquals(new Vector3f(-256f, -328f, -256f), POSES.marker(8));
    }

    @Test
    void thePackTableHasTheGridAndTheRowsThePosesName() {
        final String table = RepositoryRoot.read("resource-pack/src/assets/nordtal/shaders/include/rig_table.glsl");
        assertEquals(POSES.grid(), define(table, "RIG_GRID"));
        assertEquals(POSES.variants(), define(table, "RIG_COUNT"));
        assertEquals(
                new Vector3f(define(table, "RIG_STEP"), -define(table, "RIG_BASE"), -define(table, "RIG_STEP")),
                POSES.marker(4 * 7 + 2));
        for (int slot = 0; slot < RigPoses.SLOTS; slot++) {
            for (final boolean slim : List.of(false, true)) {
                for (int step = 0; step < POSES.steps(); step++) {
                    for (final RigPoses.Part part : POSES.pose(slot, slim, step).values()) {
                        assertTrue(part.variant() < POSES.variants(), "variant " + part.variant());
                    }
                }
            }
        }
    }

    @Test
    void aKeyPoseHoldsEveryDisplayAndABreathMovesOnlyTheUpperBody() {
        for (int slot = 0; slot < RigPoses.SLOTS; slot++) {
            final Map<String, RigPoses.Part> rest = POSES.pose(slot, false, 0);
            assertEquals(rest.keySet(), POSES.pose(slot, false, 11).keySet());
            assertTrue(rest.containsKey("head") && rest.containsKey("hat") && rest.containsKey("cape"));
            assertTrue(POSES.moving(slot, false).contains("chest"));
            assertFalse(POSES.moving(slot, false).contains("foot_l"));
            assertEquals(rest.get("foot_l"), POSES.pose(slot, false, 11).get("foot_l"));
        }
        assertFalse(POSES.moving(0, false).contains("larm_l"), "the first rank's planted arm rests on the post");
    }

    @Test
    void eachRankBreathesAThirdOfABreathAfterTheOneBefore() {
        assertEquals(21, POSES.steps());
        assertEquals(List.of(0, 7, 14), List.of(POSES.late(0), POSES.late(1), POSES.late(2)));
        assertEquals(POSES.pose(1, true, 20), POSES.pose(1, true, -1), "a step before the first is the last");
    }

    private static int define(final String table, final String name) {
        final Matcher matcher =
                Pattern.compile("#define " + name + " (\\d+)(\\.0)?\\b").matcher(table);
        assertTrue(matcher.find(), name);
        return Integer.parseInt(matcher.group(1));
    }
}
