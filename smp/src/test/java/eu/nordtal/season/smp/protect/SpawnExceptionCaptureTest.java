package eu.nordtal.season.smp.protect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.google.gson.JsonParser;
import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.settings.ProtectedAreasFingerprint;
import eu.nordtal.season.smp.region.PolygonArea;
import eu.nordtal.season.smp.region.PolygonAreas;
import java.util.List;
import org.junit.jupiter.api.Test;

class SpawnExceptionCaptureTest {

    @Test
    void fingerprintMatchesSettingsJsonFingerprint() {
        final PolygonAreas loaded = new PolygonAreas(List.of(new PolygonArea(
                "Plaza",
                "nordtal",
                List.of(new AreaShape.Corner(0, 0), new AreaShape.Corner(20, 0), new AreaShape.Corner(20, 20)),
                -64,
                320)));
        final String json = """
                [{
                  "name": "Plaza",
                  "world": "nordtal",
                  "min-y": -64,
                  "max-y": 320,
                  "corners": [{"x": 0, "z": 0}, {"x": 20, "z": 0}, {"x": 20, "z": 20}]
                }]""";

        assertEquals(
                ProtectedAreasFingerprint.fromJson(JsonParser.parseString(json)),
                SpawnExceptionCapture.fingerprintOf(loaded));
    }

    @Test
    void fingerprintChangesWhenBoundaryChanges() {
        final PolygonAreas a = new PolygonAreas(List.of(new PolygonArea(
                "Plaza",
                "nordtal",
                List.of(new AreaShape.Corner(0, 0), new AreaShape.Corner(20, 0), new AreaShape.Corner(20, 20)),
                -64,
                320)));
        final PolygonAreas b = new PolygonAreas(List.of(new PolygonArea(
                "Plaza",
                "nordtal",
                List.of(new AreaShape.Corner(0, 0), new AreaShape.Corner(25, 0), new AreaShape.Corner(20, 20)),
                -64,
                320)));

        assertNotEquals(SpawnExceptionCapture.fingerprintOf(a), SpawnExceptionCapture.fingerprintOf(b));
    }
}
