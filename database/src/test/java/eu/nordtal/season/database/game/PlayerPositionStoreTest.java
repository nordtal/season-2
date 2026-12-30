package eu.nordtal.season.database.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Verifies value validation on {@link PlayerPositionStore} records. */
class PlayerPositionStoreTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    @Test
    void playerPositionRejectsEmptyWorldAndNonFiniteCoordinates() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PlayerPositionStore.PlayerPosition(PLAYER, "", 0.0, 0.0, NOW));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PlayerPositionStore.PlayerPosition(PLAYER, "world", Double.NaN, 0.0, NOW));
        assertThrows(
                IllegalArgumentException.class,
                () -> new PlayerPositionStore.PlayerPosition(PLAYER, "world", 0.0, Double.POSITIVE_INFINITY, NOW));
    }

    @Test
    void livePlayerRowAllowsNullFlag() {
        final PlayerPositionStore.LivePlayerRow row =
                new PlayerPositionStore.LivePlayerRow(PLAYER, "Ada", 12.5, -34.25, null, NOW);

        assertEquals(PLAYER, row.mcUuid());
        assertEquals("Ada", row.name());
        assertEquals(12.5, row.x());
        assertEquals(-34.25, row.z());
        assertNull(row.flag());
        assertEquals(NOW, row.updated());
    }
}
