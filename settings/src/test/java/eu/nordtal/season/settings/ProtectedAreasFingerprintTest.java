package eu.nordtal.season.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks canonical SHA-256 fingerprinting of SMP protected areas across JSON and typed inputs. */
class ProtectedAreasFingerprintTest {

    @Test
    void jsonAndTypedRepresentationsProduceIdenticalDigest() {
        final String json = """
                [
                  {
                    "name": " Spawn ",
                    "world": "nordtal",
                    "min-y": 40,
                    "max-y": 140,
                    "corners": [{"x": 7, "z": 56}, {"x": 138, "z": 56}, {"x": 138, "z": 120}]
                  }
                ]
                """;
        final String fromJson = ProtectedAreasFingerprint.fromJson(JsonParser.parseString(json));
        final String fromTyped = ProtectedAreasFingerprint.of(List.of(new ProtectedAreasFingerprint.Area(
                "Spawn",
                "nordtal",
                40,
                140,
                List.of(
                        new ProtectedAreasFingerprint.Corner(7, 56),
                        new ProtectedAreasFingerprint.Corner(138, 56),
                        new ProtectedAreasFingerprint.Corner(138, 120)))));
        assertEquals(fromTyped, fromJson);
        assertEquals(64, fromJson.length());
    }

    @Test
    void anyGeometryOrMetadataChangeChangesDigest() {
        final var base = new ProtectedAreasFingerprint.Area(
                "Spawn",
                "nordtal",
                40,
                140,
                List.of(
                        new ProtectedAreasFingerprint.Corner(0, 0),
                        new ProtectedAreasFingerprint.Corner(10, 0),
                        new ProtectedAreasFingerprint.Corner(10, 10)));
        final var moved = new ProtectedAreasFingerprint.Area(
                "Spawn",
                "nordtal",
                40,
                140,
                List.of(
                        new ProtectedAreasFingerprint.Corner(0, 0),
                        new ProtectedAreasFingerprint.Corner(11, 0),
                        new ProtectedAreasFingerprint.Corner(10, 10)));
        final var taller = new ProtectedAreasFingerprint.Area("Spawn", "nordtal", 40, 141, base.corners());
        final String baseDigest = ProtectedAreasFingerprint.of(List.of(base));
        assertNotEquals(baseDigest, ProtectedAreasFingerprint.of(List.of(moved)));
        assertNotEquals(baseDigest, ProtectedAreasFingerprint.of(List.of(taller)));
        assertNotEquals(baseDigest, ProtectedAreasFingerprint.of(List.of()));
    }
}
