package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import org.junit.jupiter.api.Test;

class SnappingTest {

    private static final Corner PREVIOUS = new Corner(100, 200);

    @Test
    void offKeepsTheAimedBlock() {
        assertEquals(new Corner(7, -3), Snapping.OFF.apply(new Corner(7, -3), PREVIOUS));
    }

    @Test
    void chunkTakesTheNearerOuterBlockOfTheChunk() {
        assertEquals(new Corner(0, 31), Snapping.CHUNK.apply(new Corner(7, 24), PREVIOUS));
        assertEquals(new Corner(-16, -1), Snapping.CHUNK.apply(new Corner(-9, -8), PREVIOUS));
    }

    @Test
    void rightAngleLinesUpWithThePreviousCornerAlongTheLongerAxis() {
        assertEquals(new Corner(130, 200), Snapping.RIGHT_ANGLE.apply(new Corner(130, 205), PREVIOUS));
        assertEquals(new Corner(100, 160), Snapping.RIGHT_ANGLE.apply(new Corner(104, 160), PREVIOUS));
    }

    @Test
    void theMenuButtonCyclesThroughEveryMode() {
        assertEquals(Snapping.CHUNK, Snapping.OFF.next());
        assertEquals(Snapping.RIGHT_ANGLE, Snapping.CHUNK.next());
        assertEquals(Snapping.OFF, Snapping.RIGHT_ANGLE.next());
    }
}
