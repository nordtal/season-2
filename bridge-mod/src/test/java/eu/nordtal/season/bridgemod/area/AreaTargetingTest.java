package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.bridgemod.area.AreaTargeting.CornerTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.EdgeTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.FaceTarget;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class AreaTargetingTest {

    /** An L of six corners with heights 64 to 69. */
    private static final AreaPolygon L_SHAPE = new AreaPolygon(
            "l",
            "l",
            0x4CB4FF,
            List.of(
                    new Corner(0, 0),
                    new Corner(12, 0),
                    new Corner(12, 6),
                    new Corner(6, 6),
                    new Corner(6, 12),
                    new Corner(0, 12)),
            true,
            64,
            69);

    private static final AreaPolygon FLAT = new AreaPolygon(
            "flat", "flat", 0xCFE6FF, List.of(new Corner(0, 0), new Corner(8, 0), new Corner(8, 8)), false, 60, 90);

    @Test
    void aCornerWinsOverTheFaceItStandsIn() {
        final var target = AreaTargeting.target(List.of(L_SHAPE), new Vec3(12.5, 80, 6.5), new Vec3(0, -1, 0));
        assertEquals(new CornerTarget(0, 2), target.orElseThrow());
    }

    @Test
    void aCornerFarBehindTheAimedFaceLosesToIt() {
        // The look crosses the top face near 4.5, 5 and reaches the column of corner 6, 12 far behind it.
        final Vec3 eye = new Vec3(3.5, 72, 1.5);
        final Vec3 direction = new Vec3(6.5, 66, 12.5).subtract(eye);
        final var target = AreaTargeting.target(List.of(L_SHAPE), eye, direction);
        assertInstanceOf(FaceTarget.class, target.orElseThrow());
    }

    @Test
    void theTopFaceOfTheConcaveCutIsNotPartOfTheArea() {
        // Block 9, 9 lies in the cut of the L, outside the polygon.
        assertTrue(AreaTargeting.target(List.of(L_SHAPE), new Vec3(9.5, 80, 9.5), new Vec3(0, -1, 0))
                .isEmpty());
        final var inside = AreaTargeting.target(List.of(L_SHAPE), new Vec3(3.5, 80, 9.5), new Vec3(0, -1, 0));
        assertEquals(new FaceTarget(0, true, new Vec3(3.5, 70, 9.5)), inside.orElseThrow());
    }

    @Test
    void theBottomFaceIsAimedFromBelow() {
        final var target = AreaTargeting.target(List.of(L_SHAPE), new Vec3(3.5, 50, 3.5), new Vec3(0, 1, 0));
        final FaceTarget face = assertInstanceOf(FaceTarget.class, target.orElseThrow());
        assertFalse(face.top());
    }

    @Test
    void aWallGivesTheBlockOnItsEdgeAsTheInsertedCorner() {
        final var target = AreaTargeting.target(List.of(L_SHAPE), new Vec3(-10, 66, 7.5), new Vec3(1, 0, 0));
        final EdgeTarget edge = assertInstanceOf(EdgeTarget.class, target.orElseThrow());
        assertEquals(5, edge.edge());
        assertEquals(new Corner(0, 7), edge.ghost());
    }

    @Test
    void aFlatPolygonHasNoFacesOnlyWalls() {
        final var target = AreaTargeting.target(List.of(FLAT), new Vec3(6.5, 100, 2.5), new Vec3(0, -1, 0));
        assertTrue(target.isEmpty());
        final var wall = AreaTargeting.target(List.of(FLAT), new Vec3(4.5, 75, -5), new Vec3(0, 0, 1));
        assertInstanceOf(EdgeTarget.class, wall.orElseThrow());
    }

    @Test
    void nothingBeyondTheReachIsTargeted() {
        final Vec3 far = new Vec3(3.5, 70 + AreaTargeting.REACH + 1, 3.5);
        assertTrue(
                AreaTargeting.target(List.of(L_SHAPE), far, new Vec3(0, -1, 0)).isEmpty());
    }

    @Test
    void boxTargetingPicksTheNearestMarkedBox() {
        final List<BoxRegion> boxes = List.of(
                new BoxRegion("far", "Door", 0x30D158, true, 10, 64, 0, 10, 65, 0),
                new BoxRegion("near", "Trapdoor", 0x30D158, true, 4, 64, 0, 4, 64, 0));
        assertEquals(
                1,
                AreaTargeting.boxTarget(boxes, new Vec3(0.5, 64.5, 0.5), new Vec3(1, 0, 0))
                        .orElseThrow());
    }
}
