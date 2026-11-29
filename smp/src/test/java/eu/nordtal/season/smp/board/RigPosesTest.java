package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.entity.Display;
import org.junit.jupiter.api.Test;

class RigPosesTest {

    private static final RigPoses POSES = RigPoses.load();

    @Test
    void aBrightnessNamesItsRowInTheShaderTable() {
        assertEquals(new Display.Brightness(8, 8), POSES.brightness(0));
        assertEquals(new Display.Brightness(8, 9), POSES.brightness(1));
        assertEquals(new Display.Brightness(9, 8), POSES.brightness(8));
        assertEquals(new Display.Brightness(10, 12), POSES.brightness(20));
    }

    @Test
    void theCommittedPosesAndShaderTableMatchTheRigGenerator() {
        final RigGenerator.Output expected = RigGenerator.generate();
        assertEquals(expected.posesTsv(), RepositoryRoot.read("smp/src/main/resources/rig/rig-poses.tsv"));
        assertEquals(
                expected.shaderTableGlsl(),
                RepositoryRoot.read("resource-pack/src/assets/nordtal/shaders/include/rig_table.glsl"));
    }

    @Test
    void thePackTableHasTheLightEncodingAndTheRowsThePosesName() {
        final String table = RepositoryRoot.read("resource-pack/src/assets/nordtal/shaders/include/rig_table.glsl");
        assertEquals(POSES.blockBase(), define(table, "RIG_BLOCK_BASE"));
        assertEquals(POSES.skyBase(), define(table, "RIG_SKY_BASE"));
        assertEquals(POSES.skySpan(), define(table, "RIG_SKY_SPAN"));
        assertEquals(POSES.variants(), define(table, "RIG_COUNT"));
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
            assertFalse(rest.containsKey("hipcol_l"), "hips do not extend down over the legs");
            assertFalse(rest.containsKey("hipcol_r"), "hips do not extend down over the legs");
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

    @Test
    void theCommittedCapesMatchTheGenerator() throws IOException {
        final List<String> hashes = RigGenerator.capeHashes(RepositoryRoot.resolve("."));
        assertEquals(RigGenerator.capesTxt(hashes), RepositoryRoot.read("smp/src/main/resources/rig/rig-capes.txt"));
        for (final String hash : hashes) {
            assertEquals(
                    RigGenerator.capeItemJson(hash),
                    RepositoryRoot.read("resource-pack/src/assets/nordtal/items/rig/cape/" + hash + ".json"));
            assertEquals(
                    RigGenerator.capeModelJson(hash),
                    RepositoryRoot.read("resource-pack/src/assets/nordtal/models/item/rig/cape/" + hash + ".json"));
        }
    }

    private static int define(final String table, final String name) {
        final Matcher matcher =
                Pattern.compile("#define " + name + " (\\d+)(\\.0)?\\b").matcher(table);
        assertTrue(matcher.find(), name);
        return Integer.parseInt(matcher.group(1));
    }
}
