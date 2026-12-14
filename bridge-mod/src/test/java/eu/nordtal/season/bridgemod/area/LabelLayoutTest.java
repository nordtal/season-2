package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import eu.nordtal.season.bridgemod.area.LabelLayout.Label;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabelLayoutTest {

    private static final double GAP = 0.01;
    private static final double EPSILON = 1e-9;

    @Test
    void labelsApartStayWhereTheyAre() {
        final double[] lifts =
                LabelLayout.lifts(List.of(new Label(0, 0, 0.1, 0.05), new Label(0.5, 0, 0.1, 0.05)), GAP);
        assertArrayEquals(new double[] {0, 0}, lifts, EPSILON);
    }

    @Test
    void aLaterLabelMovesAboveTheFirst() {
        final double[] lifts =
                LabelLayout.lifts(List.of(new Label(0, 0, 0.2, 0.05), new Label(0.05, 0.02, 0.1, 0.03)), GAP);
        assertArrayEquals(new double[] {0, 0.05 + GAP - 0.02}, lifts, EPSILON);
    }

    @Test
    void aThirdLabelClimbsAboveBothPlacedOnes() {
        final double[] lifts = LabelLayout.lifts(
                List.of(new Label(0, 0, 0.2, 0.05), new Label(0, 0, 0.2, 0.05), new Label(0, 0, 0.2, 0.05)), GAP);
        assertArrayEquals(new double[] {0, 0.05 + GAP, 2 * (0.05 + GAP)}, lifts, EPSILON);
    }
}
