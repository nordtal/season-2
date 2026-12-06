package eu.nordtal.season.common.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TerrainManifestTest {

    @TempDir
    Path mapsDir;

    @Test
    void generatedIdsMatchTheUtcAndFourHexDigitGrammar() {
        final SecureRandom random = new SecureRandom();
        final Instant at = Instant.parse("2026-12-04T05:10:32Z");

        final String id = TerrainManifest.generateId(at, random);

        assertTrue(TerrainManifest.isValidGenerationId(id), id);
        assertTrue(id.startsWith("20261204T051032Z-"), id);
        assertFalse(TerrainManifest.isValidGenerationId("20261204T051032Z-3F9A"));
        assertFalse(TerrainManifest.isValidGenerationId("../escape"));
        assertFalse(TerrainManifest.isValidGenerationId("20261204T051032Z-123"));
    }

    @Test
    void tileCoordinateGrammarRefusesNegativeZeroLeadingPlusAndLeadingZeros() {
        assertEquals(Optional.of(0), TerrainManifest.parseTileCoordinate("0"));
        assertEquals(Optional.of(19), TerrainManifest.parseTileCoordinate("19"));
        assertEquals(Optional.of(-12), TerrainManifest.parseTileCoordinate("-12"));
        assertEquals(Optional.empty(), TerrainManifest.parseTileCoordinate("-0"));
        assertEquals(Optional.empty(), TerrainManifest.parseTileCoordinate("+1"));
        assertEquals(Optional.empty(), TerrainManifest.parseTileCoordinate("01"));
        assertEquals(Optional.empty(), TerrainManifest.parseTileCoordinate("-01"));
        assertEquals(Optional.empty(), TerrainManifest.parseTileCoordinate("12345678"));
    }

    @Test
    void boundsContainTheLastPartialTileCoveringBlocks9500To9983AndExcludeTile20() {
        assertTrue(TerrainManifest.PLAY_BOUNDS.containsTile(0, 0));
        assertTrue(TerrainManifest.PLAY_BOUNDS.containsTile(19, 19));
        assertFalse(TerrainManifest.PLAY_BOUNDS.containsTile(20, 0));
        assertFalse(TerrainManifest.PLAY_BOUNDS.containsTile(-1, 0));
    }

    @Test
    void manifestAndAttemptRoundTripWithExplicitNullActive() throws IOException {
        final TerrainManifest.Manifest empty = TerrainManifest.Manifest.empty();
        final String encoded = TerrainManifest.encode(empty);
        assertTrue(encoded.contains("\"active\": null"), encoded);
        Files.writeString(mapsDir.resolve(TerrainManifest.MANIFEST_FILE), encoded, StandardCharsets.UTF_8);

        final TerrainManifest.Manifest readEmpty =
                TerrainManifest.readManifest(mapsDir).orElseThrow();
        assertEquals(empty, readEmpty);

        final TerrainManifest.Generation generation = new TerrainManifest.Generation(
                Instant.parse("2026-12-04T03:45:00Z"),
                Instant.parse("2026-12-04T05:10:32Z"),
                Map.of("nordtal", new TerrainManifest.World(TerrainManifest.PLAY_BOUNDS, 400)));
        final TerrainManifest.Manifest populated = new TerrainManifest.Manifest(
                TerrainManifest.VERSION, "20261204T051032Z-3f9a", Map.of("20261204T051032Z-3f9a", generation), 24);
        Files.writeString(
                mapsDir.resolve(TerrainManifest.MANIFEST_FILE),
                TerrainManifest.encode(populated),
                StandardCharsets.UTF_8);
        assertEquals(populated, TerrainManifest.readManifest(mapsDir).orElseThrow());

        final TerrainManifest.Attempt attempt = new TerrainManifest.Attempt(
                Instant.parse("2026-12-05T04:52:10Z"), Instant.parse("2026-12-05T06:22:10Z"), false, "timeout");
        Files.writeString(
                mapsDir.resolve(TerrainManifest.ATTEMPT_FILE), TerrainManifest.encode(attempt), StandardCharsets.UTF_8);
        assertEquals(attempt, TerrainManifest.readAttempt(mapsDir).orElseThrow());
    }
}
