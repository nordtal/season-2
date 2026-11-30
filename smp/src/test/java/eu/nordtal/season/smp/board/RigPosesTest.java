package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RigPosesTest {

    private static final RigPoses POSES = RigPoses.load();

    @Test
    void theCommittedPosesAndBoxModelsMatchTheRigGenerator() {
        assertEquals(RigGenerator.generate(), RepositoryRoot.read("smp/src/main/resources/rig/rig-poses.tsv"));
        RigGenerator.boxFiles().forEach((path, content) -> assertEquals(content, RepositoryRoot.read(path), path));
    }

    @Test
    void aKeyPoseHoldsEveryDisplayAndABreathMovesOnlyTheUpperBody() {
        for (int slot = 0; slot < RigPoses.SLOTS; slot++) {
            final Map<String, RigPoses.Part> rest = POSES.pose(slot, false, 0);
            assertEquals(rest.keySet(), POSES.pose(slot, false, 11).keySet());
            assertTrue(rest.containsKey("head") && rest.containsKey(RigBody.NECK) && rest.containsKey("cape"));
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

    @Test
    void connectedLimbBoxesNarrowInXAndZDownTheChain() {
        for (final boolean slim : List.of(false, true)) {
            final Map<String, RigSkeleton.Box> boxes = RigSkeleton.boxes(slim);
            assertNarrower(boxes.get("chest"), boxes.get("hips"), "hips in chest");
            for (final String side : List.of("r", "l")) {
                assertNarrower(boxes.get("uarm_" + side), boxes.get("larm_" + side), "larm in uarm " + side);
                assertNarrower(boxes.get("thigh_" + side), boxes.get("shin_" + side), "shin in thigh " + side);
                assertNarrower(boxes.get("shin_" + side), boxes.get("foot_" + side), "foot in shin " + side);
            }
        }
    }

    private static void assertNarrower(final RigSkeleton.Box parent, final RigSkeleton.Box child, final String pair) {
        assertTrue(child.x0() > parent.x0() && child.x1() < parent.x1(), pair + " x");
        assertTrue(child.z0() > parent.z0() && child.z1() < parent.z1(), pair + " z");
    }
}
